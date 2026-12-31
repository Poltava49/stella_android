"""Finite independent #107 execution; actual product functions, fake IO/time only."""

from typing import Any
import tempfile
import collections
import concurrent.futures
import copy
import importlib.util
import json
import pathlib
import sys
import threading
import unittest
from unittest.mock import patch

ROOT: Any = pathlib.Path(__file__).resolve().parent
TARGET: Any = ROOT.parents[2] / "tools/quality"
spec: Any = importlib.util.spec_from_file_location(
    "fixture107", ROOT / "green_fixture.py"
)
fx: Any = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = fx
spec.loader.exec_module(fx)
sys.path.insert(0, str(TARGET.parents[1]))
from tools.quality import h2_budget as b, h2_control as ctl  # noqa: E402

CAPS: Any = {
    "preflight": 15,
    "launch": 1,
    "identity": 2,
    "publisher": 46,
    "poll": 132,
    "checkpoint": 18,
    "final": 24,
}
GREEN: Any = {}


class Suite(unittest.TestCase):
    def setUp(self) -> None:
        self._temp: Any = tempfile.TemporaryDirectory(prefix="h2-independent-")
        self.addCleanup(self._temp.cleanup)
        self.path: Any = pathlib.Path(self._temp.name).resolve()
        self.number: Any = 0

    def fixture(self) -> Any:
        self.number += 1
        return fx.fixture(TARGET, self.path / f"fixture-{self.number:03}")

    def direct(self, x: Any) -> Any:
        x["c"].phase = "poll"
        return {"process": x["Process"]()}

    def terminal(self, x: Any) -> Any:
        x["publisher"].append({"success": True})
        x["clock"].now = 1150
        x["c"].phase = "final"
        return {"process": x["Process"]()}

    def phases(self, c: Any) -> Any:
        return collections.Counter(
            (
                json.loads((p / "reservation.json").read_bytes())["phase"]
                for p in c.budget.journal.glob("command-*")
            )
        )

    def test_B01_B02_actual_dispatch_caps(self) -> None:
        budget: Any = b.Budget(self.path / "commands", {"run": "independent"})
        seen: Any = []
        for phase, n in CAPS.items():
            for i in range(n):
                ctl.command(
                    ["fake", phase, str(i)],
                    budget.journal,
                    runner=lambda a, t: (
                        seen.append(a) or ctl.RawResult(b"out\xff", b"", 0, 1)
                    ),
                    budget=budget,
                    phase=phase,
                )
            with self.assertRaises(ctl.CollectionFailure):
                ctl.command(
                    ["refuse"],
                    budget.journal,
                    runner=lambda *a: self.fail("dispatch"),
                    budget=budget,
                    phase=phase,
                )
        self.assertEqual(len(seen), 238)
        self.assertEqual(budget.entries()[1], CAPS)

    def test_B03_concurrent_reservations_unique(self) -> None:
        for first, second in [
            ("poll", "publisher"),
            ("publisher", "poll"),
            ("checkpoint", "final"),
            ("final", "checkpoint"),
        ]:
            budget: Any = b.Budget(self.path / (first + "-" + second), {"run": "same"})
            gate: Any = threading.Barrier(2)

            def run(phase: Any) -> Any:
                gate.wait(timeout=2)
                return [budget.reserve(phase, ["fake", str(i)]).name for i in range(8)]

            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                a: Any = pool.submit(run, first)
                z: Any = pool.submit(run, second)
                names: Any = a.result() + z.result()
            self.assertEqual(len(set(names)), 16)

    def test_B04_unknown_timeout_failed_stay_consumed(self) -> None:
        path: Any = self.path / "commands"
        binding: Any = {"run": "r", "packet": "p", "source": "s"}
        budget: Any = b.Budget(path, binding)
        for raw in [
            ctl.RawResult(b"o\xff", b"e\xfe", None, 1, True),
            ctl.RawResult(b"o", b"e", 17, 2),
            ctl.RawResult(b"", b"", None, None),
        ]:
            with self.assertRaises(ctl.CollectionFailure):
                ctl.command(
                    ["fake"], path, runner=lambda *a: raw, budget=budget, phase="poll"
                )
        self.assertEqual(len(b.Budget(path, binding).entries()[0]), 3)
        for key in binding:
            changed: Any = dict(binding)
            changed[key] = "other"
            with self.assertRaises(b.BudgetRefusal):
                b.Budget(path, changed)

    def test_B05_old_and_missing_reservation_refused(self) -> None:
        old: Any = self.path / "old"
        old.mkdir()
        for i in range(256):
            (old / f"command-{i:03}").mkdir()
        with self.assertRaises(b.BudgetRefusal):
            b.Budget(old, {"new": "binding"})
        self.assertFalse((old / "binding.json").exists())
        other: Any = self.path / "incomplete"
        budget: Any = b.Budget(other, {"same": "binding"})  # noqa: F841
        (other / "command-000").mkdir()
        with self.assertRaises((b.BudgetRefusal, FileNotFoundError)):
            b.Budget(other, {"same": "binding"})

    def test_B06_B07_B09_B17_B20_same_causal_full_publisher_GREEN(self) -> None:
        global GREEN
        with self.fixture() as x:
            result: Any = x["c"].run()
            phases: Any = self.phases(x["c"])
            calls: Any = x["calls"]
            clock: Any = x["clock"]
            self.assertIsNone(result["collector_error"])
            self.assertTrue(result["terminal_collected"])
            self.assertEqual(result["wait_result"]["state"], "COMPLETED")
            self.assertEqual(phases, CAPS)
            self.assertEqual(sum(phases.values()), 238)
            self.assertEqual(len(calls) + len(x["launches"]), 238)
            self.assertEqual(len(x["launches"]), 1)
            self.assertEqual(x["publisher"][0]["t"], 600)
            self.assertEqual(x["publisher"][0]["remote_count"], 18)
            self.assertEqual(x["publisher"][0]["receipt"]["state"], "PUBLISHED")
            self.assertEqual(clock.now, 1170)
            polls: Any = [
                c["t"]
                for c in calls
                if "test" in c["argv"] and c["argv"][-1].endswith("/run.json")
            ]
            self.assertEqual(polls, [0, 1, 2, 4, 8, 16, 30, *range(60, 1141, 30)])
            cpreads: Any = collections.Counter(
                (
                    c["argv"][-1].rsplit("/", 1)[1]
                    for c in calls
                    if "cat" in c["argv"] and "checkpoint-" in c["argv"][-1]
                )
            )
            self.assertEqual(set(cpreads.values()), {2})
            self.assertEqual(x["c"].latest["results"], x["old"]["results"])
            GREEN = {
                "phases": dict(phases),
                "actual_dispatch_total": 238,
                "collector_result": result,
                "publisher": x["publisher"],
                "virtual_finish": clock.now,
                "poll_offsets": polls,
                "checkpoint_read_counts": dict(cpreads),
                "fixture_path": str(x["evidence"]),
            }

    def test_B08_fixed_schedule_skip_and_launch_anchor(self) -> None:
        s: Any = b.Schedule(100, 1300)
        self.assertEqual(s.next(100), 100)
        self.assertEqual(s.next(101), 101)
        self.assertEqual(s.next(102), 102)
        self.assertEqual(s.next(117), 130)
        s = b.Schedule(500, 1200)
        seen: Any = []
        now: Any = 500
        while (at := s.next(now)) is not None:
            seen.append(at)
            now = at
        self.assertEqual(
            seen, [500 + x for x in [0, 1, 2, 4, 8, 16, 30, *range(60, 691, 30)]]
        )

    def test_B10_exit_before_first_between_after_last_slot(self) -> None:
        for exit_at in (0, 25, 1150):
            with self.fixture() as x:
                x["publisher"].append({"success": True})
                clock: Any = x["clock"]
                x["clock"].publisher_due = None
                x["remote_overrides"].update(
                    {
                        f"checkpoint-{i:03}.json": fx.enc(row)
                        for i, row in enumerate(x["history"])
                    }
                )
                x["remote_overrides"]["run.json"] = fx.enc(x["history"][-1])
                x["remote_overrides"]["collection.json"] = fx.enc(
                    {
                        "run_id": x["run"],
                        "run_json_sha256": fx.sha(fx.enc(x["history"][-1])),
                        "outer_elapsed_ms": exit_at * 1000,
                        "state": "COMPLETED",
                        "frozen_binaries": x["pins"],
                        "errors": [],
                        "checkpoint_count": 18,
                    }
                )
                with patch.object(
                    x["Process"],
                    "poll",
                    lambda self: 0 if clock.now >= exit_at else None,
                ):
                    result: Any = x["c"].run()
                self.assertTrue(result["terminal_collected"])
                self.assertLessEqual(result["elapsed_seconds"], 1170)

    def test_B11_B12_B13_cache_future_partial_not_read(self) -> None:
        with self.fixture() as x:
            h: Any = self.direct(x)
            c: Any = x["c"]
            c.collect_committed(h)
            before: Any = len(x["calls"])
            x["remote_overrides"]["checkpoint-002.json"] = b"partial invalid"
            c.collect_committed(h)
            self.assertEqual(len(x["calls"]) - before, 2)
            self.assertFalse(
                any((a["argv"][-1].endswith("checkpoint-002.json") for a in x["calls"]))
            )
            x["remote_overrides"]["checkpoint-003.json"] = b"also partial"
            c.collect_committed(h)
            self.assertEqual(len(c.saved), 2)
            for i in (2, 3):
                x["remote_overrides"][f"checkpoint-{i:03}.json"] = fx.enc(
                    x["history"][i]
                )
            x["remote_overrides"]["run.json"] = fx.enc(x["history"][3])
            c.collect_committed(h)
            self.assertEqual(len(c.saved), 4)
            self.assertEqual(self.phases(c)["checkpoint"], 4)

    def test_B14_B16_bad_anchors_names_count(self) -> None:
        for kind in ("rollback", "gap", "missing", "foreign", "duplicate", "nineteen"):
            with self.fixture() as x:
                c: Any = x["c"]
                h: Any = self.direct(x)
                c.collect_committed(h)
                if kind == "rollback":
                    x["remote_overrides"]["run.json"] = fx.enc(x["history"][0])
                elif kind == "gap":
                    x["options"]["names"] = [
                        "checkpoint-000.json",
                        "checkpoint-002.json",
                    ]
                elif kind == "missing":
                    x["remote_overrides"]["run.json"] = fx.enc(x["history"][2])
                elif kind == "foreign":
                    a: Any = copy.deepcopy(x["history"][1])
                    a["run_id"] = "a" * 32
                    x["remote_overrides"]["run.json"] = fx.enc(a)
                elif kind == "duplicate":
                    x["options"]["names"] = [
                        "checkpoint-000.json",
                        "checkpoint-001.json",
                        "checkpoint-001.json",
                    ]
                else:
                    x["options"]["names"] = [
                        f"checkpoint-{i:03}.json" for i in range(19)
                    ]
                with self.assertRaises((ctl.CollectionFailure, ValueError, KeyError)):
                    c.collect_committed(h)

    def test_B15_changed_all_nonnull_pins(self) -> None:
        keys: Any = [k for k in ctl.PIN_FIELDS if k != "prompts"] + [
            (i, k)
            for i in range(7)
            for k in ("canonical_question_sha256", "wrapped_prompt_sha256")
        ]
        for key in keys:
            with self.fixture() as x:
                h: Any = self.direct(x)
                c: Any = x["c"]
                c.collect_committed(h)
                changed: Any = copy.deepcopy(x["history"][2])
                if isinstance(key, tuple):
                    changed["pins"]["prompts"][key[0]][key[1]] = "0" * 64
                else:
                    val: Any = changed["pins"][key]
                    changed["pins"][key] = (
                        val + 1 if type(val) in (int, float) else "0" * len(val)
                    )
                x["remote_overrides"]["checkpoint-002.json"] = fx.enc(changed)
                x["remote_overrides"]["run.json"] = fx.enc(changed)
                with self.assertRaises((ctl.CollectionFailure, ValueError)):
                    c.collect_committed(h)

    def test_B18_real_publisher_negatives(self) -> None:
        for kind in (
            "destination",
            "symlink",
            "owner",
            "digest",
            "capability",
            "source",
            "consumed",
        ):
            with self.fixture() as x:
                c: Any = x["c"]
                self.direct(x)
                c.collect_committed({"process": x["Process"]()})
                x["clock"].now = 600
                x["launches"].append({})
                if kind in ("destination", "symlink", "owner", "digest"):
                    x["options"]["remote_negative"] = kind
                elif kind == "capability":
                    pathlib.Path(x["cap"]["path"]).write_bytes(b"{}")
                elif kind == "source":
                    pathlib.Path(
                        x["repo"] / "tools/quality/q7_approval.py"
                    ).write_bytes(b"changed source")
                else:
                    (c.work / "h2-publish-grant.consumed.json").write_bytes(b"consumed")
                with self.assertRaises((RuntimeError, ValueError, FileExistsError)):
                    x["publication_at_600"]()
                self.assertFalse((c.work / "root-approval-confirmed.json").exists())

    def test_B19_bad_identity_and_46_publication_failpoints(self) -> None:
        for opts in (
            {"ps": b"bad 10001 com.samantha.assistant\n"},
            {"ps": b"3333 bad com.samantha.assistant\n"},
            {"procstat": b"other stat\n"},
            {"procstat": b"3333 (p) S\n"},
        ):
            with self.fixture() as x:
                x["launches"].append({})
                x["options"].update(opts)
                with self.assertRaises(ctl.CollectionFailure):
                    x["c"].observe_live_identity()
        for step in range(1, 47):
            with self.fixture() as x:
                c: Any = x["c"]
                self.direct(x)
                c.collect_committed({"process": x["Process"]()})
                x["clock"].now = 600
                x["launches"].append({})
                start: Any = len(x["calls"])
                x["options"]["failure_at"] = start + 2 + step
                with self.assertRaises((RuntimeError, ValueError)):
                    x["publication_at_600"]()
                self.assertEqual(len(x["calls"]), start + 2 + step)
                self.assertFalse((c.work / "root-approval-confirmed.json").exists())
                last: Any = sorted((c.work / "commands").glob("command-*"))[-1]
                receipt: Any = json.loads((last / "result.json").read_bytes())
                self.assertEqual(receipt["state"], "UNKNOWN")
                self.assertIsNone(receipt["error_type"])
                self.assertEqual((last / "stdout.raw").read_bytes(), b"partial\xff")
                self.assertEqual((last / "stderr.raw").read_bytes(), b"error\xfe")

    def test_B21_final_byte_changes_collection_mismatches(self) -> None:
        for kind in (
            "whitespace",
            "deleted",
            "gap",
            "digest",
            "state",
            "count",
            "pins",
        ):
            with self.fixture() as x:
                c: Any = x["c"]
                h: Any = self.direct(x)
                c.collect_committed(h)
                handle: Any = self.terminal(x)
                if kind == "whitespace":
                    x["remote_overrides"]["checkpoint-000.json"] = (
                        fx.enc(x["history"][0]) + b" "
                    )
                elif kind == "deleted":
                    x["remote_overrides"]["checkpoint-000.json"] = None
                elif kind == "gap":
                    x["options"]["names"] = [
                        "checkpoint-000.json",
                        "checkpoint-002.json",
                    ]
                else:
                    report: Any = json.loads(x["remote_files"]()["collection.json"])
                    k: Any = {
                        "digest": "run_json_sha256",
                        "state": "state",
                        "count": "checkpoint_count",
                        "pins": "frozen_binaries",
                    }[kind]
                    report[k] = {
                        "digest": "0" * 64,
                        "state": "STOPPED",
                        "count": 17,
                        "pins": {},
                    }[kind]
                    x["remote_overrides"]["collection.json"] = fx.enc(report)
                with self.assertRaises((ctl.CollectionFailure, ValueError)):
                    c.collect_committed(handle, final=True)

    def test_B22_insufficient_final_time(self) -> None:
        for at in (1199.5, 1200, 1201):
            with self.fixture() as x:
                c: Any = x["c"]
                handle: Any = self.terminal(x)
                x["clock"].now = at
                original: Any = c.runner

                def delayed(argv: Any, t: Any) -> Any:
                    r: Any = original(argv, t)
                    x["clock"].advance(x["clock"].now + 1)
                    return r

                c.runner = delayed
                with self.assertRaises(ctl.CollectionFailure):
                    c.collect_committed(handle, final=True)
                self.assertFalse((c.work / "collection.json").exists())
                self.assertTrue(all((call["t"] < 1200 for call in x["calls"])))

    def test_B23_clock_and_save_failure_no_retry(self) -> None:
        with self.fixture() as x:
            c: Any = x["c"]
            c.clock_seen = 10
            x["clock"].now = 9
            with self.assertRaises(ctl.CollectionFailure):
                c.call(["fake"])
            self.assertEqual(x["calls"], [])
        for stage in ("before", "after"):
            budget: Any = b.Budget(self.path / stage, {"r": "same"})
            seen: Any = []
            original: Any = ctl._save

            def broken(path: Any, value: Any) -> Any:
                if (
                    path.name == "intent.json"
                    and stage == "before"
                    or (path.name == "result.json" and stage == "after")
                ):
                    raise OSError("synthetic IO fail")
                original(path, value)

            with patch.object(ctl, "_save", broken):
                with self.assertRaises(OSError):
                    ctl.command(
                        ["fake"],
                        budget.journal,
                        runner=lambda *a: (
                            seen.append(1) or ctl.RawResult(b"raw", b"", 0, 1)
                        ),
                        budget=budget,
                        phase="poll",
                    )
            self.assertEqual(len(seen), 0 if stage == "before" else 1)
            self.assertEqual(len(budget.entries()[0]), 1)

    def test_B24_unchanged_sources_and_limits(self) -> None:
        self.assertEqual(b.CAPS, CAPS)
        self.assertEqual(list(b.OFFSETS), [0, 1, 2, 4, 8, 16, 30, *range(60, 1141, 30)])
        for name, digest in {
            "q7_artifacts.py": "3198f786221c8aec643d126dafba8b4d272859ddaa2255c36c2d1ea39a510276",
            "q7_approval.py": "990667a90260e355b6fc65ac8bd5dee40a2aa3754965dcffa60c236053e013c7",
        }.items():
            self.assertEqual(fx.sha((TARGET / name).read_bytes()), digest)
        self.assertEqual(ctl.UNCHANGED["max_tokens"], 256)
        self.assertEqual(ctl.UNCHANGED["deadline_ms"], 120000)
        self.assertEqual(ctl.CASES, [f"Q{i:02}" for i in range(1, 8)])
