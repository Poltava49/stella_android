"""Small author regressions for verified LLM publication reuse."""

from __future__ import annotations

import hashlib
from pathlib import Path
import tempfile
import unittest

from tools import prepare_llm_assets as assets


class LlmReuseAuthorTest(unittest.TestCase):
    def test_equal_owned_tree_preserves_destination_identity(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            destination = root / "destination"
            stage = root / "stage"
            for path in (destination, stage):
                path.mkdir()
                (path / assets.MARKER).write_text(assets.MARKER_CONTENT)
                (path / "empty").mkdir()
                (path / "file").write_bytes(b"complete")
            before = destination.stat().st_ino
            assets.publish(stage, destination)
            self.assertEqual(destination.stat().st_ino, before)
            self.assertTrue(stage.is_dir())
            self.assertFalse((root / "destination.previous").exists())

    def test_equal_verified_fixture_preserves_destination_identity(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source, destination = root / "source", root / "destination"
            for path in (source, destination):
                path.write_bytes(b"fixture")
            artifact = assets.Artifact(
                "fixture",
                "https://example.test/fixture",
                hashlib.sha256(b"fixture").hexdigest(),
                7,
            )
            before = destination.stat().st_ino
            assets.install_file(source, destination, artifact)
            self.assertEqual(destination.stat().st_ino, before)


if __name__ == "__main__":
    unittest.main()
