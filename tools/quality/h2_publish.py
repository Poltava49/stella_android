"""Separate ROOT-only H2 approval wrapper; never called by collector.
Composes unchanged guarded q7_approval.publish. No grant supplied. Synthetic tests only.
"""

from __future__ import annotations
from typing import Any
import importlib.util
import json
import math
import os
import re
from pathlib import Path
import shlex
import subprocess
import sys
import time
from tools.quality import h2_control as control, h2_collector as glue

OP_FIELDS = {
    "schema_version",
    "actor",
    "authorized",
    "operation",
    "run_id",
    "owner_token",
    "max_operations",
    "packet_sha256",
    "wrapper_sha256",
    "approval_source_sha256",
    "capability_path",
    "capability_sha256",
    "preparing_sha256",
    "candidate_sha",
    "identity_sha256",
    "identity_review_sha256",
}


def _approval_module(expected_sha: Any) -> Any:
    path = glue.APPROVAL_REPO / "tools/quality/q7_approval.py"
    control._need(control.sha(path.read_bytes()) == expected_sha, "APPROVAL_SOURCE_PIN")
    sys.path.insert(0, str(glue.APPROVAL_REPO))
    spec = importlib.util.spec_from_file_location("h2_unchanged_q7_approval", path)
    if spec is None or spec.loader is None:
        raise control.CollectionFailure(
            {"state": "REFUSED", "reason": "APPROVAL_LOADER"}
        )
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    validator_path = sys.modules["tools.quality.q7_artifacts"].__file__
    if not isinstance(validator_path, str):
        raise control.CollectionFailure(
            {"state": "REFUSED", "reason": "VALIDATOR_PATH"}
        )
    control._need(
        control.sha(Path(validator_path).read_bytes())
        == control.sha((glue.REPO / "tools/quality/q7_artifacts.py").read_bytes()),
        "APPROVAL_VALIDATOR_IDENTITY",
    )
    return module


class CapturedRemote:
    def __init__(self, collector: Any, approval: Any, *, runner: Any = None) -> None:
        self.collector = collector
        self.approval = approval
        self.runner = runner
        self.count = 0

    def run(self, args: Any, data: Any = None) -> Any:
        c = self.collector
        remaining = c.deadline - time.monotonic()
        control._need(remaining > 0, "ORIGINAL_APPROVAL_ENVELOPE")
        inputs = c.work / "publisher-inputs"
        control._directory(inputs)
        raw = b"" if data is None else data
        control._write(inputs / f"{self.count:03}.stdin.raw", raw)
        self.count += 1
        argv = [
            c.g["adb_path"],
            "-s",
            c.g["serial"],
            "shell",
            "-T",
            shlex.join(["run-as", control.PACKAGE, *args]),
        ]

        def execute(command: Any, timeout_s: Any) -> Any:
            if self.runner is not None:
                return self.runner(command, timeout_s, data)
            # Scoped argv built above from validated grant; shell=False, no auto-kill.
            process = subprocess.Popen(  # noqa: S603
                command,
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
            )
            try:
                out, err = process.communicate(input=data, timeout=timeout_s)
                return control.RawResult(out, err, process.returncode, process.pid)
            except subprocess.TimeoutExpired as error:
                return control.RawResult(
                    error.output or b"", error.stderr or b"", None, process.pid, True
                )

        try:
            receipt = control.command(
                argv,
                c.work / "commands",
                timeout_s=min(20, remaining),
                runner=execute,
                budget=c.budget,
                phase="publisher",
            )
        except control.CollectionFailure as error:
            raise self.approval.CommandFailure(
                unknown=error.receipt.get("state") == "UNKNOWN",
                returncode=error.receipt.get("returncode"),
            ) from None
        return Path(receipt["stdout_path"]).read_bytes()


IDENTITY_INTENT_FIELDS = {
    "schema_version",
    "candidate_sha",
    "packet_sha256",
    "run_id",
    "preparing_sha256",
    "start_monotonic",
    "deadline_monotonic",
    "state",
}
IDENTITY_REVIEW_FIELDS = {
    "schema_version",
    "reviewer",
    "decision",
    "run_id",
    "candidate_sha",
    "packet_sha256",
    "preparing_sha256",
    "identity_sha256",
    "identity_commands_sha256",
}


def _read(path: Path) -> bytes:
    control._need(
        path.is_file() and not path.is_symlink() and path.stat().st_size <= 4194304,
        "IDENTITY_REGULAR_FILE",
    )
    return path.read_bytes()


