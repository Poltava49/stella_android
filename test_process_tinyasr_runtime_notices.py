"""Author source tests for the exact official Rust runtime notice inventory."""

from __future__ import annotations

import copy
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from tools import verify_tinyasr_inputs as subject

ROOT = Path(__file__).absolute().parent
NOTICES = ROOT / "licenses" / "tinyasr"


class RustRuntimeNoticesAuthorTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.notices = Path(self.temporary.name).resolve() / "notices"
        self.notices.mkdir()
        shutil.copytree(NOTICES / "rust-1.99.1", self.notices / "rust-1.99.1")
        self.provenance = json.loads((NOTICES / "provenance.json").read_text())

    def test_exact_official_inventory_is_preserved(self) -> None:
        rows = subject.runtime_notices(self.notices, self.provenance)
        self.assertEqual(rows, self.provenance["rust_runtime"]["notice_files"])
        self.assertEqual(4, len(rows))
        self.assertEqual(1511827, sum(row["bytes"] for row in rows))

    def test_changed_size_or_same_size_hash_is_rejected(self) -> None:
        path = self.notices / "rust-1.99.1" / "LICENSE-MIT"
        original = path.read_bytes()
        for changed in (original + b"x", b"x" + original[1:]):
            with self.subTest(length=len(changed)):
                path.write_bytes(changed)
                with self.assertRaises(ValueError):
                    subject.runtime_notices(self.notices, self.provenance)
        path.write_bytes(original)

    def test_missing_extra_or_symbolic_notice_is_rejected(self) -> None:
        path = self.notices / "rust-1.99.1" / "COPYRIGHT"
        original = path.read_bytes()
        path.unlink()
        with self.assertRaises(ValueError):
            subject.runtime_notices(self.notices, self.provenance)
        path.symlink_to(NOTICES / "rust-1.99.1" / "COPYRIGHT")
        with self.assertRaises(ValueError):
            subject.runtime_notices(self.notices, self.provenance)
        path.unlink()
        path.write_bytes(original)
        (path.parent / "unexpected.txt").write_text("extra")
        with self.assertRaises(ValueError):
            subject.runtime_notices(self.notices, self.provenance)

    def test_inventory_extension_and_repin_do_not_authorize_other_text(self) -> None:
        changed = copy.deepcopy(self.provenance)
        changed["rust_runtime"]["notice_files"][0]["sha256"] = "0" * 64
        with self.assertRaises(ValueError):
            subject.runtime_notices(self.notices, changed)
        changed = copy.deepcopy(self.provenance)
        changed["rust_runtime"]["notice_files"].append({"path": "other.txt"})
        with self.assertRaises(ValueError):
            subject.runtime_notices(self.notices, changed)


if __name__ == "__main__":
    unittest.main()
