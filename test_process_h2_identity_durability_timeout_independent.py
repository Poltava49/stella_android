"""Remaining IS02/IS03/IS09 host cases; source-only until exact ROOT grant."""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
import os
import threading
import unittest
from unittest.mock import patch

import test_process_h2_identity_publication_independent as original


class H2IdentityDurabilityTimeoutIndependentTest(
    original.H2IdentityPublicationIndependentTest
):
    def held_sync(self, parent: bool) -> None:
        with self.fixture() as x:
            intent = x["work"] / "identity-prepare.intent.json"
            before = len(x["calls"])
            entered = threading.Event()
            release = threading.Event()
            real_sync = os.fsync
            held_count = []

            def sync(fd: int) -> None:
                expected = x["work"] if parent else intent
                if intent.exists() and os.fstat(fd).st_ino == expected.stat().st_ino:
                    held_count.append(fd)
                    entered.set()
                    if not release.wait(5):
                        raise AssertionError("Controlled fsync barrier not released")
                real_sync(fd)

            with (
                patch.object(os, "fsync", sync),
                ThreadPoolExecutor(max_workers=1) as pool,
            ):
                pending = pool.submit(self.prepare, x)
                try:
                    self.assertTrue(
                        entered.wait(5), "Actual selected fsync not reached"
                    )
                    self.assertFalse(pending.done())
                    self.assertEqual(before, len(x["calls"]))
                    self.assertEqual([], self.entries(x))
                    self.assertFalse(
                        (x["work"] / "live-android-identity.json").exists()
                    )
                    self.assertEqual(8, len(original.obj(intent)))
                    with self.assertRaises(original.REFUSAL):
                        self.prepare(x)
                    self.assertEqual(before, len(x["calls"]))
                    self.assertEqual([], self.entries(x))
                finally:
                    release.set()
                pending.result(timeout=5)
            self.assertEqual(1, len(held_count))
            self.assertEqual(before + 2, len(x["calls"]))
            self.assertEqual(2, len(self.entries(x)))
            with self.assertRaises(original.REFUSAL):
                self.prepare(x)
            self.assertEqual(before + 2, len(x["calls"]))

    def test_IS02_held_intent_file_fsync_prevents_both_identity_reads(self) -> None:
        self.held_sync(parent=False)

    def test_IS02_held_parent_fsync_prevents_both_identity_reads(self) -> None:
        self.held_sync(parent=True)

    def test_IS03_parent_fsync_failure_retains_consumed_intent_without_reads(
        self,
    ) -> None:
        with self.fixture() as x:
            intent = x["work"] / "identity-prepare.intent.json"
            before = len(x["calls"])
            real_sync = os.fsync
            file_synced = []
            parent_failed = []
            failure = OSError("Controlled parent fsync failure")

            def sync(fd: int) -> None:
                if intent.exists():
                    inode = os.fstat(fd).st_ino
                    if inode == intent.stat().st_ino:
                        real_sync(fd)
                        file_synced.append(fd)
                        return
                    if inode == x["work"].stat().st_ino:
                        parent_failed.append(fd)
                        raise failure
                real_sync(fd)

            with patch.object(os, "fsync", sync), self.assertRaises(OSError) as caught:
                self.prepare(x)
            self.assertIs(failure, caught.exception)
            self.assertEqual(1, len(file_synced))
            self.assertEqual(1, len(parent_failed))
            self.assertEqual(before, len(x["calls"]))
            self.assertEqual([], self.entries(x))
            self.assertEqual(8, len(original.obj(intent)))
            self.assertFalse((x["work"] / "live-android-identity.json").exists())
            with self.assertRaises(original.REFUSAL):
                self.prepare(x)
            self.assertEqual(before, len(x["calls"]))
            self.assertEqual([], self.entries(x))

    def test_IS09_each_guarded46_timed_out_keeps_partial_raw_consumed_no_retry(
        self,
    ) -> None:
        for step in range(1, 47):
            with self.subTest(step=step), self.fixture() as x:
                grant = self.ready(x)
                before = len(x["calls"])
                x["options"].update(failure_at=before + step, failure_mode="timeout")
                with self.assertRaises(original.REFUSAL):
                    self.publish(x, grant)
                self.assertEqual(before + step, len(x["calls"]))
                self.assertTrue(self.consumed(x))
                self.assertFalse((x["work"] / "root-approval-confirmed.json").exists())
                entry = sorted((x["work"] / "commands").glob("command-*"))[-1]
                result = original.obj(entry / "result.json")
                self.assertEqual("UNKNOWN", result["state"])
                self.assertIs(True, result["timed_out"])
                self.assertIsNone(result["returncode"])
                self.assertEqual(b"partial\xff", (entry / "stdout.raw").read_bytes())
                self.assertEqual(b"error\xfe", (entry / "stderr.raw").read_bytes())
                with self.assertRaises(original.REFUSAL):
                    self.publish(x, grant)
                self.assertEqual(before + step, len(x["calls"]))


def load_tests(
    loader: unittest.TestLoader, tests: unittest.TestSuite, pattern: str | None
) -> unittest.TestSuite:
    """Select only four new methods, never rediscover inherited nine prior cases."""
    del loader, tests, pattern
    return unittest.TestSuite(
        H2IdentityDurabilityTimeoutIndependentTest(name)
        for name in sorted(H2IdentityDurabilityTimeoutIndependentTest.__dict__)
        if name.startswith("test_IS")
    )
