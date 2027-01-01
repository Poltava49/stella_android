"""Author fixtures for the WAV-only publisher. No real HTTP or native code."""

from __future__ import annotations

import hashlib
import io
import json
import multiprocessing
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
import urllib.request

from tools import prepare_asr_fixture as fixture


class Response(io.BytesIO):
    url = "https://example.test/fixture"


class PrepareAsrFixtureTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.payload = b"fixed licensed WAV substitute"
        self.sha = hashlib.sha256(self.payload).hexdigest()
        self.sha_patch = patch.object(fixture, "FIXTURE_SHA", self.sha)
        self.sha_patch.start()
        self.addCleanup(self.sha_patch.stop)

    def cached(self) -> Path:
        cache = self.root / "cache"
        cache.mkdir()
        (cache / "asr-fixture.wav").write_bytes(self.payload)
        return cache

    def test_verified_cache_hit_never_creates_worker(self) -> None:
        cache = self.cached()
        with patch.object(multiprocessing, "get_context") as context:
            self.assertEqual(cache / "asr-fixture.wav", fixture.fixture(cache))
        context.assert_not_called()

    def test_corrupt_or_symlink_cache_fails_without_get(self) -> None:
        cache = self.cached()
        path = cache / "asr-fixture.wav"
        path.write_bytes(b"corrupt")
        with patch.object(multiprocessing, "get_context") as context:
            with self.assertRaises(ValueError):
                fixture.fixture(cache)
            path.unlink()
            path.symlink_to(self.root / "absent")
            with self.assertRaises(ValueError):
                fixture.fixture(cache)
        context.assert_not_called()
        linked = self.root / "linked"
        linked.symlink_to(cache, target_is_directory=True)
        with self.assertRaises(ValueError):
            fixture.fixture(linked)

    def test_fixed_wav_and_provenance_only_are_published(self) -> None:
        cache = self.cached()
        output = self.root / "assets"
        fixture.prepare(cache, output)
        self.assertEqual(fixture.FILES, {p.name for p in output.iterdir()})
        self.assertEqual(self.payload, (output / "asr-fixture.wav").read_bytes())
        manifest = json.loads((output / "asr-fixture.json").read_text())
        self.assertEqual(self.sha, manifest["sha256"])
        self.assertEqual(fixture.FIXTURE_URL, manifest["url"])
        self.assertEqual("Apache-2.0", manifest["license"])
        fixture.prepare(cache, output)
        self.assertFalse(output.with_name("assets.previous").exists())

    def test_unowned_symlink_and_previous_outputs_are_preserved(self) -> None:
        cache = self.cached()
        output = self.root / "assets"
        output.mkdir()
        (output / "private").write_bytes(b"preserve")
        with self.assertRaises(ValueError):
            fixture.prepare(cache, output)
        self.assertEqual(b"preserve", (output / "private").read_bytes())
        linked = self.root / "linked"
        linked.symlink_to(output, target_is_directory=True)
        with self.assertRaises(ValueError):
            fixture.prepare(cache, linked)
        output.with_name("assets.previous").mkdir()
        with self.assertRaises(ValueError):
            fixture.prepare(cache, output)

    def test_rename_failure_restores_old_owned_output(self) -> None:
        cache = self.cached()
        output = self.root / "assets"
        fixture.prepare(cache, output)
        rename = Path.rename

        def fail_stage(path: Path, target: Path) -> Path:
            if path.name == "assets" and path.parent.name.startswith(".asr-fixture-"):
                raise OSError("fixture rename failure")
            return rename(path, target)

        with patch.object(Path, "rename", fail_stage), self.assertRaises(OSError):
            fixture.prepare(cache, output)
        self.assertEqual(self.payload, (output / "asr-fixture.wav").read_bytes())
        self.assertFalse(output.with_name("assets.previous").exists())

    def test_worker_accepts_only_bounded_hashed_https_payload(self) -> None:
        for index, (data, url, maximum, success) in enumerate(
            [
                (self.payload, "https://example.test/fixture", 1024, True),
                (b"wrong", "https://example.test/fixture", 1024, False),
                (self.payload, "http://example.test/fixture", 1024, False),
                (self.payload, "https://example.test/fixture", 1, False),
            ]
        ):
            response = Response(data)
            response.url = url
            target = self.root / f"payload{index}"
            with (
                self.subTest(index=index),
                patch.object(urllib.request, "urlopen", return_value=response),
                patch.object(fixture, "MAX_BYTES", maximum),
            ):
                if success:
                    fixture.fetch_worker(str(target))
                    self.assertEqual(self.payload, target.read_bytes())
                else:
                    with self.assertRaises(SystemExit):
                        fixture.fetch_worker(str(target))

    def test_timeout_stops_worker_and_never_publishes(self) -> None:
        worker = Mock()
        worker.is_alive.side_effect = [True, True, False]
        context = Mock()
        context.Process.return_value = worker
        cache = self.root / "cache"
        with (
            patch.object(multiprocessing, "get_context", return_value=context),
            self.assertRaises(TimeoutError),
        ):
            fixture.fixture(cache)
        worker.terminate.assert_called_once()
        worker.kill.assert_called_once()
        self.assertEqual([], list(cache.iterdir()))

    def test_unknown_worker_cleanup_retains_owned_staging(self) -> None:
        worker = Mock()
        worker.is_alive.return_value = True
        context = Mock()
        context.Process.return_value = worker
        cache = self.root / "cache"
        with (
            patch.object(multiprocessing, "get_context", return_value=context),
            self.assertRaises(RuntimeError),
        ):
            fixture.fixture(cache)
        self.assertEqual(1, len(list(cache.iterdir())))
        self.assertFalse((cache / "asr-fixture.wav").exists())

    def test_failed_worker_never_publishes(self) -> None:
        worker = Mock(exitcode=1)
        worker.is_alive.return_value = False
        context = Mock()
        context.Process.return_value = worker
        cache = self.root / "cache"
        with (
            patch.object(multiprocessing, "get_context", return_value=context),
            self.assertRaises(ValueError),
        ):
            fixture.fixture(cache)
        self.assertEqual([], list(cache.iterdir()))


if __name__ == "__main__":
    unittest.main()
