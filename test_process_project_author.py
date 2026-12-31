"""Author checks for the project policy; not independent acceptance tests."""

from __future__ import annotations

import contextlib
import io
import json
import shutil
import tempfile
import unittest
from pathlib import Path
from typing import Any

import yaml

from tools.process.project import main, validate_project

MAKE = """.PHONY: setup format check process-check
PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_h2_budget_author.py test_h2_budget_independent.py tests/quality/h2_budget_independent
setup:
\tuv sync --locked
format: setup
\t.venv/bin/ruff format $(PYTHON_FILES)
\t.venv/bin/python checks.py --format
process-check: setup
\t.venv/bin/python -m tools.process.project --repo .
\t.venv/bin/coverage run --branch --source=checks,tools.process -m unittest discover -v
check: setup
\t.venv/bin/ruff format --check $(PYTHON_FILES)
\t.venv/bin/ruff check $(PYTHON_FILES)
\t.venv/bin/mypy --strict $(PYTHON_FILES)
\t.venv/bin/python checks.py
\t$(MAKE) process-check
\t.venv/bin/coverage report -m --fail-under=70
\tgit diff --check HEAD
\tuv audit --locked
"""


class ProjectAuthorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        source = Path(__file__).parent
        for name in ("agents", "docs", ".github"):
            shutil.copytree(source / name, self.root / name)
        for path in source.glob("*.md"):
            shutil.copyfile(path, self.root / path.name)
        (self.root / "Makefile").write_text(MAKE)
        self.registry = self.root / "agents/tools.json"
        self.workflow = self.root / ".github/workflows/check.yml"

    def assert_path_error(self, path: str) -> None:
        errors = validate_project(self.root)
        self.assertTrue(any(error.startswith(path + ":") for error in errors), errors)
        self.assertEqual(errors, sorted(set(errors)))

    def test_valid_project_cli_nonmutating(self) -> None:
        before = {str(p): p.read_bytes() for p in self.root.rglob("*") if p.is_file()}
        self.assertEqual(validate_project(self.root), [])
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            self.assertEqual(main(["--repo", str(self.root)]), 0)
        self.assertEqual(output.getvalue(), '{"errors":[],"ok":true}\n')
        self.assertEqual(
            before,
            {str(p): p.read_bytes() for p in self.root.rglob("*") if p.is_file()},
        )

    def test_registry_closed_duplicates_and_order(self) -> None:
        original = self.registry.read_text()
        obj: Any = json.loads(original)
        obj["operations"].reverse()
        self.registry.write_text(json.dumps(obj))
        self.assertEqual(validate_project(self.root), [])
        obj["roles"]["developer"]["operations"].append("run_shell")
        self.registry.write_text(json.dumps(obj))
        self.assert_path_error("agents/tools.json")
        self.registry.write_text(
            original.replace(
                '"schema_version": 1', '"schema_version": 1, "schema_version": 1'
            )
        )
        self.assert_path_error("agents/tools.json")

    def test_make_comment_does_not_connect_and_no_dynamic_make(self) -> None:
        path = self.root / "Makefile"
        for mutant in (
            MAKE.replace("\t$(MAKE) process-check", "\t# $(MAKE) process-check"),
            MAKE + "\ninclude untrusted.mk\n",
            MAKE + "\nMAKE := true\n",
            MAKE.replace("check: setup", "check: setup \\\n other"),
        ):
            with self.subTest(mutant=mutant[-60:]):
                path.write_text(mutant)
                self.assert_path_error("Makefile")

    def test_make_requires_static_python_scope_and_accepts_higher_threshold(
        self,
    ) -> None:
        path = self.root / "Makefile"
        path.write_text(
            MAKE.replace(
                "PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_h2_budget_author.py test_h2_budget_independent.py tests/quality/h2_budget_independent\n",
                "",
            )
        )
        self.assert_path_error("Makefile")
        path.write_text(MAKE.replace("--fail-under=70", "--fail-under=75"))
        self.assertEqual(validate_project(self.root), [])

    def test_workflow_bypasses_and_type_confusion(self) -> None:
        original = self.workflow.read_text()
        for old, new in (
            ("run: make check", "run: make check || true"),
            ("fetch-depth: 0", "fetch-depth: false"),
            ("contents: read", "contents: write"),
            ("timeout-minutes: 5", "timeout-minutes: true"),
            ("run: make check", "run: true"),
        ):
            self.workflow.write_text(original.replace(old, new))
            self.assert_path_error(".github/workflows/check.yml")
        self.workflow.write_text(original + "\npermissions: {contents: write}\n")
        self.assert_path_error(".github/workflows/check.yml")

    def test_additional_android_job_pinned(self) -> None:
        data: Any = yaml.safe_load(self.workflow.read_text())
        data["jobs"]["android"] = {
            "runs-on": "ubuntu-24.04",
            "permissions": {"contents": "read"},
            "steps": [{"uses": "owner/action@" + "a" * 40}],
        }
        self.workflow.write_text(yaml.safe_dump(data))
        self.assertEqual(validate_project(self.root), [])
        data["jobs"]["android"]["steps"][0]["uses"] = "owner/action@main"
        self.workflow.write_text(yaml.safe_dump(data))
        self.assert_path_error(".github/workflows/check.yml")

    def test_markdown_missing_link_normalization_and_symlink(self) -> None:
        path = self.root / "agents/developer/TOOLS.md"
        original = path.read_text()
        path.write_text(original + "\n[bad](missing.md)\n")
        self.assert_path_error("agents/developer/TOOLS.md")
        path.write_text(original + "trailing  \n")
        self.assert_path_error("agents/developer/TOOLS.md")
        path.unlink()
        path.symlink_to(self.root / "README.md")
        self.assert_path_error("agents/developer/TOOLS.md")

    def test_cli_usage(self) -> None:
        for args in ([], ["--repo"], ["--repo", ".", "--extra"], ["--wrong", "."]):
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(main(args), 2)
