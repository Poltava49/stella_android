"""Only new official-port B19 nonzero/unknown, B08 heldcall, B23 fatal/monitor."""

from typing import Any
import collections
import importlib.util
import json
import pathlib
import sys
import unittest
import tempfile
from unittest.mock import patch

ROOT: Any = pathlib.Path(__file__).resolve().parent
TARGET: Any = ROOT.parents[2] / "tools/quality"
spec: Any = importlib.util.spec_from_file_location(
    "focused_fixture107", ROOT / "green_fixture.py"
)
fx: Any = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = fx
spec.loader.exec_module(fx)
OBS: Any = {}


class Suite(unittest.TestCase):
    def setUp(self) -> None:
        self._temp: Any = tempfile.TemporaryDirectory(prefix="h2-focused-")
        self.addCleanup(self._temp.cleanup)
        self.path: Any = pathlib.Path(self._temp.name).resolve()
        self.number: Any = 0

    def fixture(self) -> Any:
        self.number += 1
        return fx.fixture(TARGET, self.path / f"fixture-{self.number:03}")

    def test_B19_only_new_nonzero_and_unknown_46_each(self) -> None:
        observed: Any = []
        for mode in ("nonzero", "unknown"):
            for step in range(1, 47):
                with self.fixture() as x:
                    c: Any = x["c"]
                    c.phase = "poll"
                    c.collect_committed({"process": x["Process"]()})
                    x["clock"].now = 600
                    x["launches"].append({})
                    start: Any = len(x["calls"])
                    x["options"].update(failure_at=start + 2 + step, failure_mode=mode)
                    with self.assertRaises((RuntimeError, ValueError)):
                        x["publication_at_600"]()
                    self.assertEqual(len(x["calls"]), start + 2 + step)
                    self.assertFalse((c.work / "root-approval-confirmed.json").exists())
                    entry: Any = sorted((c.work / "commands").glob("command-*"))[-1]
                    raw: Any = json.loads((entry / "result.json").read_bytes())
                    self.assertEqual(
                        raw["state"], "FAILED" if mode == "nonzero" else "UNKNOWN"
                    )
                    self.assertEqual(
                        raw["returncode"], 17 if mode == "nonzero" else None
                    )
                    self.assertFalse(raw["timed_out"])
                    self.assertIsNone(raw["error_type"])
                    self.assertEqual(
                        (entry / "stdout.raw").read_bytes(), b"partial\xff"
                    )
                    self.assertEqual((entry / "stderr.raw").read_bytes(), b"error\xfe")
                    observed.append(
                        {
                            "mode": mode,
                            "step": step,
                            "actual_command_dispatches": len(x["calls"]),
                            "result_sha256": fx.sha(
                                (entry / "result.json").read_bytes()
                            ),
                            "state": raw["state"],
                            "first_failure_only_no_retry": True,
                        }
                    )
        self.assertEqual(len(observed), 92)
        OBS["B19"] = observed

    def test_B08_hold_actual_baseline_read_crosses_4_8_16(self) -> None:
        with self.fixture() as x:
            c: Any = x["c"]
            original: Any = c.runner
            held: Any = []

            def run(argv: Any, timeout: Any) -> Any:
                response: Any = original(argv, timeout)
                if (
                    "test" in argv
                    and argv[-1].endswith("/run.json")
                    and (x["clock"].now == 2)
                ):
                    self.assertEqual(timeout, 20)
                    held.append({"start": 2, "end": 17})
                    x["clock"].advance(17)
                return response

            c.runner = run
            result: Any = c.run()
            self.assertIsNone(result["collector_error"])
            self.assertTrue(result["terminal_collected"])
            self.assertEqual(held, [{"start": 2, "end": 17}])
            polls: Any = [
                row["t"]
                for row in x["calls"]
                if "test" in row["argv"] and row["argv"][-1].endswith("/run.json")
            ]
            self.assertEqual(polls, [0, 1, 2, 30, *range(60, 1141, 30)])
            phases: Any = collections.Counter(
                (
                    json.loads((p / "reservation.json").read_bytes())["phase"]
                    for p in c.budget.journal.glob("command-*")
                )
            )
            self.assertEqual(
                phases,
                {
                    "preflight": 15,
                    "launch": 1,
                    "identity": 2,
                    "publisher": 46,
                    "poll": 123,
                    "checkpoint": 18,
                    "final": 24,
                },
            )
            self.assertEqual(sum(phases.values()), 229)
            OBS["B08"] = {
                "held_actual_runner_call": held,
                "poll_offsets": polls,
                "phases": dict(phases),
                "actual_dispatch_total": 229,
                "collector_result": result,
                "virtual_finish": x["clock"].now,
            }

    def test_B23_fatal_error_diagnostic_before_original_wait(self) -> None:

        class FatalSynthetic(BaseException):
            pass

        with self.fixture() as x:
            c: Any = x["c"]
            original: Any = c.runner
            x["clock"].publisher_due = None

            def run(argv: Any, timeout: Any) -> Any:
                if "test" in argv and argv[-1].endswith("/run.json"):
                    x["calls"].append(
                        {
                            "t": x["clock"].now,
                            "argv": argv,
                            "timeout_s": timeout,
                            "boundary": "fatal-after-runner-entry",
                        }
                    )
                    raise FatalSynthetic()
                return original(argv, timeout)

            c.runner = run
            result: Any = c.run()
            first: Any = json.loads((c.work / "collector-failure.json").read_bytes())
            self.assertEqual(first["error_type"], "FatalSynthetic")
            self.assertEqual(first["at_monotonic"], 0)
            self.assertEqual(result["collector_error"], "FatalSynthetic")
            self.assertEqual(result["elapsed_seconds"], 1200)
            self.assertFalse(result["terminal_collected"])
            self.assertEqual(result["wait_result"]["state"], "UNKNOWN")
            self.assertTrue(result["wait_result"]["timed_out"])
            self.assertEqual(len(x["launches"]), 1)
            OBS["B23_fatal"] = {
                "first_diagnostic": first,
                "result": result,
                "dispatches": len(x["calls"]),
                "launches": len(x["launches"]),
            }

    def test_B23_stopped_monitor_is_not_terminal_evidence(self) -> None:
        with self.fixture() as x:
            x["clock"].publisher_due = None
            with patch.object(x["Process"], "poll", lambda self: 0):
                result: Any = x["c"].run()
            self.assertEqual(result["collector_error"], "CollectionFailure")
            self.assertFalse(result["terminal_collected"])
            self.assertEqual(result["quality"], "HUMAN_NOT_ASSESSED")
            self.assertEqual(result["wait_result"]["state"], "COMPLETED")
            self.assertEqual(len(x["launches"]), 1)
            self.assertFalse((x["c"].work / "run.json").exists())
            OBS["B23_monitor"] = {
                "result": result,
                "launches": len(x["launches"]),
                "scope": "Host rc0 does not replace terminal Q7 record or physical release proof",
            }
