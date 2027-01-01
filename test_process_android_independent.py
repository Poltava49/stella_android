"""Independent accepted #39 Android policy migration tests; no device is used."""

from __future__ import annotations

import copy
import shutil
import tempfile
import unittest
from pathlib import Path
from typing import Any

import yaml

from tools.process.project import validate_project

ROOT = Path(__file__).resolve().parent
MARKERS = ("app/build.gradle.kts", "settings.gradle.kts", "gradlew")
ANDROID_FILES = "PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_prepare_asr_assets.py test_prepare_asr_fixture.py test_prepare_llm_assets.py test_prepare_tinyasr_assets.py test_verify_tinyasr_inputs_independent.py test_h2_budget_author.py test_h2_budget_independent.py tests/quality/h2_budget_independent"
PURE_FILES = "PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_h2_budget_author.py test_h2_budget_independent.py tests/quality/h2_budget_independent"
ANDROID_SOURCE = "checks,tools.process,tools.prepare_asr_assets,tools.prepare_asr_fixture,tools.prepare_llm_assets,tools.prepare_tinyasr_assets,tools.verify_tinyasr_inputs"


class AndroidMigrationIndependentTests(unittest.TestCase):
    def setUp(self) -> None:
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for name in ("agents", "docs", ".github"):
            shutil.copytree(ROOT / name, self.root / name)
        for name in ("AGENTS.md", "README.md", "Makefile", *MARKERS):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / name, target)
        self.make_path = self.root / "Makefile"
        self.workflow_path = self.root / ".github/workflows/check.yml"
        self.make = self.make_path.read_text()
        self.workflow: Any = yaml.safe_load(self.workflow_path.read_text())

    def reject(self, label: str) -> None:
        errors = validate_project(self.root)
        self.assertTrue(errors, label)
        self.assertEqual(errors, sorted(set(errors)))

    def write_workflow(self, obj: Any) -> None:
        self.workflow_path.write_text(yaml.safe_dump(obj))

    def pure(self) -> None:
        for name in MARKERS:
            (self.root / name).unlink(missing_ok=True)
        text = self.make.replace(ANDROID_FILES, PURE_FILES).replace(
            ANDROID_SOURCE, "checks,tools.process"
        )
        text = text[: text.index("\n.PHONY: android-check")]
        self.make_path.write_text(text)
        obj = copy.deepcopy(self.workflow)
        obj["jobs"] = {"check": obj["jobs"]["check"]}
        self.write_workflow(obj)

    def test_android_profile_accepts_full_union_and_is_nonmutating(self) -> None:
        before = {
            str(p.relative_to(self.root)): p.read_bytes()
            for p in self.root.rglob("*")
            if p.is_file()
        }
        self.assertEqual(validate_project(self.root), [])
        self.assertEqual(
            before,
            {
                str(p.relative_to(self.root)): p.read_bytes()
                for p in self.root.rglob("*")
                if p.is_file()
            },
        )

    def test_pure_profile_remains_supported(self) -> None:
        self.pure()
        self.assertEqual(validate_project(self.root), [])

    def test_each_remaining_marker_prevents_pure_downgrade(self) -> None:
        contents = {name: (ROOT / name).read_bytes() for name in MARKERS}
        for name in MARKERS:
            with self.subTest(marker=name):
                self.pure()
                path = self.root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(contents[name])
                self.reject(name)

    def test_android_targets_without_markers_cannot_fallback_to_pure(self) -> None:
        for target in ("android-check", "ui-check"):
            with self.subTest(target=target):
                self.pure()
                with self.make_path.open("a") as stream:
                    stream.write(f"\n.PHONY: {target}\n{target}:\n\ttrue\n")
                self.reject(target)

    def test_each_marker_must_be_regular_not_symlink_or_directory(self) -> None:
        for name in MARKERS:
            path = self.root / name
            raw = path.read_bytes()
            path.unlink()
            path.symlink_to(self.root / "README.md")
            self.reject(name + " symlink")
            path.unlink()
            path.mkdir()
            self.reject(name + " directory")
            path.rmdir()
            path.write_bytes(raw)

    def test_asset_scope_and_coverage_cannot_be_removed_or_extended(self) -> None:
        for old, new in (
            (" test_prepare_asr_assets.py", ""),
            (" test_prepare_llm_assets.py", ""),
            ("tools.prepare_asr_assets,", ""),
            (",tools.prepare_llm_assets", ""),
            ("tools test_process*.py", "tools"),
            (ANDROID_FILES, ANDROID_FILES + " untrusted.py"),
            (ANDROID_SOURCE, ANDROID_SOURCE + ",untrusted"),
        ):
            with self.subTest(change=(old, new)):
                self.assertIn(old, self.make)
                self.make_path.write_text(self.make.replace(old, new))
                self.reject(old)

    def test_android_and_ui_recipes_are_exact(self) -> None:
        for old, new in (
            (":core:jacocoTestCoverageVerification ", ""),
            (":app:lintDebug ", ""),
            (":app:assembleRelease", ":app:assembleDebug"),
            ("|| { cat ", "|| true # "),
            (":app:connectedDebugAndroidTest", ":app:assembleDebug"),
            ("adb pull /sdcard/Download/samantha-ui", "true #"),
            ("|| status=1", "|| true"),
            ("exit $$status", "exit 0"),
        ):
            with self.subTest(change=(old, new)):
                self.assertIn(old, self.make)
                self.make_path.write_text(self.make.replace(old, new))
                self.reject(old)

    def test_all_five_control_targets_are_phony(self) -> None:
        for target in ("setup", "check", "process-check", "android-check", "ui-check"):
            with self.subTest(target=target):
                lines = [
                    line.replace(" " + target, "")
                    if line.startswith(".PHONY:")
                    else line
                    for line in self.make.splitlines()
                ]
                self.make_path.write_text("\n".join(lines) + "\n")
                (self.root / target).touch()
                self.reject(target)

    def test_special_targets_and_prerequisites_cannot_ignore_failures(self) -> None:
        for extra in (
            "\n.IGNORE:\n",
            "\n.ONESHELL:\n",
            "\n.PHONY: .IGNORE\n",
            "\nsetup: .IGNORE\n",
            "\ninclude external.mk\n",
            "\nMAKE := true\n",
        ):
            self.make_path.write_text(self.make + extra)
            self.reject(extra)

    def test_all_three_jobs_are_required(self) -> None:
        for name in ("check", "android", "ui"):
            obj = copy.deepcopy(self.workflow)
            del obj["jobs"][name]
            self.write_workflow(obj)
            self.reject(name)

    def test_android_jobs_checkout_depth_zero_is_only_optional_extension(self) -> None:
        obj = copy.deepcopy(self.workflow)
        for name in ("android", "ui"):
            obj["jobs"][name]["steps"][0]["with"]["fetch-depth"] = 0
        self.write_workflow(obj)
        self.assertEqual(validate_project(self.root), [])
        for depth in (False, 1, "0"):
            mutant = copy.deepcopy(obj)
            mutant["jobs"]["android"]["steps"][0]["with"]["fetch-depth"] = depth
            self.write_workflow(mutant)
            self.reject(str(depth))

    def test_android_workflow_baseline_steps_cannot_be_dropped_or_mocked(self) -> None:
        for name in ("android", "ui"):
            for index in range(len(self.workflow["jobs"][name]["steps"])):
                with self.subTest(job=name, step=index):
                    obj = copy.deepcopy(self.workflow)
                    obj["jobs"][name]["steps"].pop(index)
                    self.write_workflow(obj)
                    self.reject(f"{name} missing {index}")
                    obj = copy.deepcopy(self.workflow)
                    obj["jobs"][name]["steps"][index] = {"run": "true"}
                    self.write_workflow(obj)
                    self.reject(f"{name} replaced {index}")

    def test_android_workflow_timeouts_permissions_and_bypass_fields(self) -> None:
        for name in ("android", "ui"):
            for field, value in (
                ("timeout-minutes", 99),
                ("permissions", {"contents": "write"}),
                ("if", "false"),
                ("continue-on-error", True),
                ("runs-on", "ubuntu-latest"),
            ):
                obj = copy.deepcopy(self.workflow)
                obj["jobs"][name][field] = value
                self.write_workflow(obj)
                self.reject(name + field)

    def test_emulator_qwen_and_artifact_inputs_are_exact(self) -> None:
        for index, step in enumerate(self.workflow["jobs"]["ui"]["steps"]):
            if "with" not in step:
                continue
            for key in step["with"]:
                obj = copy.deepcopy(self.workflow)
                obj["jobs"]["ui"]["steps"][index]["with"][key] = "invalid"
                self.write_workflow(obj)
                self.reject(f"ui step{index} input{key}")

    def test_unknown_profile_data_and_yaml_duplicates_refused(self) -> None:
        self.make_path.write_text(self.make + "\nPROFILE := pure\n")
        self.reject("unknown profile variable")
        self.make_path.write_text(self.make)
        self.workflow_path.write_text(
            self.workflow_path.read_text() + "\npermissions: {contents: write}\n"
        )
        self.reject("duplicate YAML")


if __name__ == "__main__":
    unittest.main()