def _finite(value: Any) -> bool:
    return type(value) in (int, float) and math.isfinite(value)


def _preparing(c: Any) -> str:
    raw = _read(c.work / "preapproval-run.json")
    latest = c.validate_run(raw)
    control._need(
        c.ready
        and c.latest == latest
        and latest["state"] == "PREPARING"
        and latest["run_id"] == c.g["run_id"]
        and latest["pins"] == c.m["pins"]
        and len(latest["results"]) == 7
        and all(
            row["attempt"] == 0 and row["phase"] == "NOT_RUN"
            for row in latest["results"]
        ),
        "IDENTITY_FULL_PREPARING",
    )
    names = sorted(c.saved)
    control._need(
        bool(names) and c.saved[names[-1]] == raw, "IDENTITY_PREPARING_PREFIX"
    )
    retained: dict[str, Any] = {}
    for name in names:
        pins = c.validate_run(c.saved[name])["pins"]
        flat = {key: value for key, value in pins.items() if key != "prompts"}
        expected = {
            key: value for key, value in c.m["pins"].items() if key != "prompts"
        }
        for index, prompt in enumerate(pins["prompts"]):
            for key, value in prompt.items():
                field = f"prompt:{index}:{key}"
                flat[field] = value
                expected[field] = c.m["pins"]["prompts"][index][key]
        control._need(
            all(value is None or value == expected[key] for key, value in flat.items()),
            "IDENTITY_HISTORY_PINS",
        )
        control._need(
            all(
                key not in retained or value == retained[key]
                for key, value in flat.items()
            ),
            "IDENTITY_HISTORY_PIN_REGRESSION",
        )
        retained.update(
            {key: value for key, value in flat.items() if value is not None}
        )
    control._need(
        c.validate_checkpoints([c.saved[name] for name in names]) == latest,
        "IDENTITY_PREPARING_HISTORY",
    )
    control._need(
        _finite(c.start)
        and _finite(c.deadline)
        and c.start <= time.monotonic() < c.deadline,
        "ORIGINAL_IDENTITY_ENVELOPE",
    )
    return control.sha(raw)


def prepare_identity(
    packet_path: Path, *, trusted_packet_sha256: str, runner: Any = None
) -> Any:
    """One separately granted identity observation; never publishes approval."""
    p = glue.load_packet(packet_path, trusted_packet_sha256)
    c = glue.Collector(p, Path(p["preflight_dir"]), runner=runner, resume=True)
    preparing = _preparing(c)
    _, counts = c.budget.entries()
    control._need(
        counts["identity"] == 0
        and not (c.work / "live-android-identity.json").exists()
        and not (c.work / "live-android-identity.json").is_symlink(),
        "IDENTITY_ALREADY_ATTEMPTED",
    )
    control._save(
        c.work / "identity-prepare.intent.json",
        {
            "schema_version": 1,
            "candidate_sha": control.CANDIDATE,
            "packet_sha256": trusted_packet_sha256,
            "run_id": c.g["run_id"],
            "preparing_sha256": preparing,
            "start_monotonic": c.start,
            "deadline_monotonic": c.deadline,
            "state": "CONSUMED_BEFORE_IDENTITY",
        },
    )
    # Exclusive durable claim precedes both original, budgeted reads. No refund.
    fd = os.open(c.work, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)
    control._need(
        c.start <= time.monotonic() < c.deadline, "ORIGINAL_IDENTITY_ENVELOPE"
    )
    result = c.observe_live_identity()
    control._need(
        _finite(result["observed_monotonic"])
        and c.start <= result["observed_monotonic"] <= time.monotonic() < c.deadline,
        "ORIGINAL_IDENTITY_RETURN_ENVELOPE",
    )
    return result


