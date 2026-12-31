"""Author regressions for the two structural project profiles."""

from __future__ import annotations

import copy
import shutil
import tempfile
import unittest
from pathlib import Path
from typing import Any

import yaml

from test_process_project_author import MAKE
from tools.process.project import validate_project

ROOT = Path(__file__).parent


class AndroidPolicyAuthorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for name in ("agents", "docs", ".github"):
            shutil.copytree(ROOT / name, self.root / name)
        for source in ROOT.glob("*.md"):
            shutil.copyfile(source, self.root / source.name)
        for name in (
            "Makefile",
            "app/build.gradle.kts",
            "settings.gradle.kts",
            "gradlew",
        ):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)
        self.make = self.root / "Makefile"
        self.workflow = self.root / ".github/workflows/check.yml"
        self.assertEqual(validate_project(self.root), [])

    def test_android_profile_positive_and_optional_checkout_depth(self) -> None:
        obj: Any = yaml.safe_load(self.workflow.read_text())
        for name in ("android", "ui"):
            obj["jobs"][name]["steps"][0]["with"]["fetch-depth"] = 0
        self.workflow.write_text(yaml.safe_dump(obj))
        self.assertEqual(validate_project(self.root), [])
        obj["jobs"]["android"]["steps"][0]["with"]["fetch-depth"] = False
        self.workflow.write_text(yaml.safe_dump(obj))
        self.assertTrue(validate_project(self.root))

    def test_partial_layout_never_falls_back(self) -> None:
        for name in ("app/build.gradle.kts", "settings.gradle.kts", "gradlew"):
            path = self.root / name
            data = path.read_bytes()
            path.unlink()
            self.assertTrue(validate_project(self.root), name)
            path.write_bytes(data)

    def test_symlink_marker_rejected(self) -> None:
        marker = self.root / "gradlew"
        marker.unlink()
        marker.symlink_to(self.root / "README.md")
        self.assertTrue(validate_project(self.root))

    def test_pure_profile_preserved_but_cannot_replace_android(self) -> None:
        self.make.write_text(MAKE)
        self.assertTrue(validate_project(self.root))
        for name in ("app/build.gradle.kts", "settings.gradle.kts", "gradlew"):
            (self.root / name).unlink()
        obj: Any = yaml.safe_load(self.workflow.read_text())
        del obj["jobs"]["check"]["if"]
        self.workflow.write_text(yaml.safe_dump(obj))
        self.assertEqual(validate_project(self.root), [])

    def test_make_required_commands_and_phony(self) -> None:
        initial = self.make.read_text()
        for old, new in (
            ("test_prepare_llm_assets.py", ""),
            (
                "--source=checks,tools.process,tools.prepare_asr_assets,tools.prepare_llm_assets",
                "--source=checks,tools.process",
            ),
            (":app:assembleRelease", ""),
            ("adb pull", "true # adb pull"),
            (".PHONY: ui-check", "# .PHONY: ui-check"),
            (".PHONY: android-check", "# .PHONY: android-check"),
            ("ruff format $(PYTHON_FILES)", "true"),
            ("$(MAKE) process-check", "# $(MAKE) process-check"),
        ):
            with self.subTest(old=old):
                self.assertIn(old, initial)
                self.make.write_text(initial.replace(old, new))
                self.assertTrue(validate_project(self.root))

    def test_unknown_make_targets_dependencies_and_directives(self) -> None:
        initial = self.make.read_text()
        for suffix in (
            "\ninclude other.mk\n",
            "\n.IGNORE: check\n",
            "\nother:\n\ttrue\n",
            "\nMAKE := true\n",
        ):
            self.make.write_text(initial + suffix)
            self.assertTrue(validate_project(self.root))
        self.make.write_text(initial.replace("check: setup", "check: setup other"))
        self.assertTrue(validate_project(self.root))

    def test_android_workflow_is_exact_and_typed(self) -> None:
        original: Any = yaml.safe_load(self.workflow.read_text())
        for name in ("android", "ui"):
            for change in ("missing", "skip", "timeout", "type", "command", "extra"):
                with self.subTest(name=name, change=change):
                    obj = copy.deepcopy(original)
                    job = obj["jobs"][name]
                    if change == "missing":
                        del obj["jobs"][name]
                    elif change == "skip":
                        job["if"] = False
                    elif change == "timeout":
                        job["timeout-minutes"] += 1
                    elif change == "type":
                        job["steps"][0]["with"]["persist-credentials"] = 0
                    elif change == "command":
                        job["steps"][1]["run"] = "true"
                    else:
                        obj["jobs"]["extra"] = {"steps": []}
                    self.workflow.write_text(yaml.safe_dump(obj))
                    self.assertTrue(validate_project(self.root))
