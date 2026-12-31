"""Nine remaining literal P cases; official IO/time/runner ports, no external work."""

import collections, concurrent.futures, copy, importlib.util, json, os, pathlib, sys, tempfile, threading, unittest
from unittest.mock import patch

ROOT = pathlib.Path(__file__).resolve().parent
TARGET = ROOT.parents[2] / "tools/quality"
spec = importlib.util.spec_from_file_location(
    "portable107fixture", ROOT / "green_fixture.py"
)
fx = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = fx
spec.loader.exec_module(fx)
OBS = {}


class Suite(unittest.TestCase):
    def setUp(self):
        override = os.environ.get("H2_107_EVIDENCE_ROOT")
        if override:
            self.path = pathlib.Path(override).resolve() / self._testMethodName
            self.path.mkdir()
        else:
            self._temp = tempfile.TemporaryDirectory(prefix="h2-additional-")
            self.addCleanup(self._temp.cleanup)
            self.path = pathlib.Path(self._temp.name).resolve()
        self.number = 0

    def fixture(self, **kwargs):
        self.number += 1
        return fx.fixture(TARGET, self.path / f"fixture-{self.number:03}", **kwargs)

    def phases(self, c):
        return collections.Counter(
            json.loads((p / "reservation.json").read_bytes())["phase"]
            for p in c.budget.journal.glob("command-*")
        )

    def test_B04_actual_unknown_launch_and_same_bound_resume(self):
        with self.fixture() as x:
            invoked = []

            def unknown(argv, out, err):
                invoked.append(argv)
                out.write(b"launch-out\xff")
                err.write(b"launch-err\xfe")
                raise OSError("synthetic unknown launch")

            with self.assertRaises(x["ctl"].CollectionFailure) as caught:
                x["ctl"].launch_once(
                    pathlib.Path(x["gp"]["path"]),
                    pathlib.Path(x["mp"]["path"]),
                    x["journal"],
                    trusted_grant_sha256=x["gp"]["sha256"],
                    launcher=unknown,
                    budget=x["c"].budget,
                    original_deadline=x["c"].deadline,
                )
            receipt = caught.exception.receipt
            self.assertEqual(receipt["state"], "UNKNOWN")
            self.assertEqual(receipt["error_type"], "OSError")
            self.assertEqual(
                pathlib.Path(receipt["stdout_path"]).read_bytes(), b"launch-out\xff"
            )
            self.assertEqual(
                pathlib.Path(receipt["stderr_path"]).read_bytes(), b"launch-err\xfe"
            )
            self.assertEqual(len(invoked), 1)
            resumed = x["col"].Collector(
                x["packet"], x["work"], runner=x["runner"], resume=True
            )
            self.assertEqual(resumed.budget.entries()[1]["launch"], 1)
            self.assertEqual(resumed.deadline, 1200)
            before = {
                p.name: fx.sha(p.read_bytes())
                for p in x["journal"].iterdir()
                if p.is_file()
            }
            with self.assertRaises(x["ctl"].CollectionFailure):
                x["ctl"].launch_once(
                    pathlib.Path(x["gp"]["path"]),
                    pathlib.Path(x["mp"]["path"]),
                    x["journal"],
                    trusted_grant_sha256=x["gp"]["sha256"],
                    launcher=unknown,
                    budget=resumed.budget,
                    original_deadline=resumed.deadline,
                )
            self.assertEqual(len(invoked), 1)
            self.assertEqual(
                before,
                {
                    p.name: fx.sha(p.read_bytes())
                    for p in x["journal"].iterdir()
                    if p.is_file()
                },
            )
            self.assertEqual(resumed.budget.entries()[1]["launch"], 1)
            OBS["B04"] = {
                "unknown_launch": receipt,
                "same_bound_resume_launch_reservations": 1,
                "launcher_calls": 1,
                "replay_refused_no_raw_overwrite": True,
            }

    def test_B05_full_old_256_receipts_and_incompatible_phase(self):
        from tools.quality import h2_budget as budget, h2_control as ctl

        old = self.path / "old"
        old.mkdir()
        before = {}
        for i in range(256):
            p = old / f"command-{i:03}"
            p.mkdir()
            raw = b"completed-old-fixture\xff"
            paths = {
                key + "_path": str(p / name)
                for key, name in [
                    ("intent", "intent.json"),
                    ("stdout", "stdout.raw"),
                    ("stderr", "stderr.raw"),
                    ("result", "result.json"),
                ]
            }
            argv = ["synthetic-old", str(i)]
            (p / "intent.json").write_bytes(
                fx.enc(
                    {
                        "argv": argv,
                        "timeout_s": 20,
                        "start_ns": 2 * i + 1,
                        "state": "INTENT",
                    }
                )
            )
            (p / "stdout.raw").write_bytes(raw)
            (p / "stderr.raw").write_bytes(b"")
            result = dict(
                paths,
                argv=argv,
                state="COMPLETED",
                returncode=0,
                pid=1000 + i,
                timed_out=False,
                start_ns=2 * i + 1,
                end_ns=2 * i + 2,
                stdout_sha256=fx.sha(raw),
                stderr_sha256=fx.sha(b""),
                error_type=None,
            )
            (p / "result.json").write_bytes(fx.enc(result))
            for q in p.iterdir():
                before[str(q.relative_to(old))] = fx.sha(q.read_bytes())
        with self.assertRaises(budget.BudgetRefusal):
            budget.Budget(old, {"run": "new"})
        self.assertFalse((old / "binding.json").exists())
        self.assertEqual(len(list(old.glob("command-*"))), 256)
        for name, digest in before.items():
            self.assertEqual(fx.sha((old / name).read_bytes()), digest)
        denials = []
        for kind in ("foreign-phase", "over-phase"):
            path = self.path / kind
            b = budget.Budget(path, {"run": "same"})
            entry = b.reserve("preflight", ["synthetic"])
            r = json.loads((entry / "reservation.json").read_bytes())
            r["phase"] = "foreign" if kind == "foreign-phase" else "launch"
            (entry / "reservation.json").write_bytes(fx.enc(r))
            if kind == "over-phase":
                p = path / "command-001"
                p.mkdir()
                r = dict(r, index=1)
                (p / "reservation.json").write_bytes(fx.enc(r))
            calls = []
            with self.assertRaises(ctl.CollectionFailure) as error:
                ctl.command(
                    ["no-dispatch"],
                    path,
                    runner=lambda *a: calls.append(a),
                    budget=b,
                    phase="poll",
                )
            self.assertEqual(calls, [])
            denials.append(error.exception.receipt)
        OBS["B05"] = {
            "complete_old_receipts": 256,
            "old_template_input_not_execution_claim": True,
            "raw_files_unchanged": 1024,
            "phase_denials": denials,
        }

    def test_B08_actual_preflight_delay_anchors_actual_launch(self):
        with self.fixture() as x:
            c = x["c"]
            original = c.runner
            delayed = []

            def run(argv, timeout):
                response = original(argv, timeout)
                if "test" in argv and argv[-1].endswith("/" + x["run"]):
                    delayed.append((x["clock"].now, 11))
                    x["clock"].advance(11)
                return response

            c.runner = run
            result = c.run()
            self.assertIsNone(result["collector_error"])
            self.assertTrue(result["terminal_collected"])
            self.assertEqual(delayed, [(0, 11)])
            self.assertEqual(x["launches"][0]["t"], 11)
            intent = json.loads((c.work / "collector.intent.json").read_bytes())
            launched = json.loads(
                (x["journal"] / "invocation.launched.json").read_bytes()
            )
            self.assertEqual(intent["start_monotonic"], 0)
            self.assertEqual(intent["deadline_monotonic"], 1200)
            self.assertEqual(launched["started_monotonic"], 11)
            self.assertEqual(launched["deadline_monotonic"], 1200)
            polls = [
                r["t"]
                for r in x["calls"]
                if "test" in r["argv"] and r["argv"][-1].endswith("/run.json")
            ]
            self.assertEqual(
                polls, [11 + v for v in [0, 1, 2, 4, 8, 16, 30, *range(60, 1111, 30)]]
            )
            self.assertEqual(result["elapsed_seconds"], 1151)
            OBS["B08"] = {
                "t0": 0,
                "actual_L": 11,
                "original_deadline": 1200,
                "poll_times": polls,
                "result": result,
                "phases": dict(self.phases(c)),
            }

    def test_B09_between_slot_local_approval_appears_and_changes(self):
        with self.fixture() as x:
            events = []
            clock = x["clock"]
            original = clock.advance

            def advance(t):
                for at, raw in (
                    (0.5, b"first-synthetic-local-note"),
                    (1.5, b"changed-synthetic-local-note"),
                ):
                    if clock.now < at <= t:
                        original(at)
                        (x["c"].work / "local-approval-draft.json").write_bytes(raw)
                        events.append({"at": at, "sha256": fx.sha(raw)})
                original(t)

            clock.advance = advance
            result = x["c"].run()
            self.assertIsNone(result["collector_error"])
            self.assertTrue(result["terminal_collected"])
            self.assertEqual([r["at"] for r in events], [0.5, 1.5])
            polls = [
                r["t"]
                for r in x["calls"]
                if "test" in r["argv"] and r["argv"][-1].endswith("/run.json")
            ]
            self.assertEqual(polls, [0, 1, 2, 4, 8, 16, 30, *range(60, 1141, 30)])
            self.assertEqual(self.phases(x["c"])["poll"], 132)
            self.assertEqual(self.phases(x["c"])["checkpoint"], 18)
            OBS["B09"] = {
                "local_events": events,
                "poll_times": polls,
                "no_extra_poll_or_checkpoint_read": True,
                "result": result,
            }

    def test_B11_absent_then_nullable000_then_full001_through_polls(self):
        with self.fixture(initial_options={"initial_absence_sequence": True}) as x:
            result = x["c"].run()
            self.assertIsNone(result["collector_error"])
            self.assertTrue(result["terminal_collected"])
            observed = []
            exists = []
            for p in sorted((x["c"].work / "commands").glob("command-*")):
                rpath = p / "result.json"
                if not rpath.exists():
                    continue
                r = json.loads(rpath.read_bytes())
                argv = r["argv"]
                phase = json.loads((p / "reservation.json").read_bytes())["phase"]
                if phase == "poll" and argv[-1].endswith("/run.json"):
                    if "test" in argv:
                        exists.append(r["returncode"])
                    elif "cat" in argv:
                        raw = json.loads((p / "stdout.raw").read_bytes())
                        observed.append(raw["pins"]["app_apk_sha256"])
            self.assertEqual(exists[:3], [1, 0, 0])
            self.assertEqual(observed[:2], [None, x["pins"]["app_apk_sha256"]])
            self.assertEqual(self.phases(x["c"])["checkpoint"], 18)
            self.assertEqual(self.phases(x["c"])["poll"], 130)
            OBS["B11"] = {
                "first_exists_rc": exists[:3],
                "first_run_app_pins": observed[:2],
                "initial_absence_then000_then001": True,
                "result": result,
            }

    def test_B13_publish003_after_run_read_before_ls(self):
        with self.fixture(initial_options={"published_count": 2}) as x:
            c = x["c"]
            c.phase = "poll"
            handle = {"process": x["Process"]()}
            c.collect_committed(handle)
            original = c.runner
            changes = []

            def run(argv, timeout):
                response = original(argv, timeout)
                if not changes and "cat" in argv and argv[-1].endswith("/run.json"):
                    x["options"]["published_count"] = 4
                    changes.append("003-published-after-captured001")
                return response

            c.runner = run
            before = len(x["calls"])
            c.collect_committed(handle)
            self.assertEqual(len(c.saved), 2)
            self.assertEqual(len(x["calls"]) - before, 2)
            self.assertEqual(c.latest, x["history"][1])
            c.collect_committed(handle)
            self.assertEqual(len(c.saved), 4)
            self.assertEqual(c.latest, x["history"][3])
            self.assertEqual(self.phases(c)["checkpoint"], 4)
            OBS["B13"] = {
                "event": changes,
                "old_anchor_stopped_without_future_reads": True,
                "next_poll_reads_only002_003": True,
            }

    def test_B15_attempt_order_terminal_negatives_receive_complete_cached_prefix(self):
        results = []
        for kind in ("attempt-reset", "missing-running-checkpoint", "terminal-resume"):
            count = 4 if kind == "attempt-reset" else 3
            with self.fixture(initial_options={"published_count": count}) as x:
                c = x["c"]
                c.phase = "poll"
                handle = {"process": x["Process"]()}
                if kind == "terminal-resume":
                    stopped = copy.deepcopy(x["initial"])
                    stopped["state"] = "STOPPED"
                    x["remote_overrides"]["checkpoint-002.json"] = fx.enc(stopped)
                    x["remote_overrides"]["run.json"] = fx.enc(stopped)
                c.collect_committed(handle)
                cached = [c.saved[f"checkpoint-{i:03}.json"] for i in range(count)]
                last = c.latest
                if kind == "attempt-reset":
                    raw = fx.enc(x["history"][2]) + b" "
                elif kind == "missing-running-checkpoint":
                    raw = fx.enc(x["history"][4])
                else:
                    raw = fx.enc(x["history"][2])
                c.validate_run(raw)
                x["options"]["published_count"] = count + 1
                x["remote_overrides"][f"checkpoint-{count:03}.json"] = raw
                x["remote_overrides"]["run.json"] = raw
                with patch.object(
                    c, "validate_checkpoints", wraps=c.validate_checkpoints
                ) as validated:
                    with self.assertRaises(ValueError) as error:
                        c.collect_committed(handle)
                supplied = validated.call_args.args[0]
                self.assertEqual(supplied[:-1], cached)
                self.assertEqual(supplied[-1], raw)
                self.assertEqual(c.latest, last)
                results.append(
                    {
                        "kind": kind,
                        "cached_prefix_count": count,
                        "actual_validator_input_count": len(supplied),
                        "primary_validator_error": str(error.exception),
                    }
                )
        OBS["B15"] = results

    def test_B17_concurrent_collector_intrusion_and_actual_protected_publisher(self):
        with self.fixture() as x:
            c = x["c"]
            c.phase = "poll"
            handle = {"process": x["Process"]()}
            c.collect_committed(handle)
            for _ in range(130):
                c.call(["git", "-C", str(x["repo"]), "status", "--porcelain"])
            for _ in range(16):
                c.read("checkpoint-000.json", phase="checkpoint")
            self.assertEqual(self.phases(c)["poll"], 132)
            self.assertEqual(self.phases(c)["checkpoint"], 18)
            x["clock"].now = 600
            x["launches"].append({})
            entered = threading.Event()
            release = threading.Event()
            blocked = []

            def publisher_runner(argv, timeout):
                if not blocked and argv[0] == "git":
                    blocked.append(True)
                    entered.set()
                    self.assertTrue(release.wait(2))
                return x["runner"](argv, timeout)

            x["options"]["publisher_runner"] = publisher_runner
            with concurrent.futures.ThreadPoolExecutor(1) as pool:
                future = pool.submit(x["publication_at_600"])
                try:
                    self.assertTrue(entered.wait(2))
                    before = len(x["calls"])
                    denials = []
                    for phase in ("poll", "checkpoint"):
                        with self.assertRaises(x["ctl"].CollectionFailure) as error:
                            c.call(
                                ["git", "-C", str(x["repo"]), "status", "--porcelain"],
                                phase=phase,
                            )
                        denials.append(error.exception.receipt)
                    self.assertEqual(len(x["calls"]), before)
                finally:
                    release.set()
                future.result(timeout=3)
            self.assertTrue(x["publisher"][-1]["success"])
            self.assertEqual(x["publisher"][-1]["remote_count"], 18)
            self.assertEqual(self.phases(c)["publisher"], 46)
            self.assertEqual(self.phases(c)["identity"], 2)
            x["clock"].now = 1150
            c.phase = "final"
            c.collect_committed(handle, final=True)
            c.model_and_process("postrun")
            self.assertEqual(self.phases(c)["final"], 24)
            self.assertEqual(len(x["calls"]), 222)
            self.assertFalse((c.work / "publisher-commands").exists())
            OBS["B17"] = {
                "concurrent_intrusion_refusals": denials,
                "shared_phase_counts": dict(self.phases(c)),
                "actual_fake_dispatches": 222,
                "protected_publisher46_and_final24": True,
            }

    def test_B18_actual_publisher_serial_mismatch(self):
        with self.fixture(serial="synthetic-unowned-serial") as x:
            c = x["c"]
            c.phase = "poll"
            c.collect_committed({"process": x["Process"]()})
            x["clock"].now = 600
            x["launches"].append({})
            before = len(x["calls"])
            with self.assertRaises(x["ctl"].CollectionFailure) as error:
                x["publication_at_600"]()
            self.assertEqual(error.exception.receipt["reason"], "APPROVAL_OWNED_SERIAL")
            self.assertEqual(len(x["calls"]) - before, 2)
            self.assertFalse((c.work / "publisher-inputs").exists())
            self.assertFalse((c.work / "root-approval-confirmed.json").exists())
            self.assertTrue((c.work / "h2-publish-grant.consumed.json").exists())
            OBS["B18"] = {
                "refusal": error.exception.receipt,
                "only_identity_reads": 2,
                "remote_publication_calls": 0,
                "consumed": True,
            }
