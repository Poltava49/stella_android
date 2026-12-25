"""Immutable, descriptor-relative task journals and atomic publication."""

from __future__ import annotations

import os
import re
import stat
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from . import files, schema
from .common import (
    MAX_ENTRY,
    MAX_HISTORY,
    EvidenceProvider,
    Failure,
    bytes_digest,
    canonical,
    digest,
    envelope,
    parse_json,
)
from .git import Git

_ENTRY = re.compile(r"([0-9]{10})-([a-f0-9]{64})\.json")
_TEMP = re.compile(r"\.(entry|head)-[a-f0-9]{64}\.tmp")
Registry = dict[str, tuple[str, tuple[str, ...], str]]


def _checkpoint(name: str) -> None:
    """Fixed production no-op; tests inject I/O failure or synchronization."""


@dataclass(frozen=True)
class JournalSnapshot:
    state: dict[str, Any]
    head_hash: str | None
    lock_present: bool
    registry: Registry = field(default_factory=dict)
    entry_bytes: int = 0
    orphan: dict[str, Any] | None = None
    entry_count: int = 0


def _regular(fd: int, name: str, maximum: int) -> os.stat_result:
    value = os.stat(name, dir_fd=fd, follow_symlinks=False)
    if stat.S_ISLNK(value.st_mode):
        raise Failure("E_PATH")
    if not stat.S_ISREG(value.st_mode):
        raise Failure("E_CORRUPT")
    if value.st_size > maximum:
        raise Failure("E_STORAGE_LIMIT")
    return value


def _directory_at(parent: int, name: str) -> int:
    try:
        return os.open(
            name, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=parent
        )
    except OSError as exc:
        try:
            if stat.S_ISLNK(
                os.stat(name, dir_fd=parent, follow_symlinks=False).st_mode
            ):
                raise Failure("E_PATH") from exc
        except FileNotFoundError:
            pass
        raise


def _own_lock(task_fd: int, lock_fd: int) -> bool:
    try:
        before = os.fstat(lock_fd)
        current = os.stat("lock", dir_fd=task_fd, follow_symlinks=False)
        return stat.S_ISREG(current.st_mode) and (before.st_dev, before.st_ino) == (
            current.st_dev,
            current.st_ino,
        )
    except FileNotFoundError:
        return False


def _load(raw: bytes) -> dict[str, Any]:
    try:
        value = parse_json(raw, MAX_ENTRY, journal=True)
        if type(value) is not dict or canonical(value) != raw:
            raise Failure("E_CORRUPT")
        return value
    except Failure as exc:
        raise Failure("E_CORRUPT") from exc


def _entry(raw: bytes, name: str, task_id: int) -> dict[str, Any]:
    entry = _load(raw)
    match = _ENTRY.fullmatch(name)
    if match is None or bytes_digest(raw) != match[2]:
        raise Failure("E_CORRUPT")
    try:
        expected = {
            "schema_version",
            "task_id",
            "revision",
            "previous_head_hash",
            "request",
            "before_state",
            "after_state",
            "transition_allowed",
            "errors",
        }
        if (
            set(entry) != expected
            or type(entry["schema_version"]) is not int
            or entry["schema_version"] != 1
            or entry["task_id"] != task_id
            or type(entry["task_id"]) is not int
        ):
            raise Failure("E_CORRUPT")
        schema.integer(entry["revision"], "/revision", 1, 256)
        if entry["revision"] != int(match[1]):
            raise Failure("E_CORRUPT")
        schema.check(
            entry["previous_head_hash"], ("nullable", "hash"), "/previous_head_hash"
        )
        schema.validate(entry["request"], "record_evidence")
        for name_state in ("before_state", "after_state"):
            schema.check(entry[name_state], schema.STATE, "/" + name_state)
            schema.state_shape(entry[name_state], "/" + name_state)
            if entry[name_state]["task_id"] != task_id:
                raise Failure("E_CORRUPT")
        if (
            entry["before_state"]["revision"] != entry["revision"] - 1
            or entry["after_state"]["revision"] != entry["revision"]
        ):
            raise Failure("E_CORRUPT")
        if (
            type(entry["transition_allowed"]) is not bool
            or type(entry["errors"]) is not list
        ):
            raise Failure("E_CORRUPT")
        error_schema = {"code": "str", "path": "str", "message": "str"}
        for error in entry["errors"]:
            schema.obj(error, "/errors", error_schema)
        if entry["transition_allowed"] == bool(entry["errors"]):
            raise Failure("E_CORRUPT")
        if (
            entry["request"]["bundle"]["task_id"] != task_id
            or entry["request"]["expected_revision"] != entry["revision"] - 1
            or entry["request"]["expected_head_hash"] != entry["previous_head_hash"]
        ):
            raise Failure("E_CORRUPT")
        if not entry["transition_allowed"] and entry["after_state"] != entry[
            "before_state"
        ] | {"revision": entry["revision"]}:
            raise Failure("E_CORRUPT")
    except (Failure, KeyError, TypeError, ValueError) as exc:
        raise Failure("E_CORRUPT") from exc
    return entry


