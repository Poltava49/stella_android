"""Boundary tests for ASR artifact preparation; no network or audio generation."""

from __future__ import annotations

import hashlib
import io
import json
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch
import urllib.request
import warnings
import zipfile

from tools import prepare_asr_assets as assets


class Response(io.BytesIO):
    url = "https://example.test/asset"


class PrepareAsrAssetsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)

    def tearDown(self) -> None:
        self.temporary.cleanup()

    def archive(self, entries: list[tuple[str | zipfile.ZipInfo, bytes]]) -> Path:
        path = self.root / "archive.zip"
        with zipfile.ZipFile(path, "w") as archive, warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            for name, value in entries:
                archive.writestr(name, value)
        return path

    def artifact(self, name: str, data: bytes) -> assets.Artifact:
        return assets.Artifact(
            name, "https://example.test/" + name, hashlib.sha256(data).hexdigest()
        )

    def test_digest_verify_and_bounded_stream_copy(self) -> None:
        path = self.root / "checked"
        path.write_bytes(b"abc")
        expected = hashlib.sha256(b"abc").hexdigest()
        self.assertEqual(expected, assets.digest(path))
        assets.verify(path, expected, 3)
        with self.assertRaises(ValueError):
            assets.verify(path, "0" * 64, 3)
        with self.assertRaises(ValueError):
            assets.verify(path, expected, 2)
        target = io.BytesIO()
        self.assertEqual(3, assets.copy_bounded(io.BytesIO(b"abc"), target, 3))
        self.assertEqual(b"abc", target.getvalue())
        with self.assertRaises(ValueError):
            assets.copy_bounded(io.BytesIO(b"abcd"), io.BytesIO(), 3)

    def test_download_checks_hash_before_publishing_and_reuses_checked_cache(
        self,
    ) -> None:
        artifact = self.artifact("model.zip", b"public model")
        cache = self.root / "cache"
        with patch.object(
            urllib.request, "urlopen", return_value=Response(b"public model")
        ) as opener:
            path = assets.download(artifact, cache)
            self.assertEqual(b"public model", path.read_bytes())
            self.assertEqual(path, assets.download(artifact, cache))
            opener.assert_called_once()
        path.write_bytes(b"corrupt")
        with patch.object(urllib.request, "urlopen") as opener:
            with self.assertRaises(ValueError):
                assets.download(artifact, cache)
            opener.assert_not_called()

    def test_download_failure_never_publishes_partial_cache(self) -> None:
        cache = self.root / "cache"
        artifact = self.artifact("model.zip", b"expected")
        with patch.object(urllib.request, "urlopen", return_value=Response(b"wrong")):
            with self.assertRaises(ValueError):
                assets.download(artifact, cache)
        self.assertEqual([], list(cache.iterdir()))
        with patch.object(
            urllib.request, "urlopen", side_effect=OSError("network unavailable")
        ):
            with self.assertRaises(OSError):
                assets.download(artifact, cache)
        self.assertEqual([], list(cache.iterdir()))
        with patch.object(assets, "MAX_DOWNLOAD_BYTES", 2):
            with patch.object(
                urllib.request, "urlopen", return_value=Response(b"long")
            ):
                with self.assertRaises(ValueError):
                    assets.download(artifact, cache)
        self.assertEqual([], list(cache.iterdir()))

    def test_non_https_and_unsafe_cache_names_and_redirects_are_rejected(self) -> None:
        cache = self.root / "cache"
        for artifact in [
            assets.Artifact("x", "http://example.test/x", "0" * 64),
            assets.Artifact("../x", "https://example.test/x", "0" * 64),
        ]:
            with self.assertRaises(ValueError):
                assets.download(artifact, cache)
        response = Response(b"expected")
        response.url = "http://example.test/x"
        with patch.object(urllib.request, "urlopen", return_value=response):
            with self.assertRaises(ValueError):
                assets.download(self.artifact("x", b"expected"), cache)
        self.assertEqual([], list(cache.iterdir()))

    def test_paths_reject_escape_absolute_alias_and_unexpected_roots(self) -> None:
        self.assertEqual("dir/file", assets.safe_member("model/dir/file", "model"))
        self.assertEqual("", assets.safe_member("model/", "model"))
        for name in [
            "/model/file",
            "model/../file",
            "model/./file",
            "model//file",
            "other/file",
            "model\\file",
            "C:/model/file",
            "model/file\0hidden",
            "",
        ]:
            with self.subTest(name=name), self.assertRaises(ValueError):
                assets.safe_member(name, "model")

    def test_valid_archive_has_deterministic_manifest(self) -> None:
        archive = self.archive(
            [("model/", b""), ("model/b", b"second"), ("model/dir/a", b"first")]
        )
        target = self.root / "unpacked"
        manifest = assets.extract_model(archive, target, "model")
        self.assertEqual(["b", "dir/a"], [entry["path"] for entry in manifest])
        self.assertEqual(b"first", (target / "dir/a").read_bytes())
        self.assertEqual(hashlib.sha256(b"first").hexdigest(), manifest[1]["sha256"])
        self.assertEqual(5, manifest[1]["size"])

    def test_symlink_duplicate_and_root_file_fail_before_extraction(self) -> None:
        symlink = zipfile.ZipInfo("model/link")
        symlink.create_system = 3
        symlink.external_attr = (stat.S_IFLNK | 0o777) << 16
        cases: list[list[tuple[str | zipfile.ZipInfo, bytes]]] = [
            [(symlink, b"../private")],
            [("model/a", b"a"), ("model/a", b"b")],
            [("model", b"root")],
        ]
        for index, entries in enumerate(cases):
            target = self.root / f"unpacked{index}"
            with self.assertRaises(ValueError):
                assets.extract_model(self.archive(entries), target, "model")
            self.assertFalse(target.exists())

    def test_archive_file_and_byte_limits_fail_without_partial_target(self) -> None:
        archive = self.archive([("model/a", b"abc"), ("model/b", b"def")])
        for index, (name, limit) in enumerate(
            [("MAX_FILES", 1), ("MAX_EXTRACT_BYTES", 5)]
        ):
            target = self.root / f"unpacked{index}"
            with patch.object(assets, name, limit), self.assertRaises(ValueError):
                assets.extract_model(archive, target, "model")
            self.assertFalse(target.exists())

    def test_publish_replaces_complete_directory_and_restores_on_rename_failure(
        self,
    ) -> None:
        destination = self.root / "output"
        destination.mkdir()
        (destination / "old").write_text("old")
        (destination / assets.MARKER).write_text(assets.MARKER_CONTENT)
        stage = self.root / "stage"
        stage.mkdir()
        (stage / "new").write_text("new")
        (stage / assets.MARKER).write_text(assets.MARKER_CONTENT)
        assets.publish(stage, destination)
        self.assertEqual(
            {"new", assets.MARKER}, {p.name for p in destination.iterdir()}
        )
        failed_stage = self.root / "failed-stage"
        failed_stage.mkdir()
        (failed_stage / assets.MARKER).write_text(assets.MARKER_CONTENT)
        original_rename = Path.rename

        def fail_stage_rename(path: Path, target: Path) -> Path:
            if path == failed_stage:
                raise OSError("Simulated publication failure")
            return original_rename(path, target)

        with (
            patch.object(Path, "rename", fail_stage_rename),
            self.assertRaises(OSError),
        ):
            assets.publish(failed_stage, destination)
        self.assertEqual("new", (destination / "new").read_text())
        destination.with_name("output.previous").mkdir()
        with self.assertRaises(ValueError):
            assets.publish(self.root / "missing", destination)

    def test_publish_accepts_empty_gradle_output_directory(self) -> None:
        destination = self.root / "gradle-output"
        destination.mkdir()
        stage = self.root / "stage"
        stage.mkdir()
        (stage / assets.MARKER).write_text(assets.MARKER_CONTENT)
        (stage / "asset").write_bytes(b"checked asset")
        assets.publish(stage, destination)
        self.assertEqual(b"checked asset", (destination / "asset").read_bytes())
        self.assertFalse(stage.exists())
        self.assertFalse(destination.with_name("gradle-output.previous").exists())

    def test_publish_refuses_symlink_even_when_target_is_empty(self) -> None:
        target = self.root / "empty"
        target.mkdir()
        destination = self.root / "linked-output"
        destination.symlink_to(target, target_is_directory=True)
        stage = self.root / "stage"
        stage.mkdir()
        (stage / assets.MARKER).write_text(assets.MARKER_CONTENT)
        with self.assertRaises(ValueError):
            assets.publish(stage, destination)
        self.assertTrue(destination.is_symlink())
        self.assertEqual([], list(target.iterdir()))
        target.rmdir()
        with self.assertRaises(ValueError):
            assets.publish(stage, destination)
        self.assertTrue(destination.is_symlink())

    def test_publish_refuses_an_existing_unowned_directory(self) -> None:
        destination = self.root / "unowned"
        destination.mkdir()
        (destination / "private").write_text("preserve")
        stage = self.root / "stage"
        stage.mkdir()
        (stage / ".samantha-asr-generated").write_text("samantha-asr-assets-v1\n")
        with self.assertRaises(ValueError):
            assets.publish(stage, destination)
        self.assertEqual("preserve", (destination / "private").read_text())

    def pinned_preparation_inputs(self, config: bytes) -> tuple[Path, Path, Path]:
        members = [("conf/mfcc.conf", config), ("am/model", b"public test weight")]
        members.extend((f"test/file-{i}", bytes([i])) for i in range(12))
        archive = self.archive(
            [("vosk-model-small-ru-0.22/" + name, data) for name, data in members]
        )
        wav = self.root / "fixture"
        wav.write_bytes(b"licensed fixture placeholder")
        notices = self.root / "notices"
        notices.mkdir()
        (notices / "notice.txt").write_bytes(b"unchanged upstream attribution")
        return archive, wav, notices

    def test_pinned_model_derives_only_mfcc_and_manifest_deterministically(
        self,
    ) -> None:
        stock = (
            b"--sample-frequency=16000\n--use-energy=false\n--num-mel-bins=40\n"
            b"--num-ceps=40\n--low-freq=20\n--high-freq=7600\n--allow-downsample=true\n"
        )
        self.assertEqual(
            "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4",
            hashlib.sha256(stock).hexdigest(),
        )
        archive, wav, notices = self.pinned_preparation_inputs(stock)
        archive_hash = assets.digest(archive)
        output, test_output = self.root / "main", self.root / "tests"
        snapshots = []
        for _ in range(2):
            with patch.object(assets, "download", side_effect=[archive, wav]):
                assets.prepare_assets(self.root / "cache", output, test_output, notices)
            self.assertEqual(
                stock + b"--dither=0\n",
                (output / "model-ru/conf/mfcc.conf").read_bytes(),
            )
            manifest_bytes = (output / "model-manifest.json").read_bytes()
            snapshots.append(manifest_bytes)
            manifest = json.loads(manifest_bytes)
            self.assertEqual({"version", "archiveSha256", "files"}, set(manifest))
            self.assertEqual(1, manifest["version"])
            self.assertEqual(assets.MODEL_SHA, manifest["archiveSha256"])
            self.assertEqual(14, len(manifest["files"]))
            with zipfile.ZipFile(archive) as source:
                for entry in manifest["files"]:
                    original = source.read("vosk-model-small-ru-0.22/" + entry["path"])
                    expected = (
                        original + b"--dither=0\n"
                        if entry["path"] == "conf/mfcc.conf"
                        else original
                    )
                    installed = (output / "model-ru" / entry["path"]).read_bytes()
                    self.assertEqual(expected, installed)
                    self.assertEqual(len(expected), entry["size"])
                    self.assertEqual(
                        hashlib.sha256(expected).hexdigest(), entry["sha256"]
                    )
            self.assertEqual(
                b"unchanged upstream attribution",
                (output / "third_party/notice.txt").read_bytes(),
            )
            self.assertEqual(
                wav.read_bytes(), (test_output / "asr-fixture.wav").read_bytes()
            )
            self.assertEqual(archive_hash, assets.digest(archive))
        self.assertEqual(snapshots[0], snapshots[1])

    def test_unexpected_pinned_mfcc_cannot_replace_previous_publication(self) -> None:
        archive, wav, notices = self.pinned_preparation_inputs(
            b"unexpected source configuration\n"
        )
        output, test_output = self.root / "main", self.root / "tests"
        for directory in (output, test_output):
            directory.mkdir()
            (directory / assets.MARKER).write_text(assets.MARKER_CONTENT)
            (directory / "previous").write_bytes(b"previous complete publication")
        with patch.object(assets, "download", side_effect=[archive, wav]):
            with self.assertRaisesRegex(ValueError, "MFCC"):
                assets.prepare_assets(self.root / "cache", output, test_output, notices)
        for directory in (output, test_output):
            self.assertEqual(
                b"previous complete publication", (directory / "previous").read_bytes()
            )
            self.assertEqual(
                {assets.MARKER, "previous"}, {item.name for item in directory.iterdir()}
            )

    def test_preparation_publishes_only_complete_model_fixture_and_notices(
        self,
    ) -> None:
        cache = self.root / "cache"
        cache.mkdir()
        archive = self.archive([("vosk-model-small-ru-0.22/am/model", b"public model")])
        model = self.artifact("model.zip", archive.read_bytes())
        (cache / model.name).write_bytes(archive.read_bytes())
        fixture = self.artifact("fixture", b"existing licensed fixture")
        (cache / fixture.name).write_bytes(b"existing licensed fixture")
        licenses = self.root / "licenses"
        licenses.mkdir()
        (licenses / "notice.txt").write_text("source notice")
        output = self.root / "generated/main"
        tests = self.root / "generated/tests"
        assets.prepare_assets(cache, output, tests, licenses, model, fixture)
        self.assertEqual(b"public model", (output / "model-ru/am/model").read_bytes())
        self.assertEqual(
            "source notice", (output / "third_party/notice.txt").read_text()
        )
        manifest = json.loads((output / "model-manifest.json").read_text())
        self.assertEqual(model.sha256, manifest["archiveSha256"])
        self.assertEqual(
            b"existing licensed fixture", (tests / "asr-fixture.wav").read_bytes()
        )
        (cache / fixture.name).write_bytes(b"corrupt fixture")
        with self.assertRaises(ValueError):
            assets.prepare_assets(cache, output, tests, licenses, model, fixture)
        self.assertEqual(b"public model", (output / "model-ru/am/model").read_bytes())
        self.assertEqual(
            b"existing licensed fixture", (tests / "asr-fixture.wav").read_bytes()
        )


if __name__ == "__main__":
    unittest.main()