def _accepted_identity(c: Any, p: Any, g: Any, packet_sha: str) -> None:
    preparing = _preparing(c)
    intent = control._json(_read(c.work / "identity-prepare.intent.json"))
    control._need(
        set(intent) == IDENTITY_INTENT_FIELDS
        and type(intent["schema_version"]) is int
        and intent["schema_version"] == 1
        and intent["state"] == "CONSUMED_BEFORE_IDENTITY"
        and intent["candidate_sha"] == control.CANDIDATE
        and intent["packet_sha256"] == packet_sha
        and intent["run_id"] == c.g["run_id"]
        and intent["preparing_sha256"] == preparing
        and _finite(intent["start_monotonic"])
        and _finite(intent["deadline_monotonic"])
        and intent["start_monotonic"] == c.start
        and intent["deadline_monotonic"] == c.deadline,
        "IDENTITY_PREPARE_BINDING",
    )
    control._need(
        re.fullmatch("[0-9a-f]{40}", intent["candidate_sha"]) is not None
        and re.fullmatch("[0-9a-f]{32}", intent["run_id"]) is not None
        and all(
            control._hash(intent[key]) for key in ("packet_sha256", "preparing_sha256")
        ),
        "IDENTITY_PREPARE_TYPES",
    )
    identity_raw = _read(c.work / "live-android-identity.json")
    review_raw = _read(c.work / "identity-independent-review.json")
    control._need(
        control._hash(g["identity_sha256"])
        and control._hash(g["identity_review_sha256"])
        and control.sha(identity_raw) == g["identity_sha256"]
        and control.sha(review_raw) == g["identity_review_sha256"],
        "IDENTITY_GRANT_HASHES",
    )
    identity = control._json(identity_raw)
    control._need(
        set(identity)
        == {"pid", "uid", "name", "starttime_ticks", "run_id", "observed_monotonic"}
        and all(
            type(identity[key]) is int and identity[key] > 0
            for key in ("pid", "uid", "starttime_ticks")
        )
        and identity["name"] == control.PACKAGE
        and identity["run_id"] == c.g["run_id"]
        and _finite(identity["observed_monotonic"])
        and c.start <= identity["observed_monotonic"] < c.deadline
        and identity["observed_monotonic"] <= time.monotonic() < c.deadline,
        "IDENTITY_RESULT_BINDING",
    )
    entries, counts = c.budget.entries()
    control._need(counts["identity"] == 2, "IDENTITY_EXACT_TWO")
    rows: list[dict[str, Any]] = []
    raw_outputs = []
    expected_argv = [
        [
            c.g["adb_path"],
            "-s",
            c.g["serial"],
            "shell",
            "-T",
            "ps",
            "-A",
            "-o",
            "PID,UID,NAME",
        ],
        [
            c.g["adb_path"],
            "-s",
            c.g["serial"],
            "exec-out",
            "run-as",
            control.PACKAGE,
            "cat",
            "/proc/" + str(identity["pid"]) + "/stat",
        ],
    ]
    last_end = None
    for entry in entries:
        reservation_raw = _read(entry / "reservation.json")
        reservation = control._json(reservation_raw)
        if reservation["phase"] != "identity":
            continue
        index = len(rows)
        actual = {
            name: _read(entry / name)
            for name in ("intent.json", "stdout.raw", "stderr.raw", "result.json")
        }
        command_intent = control._json(actual["intent.json"])
        result = control._json(actual["result.json"])
        argv = expected_argv[index]
        control._need(
            reservation["argv"] == command_intent["argv"] == result["argv"] == argv
            and reservation["state"] == "CONSUMED_BEFORE_DISPATCH"
            and command_intent["state"] == "INTENT"
            and result["state"] == "COMPLETED"
            and type(result["returncode"]) is int
            and result["returncode"] == 0
            and result["timed_out"] is False
            and result["error_type"] is None
            and not actual["stderr.raw"]
            and result["stdout_sha256"] == control.sha(actual["stdout.raw"])
            and result["stderr_sha256"] == control.sha(actual["stderr.raw"]),
            "IDENTITY_COMMAND_RESULT",
        )
        control._need(
            type(result["start_ns"]) is int
            and type(result["end_ns"]) is int
            and result["start_ns"] == command_intent["start_ns"]
            and 0 < result["start_ns"] <= result["end_ns"]
            and (last_end is None or last_end <= result["start_ns"])
            and type(command_intent["timeout_s"]) in (int, float)
            and 0 < command_intent["timeout_s"] <= 20,
            "IDENTITY_COMMAND_ORDER",
        )
        last_end = result["end_ns"]
        rows.append(
            {
                "index": reservation["index"],
                "reservation_sha256": control.sha(reservation_raw),
                **{
                    name.removesuffix(".json").removesuffix(".raw")
                    + "_sha256": control.sha(raw)
                    for name, raw in actual.items()
                },
            }
        )
        raw_outputs.append(actual["stdout.raw"])
    processes = [
        line.split()
        for line in raw_outputs[0].decode("ascii").splitlines()
        if line.split() and line.split()[-1] == control.PACKAGE
    ]
    control._need(
        len(processes) == 1
        and processes[0]
        == [str(identity["pid"]), str(identity["uid"]), control.PACKAGE],
        "IDENTITY_RAW_PROCESS",
    )
    match = re.fullmatch(r"([0-9]+) \((.*)\) (.+)\n?", raw_outputs[1].decode("ascii"))
    control._need(match is not None, "IDENTITY_RAW_STAT")
    if match is None:
        raise control.CollectionFailure(
            {"state": "REFUSED", "reason": "IDENTITY_RAW_STAT"}
        )
    fields = match[3].split()
    control._need(
        match[1] == str(identity["pid"])
        and len(fields) >= 20
        and fields[19].isdigit()
        and int(fields[19]) == identity["starttime_ticks"],
        "IDENTITY_RAW_STARTTIME",
    )
    commands_sha = control.sha(
        json.dumps(rows, sort_keys=True, separators=(",", ":")).encode("ascii")
    )
    review = control._json(review_raw)
    control._need(
        set(review) == IDENTITY_REVIEW_FIELDS
        and type(review["schema_version"]) is int
        and review["schema_version"] == 1
        and type(review["reviewer"]) is str
        and bool(review["reviewer"].strip())
        and review["decision"] == "ACCEPTED_PREPARING_IDENTITY"
        and review["run_id"] == c.g["run_id"]
        and review["candidate_sha"] == control.CANDIDATE
        and re.fullmatch("[0-9a-f]{40}", review["candidate_sha"]) is not None
        and all(
            control._hash(review[key])
            for key in (
                "packet_sha256",
                "preparing_sha256",
                "identity_sha256",
                "identity_commands_sha256",
            )
        )
        and review["packet_sha256"] == packet_sha
        and review["preparing_sha256"] == preparing
        and review["identity_sha256"] == g["identity_sha256"]
        and review["identity_commands_sha256"] == commands_sha,
        "IDENTITY_PEER_REVIEW",
    )


