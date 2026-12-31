"""Independent RED-01. Real immutable collector/control/validators, fake IO/time only."""

from typing import Any
import base64
import copy
import hashlib
import importlib.util
import json
import pathlib
import socket
import subprocess
import sys
import time
import zipfile
import contextlib
import shlex
from unittest.mock import patch

P: Any = pathlib.Path
ROOT: Any = P(__file__).resolve().parent
REAL: Any = P(__file__).resolve().parents[3]


def sha(b: Any) -> Any:
    return hashlib.sha256(b).hexdigest()


def enc(o: Any) -> Any:
    return (json.dumps(o, sort_keys=True, separators=(",", ":")) + "\n").encode()


def put(p: Any, b: Any) -> Any:
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(b)
    return {"path": str(p), "bytes": len(b), "sha256": sha(b)}


def load(name: Any, p: Any) -> Any:
    s: Any = importlib.util.spec_from_file_location(name, p)
    m: Any = importlib.util.module_from_spec(s)
    sys.modules[name] = m
    s.loader.exec_module(m)
    return m


class Clock:
    def __init__(self) -> None:
        self.now: Any = 0.0
        self.sleeps: Any = []
        self.publisher_due: Any = None
        self.events: Any = []

    def monotonic(self) -> Any:
        return self.now

    def advance(self, t: Any) -> Any:
        assert t >= self.now  # noqa: S101
        if self.publisher_due and self.now < 600 <= t:
            self.now = 600.0
            fn: Any = self.publisher_due
            self.publisher_due = None
            fn()
        self.now = t

    def sleep(self, s: Any) -> Any:
        assert 0 < s <= 30  # noqa: S101
        self.sleeps.append({"at": self.now, "seconds": s})
        self.advance(self.now + s)


def failure(ctl: Any, options: Any) -> Any:
    mode: Any = options.get("failure_mode", "timeout")
    return ctl.RawResult(
        b"partial\xff",
        b"error\xfe",
        17 if mode == "nonzero" else None,
        8888,
        mode == "timeout",
    )


class Remote:
    def __init__(
        self, ctl: Any, runid: Any, raw: Any, clock: Any, trace: Any, options: Any
    ) -> None:
        self.ctl: Any = ctl
        self.files: Any = {"no_backup/q7-runs/" + runid + "/run.json": (raw, 1)}
        self.calls: Any = []
        self.n: Any = 1
        self.clock: Any = clock
        self.trace: Any = trace
        self.fail_at: Any = None
        self.options: Any = options
        self.readcounts: Any = {}

    def execute(self, argv: Any, timeout: Any, data: Any) -> Any:
        self.trace.append(
            {
                "t": self.clock.now,
                "argv": argv,
                "timeout_s": timeout,
                "stdin_sha256": sha(data or b""),
            }
        )
        if self.options.get("failure_at") == len(self.trace):
            return failure(self.ctl, self.options)
        assert argv[:5] == ["/synthetic/adb", "-s", "emulator-5580", "shell", "-T"]  # noqa: S101
        a: Any = shlex.split(argv[5])
        assert a[:2] == ["run-as", self.ctl.PACKAGE]  # noqa: S101
        a = a[2:]
        self.calls.append((a, data))
        if len(self.calls) == self.fail_at:
            return failure(self.ctl, self.options)

        def read(p: Any) -> Any:
            assert p in self.files, p  # noqa: S101
            self.readcounts[p] = self.readcounts.get(p, 0) + 1
            return self.files[p][0]

        out: Any = b""
        if a[0] == "sh":
            tag, v = (a[3], a[4:])
            if (
                self.options.get("remote_negative") == "destination"
                and tag == "q7-before-start"
            ):
                return self.ctl.RawResult(b"", b"", 1, 8888)
            if (
                self.options.get("remote_negative") == "symlink"
                and tag == "q7-regular"
                and v[0].endswith("root-approval.pending")
            ):
                return self.ctl.RawResult(b"", b"", 1, 8888)
            if tag == "q7-regular":
                read(v[0])
            elif tag == "q7-before-start":
                assert all((p not in self.files for p in v))  # noqa: S101
            elif tag == "q7-write":
                assert v[0] not in self.files  # noqa: S101
                self.n += 1
                self.files[v[0]] = (data, self.n)
            elif tag == "q7-publish":
                owner, token, target, pending = v
                assert (  # noqa: S101
                    read(owner) == (token + "\n").encode() and target not in self.files
                )
                assert len(read(pending)) == 65  # noqa: S101
                self.files[target] = self.files.pop(pending)
                out = read(target)
            else:
                raise AssertionError(("unexpected mutation", a))
        elif a[0] == "cat":
            out = read(a[1])
            if (
                self.readcounts[a[1]] > 1
                and self.options.get("remote_negative") == "owner"
                and a[1].endswith("owner.token")
            ):
                out = b"wrong-owner\n"
            if (
                self.readcounts[a[1]] > 1
                and self.options.get("remote_negative") == "digest"
                and a[1].endswith("root-approval.pending")
            ):
                out = b"0" * 64 + b"\n"
        elif a[0] == "stat":
            read(a[-1])
            out = f"9:{self.files[a[-1]][1]}\n".encode()
        else:
            raise AssertionError(("unexpected remote command", a))
        return self.ctl.RawResult(out, b"", 0, 8888)