def _scan(
    git: Git, task_id: int, task_fd: int, owned_lock: bool = False
) -> JournalSnapshot:
    budget = git.budget
    budget.check()
    names = set(os.listdir(task_fd))
    task_temps = names - {"HEAD.json", "lock", "entries"}
    if task_temps:
        extra = names - {"HEAD.json", "lock", "entries"}
        if (
            owned_lock
            or len(extra) > 2
            or "lock" not in names
            or any(_TEMP.fullmatch(name) is None for name in extra)
        ):
            raise Failure("E_CORRUPT")
        for name in extra:
            _regular(task_fd, name, MAX_ENTRY)
    locked = "lock" in names
    if locked:
        _regular(task_fd, "lock", MAX_ENTRY)
    head: dict[str, Any] | None = None
    if "HEAD.json" in names:
        head = _load(files.read_file(task_fd, "HEAD.json", MAX_ENTRY, budget))
        try:
            schema.obj(
                head,
                "",
                {
                    "schema_version": ("int", 1, 1),
                    "task_id": ("int", 1, 999999),
                    "revision": ("int", 1, 256),
                    "entry_hash": "hash",
                    "entry_file": "str",
                },
            )
            if (
                head["task_id"] != task_id
                or head["entry_file"]
                != f"{head['revision']:010d}-{head['entry_hash']}.json"
            ):
                raise Failure("E_CORRUPT")
        except Failure as exc:
            raise Failure("E_CORRUPT") from exc
    try:
        entries_fd = os.open(
            "entries", os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=task_fd
        )
    except FileNotFoundError:
        if head is not None:
            raise Failure("E_CORRUPT") from None
        return JournalSnapshot(schema.initial(task_id), None, locked)
    except OSError as exc:
        try:
            if stat.S_ISLNK(
                os.stat("entries", dir_fd=task_fd, follow_symlinks=False).st_mode
            ):
                raise Failure("E_PATH") from exc
        except FileNotFoundError:
            pass
        raise
    try:
        entries = set(os.listdir(entries_fd))
        temps = {name for name in entries if _TEMP.fullmatch(name)}
        if temps:
            if owned_lock or not locked or len(temps) + len(task_temps) > 2:
                raise Failure("E_CORRUPT")
            for name in temps:
                _regular(entries_fd, name, MAX_ENTRY)
        immutable = entries - temps
        if len(immutable) > 256:
            raise Failure("E_STORAGE_LIMIT")
        total = 0
        for name in immutable:
            budget.check()
            if _ENTRY.fullmatch(name) is None:
                raise Failure("E_CORRUPT")
            total += _regular(entries_fd, name, MAX_ENTRY).st_size
            if total > MAX_HISTORY:
                raise Failure("E_STORAGE_LIMIT")
        registry: Registry = {}
        seen_files: set[str] = set()
        current_name = None if head is None else str(head["entry_file"])
        expected_state: dict[str, Any] | None = None
        latest_state = schema.initial(task_id)
        revision = 0 if head is None else int(head["revision"])
        while current_name is not None:
            budget.check()
            if current_name not in immutable or current_name in seen_files:
                raise Failure("E_CORRUPT")
            seen_files.add(current_name)
            _regular(entries_fd, current_name, MAX_ENTRY)
            entry = _entry(
                files.read_file(
                    entries_fd, current_name, MAX_ENTRY, budget, count_entry=True
                ),
                current_name,
                task_id,
            )
            if entry["revision"] != revision:
                raise Failure("E_CORRUPT")
            if expected_state is not None and entry["after_state"] != expected_state:
                raise Failure("E_CORRUPT")
            if expected_state is None:
                latest_state = entry["after_state"]
            expected_state = entry["before_state"]
            # Traversing backwards deliberately gives the earliest observation priority.
            for evidence in entry["request"]["bundle"]["evidence"]:
                key = tuple(
                    str(evidence[name])
                    for name in ("kind", "subject_sha", "spec_hash", "plan_hash")
                )
                registry[evidence["id"]] = (digest(evidence), key, evidence["status"])
                if len(registry) > 512:
                    raise Failure("E_STORAGE_LIMIT")
            previous = entry["previous_head_hash"]
            revision -= 1
            if revision == 0:
                if previous is not None or expected_state != schema.initial(task_id):
                    raise Failure("E_CORRUPT")
                current_name = None
            else:
                if previous is None:
                    raise Failure("E_CORRUPT")
                current_name = f"{revision:010d}-{previous}.json"
        leftovers = immutable - seen_files
        orphan: dict[str, Any] | None = None
        if leftovers:
            if len(leftovers) != 1:
                raise Failure("E_CORRUPT")
            orphan_name = next(iter(leftovers))
            _regular(entries_fd, orphan_name, MAX_ENTRY)
            raw = files.read_file(
                entries_fd, orphan_name, MAX_ENTRY, budget, count_entry=True
            )
            value = _entry(raw, orphan_name, task_id)
            if (
                value["revision"] != latest_state["revision"] + 1
                or value["previous_head_hash"]
                != (None if head is None else head["entry_hash"])
                or value["before_state"] != latest_state
            ):
                raise Failure("E_CORRUPT")
            orphan = {
                "entry_file": orphan_name,
                "entry_hash": bytes_digest(raw),
                "entry": value,
            }
        budget.check()
        return JournalSnapshot(
            latest_state,
            None if head is None else head["entry_hash"],
            locked and not owned_lock,
            registry,
            total,
            orphan,
            len(immutable),
        )
    finally:
        os.close(entries_fd)


