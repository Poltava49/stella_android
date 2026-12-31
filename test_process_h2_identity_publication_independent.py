"""IS01–09: real collector/publisher, official recorded fake transports only.

Source preparation only. Execution needs a separate ROOT grant.
"""

from __future__ import annotations

from typing import Any
from contextlib import contextmanager
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch

from tools.quality import h2_budget, h2_control as ctl, h2_publish as pub

ROOT = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location(
    "identity112_fixture", ROOT / "tests/quality/h2_budget_independent/green_fixture.py"
)
if SPEC is None or SPEC.loader is None:
    raise RuntimeError("Independent fixture loader unavailable")
fx: Any = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = fx
SPEC.loader.exec_module(fx)
REFUSAL = (ValueError, RuntimeError, OSError, TypeError, UnicodeError)


def obj(p: Any) -> Any:
    return json.loads(p.read_bytes())


def write(p: Any, value: Any) -> None:
    p.write_bytes((json.dumps(value, sort_keys=True) + "\n").encode())


class H2IdentityPublicationIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory(
            prefix="identity112-", dir=Path(tempfile.gettempdir()).resolve(strict=True)
        )
        self.addCleanup(self.temp.cleanup)
        self.number = 0

    @contextmanager
    def fixture(self, *, full: bool = False) -> Any:
        self.number += 1
        with fx.fixture(
            ROOT / "tools/quality", Path(self.temp.name) / str(self.number)
        ) as x:
            x["clock"].publisher_due = None
            c = x["c"]
            if not full:
                c.preflight()
                handle = ctl.launch_once(
                    Path(c.packet["inner_grant_path"]),
                    Path(c.packet["manifest_path"]),
                    c.journal,
                    trusted_grant_sha256=c.packet["inner_grant_sha256"],
                    launcher=c.launcher,
                    budget=c.budget,
                    original_deadline=c.deadline,
                )
                c.phase = "poll"
                c.collect_committed(handle)
                self.assertTrue(c.ready)
                self.assertEqual(2, len(c.saved))
                x["clock"].now = 100.0
            yield x

    def prepare(self, x: Any, runner: Any = None) -> Any:
        return pub.prepare_identity(
            Path(x["packet_entry"]["path"]),
            trusted_packet_sha256=x["packet_entry"]["sha256"],
            runner=runner or x["runner"],
        )

    def entries(self, x: Any) -> Any:
        return [
            p
            for p in sorted((x["work"] / "commands").glob("command-*"))
            if obj(p / "reservation.json")["phase"] == "identity"
        ]

    def peer(self, x: Any) -> Any:
        rows = []
        for p in self.entries(x):
            row = {"index": obj(p / "reservation.json")["index"]}
            for key, name in [
                ("reservation", "reservation.json"),
                ("intent", "intent.json"),
                ("stdout", "stdout.raw"),
                ("stderr", "stderr.raw"),
                ("result", "result.json"),
            ]:
                row[key + "_sha256"] = fx.sha((p / name).read_bytes())
            rows.append(row)
        self.assertEqual(2, len(rows))
        value = {
            "schema_version": 1,
            "reviewer": "independent-synthetic-peer",
            "decision": "ACCEPTED_PREPARING_IDENTITY",
            "run_id": x["run"],
            "candidate_sha": ctl.CANDIDATE,
            "packet_sha256": x["packet_entry"]["sha256"],
            "preparing_sha256": fx.sha(
                (x["work"] / "preapproval-run.json").read_bytes()
            ),
            "identity_sha256": fx.sha(
                (x["work"] / "live-android-identity.json").read_bytes()
            ),
            "identity_commands_sha256": fx.sha(
                json.dumps(rows, sort_keys=True, separators=(",", ":")).encode("ascii")
            ),
        }
        p = x["work"] / "identity-independent-review.json"
        with p.open("xb") as f:
            f.write((json.dumps(value, sort_keys=True) + "\n").encode())
            f.flush()
            os.fsync(f.fileno())
        fd = os.open(p.parent, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)
        return p

    def grant(self, x: Any) -> Any:
        value = {
            "schema_version": 1,
            "actor": "root",
            "authorized": True,
            "operation": "publish",
            "run_id": x["run"],
            "owner_token": "f" * 64,
            "max_operations": 1,
            "packet_sha256": x["packet_entry"]["sha256"],
            "wrapper_sha256": x["packet"]["publisher_sha256"],
            "approval_source_sha256": x["packet"]["approval_source_sha256"],
            "capability_path": x["cap"]["path"],
            "capability_sha256": x["cap"]["sha256"],
            "preparing_sha256": fx.sha(
                (x["work"] / "preapproval-run.json").read_bytes()
            ),
            "candidate_sha": ctl.CANDIDATE,
            "identity_sha256": fx.sha(
                (x["work"] / "live-android-identity.json").read_bytes()
            ),
            "identity_review_sha256": fx.sha(
                (x["work"] / "identity-independent-review.json").read_bytes()
            ),
        }
        p = x["evidence"] / "separate-operation.json"
        write(p, value)
        return p

    def ready(self, x: Any) -> Any:
        self.prepare(x)
        self.peer(x)
        return self.grant(x)

    def publish(self, x: Any, grant: Any) -> Any:
        x["remote"] = fx.Remote(
            ctl, x["run"], fx.enc(x["initial"]), x["clock"], x["calls"], x["options"]
        )
        return pub.publish_once(
            Path(x["packet_entry"]["path"]),
            grant,
            trusted_packet_sha256=x["packet_entry"]["sha256"],
            trusted_operation_sha256=fx.sha(grant.read_bytes()),
            runner=x["runner"],
            remote_runner=x["remote"].execute,
        )

    def consumed(self, x: Any) -> bool:
        return Path(x["work"], "h2-publish-grant.consumed.json").exists()

    def deny_new(self, x: Any, grant: Any) -> None:
        before = len(x["calls"])
        with self.assertRaises(REFUSAL):
            self.publish(x, grant)
        self.assertTrue(self.consumed(x))
        self.assertEqual(before, len(x["calls"]))
        self.assertEqual([], x["remote"].calls)
        with self.assertRaises(REFUSAL):
            self.publish(x, grant)
        self.assertEqual(before, len(x["calls"]))

    def test_IS01_actual_two_reads_peer_new_grant_then_actual_guarded46(self) -> None:
        with self.fixture() as x:
            before = len(x["calls"])
            self.prepare(x)
            self.assertEqual(before + 2, len(x["calls"]))
            self.assertFalse(self.consumed(x))
            self.assertFalse((x["work"] / "root-approval-confirmed.json").exists())
            self.assertEqual(
                ["ps", "-A", "-o", "PID,UID,NAME"], x["calls"][before]["argv"][5:]
            )
            self.assertEqual("/proc/3333/stat", x["calls"][before + 1]["argv"][-1])
            self.peer(x)
            result = self.publish(x, self.grant(x))
            self.assertEqual("PUBLISHED", result["state"])
            self.assertEqual(before + 2 + 46, len(x["calls"]))
            self.assertEqual(18, len(x["remote"].calls))
            self.assertEqual(2, len(self.entries(x)))

    def test_IS02_file_parent_fsync_before_reads_concurrent_replay(self) -> None:
        with self.fixture() as x:
            target = x["work"] / "identity-prepare.intent.json"
            seen = []
            original = os.fsync
            held = threading.Event()
            release = threading.Event()

            def sync(fd: Any) -> Any:
                st = os.fstat(fd)
                if target.exists() and st.st_ino in [
                    target.stat().st_ino,
                    x["work"].stat().st_ino,
                ]:
                    seen.append(st.st_ino)
                return original(fd)

            def runner(argv: Any, timeout: Any) -> Any:
                self.assertIn(target.stat().st_ino, seen)
                self.assertIn(x["work"].stat().st_ino, seen)
                held.set()
                if not release.wait(2):
                    raise AssertionError("Fixture barrier timeout")
                return x["runner"](argv, timeout)

            with (
                patch.object(os, "fsync", sync),
                ThreadPoolExecutor(max_workers=1) as pool,
            ):
                first = pool.submit(self.prepare, x, runner)
                try:
                    self.assertTrue(
                        held.wait(2), "Actual identity runner did not enter"
                    )
                    before = len(x["calls"])
                    with self.assertRaises(REFUSAL):
                        self.prepare(x)
                    self.assertEqual(before, len(x["calls"]))
                finally:
                    release.set()
                first.result(timeout=2)
            before = len(x["calls"])
            with self.assertRaises(REFUSAL):
                self.prepare(x)
            self.assertEqual(before, len(x["calls"]))
            self.assertEqual(2, len(self.entries(x)))
            self.assertEqual(8, len(obj(target)))

    def test_IS03_first_second_read_failure_and_intent_fsync_no_retry(self) -> None:
        for step in (1, 2):
            for mode in ("nonzero", "unknown", "timeout", "malformed", "stderr"):
                with self.subTest(step=step, mode=mode), self.fixture() as x:
                    calls = []

                    def runner(argv: Any, timeout: Any) -> Any:
                        calls.append(argv)
                        if len(calls) != step:
                            return x["runner"](argv, timeout)
                        if mode == "malformed":
                            return ctl.RawResult(b"invalid\n", b"", 0, 777)
                        return ctl.RawResult(
                            b"partial\xff",
                            b"bad" if mode == "stderr" else b"",
                            17
                            if mode == "nonzero"
                            else None
                            if mode in ("unknown", "timeout")
                            else 0,
                            777,
                            mode == "timeout",
                        )

                    with self.assertRaises(REFUSAL):
                        self.prepare(x, runner)
                    self.assertEqual(step, len(calls))
                    with self.assertRaises(REFUSAL):
                        self.prepare(x, runner)
                    self.assertEqual(step, len(calls))
                    self.assertTrue(
                        (x["work"] / "identity-prepare.intent.json").exists()
                    )
        with self.fixture() as x:
            original = os.fsync
            before = len(x["calls"])

            def fail(fd: Any) -> Any:
                p = x["work"] / "identity-prepare.intent.json"
                if p.exists() and os.fstat(fd).st_ino == p.stat().st_ino:
                    raise OSError("Controlled intent fsync failure")
                return original(fd)

            with patch.object(os, "fsync", fail), self.assertRaises(REFUSAL):
                self.prepare(x)
            self.assertEqual(before, len(x["calls"]))
            with self.assertRaises(REFUSAL):
                self.prepare(x)
            self.assertEqual(before, len(x["calls"]))

    def test_IS04_closed_nine_peer_fields_and_each_raw_file_hash(self) -> None:
        for field in (
            "schema_version",
            "reviewer",
            "decision",
            "run_id",
            "candidate_sha",
            "packet_sha256",
            "preparing_sha256",
            "identity_sha256",
            "identity_commands_sha256",
        ):
            for mode in ("missing", "wrong_type", "mismatch"):
                with self.subTest(field=field, mode=mode), self.fixture() as x:
                    self.prepare(x)
                    p = self.peer(x)
                    v = obj(p)
                    if mode == "missing":
                        v.pop(field)
                    else:
                        v[field] = (
                            []
                            if mode == "wrong_type"
                            else "   "
                            if field == "reviewer"
                            else "foreign"
                        )
                    write(p, v)
                    self.deny_new(x, self.grant(x))
        with self.fixture() as x:
            self.prepare(x)
            p = self.peer(x)
            v = obj(p)
            v["extra"] = True
            write(p, v)
            self.deny_new(x, self.grant(x))
        for index in (0, 1):
            for name in (
                "reservation.json",
                "intent.json",
                "stdout.raw",
                "stderr.raw",
                "result.json",
            ):
                with self.subTest(index=index, file=name), self.fixture() as x:
                    grant = self.ready(x)
                    p = self.entries(x)[index] / name
                    # Preserve parseable reservation binding/phase for old prechecks.
                    p.write_bytes(
                        p.read_bytes() + (b" " if name.endswith(".json") else b"\xff")
                    )
                    self.deny_new(x, grant)

    def test_IS05_missing_evidence_intent_bindings_and_old_history_precheck(
        self,
    ) -> None:
        for name in (
            "identity-prepare.intent.json",
            "live-android-identity.json",
            "identity-independent-review.json",
        ):
            with self.subTest(missing=name), self.fixture() as x:
                grant = self.ready(x)
                (x["work"] / name).unlink()
                self.deny_new(x, grant)
        for field in (
            "state",
            "run_id",
            "candidate_sha",
            "packet_sha256",
            "preparing_sha256",
            "start_monotonic",
            "deadline_monotonic",
        ):
            with self.subTest(intent=field), self.fixture() as x:
                grant = self.ready(x)
                p = x["work"] / "identity-prepare.intent.json"
                v = obj(p)
                v[field] = None
                write(p, v)
                self.deny_new(x, grant)
        # Zero/one identity entries without violating the old allocator caps.
        for count in (0, 1):
            with self.subTest(identity_count=count), self.fixture() as x:
                grant = self.ready(x)
                for p in self.entries(x)[count:]:
                    value = obj(p / "reservation.json")
                    value["phase"] = "poll"
                    write(p / "reservation.json", value)
                self.deny_new(x, grant)
        for mode in ("wrong_argv", "foreign_binding", "three_identity"):
            with self.subTest(ledger=mode), self.fixture() as x:
                grant = self.ready(x)
                p = self.entries(x)[0] / "reservation.json"
                if mode == "three_identity":
                    p = (
                        sorted((x["work"] / "commands").glob("command-*"))[0]
                        / "reservation.json"
                    )
                value = obj(p)
                if mode == "wrong_argv":
                    value["argv"] = ["synthetic-foreign"]
                elif mode == "foreign_binding":
                    value["binding"]["run_id"] = "0" * 32
                else:
                    value["phase"] = "identity"
                write(p, value)
                if mode == "wrong_argv":
                    self.deny_new(x, grant)
                else:
                    # Existing Budget validation precedes the old consume point.
                    before = len(x["calls"])
                    with self.assertRaises(REFUSAL):
                        self.publish(x, grant)
                    self.assertFalse(self.consumed(x))
                    self.assertEqual(before, len(x["calls"]))
        with self.fixture() as x:
            grant = self.ready(x)
            (x["work"] / "checkpoint-000.json").rename(
                x["work"] / "checkpoint-003.json"
            )
            before = len(x["calls"])
            with self.assertRaises(REFUSAL):
                self.publish(x, grant)
            self.assertEqual(before, len(x["calls"]))
            self.assertFalse(self.consumed(x))

    def test_IS06_new_hash_failure_consumes_old_precheck_failure_does_not(self) -> None:
        for field in (
            "identity_sha256",
            "identity_review_sha256",
            "packet_sha256",
            "wrapper_sha256",
            "approval_source_sha256",
            "candidate_sha",
        ):
            with self.subTest(field=field), self.fixture() as x:
                grant = self.ready(x)
                v = obj(grant)
                v[field] = "0" * len(v[field])
                write(
                    grant, v
                )  # publish recomputes externally trusted SHA, testing binding.
                if field.startswith("identity"):
                    self.deny_new(x, grant)
                else:
                    before = len(x["calls"])
                    with self.assertRaises(REFUSAL):
                        self.publish(x, grant)
                    self.assertFalse(self.consumed(x))
                    self.assertEqual(before, len(x["calls"]))

    def test_IS07_original_interval_no_new_freshness_or_renewal(self) -> None:
        with self.fixture() as x:
            grant = self.ready(x)
            original = obj(x["work"] / "collector.intent.json")
            x["clock"].now = 1100.0
            self.assertEqual("PUBLISHED", self.publish(x, grant)["state"])
            self.assertEqual(original, obj(x["work"] / "collector.intent.json"))
        for now in (1200.0, 1201.0, -1.0, float("nan")):
            with self.subTest(now=now), self.fixture() as x:
                grant = self.ready(x)
                x["clock"].now = now
                before = len(x["calls"])
                with self.assertRaises(REFUSAL):
                    self.publish(x, grant)
                self.assertEqual(before, len(x["calls"]))

    def test_IS08_actual_full_collector_protected46_final24_shared238(self) -> None:
        with self.fixture(full=True) as x:

            def publication() -> None:
                event: dict[str, object] = {"success": False}
                x["publisher"].append(event)
                grant = self.ready(x)
                receipt = self.publish(x, grant)
                event["receipt"] = receipt
                event["success"] = receipt["state"] == "PUBLISHED"

            x["clock"].publisher_due = publication
            result = x["c"].run()
            self.assertIsNone(result["collector_error"])
            self.assertTrue(result["terminal_collected"])
            entries, counts = x["c"].budget.entries()
            self.assertEqual(2, counts["identity"])
            self.assertEqual(46, counts["publisher"])
            self.assertEqual(24, counts["final"])
            self.assertLessEqual(len(entries), 238)
            self.assertLessEqual(x["clock"].now, 1200)
            expected = {f"checkpoint-{i:03}.json" for i in range(18)} | {
                "run.json",
                "collection.json",
            }
            self.assertEqual(expected, set(x["c"].saved))
            self.assertEqual(18, result["checkpoint_count"])
            self.assertEqual(expected, set(result["files"]))
            for phase in ("identity", "publisher", "final"):
                with self.assertRaises(h2_budget.BudgetRefusal):
                    x["c"].budget.reserve(phase, ["synthetic-forbidden-extra"])
            self.assertEqual(
                (0, 1, 2, 4, 8, 16, 30, *range(60, 1141, 30)), h2_budget.OFFSETS
            )

    def test_IS09_each_guarded46_failure_consumed_without_retry(self) -> None:
        for mode in ("nonzero", "unknown"):
            for step in range(1, 47):
                with self.subTest(step=step, mode=mode), self.fixture() as x:
                    grant = self.ready(x)
                    before = len(x["calls"])
                    x["options"].update(failure_at=before + step, failure_mode=mode)
                    with self.assertRaises(REFUSAL):
                        self.publish(x, grant)
                    self.assertEqual(before + step, len(x["calls"]))
                    self.assertTrue(self.consumed(x))
                    self.assertFalse(
                        (x["work"] / "root-approval-confirmed.json").exists()
                    )
                    entry = sorted((x["work"] / "commands").glob("command-*"))[-1]
                    self.assertEqual(
                        "FAILED" if mode == "nonzero" else "UNKNOWN",
                        obj(entry / "result.json")["state"],
                    )
                    self.assertEqual(
                        b"partial\xff", (entry / "stdout.raw").read_bytes()
                    )
                    self.assertEqual(b"error\xfe", (entry / "stderr.raw").read_bytes())
                    with self.assertRaises(REFUSAL):
                        self.publish(x, grant)
                    self.assertEqual(before + step, len(x["calls"]))


if __name__ == "__main__":
    unittest.main()
