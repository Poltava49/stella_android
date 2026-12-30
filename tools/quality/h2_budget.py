"""Shared, durable H2 reservations and the finite original-clock poll schedule."""
from __future__ import annotations
import fcntl
import json
import os
from pathlib import Path
import re
import time

CAPS = {'preflight':15, 'launch':1, 'identity':2, 'publisher':46,
        'poll':132, 'checkpoint':18, 'final':24}
OFFSETS = (0,1,2,4,8,16,30,*range(60,1141,30))

class BudgetRefusal(RuntimeError): pass

def need(ok, reason):
    if not ok: raise BudgetRefusal(reason)

def write(path, value):
    with path.open('xb') as f:
        f.write((json.dumps(value,sort_keys=True)+'\n').encode()); f.flush(); os.fsync(f.fileno())

def sync_directory(path):
    fd=os.open(path,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
    try: os.fsync(fd)
    finally: os.close(fd)

class Budget:
    """One immutable binding and phase ledger, shared across processes/resume.
    Reservation consumes even UNKNOWN outcome; never refunds, resets or retries.
    Lock is host metadata only, never an operational command.
    """
    def __init__(self,journal:Path,binding:dict):
        self.journal=Path(journal)
        need(self.journal.is_absolute() and not self.journal.is_symlink(),'JOURNAL_PATH')
        self.journal.mkdir(exist_ok=True)
        self.binding=binding
        with self.locked():
            target=self.journal/'binding.json'
            if target.exists(): need(json.loads(target.read_bytes())==binding,'RUN_BINDING')
            else:
                need(not any(re.fullmatch('command-[0-9]{3}',p.name) for p in self.journal.iterdir()),'OLD_JOURNAL')
                write(target,binding); sync_directory(self.journal)
            self.entries()

    def locked(self):
        class Lock:
            def __enter__(inner):
                inner.fd=os.open(self.journal/'allocator.lock',os.O_RDWR|os.O_CREAT|os.O_NOFOLLOW,0o600)
                fcntl.flock(inner.fd,fcntl.LOCK_EX);return inner
            def __exit__(inner,*_):
                fcntl.flock(inner.fd,fcntl.LOCK_UN);os.close(inner.fd)
        return Lock()

    def entries(self):
        entries=sorted(p for p in self.journal.iterdir() if re.fullmatch('command-[0-9]{3}',p.name))
        need([p.name for p in entries]==[f'command-{i:03}' for i in range(len(entries))],'JOURNAL_GAP')
        counts={phase:0 for phase in CAPS}
        for p in entries:
            need(p.is_dir() and not p.is_symlink(),'ENTRY_TYPE')
            r=json.loads((p/'reservation.json').read_bytes())
            need(r['binding']==self.binding and r['index']==int(p.name[-3:]) and r['phase'] in CAPS,'RESERVATION_BINDING')
            counts[r['phase']]+=1
        need(len(entries)<=256 and all(counts[k]<=v for k,v in CAPS.items()),'EXISTING_LIMIT')
        return entries,counts

    def reserve(self,phase,argv):
        need(phase in CAPS,'PHASE')
        with self.locked():
            entries,counts=self.entries()
            need(len(entries)<256 and counts[phase]<CAPS[phase],'COMMAND_LIMIT_'+phase)
            entry=self.journal/f'command-{len(entries):03}'
            entry.mkdir()
            write(entry/'reservation.json',{'binding':self.binding,'index':len(entries),'phase':phase,'argv':argv,'state':'CONSUMED_BEFORE_DISPATCH'})
            sync_directory(entry);sync_directory(self.journal)
            return entry

class Schedule:
    def __init__(self,launch,deadline): self.launch=launch;self.deadline=deadline;self.index=0
    def next(self,now):
        # Skip slots crossed by a previous operation. First slot is exactly L.
        while self.index<len(OFFSETS):
            at=self.launch+OFFSETS[self.index];self.index+=1
            if at>=self.deadline:return None
            if at>=now:return at
        return None