def snapshot(git: Git, task_id: int) -> JournalSnapshot:
    root = git.metadata_path("process-tools") / str(task_id)
    try:
        fd = files.directory(root, budget=git.budget)
    except FileNotFoundError:
        return JournalSnapshot(schema.initial(task_id), None, False)
    try:
        return _scan(git, task_id, fd)
    finally:
        os.close(fd)


def read_journal(repo: Path, task_id: int) -> JournalSnapshot:
    try:
        schema.integer(task_id, "/task_id", 1, 999999)
        return snapshot(Git(repo), task_id)
    except OSError as exc:
        raise Failure("E_ENV") from exc


def record(
    request: dict[str, Any], git: Git, provider: EvidenceProvider | None
) -> dict[str, object]:
    from .engine import transition

    task_id = request["bundle"]["task_id"]
    root = git.metadata_path("process-tools") / str(task_id)
    task_fd = entries_fd = lock_fd = -1
    own_lock = False
    replaced = durable = keep_lock = False
    created_temps: list[tuple[int, str]] = []
    attempt_hash: str | None = None
    result: dict[str, object] | None = None
    denial: Failure | None = None
    try:
        task_fd = files.directory(root, create=True, budget=git.budget)
        try:
            os.mkdir("entries", mode=0o700, dir_fd=task_fd)
            entries_fd = _directory_at(task_fd, "entries")
            os.fsync(entries_fd)
            os.fsync(task_fd)
        except FileExistsError:
            entries_fd = _directory_at(task_fd, "entries")
        try:
            lock_fd = os.open(
                "lock",
                os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                mode=0o600,
                dir_fd=task_fd,
            )
            own_lock = True
        except FileExistsError as exc:
            _regular(task_fd, "lock", MAX_ENTRY)
            raise Failure("E_CONFLICT") from exc
        _checkpoint("after_lock")
        old = _scan(git, task_id, task_fd, owned_lock=True)
        if (
            request["expected_revision"] != old.state["revision"]
            or request["expected_head_hash"] != old.head_hash
        ):
            raise Failure("E_CONFLICT")
        if old.state["revision"] >= 256:
            raise Failure("E_STORAGE_LIMIT")
        try:
            next_state = transition(request, old, git, provider)
        except Failure as exc:
            if exc.code in (
                "E_USAGE",
                "E_LIMIT",
                "E_JSON",
                "E_SCHEMA",
                "E_PATH",
                "E_ENV",
                "E_CORRUPT",
                "E_STORAGE_LIMIT",
                "E_CONFLICT",
                "E_OUTCOME_UNKNOWN",
            ):
                raise
            denial = exc
            next_state = dict(old.state)
        revision = old.state["revision"] + 1
        next_state["revision"] = revision
        entry = {
            "schema_version": 1,
            "task_id": task_id,
            "revision": revision,
            "previous_head_hash": old.head_hash,
            "request": request,
            "before_state": old.state,
            "after_state": next_state,
            "transition_allowed": denial is None,
            "errors": [] if denial is None else [denial.error()],
        }
        raw = canonical(entry)
        if len(raw) > MAX_ENTRY:
            raise Failure("E_STORAGE_LIMIT")
        attempt_hash = bytes_digest(raw)
        name = f"{revision:010d}-{attempt_hash}.json"
        if old.orphan is not None:
            if (
                old.orphan["entry_file"] != name
                or canonical(old.orphan["entry"]) != raw
            ):
                raise Failure("E_CONFLICT")
        elif old.entry_count >= 256 or old.entry_bytes + len(raw) > MAX_HISTORY:
            raise Failure("E_STORAGE_LIMIT")
        else:
            temp = f".entry-{attempt_hash}.tmp"
            files.write_file(
                entries_fd,
                temp,
                raw,
                git.budget,
                lambda: created_temps.append((entries_fd, temp)),
            )
            _checkpoint("before_entry_publish")
            os.link(
                temp,
                name,
                src_dir_fd=entries_fd,
                dst_dir_fd=entries_fd,
                follow_symlinks=False,
            )
            os.unlink(temp, dir_fd=entries_fd)
            created_temps.remove((entries_fd, temp))
        _checkpoint("after_entry_publish")
        os.fsync(entries_fd)
        head = canonical(
            {
                "schema_version": 1,
                "task_id": task_id,
                "revision": revision,
                "entry_hash": attempt_hash,
                "entry_file": name,
            }
        )
        head_temp = f".head-{attempt_hash}.tmp"
        files.write_file(
            task_fd,
            head_temp,
            head,
            git.budget,
            lambda: created_temps.append((task_fd, head_temp)),
        )
        _checkpoint("before_head_replace")
        os.replace(head_temp, "HEAD.json", src_dir_fd=task_fd, dst_dir_fd=task_fd)
        replaced = True
        created_temps.remove((task_fd, head_temp))
        _checkpoint("after_head_replace")
        _checkpoint("before_directory_fsync")
        os.fsync(task_fd)
        git.budget.check()
        durable = True
        result = {
            "revision": revision,
            "head_hash": attempt_hash,
            "transition_allowed": denial is None,
            "state": next_state,
            "attempt_hash": attempt_hash,
            "cleanup_required": False,
        }
        _checkpoint("before_unlock")
        if not _own_lock(task_fd, lock_fd):
            raise Failure("E_CONFLICT")
        os.unlink("lock", dir_fd=task_fd)
        own_lock = False
        return envelope("record_evidence", denial, result)
    except (OSError, Failure) as exc:
        failure = exc if isinstance(exc, Failure) else Failure("E_ENV")
        if durable and result is not None:
            keep_lock = True
            result["cleanup_required"] = True
            return envelope("record_evidence", Failure("E_ENV"), result)
        if replaced:
            keep_lock = True
            return envelope(
                "record_evidence",
                Failure("E_OUTCOME_UNKNOWN"),
                {
                    "attempt_hash": attempt_hash,
                    "expected_revision": request["expected_revision"],
                    "reconciliation_required": True,
                },
            )
        return envelope("record_evidence", failure)
    finally:
        if not replaced:
            for fd, name in created_temps:
                try:
                    os.unlink(name, dir_fd=fd)
                except FileNotFoundError:
                    pass
                except OSError:
                    keep_lock = True
        if own_lock and not keep_lock and _own_lock(task_fd, lock_fd):
            try:
                # Only this invocation's exclusive lock is removed.
                os.unlink("lock", dir_fd=task_fd)
            except OSError:
                pass
        for fd in (lock_fd, entries_fd, task_fd):
            if fd >= 0:
                os.close(fd)
