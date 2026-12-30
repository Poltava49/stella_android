"""Finite H2 control library: no supplied grant, no automatic dispatch.
ROOT-verified grant hash is an external trust input, not actor authentication.
Timeout is UNKNOWN: capture partial channels, never kill/retry or claim release.
"""

from __future__ import annotations
from typing import Any
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time
from typing import Callable
from tools.quality import h2_budget

CANDIDATE = "84eb34832a0501450cb00b38fe795659b4f5f9b7"
CASES = [f"Q{i:02}" for i in range(1, 8)]
PACKAGE = "com.samantha.assistant"
COMPONENT = PACKAGE + ".test/com.samantha.assistant.Q7Instrumentation"
MODEL_DIR = "/data/user/0/com.samantha.assistant/no_backup/q7-quality-model"


@dataclass(frozen=True)
class RawResult:
    stdout: bytes
    stderr: bytes
    returncode: int | None
    pid: int | None = None
    timed_out: bool = False


class CollectionFailure(RuntimeError):
    def __init__(self, receipt: dict[str, Any]) -> None:
        super().__init__(receipt.get("state", "REFUSED"))
        self.receipt = receipt


def sha(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def _json(raw: bytes) -> dict[str, Any]:

    def pairs(items: Any) -> Any:
        result = {}
        for key, value in items:
            if key in result:
                raise ValueError("Duplicate JSON key")
            result[key] = value
        return result

    result = json.loads(
        raw,
        object_pairs_hook=pairs,
        parse_constant=lambda _: (_ for _ in ()).throw(ValueError("Nonfinite JSON")),
    )
    if type(result) is not dict:
        raise ValueError("Expected object")
    return result


def _write(path: Path, raw: bytes) -> None:
    with path.open("xb") as stream:
        stream.write(raw)
        stream.flush()
        os.fsync(stream.fileno())


def _save(path: Path, value: dict[str, Any]) -> None:
    _write(
        path, (json.dumps(value, ensure_ascii=False, sort_keys=True) + "\n").encode()
    )


def _need(condition: bool, code: str) -> None:
    if not condition:
        raise CollectionFailure({"state": "REFUSED", "reason": code})


def _hash(value: Any) -> bool:
    return type(value) is str and re.fullmatch("[0-9a-f]{64}", value) is not None


def _directory(path: Path) -> None:
    _need(not path.is_symlink(), "SYMLINK_DIRECTORY")
    path.mkdir(parents=True, exist_ok=True)
    _need(path.is_dir(), "MISSING_DIRECTORY")


def _bytes(value: Any) -> bytes:
    if value is None:
        return b""
    if not isinstance(value, bytes):
        raise TypeError("Runner must return bytes")
    return value


def _real_runner(argv: list[str], timeout_s: float) -> RawResult:
    # Caller scopes argv from exact grant; shell=False, no automatic kill.
    process = subprocess.Popen(argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE)  # noqa: S603
    try:
        out, err = process.communicate(timeout=timeout_s)
        return RawResult(out, err, process.returncode, process.pid)
    except subprocess.TimeoutExpired as error:
        return RawResult(
            _bytes(error.output), _bytes(error.stderr), None, process.pid, True
        )


def command(
    argv: list[str],
    journal: Path,
    *,
    timeout_s: float = 30,
    runner: Callable[..., Any] | None = None,
    budget: Any = None,
    phase: Any = None,
) -> dict[str, Any]:
    """One observation command; all raw diagnostics persisted before result rejection.
    runner(argv, timeout_s)->RawResult is the synthetic-test injection seam.
    Caller supplies only scoped synthetic-operation argv, never secrets/private data.
    """
    _need(
        type(argv) is list
        and 0 < len(argv) <= 64
        and all(
            (
                type(v) is str and v and ("\x00" not in v) and (len(v) <= 4096)
                for v in argv
            )
        ),
        "ARGV",
    )
    _need(type(timeout_s) in (float, int) and 0 < timeout_s <= 30, "COMMAND_TIMEOUT")
    journal = Path(journal)
    _directory(journal)
    _need(budget is not None and budget.journal == journal, "SHARED_ALLOCATOR_REQUIRED")
    try:
        entry = budget.reserve(phase, argv)
    except h2_budget.BudgetRefusal as error:
        raise CollectionFailure({"state": "REFUSED", "reason": str(error)}) from None
    paths = {
        key + "_path": str(entry / name)
        for key, name in (
            ("intent", "intent.json"),
            ("stdout", "stdout.raw"),
            ("stderr", "stderr.raw"),
            ("result", "result.json"),
        )
    }
    began = time.time_ns()
    _save(
        Path(paths["intent_path"]),
        {"argv": argv, "timeout_s": timeout_s, "start_ns": began, "state": "INTENT"},
    )
    error_type = None
    try:
        result = (runner or _real_runner)(argv, timeout_s)
        if not isinstance(result, RawResult):
            raise TypeError("Runner result type")
    except subprocess.TimeoutExpired as error:
        result = RawResult(_bytes(error.output), _bytes(error.stderr), None, None, True)
        error_type = "TimeoutExpired"
    except Exception as error:
        result = RawResult(b"", b"", None)
        error_type = type(error).__name__
    out, err = (_bytes(result.stdout), _bytes(result.stderr))
    _write(Path(paths["stdout_path"]), out)
    _write(Path(paths["stderr_path"]), err)
    state = (
        "UNKNOWN"
        if result.timed_out or result.returncode is None
        else "FAILED"
        if result.returncode != 0 or err
        else "COMPLETED"
    )
    receipt = dict(
        paths,
        argv=argv,
        state=state,
        returncode=None if result.timed_out else result.returncode,
        pid=result.pid,
        timed_out=result.timed_out,
        start_ns=began,
        end_ns=time.time_ns(),
        stdout_sha256=sha(out),
        stderr_sha256=sha(err),
        error_type=error_type,
    )
    _save(Path(paths["result_path"]), receipt)
    if state != "COMPLETED":
        raise CollectionFailure(receipt)
    return receipt


GRANT_FIELDS = {
    "schema_version",
    "actor",
    "authorized",
    "purpose",
    "candidate_sha",
    "manifest_sha256",
    "collector_sha256",
    "operational_review_sha256",
    "run_id",
    "serial",
    "adb_path",
    "journal_path",
    "max_invocations",
    "max_attempts_per_case",
    "generation_calls_total_max",
    "case_order",
    "outer_max_seconds",
}
MANIFEST_FIELDS = {
    "schema_version",
    "status",
    "candidate_sha",
    "source_manifest_sha256",
    "source_files",
    "artifacts",
    "pins",
}
PIN_FIELDS = {
    "model_bytes",
    "model_sha256",
    "model_revision",
    "fixture_manifest_sha256",
    "source_revision",
    "source_manifest_sha256",
    "app_apk_sha256",
    "test_apk_sha256",
    "native_library_sha256",
    "native_source_revision",
    "device_fingerprint",
    "device_api",
    "device_abi",
    "device_ram_bytes",
    "top_k",
    "top_p",
    "temperature",
    "seed",
    "context",
    "batch",
    "max_tokens",
    "deadline_ms",
    "output_cap_bytes",
    "prompts",
}
UNCHANGED = {
    "model_bytes": 1282439264,
    "model_sha256": "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5",
    "model_revision": "daeb8e2d528a760970442092f6bf1e55c3b659eb",
    "fixture_manifest_sha256": "57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39",
    "native_source_revision": "6db905fd7330a1684474c418282effaf8f418a6a",
    "top_k": 20,
    "top_p": 0.8,
    "temperature": 0.7,
    "seed": 42,
    "context": 2048,
    "batch": 128,
    "max_tokens": 256,
    "deadline_ms": 120000,
    "output_cap_bytes": 4096,
}


def _validated(grant_path: Path, manifest_path: Path, trusted_grant_sha256: str) -> Any:
    _need(_hash(trusted_grant_sha256), "TRUSTED_GRANT_HASH_REQUIRED")
    _need(
        not grant_path.is_symlink() and (not manifest_path.is_symlink()),
        "SYMLINK_INPUT",
    )
    raw_grant, raw_manifest = (grant_path.read_bytes(), manifest_path.read_bytes())
    _need(sha(raw_grant) == trusted_grant_sha256, "GRANT_HASH")
    g, m = (_json(raw_grant), _json(raw_manifest))
    _need(set(g) == GRANT_FIELDS and set(m) == MANIFEST_FIELDS, "CLOSED_SCHEMA")
    _need(
        type(g["schema_version"]) is int
        and g["schema_version"] == 1
        and (g["actor"] == "root")
        and (g["authorized"] is True)
        and (g["purpose"] == "H2_SINGLE_Q7_INVOCATION"),
        "ROOT_GRANT",
    )
    _need(g["candidate_sha"] == m["candidate_sha"] == CANDIDATE, "CANDIDATE")
    _need(g["manifest_sha256"] == sha(raw_manifest), "MANIFEST_HASH")
    _need(g["collector_sha256"] == sha(Path(__file__).read_bytes()), "COLLECTOR_HASH")
    _need(_hash(g["operational_review_sha256"]), "OPERATIONAL_REVIEW_REQUIRED")
    _need(
        all(
            (
                type(g[k]) is int and g[k] == v
                for k, v in (
                    ("max_invocations", 1),
                    ("max_attempts_per_case", 1),
                    ("generation_calls_total_max", 7),
                )
            )
        ),
        "FINITE_BUDGET",
    )
    _need(
        g["case_order"] == CASES
        and type(g["outer_max_seconds"]) is int
        and (0 < g["outer_max_seconds"] <= 1200),
        "FINITE_ENVELOPE",
    )
    _need(
        type(g["run_id"]) is str
        and re.fullmatch("[0-9a-f]{32}", g["run_id"]) is not None,
        "RUN_ID",
    )
    _need(
        type(g["serial"]) is str
        and re.fullmatch("[A-Za-z0-9_.:-]{1,80}", g["serial"]) is not None,
        "SERIAL",
    )
    _need(
        type(g["adb_path"]) is str
        and Path(g["adb_path"]).is_absolute()
        and (Path(g["adb_path"]).name == "adb"),
        "ADB_PATH",
    )
    _need(
        type(g["journal_path"]) is str and Path(g["journal_path"]).is_absolute(),
        "JOURNAL_PATH",
    )
    _need(
        type(m["schema_version"]) is int
        and m["schema_version"] == 1
        and (m["status"] == "ACTUAL_H2_FROZEN_PINS")
        and _hash(m["source_manifest_sha256"]),
        "ACTUAL_MANIFEST_REQUIRED",
    )
    p = m["pins"]
    _need(
        type(p) is dict
        and set(p) == PIN_FIELDS
        and all((v is not None for v in p.values())),
        "ACTUAL_PINS_REQUIRED",
    )
    _need(
        all((p[k] == v and type(p[k]) is type(v) for k, v in UNCHANGED.items())),
        "UNCHANGED_PINS",
    )
    _need(
        p["source_revision"] == CANDIDATE
        and p["source_manifest_sha256"] == m["source_manifest_sha256"],
        "SOURCE_PINS",
    )
    _need(
        all(
            (
                _hash(p[k])
                for k in ("app_apk_sha256", "test_apk_sha256", "native_library_sha256")
            )
        ),
        "BUILD_PINS",
    )
    _need(
        type(p["device_fingerprint"]) is str
        and bool(p["device_fingerprint"])
        and (type(p["device_api"]) is int)
        and (p["device_api"] >= 33)
        and (p["device_abi"] == "arm64-v8a")
        and (type(p["device_ram_bytes"]) is int)
        and (p["device_ram_bytes"] > 0),
        "DEVICE_PINS",
    )
    _need(type(p["prompts"]) is list and len(p["prompts"]) == 7, "PROMPT_PINS")
    for expected, item in zip(CASES, p["prompts"]):
        _need(
            type(item) is dict
            and set(item)
            == {"id", "canonical_question_sha256", "wrapped_prompt_sha256"}
            and (item["id"] == expected)
            and _hash(item["canonical_question_sha256"])
            and _hash(item["wrapped_prompt_sha256"]),
            "PROMPT_PIN",
        )
    _need(type(m["source_files"]) is dict and bool(m["source_files"]), "SOURCE_FILES")
    for path, digest in m["source_files"].items():
        q = Path(path)
        _need(
            q.is_absolute()
            and (not q.is_symlink())
            and _hash(digest)
            and (sha(q.read_bytes()) == digest),
            "SOURCE_FILE_HASH",
        )
    artifacts = {
        "app_apk": "app_apk_sha256",
        "test_apk": "test_apk_sha256",
        "native_library": "native_library_sha256",
        "build_manifest": "source_manifest_sha256",
    }
    _need(
        type(m["artifacts"]) is dict and set(m["artifacts"]) == set(artifacts),
        "ARTIFACTS",
    )
    for key, pin in artifacts.items():
        entry = m["artifacts"][key]
        _need(
            type(entry) is dict and set(entry) == {"path", "bytes", "sha256"},
            "ARTIFACT_SCHEMA",
        )
        q = Path(entry["path"])
        _need(
            q.is_absolute()
            and (not q.is_symlink())
            and (type(entry["bytes"]) is int)
            and (entry["bytes"] > 0)
            and (q.stat().st_size == entry["bytes"])
            and (entry["sha256"] == p[pin] == sha(q.read_bytes())),
            "ARTIFACT_HASH",
        )
    return (g, m, raw_grant, raw_manifest)


def launch_once(
    grant_path: Path,
    manifest_path: Path,
    journal: Path,
    *,
    trusted_grant_sha256: str,
    launcher: Callable[..., Any] | None = None,
    budget: Any = None,
    original_deadline: float | None = None,
) -> dict[str, Any]:
    """One addressed dispatch; never publishes approval. Explicit ROOT trust hash required.
    launcher(argv,stdout_handle,stderr_handle)->Popen-like process; no wait/retry here.
    Returned process is in-memory only, excluded from persistent receipt.
    """
    try:
        g, m, raw_grant, raw_manifest = _validated(
            Path(grant_path), Path(manifest_path), trusted_grant_sha256
        )
    except CollectionFailure:
        raise
    except Exception as error:
        raise CollectionFailure(
            {
                "state": "REFUSED",
                "reason": "INVALID_INPUT",
                "error_type": type(error).__name__,
            }
        ) from None
    if original_deadline is None or time.monotonic() >= original_deadline:
        raise CollectionFailure({"state": "REFUSED", "reason": "HOST_ENVELOPE"})
    journal = Path(journal)
    _need(
        journal.is_absolute()
        and str(journal) == g["journal_path"]
        and (journal.resolve() == journal),
        "GRANTED_JOURNAL_BINDING",
    )
    _directory(journal)
    _need(not any(journal.iterdir()), "OWNED_RUN_PATH_COLLISION")
    _save(
        journal / "invocation.consumed.json",
        {
            "run_id": g["run_id"],
            "grant_sha256": sha(raw_grant),
            "manifest_sha256": sha(raw_manifest),
            "candidate_sha": CANDIDATE,
            "state": "CONSUMED_BEFORE_DISPATCH",
            "host_ns": time.time_ns(),
        },
    )
    _write(journal / "grant.frozen.json", raw_grant)
    _write(journal / "manifest.frozen.json", raw_manifest)
    argv = [
        g["adb_path"],
        "-s",
        g["serial"],
        "shell",
        "-T",
        "am",
        "instrument",
        "-w",
        "-e",
        "run_id",
        g["run_id"],
        "-e",
        "model_dir",
        MODEL_DIR,
        "-e",
        "source_revision",
        CANDIDATE,
        "-e",
        "source_manifest_sha256",
        m["source_manifest_sha256"],
        COMPONENT,
    ]
    _need(budget is not None, "SHARED_ALLOCATOR_REQUIRED")
    try:
        launch_entry = budget.reserve("launch", argv)
    except h2_budget.BudgetRefusal as error:
        raise CollectionFailure({"state": "REFUSED", "reason": str(error)}) from None
    _save(
        launch_entry / "invocation-reference.json",
        {
            "journal": str(journal),
            "raw_intent": str(journal / "invocation.intent.json"),
            "raw_launch": str(journal / "invocation.launched.json"),
            "raw_unknown": str(journal / "invocation.launch-unknown.json"),
            "raw_result": str(journal / "invocation.result.json"),
            "stdout_live": str(journal / "invocation.stdout.live"),
            "stderr_live": str(journal / "invocation.stderr.live"),
        },
    )
    deadline = min(time.monotonic() + g["outer_max_seconds"], original_deadline)
    receipt = {
        "argv": argv,
        "candidate_sha": CANDIDATE,
        "run_id": g["run_id"],
        "state": "INTENT",
        "returncode": None,
        "pid": None,
        "start_ns": time.time_ns(),
        "outer_max_seconds": g["outer_max_seconds"],
        "started_monotonic": deadline - g["outer_max_seconds"],
        "deadline_monotonic": deadline,
        "stdout_live_path": str(journal / "invocation.stdout.live"),
        "stderr_live_path": str(journal / "invocation.stderr.live"),
    }
    _save(journal / "invocation.intent.json", receipt)
    with (
        (journal / "invocation.stdout.live").open("xb") as out,
        (journal / "invocation.stderr.live").open("xb") as err,
    ):
        try:
            _need(time.monotonic() < deadline, "HOST_ENVELOPE")
            # L is the actual dispatch boundary, not the earlier intent/fsync time.
            receipt["started_monotonic"] = time.monotonic()
            process = (
                launcher
                or (lambda args, o, e: subprocess.Popen(args, stdout=o, stderr=e))  # noqa: S603
            )(argv, out, err)
            receipt.update(state="DISPATCHED", pid=process.pid, end_ns=time.time_ns())
            _save(journal / "invocation.launched.json", receipt)
            return dict(receipt, process=process, deadline_monotonic=deadline)
        except Exception as error:
            out.flush()
            err.flush()
            receipt.update(
                state="UNKNOWN", error_type=type(error).__name__, end_ns=time.time_ns()
            )
            for channel in ("stdout", "stderr"):
                raw = (journal / f"invocation.{channel}.live").read_bytes()
                _write(journal / f"invocation.launch-unknown.{channel}.raw", raw)
                receipt[channel + "_path"] = str(
                    journal / f"invocation.launch-unknown.{channel}.raw"
                )
                receipt[channel + "_sha256"] = sha(raw)
            _save(journal / "invocation.launch-unknown.json", receipt)
            raise CollectionFailure(receipt) from None


def finish_invocation(
    handle: dict[str, Any], journal: Path, *, timeout_s: float = 1200
) -> dict[str, Any]:
    """One finite wait/snapshot, never kill/retry or infer physical settlement."""
    remaining = handle["deadline_monotonic"] - time.monotonic()
    _need(type(timeout_s) in (int, float) and 0 < timeout_s <= 1200, "FINITE_WAIT")
    process = handle["process"]
    began = time.time_ns()
    error_type = None
    try:
        if remaining <= 0:
            raise subprocess.TimeoutExpired(handle["argv"], 0)
        code = process.wait(timeout=min(timeout_s, remaining))
        timed_out = False
    except subprocess.TimeoutExpired:
        code = None
        timed_out = True
    except Exception as error:
        code = None
        timed_out = False
        error_type = type(error).__name__
    journal = Path(journal)
    stdout = (journal / "invocation.stdout.live").read_bytes()
    stderr = (journal / "invocation.stderr.live").read_bytes()
    _write(journal / "invocation.stdout.raw", stdout)
    _write(journal / "invocation.stderr.raw", stderr)
    state = (
        "UNKNOWN" if code is None else "FAILED" if code != 0 or stderr else "COMPLETED"
    )
    receipt = {
        "state": state,
        "returncode": code,
        "timed_out": timed_out,
        "error_type": error_type,
        "pid": handle["pid"],
        "argv": handle["argv"],
        "start_ns": began,
        "end_ns": time.time_ns(),
        "stdout_path": str(journal / "invocation.stdout.raw"),
        "stderr_path": str(journal / "invocation.stderr.raw"),
        "stdout_sha256": sha(stdout),
        "stderr_sha256": sha(stderr),
        "ownership": "NO_KILL_NO_RETRY_NO_PHYSICAL_RELEASE_CLAIM",
    }
    _save(journal / "invocation.result.json", receipt)
    if state != "COMPLETED":
        raise CollectionFailure(receipt)
    return receipt


def collect_once(
    journal: Path,
    *,
    names: list[str],
    runner: Callable[..., Any] | None = None,
    budget: Any = None,
) -> list[dict[str, Any]]:
    """Observe named artifacts once; no polling/retry/approval/generation.
    Fixed ADB read argv scoped to consumed run id. Failed reads retain raw diagnostics.
    No closed artifact schema modifications or structural/semantic/physical acceptance.
    """
    journal = Path(journal)
    _need(
        0 < len(names) <= 20
        and len(set(names)) == len(names)
        and all(
            (
                name in ("run.json", "collection.json")
                or re.fullmatch("checkpoint-[0-9]{3}[.]json", name)
                for name in names
            )
        ),
        "ARTIFACT_NAMES",
    )
    raw_grant = (journal / "grant.frozen.json").read_bytes()
    g = _json(raw_grant)
    consumed = _json((journal / "invocation.consumed.json").read_bytes())
    _need(
        consumed["run_id"] == g["run_id"]
        and consumed["grant_sha256"] == sha(raw_grant),
        "RUN_BINDING",
    )
    intent = _json((journal / "invocation.intent.json").read_bytes())
    remote = "no_backup/q7-runs/" + g["run_id"]
    observations = journal / "observations"
    _directory(observations)
    results = []
    for name in names:
        argv = [
            g["adb_path"],
            "-s",
            g["serial"],
            "exec-out",
            "run-as",
            PACKAGE,
            "cat",
            remote + "/" + name,
        ]
        now = time.monotonic()
        _need(
            intent["started_monotonic"] <= now < intent["deadline_monotonic"],
            "OBSERVATION_ENVELOPE",
        )
        result = command(
            argv,
            journal / "commands",
            timeout_s=min(30, intent["deadline_monotonic"] - now),
            runner=runner,
            budget=budget,
            phase="final",
        )
        raw = Path(result["stdout_path"]).read_bytes()
        destination = observations / (name + "." + sha(raw))
        if destination.exists():
            _need(destination.read_bytes() == raw, "OBSERVATION_CHANGED")
        else:
            _write(destination, raw)
        results.append(
            {
                "name": name,
                "sha256": sha(raw),
                "path": str(destination),
                "command_result": result,
            }
        )
    return results
