"""Offline boundary tests for pinned LLM assets; no model execution or network."""

from __future__ import annotations

import hashlib
import io
import os
from pathlib import Path
import tarfile
import tempfile
import unittest
import urllib.request
from unittest.mock import patch

from tools import prepare_llm_assets as assets


class Response(io.BytesIO):
    url = "https://example.test/asset"


class PrepareLlmAssetsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)

    def tearDown(self) -> None:
        self.temporary.cleanup()

    def artifact(self, name: str, data: bytes) -> assets.Artifact:
        return assets.Artifact(
            name,
            "https://example.test/asset",
            hashlib.sha256(data).hexdigest(),
            len(data),
        )

    def archive(self, entries: list[tuple[str | tarfile.TarInfo, bytes]]) -> Path:
        path = self.root / "archive.tar.gz"
        with tarfile.open(path, "w:gz") as archive:
            for name, data in entries:
                info = tarfile.TarInfo(name) if isinstance(name, str) else name
                info.size = len(data)
                archive.addfile(info, io.BytesIO(data))
        return path

    def test_pinned_metadata(self) -> None:
        self.assertEqual(assets.QWEN.size, 1282439264)
        self.assertEqual(assets.FIXTURE.size, 1185376)
        for artifact in (assets.QWEN, assets.FIXTURE, assets.RUNTIME):
            self.assertEqual(len(artifact.sha256), 64)
            self.assertTrue(artifact.url.startswith("https://"))

    def test_download_verified_cache_and_partial_cleanup(self) -> None:
        artifact = self.artifact("test.bin", b"complete")
        cache = self.root / "cache"
        with patch.object(
            urllib.request, "urlopen", return_value=Response(b"complete")
        ) as network:
            path = assets.download(artifact, cache)
            self.assertEqual(path.read_bytes(), b"complete")
            self.assertEqual(assets.download(artifact, cache), path)
            self.assertEqual(network.call_count, 1)
        path.write_bytes(b"corrupt")
        with self.assertRaises(ValueError):
            assets.download(artifact, cache)
        for data in (b"short", b"toolongcontent", b"different"):
            with (
                self.subTest(data=data),
                patch.object(urllib.request, "urlopen", return_value=Response(data)),
            ):
                with self.assertRaises(ValueError):
                    assets.download(artifact, self.root / "bad")
                self.assertEqual(list((self.root / "bad").iterdir()), [])

    def test_download_rejects_schemes_names_and_symlinks(self) -> None:
        for name, url in (
            ("../bad", "https://example.test"),
            ("ok", "http://example.test"),
            ("..", "https://example.test"),
        ):
            with self.subTest(name=name, url=url), self.assertRaises(ValueError):
                assets.download(
                    assets.Artifact(name, url, "0" * 64, 1), self.root / "cache"
                )
        response = Response(b"x")
        response.url = "http://example.test"
        with (
            patch.object(urllib.request, "urlopen", return_value=response),
            self.assertRaises(ValueError),
        ):
            assets.download(self.artifact("x", b"x"), self.root / "cache")
        link = self.root / "link"
        link.symlink_to(self.root, target_is_directory=True)
        with self.assertRaises(ValueError):
            assets.download(self.artifact("x", b"x"), link)
        (self.root / "cache/x").symlink_to(self.root / "missing")
        with self.assertRaises(ValueError):
            assets.download(self.artifact("x", b"x"), self.root / "cache")

    def test_copy_bounded_empty_exact_overflow(self) -> None:
        for data, maximum, expected in ((b"", 0, 0), (b"xx", 2, 2)):
            output = io.BytesIO()
            self.assertEqual(
                assets.copy_bounded(io.BytesIO(data), output, maximum), expected
            )
            self.assertEqual(output.getvalue(), data)
        with self.assertRaises(ValueError):
            assets.copy_bounded(io.BytesIO(b"xxx"), io.BytesIO(), 2)

    def test_safe_paths(self) -> None:
        self.assertEqual(assets.safe_member("root/dir/file", "root"), "dir/file")
        self.assertEqual(assets.safe_member("root/", "root"), "")
        for name in (
            "",
            "/root/a",
            "root/../escape",
            "root//a",
            "root/./a",
            "other/a",
            "root/a\\b",
            "root/a:b",
            "root/a\0",
        ):
            with self.subTest(name=name), self.assertRaises(ValueError):
                assets.safe_member(name, "root")

    def test_extract_files_and_limits(self) -> None:
        archive = self.archive([("root/a/file", b"content")])
        target = self.root / "out"
        assets.extract_source(archive, target, "root")
        self.assertEqual((target / "a/file").read_bytes(), b"content")
        with self.assertRaises(ValueError):
            assets.extract_source(archive, target, "root")
        for bound, limit in (("MAX_FILES", 0), ("MAX_EXTRACT_BYTES", 2)):
            with patch.object(assets, bound, limit), self.assertRaises(ValueError):
                assets.extract_source(archive, self.root / "new", "root")
            self.assertFalse((self.root / "new").exists())

    def test_extract_rejects_special_duplicate_root_file(self) -> None:
        link = tarfile.TarInfo("root/link")
        link.type = tarfile.SYMTYPE
        link.linkname = "/outside"
        directory = tarfile.TarInfo("root/")
        directory.type = tarfile.DIRTYPE
        cases: list[list[tuple[str | tarfile.TarInfo, bytes]]] = [
            [(link, b"")],
            [("root/a", b"1"), ("root/a", b"2")],
            [("root", b"bad")],
        ]
        for entries in cases:
            archive = self.archive(entries)
            with self.assertRaises(ValueError):
                assets.extract_source(archive, self.root / "bad", "root")
            self.assertFalse((self.root / "bad").exists())
        archive = self.archive([(directory, b""), ("root/a", b"ok")])
        assets.extract_source(archive, self.root / "good", "root")

    def marked(self, name: str, data: str = "new") -> Path:
        directory = self.root / name
        directory.mkdir()
        (directory / assets.MARKER).write_text(assets.MARKER_CONTENT)
        (directory / "data").write_text(data)
        return directory

    def test_publish_owned_and_refuse_foreign(self) -> None:
        old = self.marked("destination", "old")
        stage = self.marked("stage")
        assets.publish(stage, old)
        self.assertEqual((old / "data").read_text(), "new")
        self.assertFalse(stage.exists())
        foreign = self.root / "foreign"
        foreign.mkdir()
        with self.assertRaises(ValueError):
            assets.publish(self.marked("stage2"), foreign)
        with self.assertRaises(ValueError):
            assets.publish(foreign, self.root / "missing")
        (self.root / "destination.previous").mkdir()
        with self.assertRaises(ValueError):
            assets.publish(self.marked("stage3"), old)

    def test_publish_rolls_back(self) -> None:
        old = self.marked("destination", "old")
        stage = self.marked("stage")
        original = Path.rename

        def rename(path: Path, target: Path) -> Path:
            if path == stage:
                raise OSError("publication failed")
            return original(path, target)

        with patch.object(Path, "rename", rename), self.assertRaises(OSError):
            assets.publish(stage, old)
        self.assertEqual((old / "data").read_text(), "old")

    def test_install_file_atomic_and_symlink(self) -> None:
        source = self.root / "source"
        source.write_bytes(b"gguf")
        artifact = self.artifact("fixture.gguf", b"gguf")
        output = self.root / "tests/tiny.gguf"
        assets.install_file(source, output, artifact)
        self.assertEqual(output.read_bytes(), b"gguf")
        assets.install_file(source, source, artifact)
        output.unlink()
        output.symlink_to(source)
        with self.assertRaises(ValueError):
            assets.install_file(source, output, artifact)

    def test_prepare_source_and_tiny_only(self) -> None:
        prefix = f"llama.cpp-{assets.RUNTIME_REVISION}"
        source = self.archive(
            [(f"{prefix}/include/llama.h", b"header"), (f"{prefix}/LICENSE", b"MIT")]
        )
        tiny = self.root / "tiny.gguf"
        tiny.write_bytes(b"test weights")
        with patch.object(assets, "download", side_effect=[source, tiny]):
            assets.prepare_assets(
                self.root / "cache",
                self.root / "source",
                self.root / "tests",
                fixture=self.artifact("tiny", tiny.read_bytes()),
            )
        self.assertTrue(assets.owned_directory(self.root / "source"))
        self.assertEqual(
            (self.root / "tests/stories260K.gguf").read_bytes(), tiny.read_bytes()
        )
        self.assertFalse((self.root / "tests" / assets.QWEN.name).exists())
        bad = self.archive([(f"{prefix}/other", b"bad")])
        with (
            patch.object(assets, "download", side_effect=[bad, tiny]),
            self.assertRaises(ValueError),
        ):
            assets.prepare_assets(
                self.root / "cache", self.root / "bad-source", self.root / "tests"
            )

    def test_qwen_requires_ci_and_non_android_output(self) -> None:
        with patch.dict(os.environ, {}, clear=True), self.assertRaises(ValueError):
            assets.validate_qwen_output(self.root / "qwen.gguf", self.root)
        with patch.dict(os.environ, {"CI": "true"}):
            assets.validate_qwen_output(self.root / "cache/qwen.gguf", self.root)
            with self.assertRaises(ValueError):
                assets.validate_qwen_output(
                    self.root / "app/build/qwen.gguf", self.root
                )


if __name__ == "__main__":
    unittest.main()
