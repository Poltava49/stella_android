"""Separate ROOT-only H2 approval wrapper; never called by collector.
Composes unchanged guarded q7_approval.publish. No grant supplied. Synthetic tests only.
"""

from __future__ import annotations
from typing import Any
import importlib.util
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
    c.observe_live_identity()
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
