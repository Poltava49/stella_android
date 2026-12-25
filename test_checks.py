import shutil
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from checks import format_docs, validate


class DocumentationTests(unittest.TestCase):
    def setUp(self) -> None:
        source = Path(__file__).resolve().parent
        self.root = Path(self.enterContext(TemporaryDirectory()))
        for name in ("AGENTS.md", "README.md"):
            shutil.copyfile(source / name, self.root / name)
        for name in ("docs", ".github", "agents"):
            shutil.copytree(source / name, self.root / name)

    def assert_rejected(self, target: Path) -> None:
        errors = validate(self.root)
        self.assertTrue(any(target.name in error for error in errors), errors)

    def test_clean_copy(self) -> None:
        self.assertEqual(validate(self.root), [])

    def test_missing_issue_template(self) -> None:
        template = self.root / ".github/ISSUE_TEMPLATE/task.md"
        template.unlink()
        self.assert_rejected(template)

    def test_broken_local_link(self) -> None:
        readme = self.root / "README.md"
        with readme.open("a", encoding="utf-8") as stream:
            stream.write("\n[Missing page](docs/missing-page.md)\n")
        self.assert_rejected(readme)

    def test_trailing_space_is_rejected_and_repaired(self) -> None:
        readme = self.root / "README.md"
        original = readme.read_bytes()
        readme.write_bytes(original.replace(b"\n", b" \n", 1))
        self.assert_rejected(readme)
        format_docs(self.root)
        self.assertEqual(readme.read_bytes(), original)
        self.assertEqual(validate(self.root), [])

    def test_replaced_ci_command(self) -> None:
        workflow = self.root / ".github/workflows/check.yml"
        original = workflow.read_text(encoding="utf-8")
        self.assertIn("run: make check", original)
        workflow.write_text(
            original.replace("run: make check", "run: true"), encoding="utf-8"
        )
        self.assert_rejected(workflow)
