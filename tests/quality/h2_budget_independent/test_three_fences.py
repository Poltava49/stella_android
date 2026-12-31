"""Three independent actual code counterexamples on immutable21c58; fake IO/time."""

from typing import Any
import copy
import importlib.util
import pathlib
import shutil
import sys
import unittest
import tempfile
from unittest.mock import patch

ROOT: Any = pathlib.Path(__file__).resolve().parent
TARGET: Any = ROOT.parents[2] / "tools/quality"
spec: Any = importlib.util.spec_from_file_location(
    "fixture107", ROOT / "green_fixture.py"
)
fx: Any = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = fx
spec.loader.exec_module(fx)
OBS: Any = {}


class Suite(unittest.TestCase):
    def setUp(self) -> None:
        self._temp: Any = tempfile.TemporaryDirectory(prefix="h2-fences-")
        self.addCleanup(self._temp.cleanup)
        self.path: Any = pathlib.Path(self._temp.name).resolve()

    def test_late_dispatch_is_refused_before_launcher(self) -> None:
        with fx.fixture(TARGET, self.path / "late") as x:
            x["clock"].publisher_due = None
            original: Any = x["ctl"]._save

            def save(path: Any, obj: Any) -> Any:
                original(path, obj)
                if path.name == "invocation.intent.json":
                    x["clock"].advance(1201)

            with patch.object(x["ctl"], "_save", save):
                result: Any = x["c"].run()
            OBS["late"] = {
                "launches": x["launches"],
                "result": result,
                "virtual_time": x["clock"].now,
            }
            self.assertEqual([], x["launches"], "forbidden launch after original1200")

    def test_full_PREPARING_cannot_lose_known_pin(self) -> None:
        with fx.fixture(TARGET, self.path / "nullable") as x:
            c: Any = x["c"]
            c.phase = "poll"
            h: Any = {"process": x["Process"]()}
            c.collect_committed(h)
            changed: Any = copy.deepcopy(x["initial"])
            changed["pins"]["app_apk_sha256"] = None
            x["remote_overrides"]["checkpoint-002.json"] = fx.enc(changed)
            x["remote_overrides"]["run.json"] = fx.enc(changed)
            c.validate_checkpoints(
                [fx.enc(x["history"][0]), fx.enc(x["history"][1]), fx.enc(changed)]
            )
            error: Any = None
            try:
                c.collect_committed(h)
            except x["ctl"].CollectionFailure as e:
                error = e.receipt
            OBS["nullable"] = {
                "refusal": error,
                "latest_app_pin": c.latest["pins"]["app_apk_sha256"],
                "saved_checkpoints": sorted(c.saved),
            }
            self.assertIsNotNone(
                error, "collector accepted previously known app pin becoming None"
            )

    def test_loaded_dependency_digest_must_be_checked(self) -> None:
        with fx.fixture(TARGET, self.path / "dependency") as x:
            mirror: Any = x["evidence"] / "tool-source-mirror"
            mirror.mkdir()
            for name in (
                "h2_control.py",
                "h2_collector.py",
                "h2_publish.py",
                "h2_budget.py",
            ):
                shutil.copyfile(TARGET / name, mirror / name)
            budget: Any = mirror / "h2_budget.py"
            budget.write_bytes(
                budget.read_bytes().replace(b'"publisher": 46', b'"publisher": 1')
            )
            error: Any = None
            with (
                patch.object(x["col"], "__file__", str(mirror / "h2_collector.py")),
                patch.object(x["col"].h2_budget, "__file__", str(budget)),
            ):
                try:
                    x["col"].load_packet(
                        pathlib.Path(x["packet_entry"]["path"]),
                        x["packet_entry"]["sha256"],
                    )
                except x["ctl"].CollectionFailure as e:
                    error = e.receipt
            OBS["dependency"] = {
                "refusal": error,
                "original_budget_sha256": fx.sha(
                    (TARGET / "h2_budget.py").read_bytes()
                ),
                "changed_budget_sha256": fx.sha(budget.read_bytes()),
                "note": "changed dependency file in observed helper source directory is accepted by unmodified old load_packet; no changed dependency code executed",
            }
            self.assertIsNotNone(
                error, "packet accepted unpinned changed executable dependency file"
            )
