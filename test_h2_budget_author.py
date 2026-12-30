"""Finite host-only author fixtures; no ADB/process/network/native boundary."""

from typing import Any
import concurrent.futures
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from tools.quality import h2_budget as b, h2_control as c


class H2BudgetAuthorTest(unittest.TestCase):
    def test_literal_caps_protect_publisher_and_final_and_resume(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "commands"
            budget = b.Budget(path, {"run": "synthetic"})
            phases = {
                "preflight": 15,
                "launch": 1,
                "identity": 2,
                "publisher": 46,
                "poll": 132,
                "checkpoint": 18,
                "final": 24,
            }
            for phase, count in phases.items():
                for i in range(count):
                    budget.reserve(phase, ["synthetic", str(i)])
                with self.assertRaises(b.BudgetRefusal):
                    budget.reserve(phase, ["forbidden"])
            self.assertEqual(len(list(path.glob("command-*"))), 238)
            resumed = b.Budget(path, {"run": "synthetic"})
            with self.assertRaises(b.BudgetRefusal):
                resumed.reserve("publisher", ["retry"])
            with self.assertRaises(b.BudgetRefusal):
                b.Budget(path, {"run": "foreign"})

    def test_concurrent_claims_have_unique_indices_and_cannot_take_other_reserves(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "commands"

            def claim(i: Any) -> Any:
                budget = b.Budget(path, {"run": "same"})
                try:
                    return budget.reserve("poll", ["synthetic", str(i)]).name
                except b.BudgetRefusal:
                    return None

            with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
                got = [x for x in pool.map(claim, range(150)) if x is not None]
            self.assertEqual(len(got), 132)
            self.assertEqual(len(set(got)), 132)
            budget = b.Budget(path, {"run": "same"})
            for phase, count in [("publisher", 46), ("final", 24)]:
                for i in range(count):
                    budget.reserve(phase, ["protected", str(i)])
            self.assertEqual(len(list(path.glob("command-*"))), 202)

    def test_old_journal_is_refused_not_rebound(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            (path / "command-000").mkdir()
            with self.assertRaises(b.BudgetRefusal):
                b.Budget(path, {"new": "binding"})
            self.assertFalse((path / "binding.json").exists())

    def test_fixed_slots_and_crossed_slot_skip(self) -> None:
        schedule = b.Schedule(100, 1300)
        now = 100
        seen = []
        while (at := schedule.next(now)) is not None:
            seen.append(at)
            now = at
        self.assertEqual(
            seen, [100 + x for x in [0, 1, 2, 4, 8, 16, 30, *range(60, 1141, 30)]]
        )
        self.assertEqual(len(seen), 44)
        schedule = b.Schedule(100, 1300)
        self.assertEqual(schedule.next(100), 100)
        self.assertEqual(schedule.next(103), 104)
        self.assertEqual(schedule.next(161), 190)
        self.assertIsNone(b.Schedule(100, 100).next(100))

    def test_command_receipts_and_unknown_outcome_consume_without_retry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "commands"
            budget = b.Budget(path, {"run": "raw"})
            seen = []

            def run(argv: Any, timeout: Any) -> Any:
                seen.append((argv, timeout))
                return c.RawResult(b"raw", b"", 0, 123)

            receipt = c.command(
                ["synthetic"],
                path,
                timeout_s=2,
                runner=run,
                budget=budget,
                phase="preflight",
            )
            self.assertEqual(Path(receipt["stdout_path"]).read_bytes(), b"raw")
            self.assertEqual(receipt["stdout_sha256"], c.sha(b"raw"))

            def unknown(argv: Any, timeout: Any) -> Any:
                return c.RawResult(b"partial", b"err", None, 124, True)

            with self.assertRaises(c.CollectionFailure) as error:
                c.command(
                    ["synthetic"],
                    path,
                    timeout_s=1,
                    runner=unknown,
                    budget=budget,
                    phase="poll",
                )
            self.assertEqual(error.exception.receipt["state"], "UNKNOWN")
            self.assertEqual(
                Path(error.exception.receipt["stdout_path"]).read_bytes(), b"partial"
            )
            self.assertEqual(len(list(path.glob("command-*"))), 2)
            with self.assertRaises(c.CollectionFailure):
                c.command(["synthetic"], path, runner=run)
            self.assertEqual(len(seen), 1)

    def test_expired_phase_refuses_before_runner(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "commands"
            budget = b.Budget(path, {"run": "once"})
            budget.reserve("identity", ["one"])
            budget.reserve("identity", ["two"])
            with patch.object(
                c, "_real_runner", side_effect=AssertionError("dispatch forbidden")
            ):
                with self.assertRaises(c.CollectionFailure):
                    c.command(["never"], path, budget=budget, phase="identity")
            self.assertEqual(len(list(path.glob("command-*"))), 2)


if __name__ == "__main__":
    unittest.main()
