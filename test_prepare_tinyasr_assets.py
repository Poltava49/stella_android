"""Independent TA05/P15-P18 fixtures; toy success never weakens official CLI pins."""

import gzip
import hashlib
import json
from pathlib import Path
import os
import shutil
import tempfile
from types import SimpleNamespace
from typing import TypedDict
import unittest
from unittest import mock

from tools import prepare_tinyasr_assets as assets


# Mutable negative-wire fixtures retain explicit JSON scalar types. They are
# intentionally not production FileEntry objects: several cases replace types.
JsonScalar = str | int | float | bool | None
RawEntry = dict[str, JsonScalar]


class FixtureManifest(TypedDict):
    version: int
    engineRevision: str
    apiVersion: int
    repositoryRevision: str
    files: list[RawEntry]


class TinyAsrAssetsIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        temp = tempfile.TemporaryDirectory(prefix="tinyasr-independent-")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()

    def manifest(self) -> FixtureManifest:
        return {
            "version": 1,
            "engineRevision": "c2e03f26442ab2e4b9e14c3919a85eede2f86d84",
            "apiVersion": 10,
            "repositoryRevision": "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239",
            "files": [
                {
                    "role": "ASR",
                    "path": "asr.tzf",
                    "compressedBytes": 33400935,
                    "compressedSha256": "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
                    "bytes": 17,
                    "sha256": "a" * 64,
                },
                {
                    "role": "VAD",
                    "path": "vad.onnx",
                    "compressedBytes": 1936861,
                    "compressedSha256": "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
                    "bytes": 19,
                    "sha256": "b" * 64,
                },
            ],
        }

    def toy(
        self, payload: bytes = b"independent payload", compressed: bytes | None = None
    ) -> tuple[Path, RawEntry]:
        wire = gzip.compress(payload, mtime=0) if compressed is None else compressed
        source = self.root / "input.gz"
        source.write_bytes(wire)
        return source, {
            "role": "ASR",
            "path": "asr.tzf",
            "compressedBytes": len(wire),
            "compressedSha256": hashlib.sha256(wire).hexdigest(),
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest(),
        }

    def owned(self, name: str, label: bytes) -> Path:
        directory = self.root / name
        directory.mkdir()
        for filename in ("asr.tzf", "vad.onnx", "manifest.json", "ready.json"):
            (directory / filename).write_bytes(label + b":" + filename.encode())
        (directory / ".tinyasr-owned-v1").write_bytes(b"samantha-tinyasr-assets-v1\n")
        return directory

    def contents(self, directory: Path) -> dict[str, bytes]:
        return {p.name: p.read_bytes() for p in directory.iterdir()}

    def test_exact_official_closed_manifest_without_asset_acquisition(self) -> None:
        value = self.manifest()
        self.assertEqual(value, assets.validate_manifest(value))
        path = self.root / "manifest.json"
        path.write_text(json.dumps(value), encoding="utf-8")
        self.assertEqual(value, assets.load_manifest(path))

    def test_versions_revisions_closed_fields_and_exact_pair(self) -> None:
        for key, value in (
            ("version", True),
            ("version", 2),
            ("apiVersion", 9),
            ("engineRevision", "0" * 40),
            ("repositoryRevision", "0" * 40),
            ("files", []),
            ("files", None),
            ("extra", False),
        ):
            invalid: dict[str, object] = dict(self.manifest())
            invalid[key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                assets.validate_manifest(invalid)
        for key in self.manifest():
            missing: dict[str, object] = dict(self.manifest())
            del missing[key]
            with self.subTest(missing=key), self.assertRaises(ValueError):
                assets.validate_manifest(missing)
        for files in (
            [self.manifest()["files"][0]] * 2,
            self.manifest()["files"] + [self.manifest()["files"][0]],
        ):
            manifest = self.manifest()
            manifest["files"] = files
            with self.assertRaises(ValueError):
                assets.validate_manifest(manifest)

    def test_official_compressed_pins_reject_substitution_and_toy_full_pipeline(
        self,
    ) -> None:
        for index in (0, 1):
            for key, value in (("compressedBytes", 23), ("compressedSha256", "0" * 64)):
                manifest = self.manifest()
                manifest["files"][index][key] = value
                with self.subTest(index=index, key=key), self.assertRaises(ValueError):
                    assets.validate_manifest(manifest)
        source, entry = self.toy()
        manifest = self.manifest()
        manifest["files"][0] = entry
        manifest_file = self.root / "toy-manifest.json"
        manifest_file.write_text(json.dumps(manifest), encoding="utf-8")
        with self.assertRaises(ValueError):
            assets.prepare_assets(manifest_file, source, source, self.root / "output")
        self.assertFalse((self.root / "output").exists())
        self.assertEqual([], list(self.root.glob(".tinyasr-stage-*")))

    def test_payload_layout_counts_hashes_and_role_limits(self) -> None:
        for key, value in (
            ("role", "OTHER"),
            ("path", "../asr.tzf"),
            ("path", "/asr.tzf"),
            ("path", "sub/asr.tzf"),
            ("bytes", -1),
            ("bytes", True),
            ("bytes", 1.5),
            ("bytes", 1 << 63),
            ("bytes", 256 * 1024 * 1024 + 1),
            ("sha256", "A" * 64),
            ("sha256", "a" * 63),
            ("sha256", None),
            ("compressedBytes", False),
            ("extra", 0),
        ):
            manifest = self.manifest()
            manifest["files"][0][key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                assets.validate_manifest(manifest)
        manifest = self.manifest()
        manifest["files"][1]["bytes"] = 16 * 1024 * 1024 + 1
        with self.assertRaises(ValueError):
            assets.validate_manifest(manifest)
        manifest["files"][1]["bytes"] = 16 * 1024 * 1024
        manifest["files"][0]["bytes"] = 256 * 1024 * 1024
        self.assertEqual(manifest, assets.validate_manifest(manifest))

    def test_wire_duplicate_keys_nonfinite_and_trailing_data(self) -> None:
        valid = json.dumps(self.manifest())
        path = self.root / "manifest.json"
        for wire in (
            valid.replace('"version": 1', '"version": 1, "version": 1'),
            valid.replace('"role": "ASR"', '"role": "ASR", "role": "ASR"'),
            valid.replace('"bytes": 17', '"bytes": NaN'),
            valid.replace('"bytes": 17', '"bytes": Infinity'),
            valid + " {}",
        ):
            path.write_text(wire, encoding="utf-8")
            with self.subTest(wire=wire), self.assertRaises(ValueError):
                assets.load_manifest(path)

    def test_verified_synthetic_extract_empty_small_and_multiblock(self) -> None:
        for payload in (b"", b"abc", bytes(range(256)) * 300):
            source, entry = self.toy(payload)
            destination = self.root / "extracted"
            assets.extract_gzip(source, destination, entry)
            self.assertEqual(payload, destination.read_bytes())
            destination.unlink()

    def test_compressed_raw_sizes_and_hashes_are_all_verified(self) -> None:
        for key, value in (
            ("compressedBytes", 1),
            ("compressedSha256", "0" * 64),
            ("bytes", 1),
            ("bytes", 100),
            ("sha256", "0" * 64),
        ):
            source, entry = self.toy()
            entry[key] = value
            destination = self.root / "bad"
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                assets.extract_gzip(source, destination, entry)
            if destination.exists():
                destination.unlink()
            self.assertFalse((self.root / "ready.json").exists())

    def test_crc_truncation_trailing_garbage_second_member_and_invalid_header(
        self,
    ) -> None:
        payload = b"finite source"
        original = gzip.compress(payload, mtime=0)
        damaged = bytearray(original)
        damaged[-8] ^= 1
        for index, wire in enumerate(
            (
                bytes(damaged),
                original[:-1],
                original + b"garbage",
                original + gzip.compress(b"second", mtime=0),
                b"not gzip",
            )
        ):
            source, entry = self.toy(payload, wire)
            with self.subTest(index=index), self.assertRaises(ValueError):
                assets.extract_gzip(source, self.root / f"bad-{index}", entry)

    def test_expansion_stops_at_declared_raw_size(self) -> None:
        source, entry = self.toy(b"x" * (128 * 1024))
        entry["bytes"] = 16
        destination = self.root / "bounded"
        with self.assertRaises(ValueError):
            assets.extract_gzip(source, destination, entry)
        self.assertLessEqual(destination.stat().st_size, 16)

    def test_io_failure_has_no_readiness_and_existing_destination_is_unchanged(
        self,
    ) -> None:
        source, entry = self.toy()
        destination = self.root / "partial"
        failure = OSError("synthetic interrupted durable write")
        with mock.patch.object(os, "fsync", side_effect=failure):
            with self.assertRaises(OSError) as caught:
                assets.extract_gzip(source, destination, entry)
        self.assertIs(failure, caught.exception)
        self.assertFalse((self.root / "ready.json").exists())
        destination.write_bytes(b"user sentinel")
        with self.assertRaises(FileExistsError):
            assets.extract_gzip(source, destination, entry)
        self.assertEqual(b"user sentinel", destination.read_bytes())

    def test_symlink_input_parent_destination_and_parent_traversal_are_rejected(
        self,
    ) -> None:
        source, entry = self.toy()
        source_link = self.root / "linked.gz"
        source_link.symlink_to(source)
        with self.assertRaises(ValueError):
            assets.extract_gzip(source_link, self.root / "out", entry)
        actual_dir = self.root / "real"
        actual_dir.mkdir()
        linked_dir = self.root / "alias"
        linked_dir.symlink_to(actual_dir, target_is_directory=True)
        with self.assertRaises(ValueError):
            assets.extract_gzip(source, linked_dir / "out", entry)
        target = self.root / "sentinel"
        target.write_bytes(b"unchanged")
        link = self.root / "output-link"
        link.symlink_to(target)
        with self.assertRaises(ValueError):
            assets.extract_gzip(source, link, entry)
        with self.assertRaises(ValueError):
            assets.load_manifest(source_link)
        with self.assertRaises(ValueError):
            assets.extract_gzip(source, actual_dir / ".." / "traversal", entry)
        self.assertEqual(b"unchanged", target.read_bytes())

    def test_publication_creates_pair_then_replaces_only_owned_pair(self) -> None:
        output = self.root / "current"
        for label in (b"first", b"second"):
            stage = self.owned("stage", label)
            expected = self.contents(stage)
            assets.publish(stage, output)
            self.assertEqual(expected, self.contents(output))
            self.assertFalse(stage.exists())
            self.assertFalse((self.root / "current.previous").exists())

    def test_unowned_output_incomplete_stage_and_existing_backup_are_preserved(
        self,
    ) -> None:
        output = self.root / "current"
        output.mkdir()
        (output / "user-note").write_bytes(b"retain")
        stage = self.owned("stage", b"new")
        before = self.contents(stage)
        with self.assertRaises(ValueError):
            assets.publish(stage, output)
        self.assertEqual({"user-note": b"retain"}, self.contents(output))
        self.assertEqual(before, self.contents(stage))
        (output / "user-note").unlink()
        output.rmdir()
        (stage / "vad.onnx").unlink()
        with self.assertRaises(ValueError):
            assets.publish(stage, output)
        (stage / "vad.onnx").write_bytes(b"new")
        backup = self.root / "current.previous"
        backup.mkdir()
        (backup / "sentinel").write_bytes(b"inspect")
        with self.assertRaises(ValueError):
            assets.publish(stage, output)
        self.assertEqual({"sentinel": b"inspect"}, self.contents(backup))
        self.assertFalse(output.exists())

    def test_marker_never_authorizes_unknown_entries_symlinks_nested_data_or_bad_marker(
        self,
    ) -> None:
        for kind in ("unknown", "symlink", "directory", "wrong-marker"):
            with self.subTest(kind=kind):
                stage = self.owned(f"stage-{kind}", b"new")
                if kind == "unknown":
                    (stage / "personal.txt").write_bytes(b"keep")
                elif kind == "wrong-marker":
                    (stage / ".tinyasr-owned-v1").write_bytes(b"wrong")
                else:
                    (stage / "asr.tzf").unlink()
                    if kind == "symlink":
                        (stage / "asr.tzf").symlink_to(stage / "vad.onnx")
                    else:
                        (stage / "asr.tzf").mkdir()
                with self.assertRaises(ValueError):
                    assets.publish(stage, self.root / "current")
                self.assertTrue(stage.exists())
                self.assertFalse((self.root / "current").exists())

    def test_first_rename_failure_never_changes_old_or_staged_pair(self) -> None:
        output, stage = self.owned("current", b"old"), self.owned("stage", b"new")
        old, new = self.contents(output), self.contents(stage)
        failure = OSError("synthetic first rename failure")
        with mock.patch.object(Path, "rename", side_effect=failure) as rename:
            with self.assertRaises(OSError) as caught:
                assets.publish(stage, output)
        self.assertIs(failure, caught.exception)
        rename.assert_called_once()
        self.assertEqual(old, self.contents(output))
        self.assertEqual(new, self.contents(stage))
        self.assertFalse((self.root / "current.previous").exists())

    def test_publication_requires_distinct_sibling_stage(self) -> None:
        output = self.owned("current", b"old")
        old = self.contents(output)
        with self.assertRaises(ValueError):
            assets.publish(output, output)
        other = self.root / "other"
        other.mkdir()
        stage = other / "stage"
        stage.mkdir()
        for name, value in old.items():
            (stage / name).write_bytes(value)
        with self.assertRaises(ValueError):
            assets.publish(stage, output)
        self.assertEqual(old, self.contents(output))
        self.assertEqual(old, self.contents(stage))

    def test_second_rename_failure_restores_old_pair_and_original_error(self) -> None:
        output, stage = self.owned("current", b"old"), self.owned("stage", b"new")
        old, new = self.contents(output), self.contents(stage)
        failure = OSError("synthetic publication failure")
        rename = Path.rename
        calls: list[tuple[Path, Path]] = []

        def fail_second(path: Path, target: str | os.PathLike[str]) -> Path:
            calls.append((path, Path(target)))
            if path == stage:
                raise failure
            return rename(path, target)

        with mock.patch.object(Path, "rename", fail_second):
            with self.assertRaises(OSError) as caught:
                assets.publish(stage, output)
        self.assertIs(failure, caught.exception)
        self.assertEqual(old, self.contents(output))
        self.assertEqual(new, self.contents(stage))
        self.assertEqual(3, len(calls))
        self.assertFalse((self.root / "current.previous").exists())

    def test_unknown_rename_outcome_preserves_both_pairs_without_blind_rollback(
        self,
    ) -> None:
        output, stage = self.owned("current", b"old"), self.owned("stage", b"new")
        old, new = self.contents(output), self.contents(stage)
        rename = Path.rename
        calls: list[tuple[Path, Path]] = []

        def moved_then_failed(path: Path, target: str | os.PathLike[str]) -> Path:
            calls.append((path, Path(target)))
            result = rename(path, target)
            if path == stage:
                raise OSError("synthetic unknown rename outcome")
            return result

        with mock.patch.object(Path, "rename", moved_then_failed):
            with self.assertRaises(RuntimeError):
                assets.publish(stage, output)
        self.assertEqual(2, len(calls))
        self.assertEqual(new, self.contents(output))
        self.assertEqual(old, self.contents(self.root / "current.previous"))
        self.assertFalse(stage.exists())

    def test_rollback_failure_retains_backup_and_stage_for_inspection(self) -> None:
        output, stage = self.owned("current", b"old"), self.owned("stage", b"new")
        old, new = self.contents(output), self.contents(stage)
        rename = Path.rename
        calls: list[tuple[Path, Path]] = []

        def only_first_succeeds(path: Path, target: str | os.PathLike[str]) -> Path:
            calls.append((path, Path(target)))
            if path != output:
                raise OSError("synthetic rename failure")
            return rename(path, target)

        with mock.patch.object(Path, "rename", only_first_succeeds):
            with self.assertRaises(RuntimeError):
                assets.publish(stage, output)
        self.assertEqual(3, len(calls))
        self.assertFalse(output.exists())
        self.assertEqual(old, self.contents(self.root / "current.previous"))
        self.assertEqual(new, self.contents(stage))

    def test_insufficient_space_refuses_before_staging_or_extract_without_changed_pins(
        self,
    ) -> None:
        manifest = self.manifest()
        path = self.root / "manifest.json"
        path.write_text(json.dumps(manifest), encoding="utf-8")
        inputs: list[Path] = []
        # Sparse placeholders exercise fstat/pre-space only, never extraction
        # success, acquisition proof, or official artifact verification.
        for item in manifest["files"]:
            role = item["role"]
            compressed_bytes = item["compressedBytes"]
            if not isinstance(role, str) or not isinstance(compressed_bytes, int):
                raise AssertionError("Invalid fixed official fixture types")
            source = self.root / (role + ".gz")
            with source.open("wb") as stream:
                stream.truncate(compressed_bytes)
            inputs.append(source)
        required = 17 + 19 + 32 * 1024 * 1024
        with mock.patch.object(
            shutil, "disk_usage", return_value=SimpleNamespace(free=required - 1)
        ):
            with mock.patch.object(
                assets, "extract_gzip", side_effect=AssertionError("space gate bypass")
            ) as extraction:
                with self.assertRaises(ValueError):
                    assets.prepare_assets(
                        path, inputs[0], inputs[1], self.root / "current"
                    )
                extraction.assert_not_called()
        self.assertFalse((self.root / "current").exists())
        self.assertEqual([], list(self.root.glob(".tinyasr-stage-*")))


if __name__ == "__main__":
    unittest.main()