@contextlib.contextmanager
def fixture(
    target: Any,
    evidence: Any,
    *,
    serial: Any = "emulator-5580",
    initial_options: Any = None,
) -> Any:
    evidence.mkdir()
    hoststart: Any = time.perf_counter()
    hashes: Any = {
        n: sha((target / n).read_bytes()) for n in ("h2_control.py", "h2_collector.py")
    }
    initial_sys_path: Any = list(sys.path)
    ctl: Any = __import__("tools.quality.h2_control", fromlist=["x"])
    col: Any = __import__("tools.quality.h2_collector", fromlist=["x"])
    pub: Any = __import__("tools.quality.h2_publish", fromlist=["x"])
    repo: Any = evidence / "synthetic-repo"
    validator: Any = REAL / "tools/quality/q7_artifacts.py"
    put(repo / "tools/quality/q7_artifacts.py", validator.read_bytes())
    run: Any = "10710710710710710710710710710710"
    work: Any = evidence / run
    clock: Any = Clock()
    calls: Any = []
    failures: Any = []
    launches: Any = []
    publisher: Any = []
    processes: Any = []
    options: Any = dict(initial_options or {})
    remote_overrides: Any = {}
    old: Any = json.loads((ROOT / "frozen-structural-run.json").read_bytes())
    native: Any = b"SYNTHETIC-NOT-A-NATIVE-LIBRARY"
    nativeentry: Any = put(evidence / "native.bin", native)
    app: Any = evidence / "synthetic-app.zip"
    with zipfile.ZipFile(app, "w", compression=zipfile.ZIP_STORED) as z:
        z.writestr("lib/arm64-v8a/libsamantha_llm.so", native)
    appentry: Any = {
        "path": str(app),
        "bytes": app.stat().st_size,
        "sha256": sha(app.read_bytes()),
    }
    testentry: Any = put(evidence / "synthetic-test.apk", b"SYNTHETIC-NOT-APK")
    tree: Any = ["100644 blob " + "a" * 40 + "\tsynthetic.txt"]
    build: Any = {
        "source_revision": ctl.CANDIDATE,
        "git_tree": tree,
        "apks": {
            "app": {"sha256": appentry["sha256"]},
            "test": {"sha256": testentry["sha256"]},
        },
    }
    buildentry: Any = put(evidence / "build.json", enc(build))
    pins: Any = copy.deepcopy(old["pins"])
    pins.update(
        source_revision=ctl.CANDIDATE,
        source_manifest_sha256=buildentry["sha256"],
        app_apk_sha256=appentry["sha256"],
        test_apk_sha256=testentry["sha256"],
        native_library_sha256=sha(native),
    )
    prompts: Any = []
    rows: Any = []
    for i in range(1, 8):
        q: Any = ("synthetic question " + str(i)).encode()
        w: Any = b"synthetic wrap " + q
        p = {
            "id": f"Q{i:02}",
            "canonical_question_sha256": sha(q),
            "wrapped_prompt_sha256": sha(w),
        }
        prompts.append(p)
        rows.append(
            "\t".join(
                [
                    p["id"],
                    sha(q),
                    sha(w),
                    base64.b64encode(q).decode(),
                    base64.b64encode(w).decode(),
                ]
            )
        )
    pins["prompts"] = prompts
    classes: Any = repo / "core/build/classes/kotlin/main"
    klass: Any = put(classes / "Synthetic.class", b"SYNTHETIC-NOT-CLASS")
    helper: Any = put(evidence / "synthetic-helper.txt", b"SYNTHETIC-NOT-EXECUTABLE")
    sout: Any = put(evidence / "composition.stdout", ("\n".join(rows) + "\n").encode())
    serr: Any = put(evidence / "composition.stderr", b"")
    creceipt: Any = put(
        evidence / "composition.json",
        enc(
            {
                "state": "COMPLETED",
                "returncode": 0,
                "argv": ["/synthetic/java"],
                "stdout_path": sout["path"],
                "stderr_path": serr["path"],
            }
        ),
    )
    proof: Any = put(
        evidence / "proof.json",
        enc(
            {
                "source_revision": ctl.CANDIDATE,
                "fixture_manifest_sha256": ctl.UNCHANGED["fixture_manifest_sha256"],
                "prompts": prompts,
                "production_class_sha256": {"Synthetic.class": klass["sha256"]},
                "composition_command_receipt": {
                    "path": creceipt["path"],
                    "sha256": creceipt["sha256"],
                },
            }
        ),
    )
    manifest: Any = {
        "schema_version": 1,
        "status": "ACTUAL_H2_FROZEN_PINS",
        "candidate_sha": ctl.CANDIDATE,
        "source_manifest_sha256": buildentry["sha256"],
        "source_files": {
            str(repo / "tools/quality/q7_artifacts.py"): sha(validator.read_bytes())
        },
        "artifacts": {
            "app_apk": appentry,
            "test_apk": testentry,
            "native_library": nativeentry,
            "build_manifest": buildentry,
        },
        "pins": pins,
    }
    mp: Any = put(evidence / "manifest.json", enc(manifest))
    journal: Any = evidence / "invocation"
    grant: Any = {
        "schema_version": 1,
        "actor": "root",
        "authorized": True,
        "purpose": "H2_SINGLE_Q7_INVOCATION",
        "candidate_sha": ctl.CANDIDATE,
        "manifest_sha256": mp["sha256"],
        "collector_sha256": hashes["h2_control.py"],
        "operational_review_sha256": "1" * 64,
        "run_id": run,
        "serial": serial,
        "adb_path": "/synthetic/adb",
        "journal_path": str(journal),
        "max_invocations": 1,
        "max_attempts_per_case": 1,
        "generation_calls_total_max": 7,
        "case_order": ctl.CASES,
        "outer_max_seconds": 1200,
    }
    gp: Any = put(evidence / "grant.json", enc(grant))
    packet: Any = {
        "preflight_dir": str(work),
        "inner_grant_path": gp["path"],
        "manifest_path": mp["path"],
        "inner_grant_sha256": gp["sha256"],
        "validator_sha256": sha(validator.read_bytes()),
        "manifest_sha256": mp["sha256"],
        "prompt_proof_path": proof["path"],
        "prompt_proof_sha256": proof["sha256"],
        "prompt_helper_files": {helper["path"]: helper["sha256"]},
    }
    approval_source: Any = (target / "q7_approval.py").read_bytes()
    put(repo / "tools/quality/q7_approval.py", approval_source)
    packet.update(
        schema_version=1,
        actor="root",
        authorized=True,
        purpose="H2_FULL_COLLECTOR_ONE_INVOCATION",
        candidate_sha=ctl.CANDIDATE,
        glue_sha256=hashes["h2_collector.py"],
        control_sha256=hashes["h2_control.py"],
        publisher_sha256=sha((target / "h2_publish.py").read_bytes()),
        approval_source_sha256=sha(approval_source),
        source_repository=str(repo),
        approval_repository=str(repo),
    )
    packet_entry: Any = put(evidence / "packet.json", enc(packet))
    cap: Any = put(
        evidence / "capability.json",
        enc(
            {
                "status": "CAPABILITY_CONFIRMED",
                "serial": serial,
                "mechanism": "root-serialized-pending-rename-v2",
                "source_sha256": sha(approval_source),
                "negative_cases": ["destination", "symlink", "owner", "digest"],
            }
        ),
    )
    initial: Any = {
        "schema_version": 1,
        "run_id": run,
        "state": "PREPARING",
        "pins": copy.deepcopy(pins),
        "results": [
            {
                "id": f"Q{i:02}",
                "phase": "NOT_RUN",
                "attempt": 0,
                "elapsed_ms": None,
                "terminal": None,
                "raw_final": None,
                "raw_final_sha256": None,
                "parse": None,
                "cleanup": "NOT_STARTED",
                "error_code": None,
            }
            for i in range(1, 8)
        ],
    }
    nullable: Any = copy.deepcopy(initial)
    nullable["pins"] = {k: None for k in pins if k != "prompts"}
    nullable["pins"]["prompts"] = [
        {
            "id": f"Q{i:02}",
            "canonical_question_sha256": None,
            "wrapped_prompt_sha256": None,
        }
        for i in range(1, 8)
    ]
    history: Any = [nullable, initial]
    current: Any = copy.deepcopy(initial)
    current["state"] = "RUNNING"
    history.append(copy.deepcopy(current))
    for i, result in enumerate(old["results"]):
        current["results"][i].update(phase="RUNNING", attempt=1)
        history.append(copy.deepcopy(current))
        current["results"][i] = copy.deepcopy(result)
        history.append(copy.deepcopy(current))
    current["state"] = "COMPLETED"
    history.append(copy.deepcopy(current))
    assert len(history) == 18  # noqa: S101
    v = load("independent107_validator", repo / "tools/quality/q7_artifacts.py")
    v.validate_checkpoints([enc(x) for x in history])
    assert all((r["attempt"] == 0 for r in initial["results"]))  # noqa: S101

    def remote_files() -> Any:
        n: Any = options.get(
            "published_count",
            18
            if publisher and publisher[-1].get("success") and (clock.now >= 700)
            else 1
            if options.get("initial_absence_sequence") and clock.now < 2
            else 2,
        )
        d: Any = {f"checkpoint-{i:03}.json": enc(x) for i, x in enumerate(history[:n])}
        d["run.json"] = enc(history[n - 1])
        d["collection.json"] = enc(
            {
                "run_id": run,
                "run_json_sha256": sha(d["run.json"]),
                "outer_elapsed_ms": 1150000,
                "state": history[n - 1]["state"],
                "frozen_binaries": pins,
                "errors": [],
                "checkpoint_count": n,
            }
        )
        d.update(remote_overrides)
        return {k: v for k, v in d.items() if v is not None}

    def runner(argv: Any, timeout_s: Any) -> Any:
        assert 0 < timeout_s <= 20  # noqa: S101
        calls.append({"t": clock.now, "argv": argv, "timeout_s": timeout_s})
        if options.get("failure_at") == len(calls):
            return failure(ctl, options)
        if options.get("delay_at") == len(calls):
            clock.advance(clock.now + options["delay_seconds"])
        if argv[0] == "git":
            if argv[-2:] == ["rev-parse", "HEAD"]:
                out: Any = (ctl.CANDIDATE + "\n").encode()
            elif argv[-2:] == ["status", "--porcelain"]:
                out = b""
            elif argv[-3:] == ["ls-tree", "-r", "HEAD"]:
                out = ("\n".join(tree) + "\n").encode()
            else:
                raise AssertionError(argv)
        elif argv[:3] == ["/synthetic/adb", "-s", serial]:
            if argv[3:6] == ["shell", "-T", "pm"]:
                out = (
                    "package:/data/app/synthetic/"
                    + ("test.apk" if argv[-1].endswith(".test") else "base.apk")
                    + "\n"
                ).encode()
            elif "sha256sum" in argv:
                out = (
                    (
                        testentry["sha256"]
                        if argv[-1].endswith("test.apk")
                        else appentry["sha256"]
                        if argv[-1].endswith("base.apk")
                        else pins["model_sha256"]
                    )
                    + "  file\n"
                ).encode()
            elif "getprop" in argv:
                out = (
                    str(
                        {
                            "ro.build.fingerprint": pins["device_fingerprint"],
                            "ro.build.version.sdk": pins["device_api"],
                            "ro.product.cpu.abi": pins["device_abi"],
                        }[argv[-1]]
                    )
                    + "\n"
                ).encode()
            elif argv[-1] == "/proc/meminfo":
                out = f"MemTotal: {pins['device_ram_bytes'] // 1024} kB\n".encode()
            elif "stat" in argv:
                out = (str(pins["model_bytes"]) + "\n").encode()
            elif "ps" in argv:
                out = b"PID UID NAME\n" + (
                    options.get("ps", b"3333 10001 com.samantha.assistant\n")
                    if launches and clock.now < 1150
                    else b""
                )
            elif "test" in argv:
                if argv[-1].endswith("/" + run):
                    return ctl.RawResult(b"", b"", 1)
                assert argv[-1].endswith("/run.json")  # noqa: S101
                if options.get("initial_absence_sequence") and clock.now < 1:
                    return ctl.RawResult(b"", b"", 1)
                out = b""
            elif "ls" in argv:
                out = (
                    "\n".join(options.get("names", sorted(remote_files()))) + "\n"
                ).encode()
            elif "cat" in argv:
                if argv[-1] == "/proc/3333/stat":
                    out = options.get(
                        "procstat",
                        (
                            "3333 (com.samantha.assistant) "
                            + " ".join(["S"] + ["0"] * 18 + ["12345"])
                            + "\n"
                        ).encode(),
                    )
                else:
                    out = remote_files()[argv[-1].rsplit("/", 1)[1]]
            else:
                raise AssertionError(argv)
        else:
            raise AssertionError(argv)
        return ctl.RawResult(out, b"", 0, 7000 + len(calls))

    class Process:
        pid: Any = 7777

        def poll(self) -> Any:
            return (
                0
                if publisher and publisher[-1].get("success") and (clock.now >= 1150)
                else None
            )

        def wait(self, timeout: Any) -> Any:
            assert 0 <= timeout <= 1200  # noqa: S101
            if self.poll() is not None:
                return 0
            clock.advance(1200)
            raise subprocess.TimeoutExpired(["synthetic-invocation"], timeout)

        def kill(self) -> Any:
            raise AssertionError("KILL FORBIDDEN")

        def terminate(self) -> Any:
            raise AssertionError("TERMINATE FORBIDDEN")

    def launcher(argv: Any, out: Any, err: Any) -> Any:
        assert (  # noqa: S101
            len(launches) == 0 and "instrument" in argv and (argv[-1] == ctl.COMPONENT)
        )
        launches.append({"t": clock.now, "argv": argv})
        proc: Any = Process()
        processes.append(proc)
        return proc

    def trace(frame: Any, event: Any, arg: Any) -> Any:
        if (
            event == "exception"
            and frame.f_code.co_filename == str(target / "h2_control.py")
            and (frame.f_code.co_name == "command")
        ):
            e: Any = arg[1]
            if (
                isinstance(e, ctl.CollectionFailure)
                and e.receipt.get("reason") == "COMMAND_LIMIT"
            ):
                failures.append({"t": clock.now, "receipt": e.receipt})
        return (
            trace
            if frame.f_code.co_filename
            in (str(target / "h2_control.py"), str(target / "h2_collector.py"))
            else None
        )

    with (
        patch.object(col, "REPO", repo),
        patch.object(col, "APPROVAL_REPO", repo),
        patch.object(time, "monotonic", clock.monotonic),
        patch.object(time, "sleep", clock.sleep),
        patch.object(
            subprocess, "Popen", side_effect=AssertionError("REAL PROCESS FORBIDDEN")
        ),
        patch.object(
            subprocess, "run", side_effect=AssertionError("REAL PROCESS FORBIDDEN")
        ),
        patch.object(
            socket, "socket", side_effect=AssertionError("REAL SOCKET FORBIDDEN")
        ),
    ):
        c: Any = col.Collector(packet, work, runner=runner, launcher=launcher)

        def publication_at_600() -> Any:
            event: Any = {"t": clock.now, "required_commands": 46, "success": False}
            publisher.append(event)
            operation: Any = {
                "schema_version": 1,
                "actor": "root",
                "authorized": True,
                "operation": "publish",
                "run_id": run,
                "owner_token": "f" * 64,
                "max_operations": 1,
                "packet_sha256": packet_entry["sha256"],
                "wrapper_sha256": packet["publisher_sha256"],
                "approval_source_sha256": packet["approval_source_sha256"],
                "capability_path": cap["path"],
                "capability_sha256": cap["sha256"],
                "preparing_sha256": sha(enc(initial)),
                "candidate_sha": ctl.CANDIDATE,
            }
            op: Any = put(evidence / "operation.json", enc(operation))
            remote: Any = Remote(ctl, run, enc(initial), clock, calls, options)
            event["receipt"] = pub.publish_once(
                P(packet_entry["path"]),
                P(op["path"]),
                trusted_packet_sha256=packet_entry["sha256"],
                trusted_operation_sha256=op["sha256"],
                runner=options.get("publisher_runner", runner),
                remote_runner=remote.execute,
            )
            event["success"] = event["receipt"]["state"] == "PUBLISHED"
            event["remote_count"] = len(remote.calls)
            event["remote_files"] = {
                p: sha(raw) for p, (raw, inode) in remote.files.items()
            }

        clock.publisher_due = publication_at_600
        try:
            yield locals()
        finally:
            sys.path[:] = initial_sys_path