def publish_once(
    packet_path: Path,
    operation_path: Path,
    *,
    trusted_packet_sha256: str,
    trusted_operation_sha256: str,
    runner: Any = None,
    remote_runner: Any = None,
) -> Any:
    p = glue.load_packet(packet_path, trusted_packet_sha256)
    raw = Path(operation_path).read_bytes()
    control._need(
        control._hash(trusted_operation_sha256)
        and control.sha(raw) == trusted_operation_sha256,
        "OPERATION_GRANT_HASH",
    )
    g = control._json(raw)
    control._need(
        set(g) == OP_FIELDS
        and type(g["schema_version"]) is int
        and (g["schema_version"] == 1)
        and (g["actor"] == "root")
        and (g["authorized"] is True)
        and (g["operation"] == "publish")
        and (type(g["max_operations"]) is int)
        and (g["max_operations"] == 1),
        "ONE_ROOT_OPERATION",
    )
    control._need(
        g["packet_sha256"] == trusted_packet_sha256
        and g["wrapper_sha256"] == control.sha(Path(__file__).read_bytes())
        and (g["approval_source_sha256"] == p["approval_source_sha256"])
        and (g["candidate_sha"] == control.CANDIDATE),
        "OPERATION_SOURCE_PINS",
    )
    c = glue.Collector(p, Path(p["preflight_dir"]), runner=runner, resume=True)
    control._need(
        g["run_id"] == c.g["run_id"]
        and control._hash(g["owner_token"])
        and (
            g["preparing_sha256"]
            == control.sha((c.work / "preapproval-run.json").read_bytes())
        ),
        "PREPARING_GRANT_BINDING",
    )
    control._save(
        c.work / "h2-publish-grant.consumed.json",
        {
            "grant_sha256": trusted_operation_sha256,
            "run_id": g["run_id"],
            "state": "CONSUMED_BEFORE_PUBLICATION",
            "host_ns": time.time_ns(),
        },
    )
    _accepted_identity(c, p, g, trusted_packet_sha256)
    approval = _approval_module(p["approval_source_sha256"])
    control._need(c.g["serial"] == approval.SERIAL, "APPROVAL_OWNED_SERIAL")
    remote = CapturedRemote(c, approval, runner=remote_runner)

    class Supplier:
        count = 0

        def expected_pins(self) -> Any:
            c.verify_live_pins("approval-" + str(self.count), require_idle=False)
            self.count += 1
            return c.m["pins"]

    grant = approval.Grant("publish", g["run_id"], g["owner_token"])
    return approval.publish(
        remote,
        c.work,
        Supplier(),
        grant,
        Path(g["capability_path"]),
        g["capability_sha256"],
    )
