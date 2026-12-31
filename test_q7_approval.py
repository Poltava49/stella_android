"""Offline publisher/ownership negatives; no adb, native or model operations."""

from __future__ import annotations

import copy
import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from typing import Any
from unittest.mock import patch

from test_q7_artifacts import preparing
from tools.quality import q7_approval as q


class StaticPins:
    def __init__(self, value: dict[str, Any]):
        self.value = value

    def expected_pins(self) -> dict[str, Any]:
        return copy.deepcopy(self.value)


class FakeRemote:
    """Independent in-memory file semantics, not an Android capability proof."""

    def __init__(self) -> None:
        self.files: dict[str, tuple[bytes, int, str]] = {}
        self.dirs: set[str] = set()
        self.calls: list[list[str]] = []
        self.counter = 0
        self.fail_tag: str | None = None
        self.partial_create: str | None = None

    def put(self, path: str, raw: bytes, kind: str = "file") -> None:
        if path in self.files:
            raise q.CommandFailure(unknown=False, returncode=1)
        self.counter += 1
        self.files[path] = (raw, self.counter, kind)

    def read(self, path: str) -> bytes:
        if path not in self.files or self.files[path][2] != "file":
            raise q.CommandFailure(unknown=False, returncode=1)
        return self.files[path][0]

    def run(self, args: list[str], data: bytes | None = None) -> bytes:
        self.calls.append(args)
        if args[0] == "sh":
            tag, values = args[3], args[4:]
            if self.fail_tag == tag:
                raise q.CommandFailure(unknown=True)
            if tag == "q7-write":
                if data is None:
                    raise AssertionError("Missing write bytes")
                self.put(values[0], data)
            elif tag == "q7-regular":
                self.read(values[0])
            elif tag == "q7-before-start":
                if any(value in self.files or value in self.dirs for value in values):
                    raise q.CommandFailure(unknown=False, returncode=1)
            elif tag == "q7-publish":
                owner, token, target, pending = values
                if (
                    self.read(owner) != (token + "\n").encode()
                    or target in self.files
                    or target in self.dirs
                ):
                    raise q.CommandFailure(unknown=False, returncode=1)
                content = self.read(pending)
                if len(content) != 65:
                    raise q.CommandFailure(unknown=False, returncode=1)
                self.files[target] = self.files.pop(pending)
                return content
            elif tag == "q7-probe-create":
                if values[1] in self.dirs or values[1] in self.files:
                    raise q.CommandFailure(unknown=False, returncode=73)
                self.dirs.update(values[:2])
                if self.partial_create == "before_owner":
                    raise q.CommandFailure(unknown=True)
                self.put(values[1] + "/owner.token", (values[2] + "\n").encode())
                if self.partial_create in ("timeout", "failure"):
                    raise q.CommandFailure(
                        unknown=self.partial_create == "timeout",
                        returncode=None if self.partial_create == "timeout" else 9,
                    )
            elif tag == "q7-probe-owned":
                if (
                    values[0] not in self.dirs
                    or self.read(values[1]) != (values[2] + "\n").encode()
                ):
                    raise q.CommandFailure(unknown=False, returncode=1)
            else:
                raise AssertionError(tag)
            return b""
        if args[0] == "cat":
            return self.read(args[1])
        if args[0] == "stat":
            self.read(args[-1])
            return f"1:{self.files[args[-1]][1]}\n".encode()
        if args[0] == "rm":
            target = args[-1]
            if target not in self.files and "-f" not in args:
                raise q.CommandFailure(unknown=False, returncode=1)
            self.files.pop(target, None)
            return b""
        if args[0] == "rmdir":
            if any(path.startswith(args[1] + "/") for path in self.files):
                raise q.CommandFailure(unknown=False, returncode=1)
            self.dirs.remove(args[1])
            return b""
        if args[0] == "ln":
            if args[1] != "-s":  # Test fixture only; no hardlink publication.
                raise AssertionError("Hardlink is forbidden")
            self.put(args[3], args[2].encode(), "symlink")
            return b""
        if args[0] == "readlink":
            return self.files[args[1]][0] + b"\n"
        raise AssertionError(args)


class ApprovalTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.value = preparing()
        self.identity = self.value["run_id"]
        self.out = self.base / self.identity
        self.out.mkdir()
        self.raw = json.dumps(self.value).encode()
        (self.out / "preapproval-run.json").write_bytes(self.raw)
        (self.out / "checkpoint-000.json").write_bytes(self.raw)
        self.remote = FakeRemote()
        self.root = "no_backup/q7-runs/" + self.identity
        self.remote.put(self.root + "/run.json", self.raw)
        self.grant = q.Grant("publish", self.identity, "f" * 64)
        self.pins = StaticPins(self.value["pins"])
        self.cap = self.base / "capability.json"
        self.cap.write_bytes(
            q.encoded(
                {
                    "status": "CAPABILITY_CONFIRMED",
                    "serial": q.SERIAL,
                    "mechanism": q.MECHANISM,
                    "source_sha256": q.file_hash(Path(q.__file__)),
                    "negative_cases": ["destination", "symlink", "owner", "digest"],
                }
            )
        )

    def publish(self) -> dict[str, object]:
        return q.publish(
            self.remote,
            self.out,
            self.pins,
            self.grant,
            self.cap,
            q.file_hash(self.cap),
        )

    def test_initial_publication_blocks_all_legacy_paths_and_preserves_inode(
        self,
    ) -> None:
        result = self.publish()
        self.assertEqual("PUBLISHED", result["state"])
        self.assertEqual(
            (q.sha(self.raw) + "\n").encode(),
            self.remote.read(self.root + "/approval.txt"),
        )
        for name in (*q.LEGACY_INTENTS, "root-approval-initial-v2-intent.json"):
            self.assertTrue((self.out / name).is_file())
        self.assertNotIn(self.root + "/root-approval.pending", self.remote.files)
        with self.assertRaises(FileExistsError):
            self.publish()
        self.assertFalse(any(args[0] == "ln" for args in self.remote.calls))

    def test_each_existing_legacy_intent_prevents_any_remote_mutation(self) -> None:
        for name in q.LEGACY_INTENTS:
            with self.subTest(name=name):
                for guard in (
                    *q.LEGACY_INTENTS,
                    "root-approval-initial-v2-intent.json",
                ):
                    (self.out / guard).unlink(missing_ok=True)
                (self.out / name).write_bytes(b"first-evidence")
                with self.assertRaises(FileExistsError):
                    self.publish()
                self.assertEqual([], self.remote.calls)
                self.assertEqual(b"first-evidence", (self.out / name).read_bytes())

    def test_wrong_pins_or_uncommitted_history_never_contact_device(self) -> None:
        self.pins.value["device_api"] = 34
        with self.assertRaisesRegex(ValueError, "PIN_MISMATCH"):
            self.publish()
        self.assertEqual([], self.remote.calls)
        self.pins.value["device_api"] = 33
        (self.out / "checkpoint-000.json").rename(self.out / "checkpoint-001.json")
        with self.assertRaisesRegex(ValueError, "CHECKPOINT_GAP"):
            self.publish()
        self.assertEqual([], self.remote.calls)

    def test_changed_remote_bytes_or_existing_approval_fail_closed(self) -> None:
        self.remote.files[self.root + "/run.json"] = (b"{}", 1, "file")
        with self.assertRaisesRegex(ValueError, "REMOTE_RUN_CHANGED"):
            self.publish()
        self.assertNotIn(self.root + "/approval.txt", self.remote.files)
        self.assertTrue((self.out / "root-approval-intent.json").exists())

    def test_existing_destination_or_start_never_overwritten(self) -> None:
        self.remote.put(self.root + "/approval.txt", b"old")
        with self.assertRaises(q.CommandFailure):
            self.publish()
        self.assertEqual(b"old", self.remote.read(self.root + "/approval.txt"))
        self.assertNotIn(self.root + "/root-approval.pending", self.remote.files)

    def test_unknown_move_leaves_complete_pending_and_no_false_confirmation(
        self,
    ) -> None:
        self.remote.fail_tag = "q7-publish"
        with self.assertRaises(q.CommandFailure) as error:
            self.publish()
        self.assertTrue(error.exception.unknown)
        self.assertEqual(
            (q.sha(self.raw) + "\n").encode(),
            self.remote.read(self.root + "/root-approval.pending"),
        )
        self.assertFalse((self.out / "root-approval-confirmed.json").exists())
        self.assertEqual(
            1,
            len(
                [
                    args
                    for args in self.remote.calls
                    if args[0] == "sh" and args[3] == "q7-publish"
                ]
            ),
        )

    def test_probe_positive_negatives_cleanup_and_nonrun_scope(self) -> None:
        grant = q.Grant("probe", "1" * 32, "0" * 64)
        result = q.probe(self.remote, self.base / "probe", grant)
        self.assertEqual("CAPABILITY_CONFIRMED", result["status"])
        self.assertEqual(
            ["destination", "symlink", "owner", "digest"], result["negative_cases"]
        )
        self.assertFalse(
            any("q7-runs" in arg for command in self.remote.calls for arg in command)
        )
        self.assertFalse(
            any(
                "approval.txt" in arg or "/START" in arg
                for command in self.remote.calls
                for arg in command
            )
        )
        self.assertEqual({self.root + "/run.json"}, set(self.remote.files))

    def test_probe_unknown_preserves_primary_error_and_attempts_cleanup(self) -> None:
        self.remote.fail_tag = "q7-publish"
        with self.assertRaises(q.CommandFailure) as error:
            q.probe(
                self.remote, self.base / "probe", q.Grant("probe", "1" * 32, "f" * 64)
            )
        self.assertTrue(error.exception.unknown)
        report = json.loads((self.base / "probe/capability.json").read_bytes())
        self.assertEqual("FAILED", report["status"])
        self.assertEqual("CommandFailure", report["primary_error"])
        self.assertTrue(any(command[0] == "rmdir" for command in self.remote.calls))

    def test_partial_create_failure_retains_primary_and_cleans_owned_paths(
        self,
    ) -> None:
        for failure in ("timeout", "failure"):
            with self.subTest(failure=failure):
                remote = FakeRemote()
                remote.partial_create = failure
                out = self.base / failure
                with self.assertRaises(q.CommandFailure) as error:
                    q.probe(remote, out, q.Grant("probe", "1" * 32, "f" * 64))
                self.assertEqual(failure == "timeout", error.exception.unknown)
                report = json.loads((out / "capability.json").read_bytes())
                self.assertEqual("FAILED", report["status"])
                self.assertEqual("OWNED", report["ownership"])
                self.assertEqual(
                    error.exception.returncode, report["primary_returncode"]
                )
                self.assertEqual(error.exception.unknown, report["primary_unknown"])
                self.assertEqual([], report["cleanup_errors"])
                self.assertEqual({}, remote.files)
                self.assertEqual(
                    4, sum(args[:2] == ["rm", "-f"] for args in remote.calls)
                )
                self.assertEqual({"no_backup/q7-control-probes"}, remote.dirs)

    def test_partial_create_without_owner_preserves_unconfirmed_root(self) -> None:
        self.remote.partial_create = "before_owner"
        out = self.base / "partial"
        with self.assertRaises(q.CommandFailure) as error:
            q.probe(self.remote, out, q.Grant("probe", "1" * 32, "f" * 64))
        self.assertTrue(error.exception.unknown)
        report = json.loads((out / "capability.json").read_bytes())
        self.assertEqual("FAILED", report["status"])
        self.assertEqual("UNCONFIRMED", report["ownership"])
        self.assertEqual(["OWNERSHIP_UNCONFIRMED"], report["cleanup_errors"])
        self.assertFalse(any(args[0] in ("rm", "rmdir") for args in self.remote.calls))
        self.assertIn("no_backup/q7-control-probes/" + "1" * 32, self.remote.dirs)

    def test_existing_foreign_probe_root_and_files_are_untouched(self) -> None:
        root = "no_backup/q7-control-probes/" + "1" * 32
        self.remote.dirs.add(root)
        self.remote.put(root + "/owner.token", b"foreign\n")
        self.remote.put(root + "/pending.control", b"foreign content")
        original = dict(self.remote.files)
        out = self.base / "collision"
        with self.assertRaises(q.CommandFailure) as error:
            q.probe(self.remote, out, q.Grant("probe", "1" * 32, "f" * 64))
        self.assertEqual(73, error.exception.returncode)
        report = json.loads((out / "capability.json").read_bytes())
        self.assertEqual("FAILED", report["status"])
        self.assertEqual("FOREIGN", report["ownership"])
        self.assertEqual(original, self.remote.files)
        self.assertIn(root, self.remote.dirs)
        self.assertFalse(any(args[0] in ("rm", "rmdir") for args in self.remote.calls))

    def test_adb_timeout_retains_partial_diagnostics_and_never_retries(self) -> None:
        journal = self.base / "commands.jsonl"
        remote = q.AdbRemote(Path("/owned/adb"), journal)
        timeout = subprocess.TimeoutExpired(
            "adb", 20, output=b"partial", stderr=b"first failure"
        )
        with patch(
            "tools.quality.q7_approval.subprocess.run", side_effect=timeout
        ) as run:
            with self.assertRaises(q.CommandFailure) as error:
                remote.run(["cat", "owned"])
        self.assertTrue(error.exception.unknown)
        self.assertEqual(1, run.call_count)
        record = json.loads(journal.read_bytes())
        self.assertEqual("UNKNOWN", record["outcome"])
        self.assertEqual("partial", record["stdout"])
        self.assertEqual("first failure", record["stderr"])

    def test_grant_and_capability_tamper_are_rejected_before_device(self) -> None:
        self.grant = q.Grant("probe", self.identity, "f" * 64)
        with self.assertRaisesRegex(ValueError, "ROOT_GRANT"):
            self.publish()
        self.assertEqual([], self.remote.calls)
        self.grant = q.Grant("publish", self.identity, "f" * 64)
        cap = json.loads(self.cap.read_bytes())
        cap["source_sha256"] = "0" * 64
        self.cap.write_bytes(q.encoded(cap))
        with self.assertRaisesRegex(ValueError, "CAPABILITY_SOURCE"):
            self.publish()
        self.assertEqual([], self.remote.calls)


if __name__ == "__main__":
    unittest.main()
