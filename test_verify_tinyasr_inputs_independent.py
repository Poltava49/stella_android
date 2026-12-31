"""Independent local-input helper fixtures; no Cargo, native build or downloads.

Generic file/receipt positives do not claim engine compatibility. Full pinned
native/assets positives require separately granted audited local artifacts.
"""

import ast
import hashlib
import json
import os
from pathlib import Path
import platform
import sys
import tempfile
import unittest
from unittest import mock

from tools import verify_tinyasr_inputs as wiring

REPO = Path(__file__).resolve().parent
CONFIG = REPO / "config/tinyasr/native-inputs.json"
DARWIN = "aarch64-apple-darwin"
LINUX = "x86_64-unknown-linux-gnu"


class TinyAsrLocalInputsIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory(prefix="tinyasr-input-fixtures-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()

    def modified(self, path: tuple[str | int, ...], value: object) -> Path:
        configuration: dict[str, object] = json.loads(CONFIG.read_text())
        current: object = configuration
        for key in path[:-1]:
            if isinstance(current, dict) and isinstance(key, str):
                current = current[key]
            elif isinstance(current, list) and isinstance(key, int):
                current = current[key]
            else:
                raise AssertionError("Invalid fixture mutation path")
        final = path[-1]
        if isinstance(current, dict) and isinstance(final, str):
            current[final] = value
        elif isinstance(current, list) and isinstance(final, int):
            current[final] = value
        else:
            raise AssertionError("Invalid final fixture mutation path")
        output = self.root / "configuration.json"
        output.write_text(json.dumps(configuration), encoding="utf-8")
        return output

    def test_versioned_config_and_manifest_projection_keep_exact_frozen_profile(
        self,
    ) -> None:
        config = wiring.native_config(CONFIG)
        sha = hashlib.sha256(CONFIG.read_bytes()).hexdigest()
        projected = wiring.expected_native_manifest(config, sha, DARWIN)
        self.assertEqual(sha, projected["inputManifestSha256"])
        self.assertEqual(
            "c2e03f26442ab2e4b9e14c3919a85eede2f86d84", projected["engineRevision"]
        )
        self.assertEqual(10, projected["apiVersion"])
        self.assertEqual({"arm64-v8a", "x86_64"}, set(projected["archives"]))
        self.assertEqual(
            "aarch64-linux-android", projected["archives"]["arm64-v8a"]["target"]
        )
        self.assertEqual(
            "x86_64-linux-android", projected["archives"]["x86_64"]["target"]
        )
        self.assertEqual({"version": "28.2.13676358", "api": 33}, projected["ndk"])
        self.assertTrue(projected["profile"]["offline"])
        self.assertTrue(projected["profile"]["frozen"])
        self.assertEqual(1, projected["profile"]["jobs"])
        self.assertEqual(["c-api"], projected["profile"]["features"])
        self.assertFalse(projected["profile"]["cpuOverrides"])
        self.assertEqual(
            "ab2c0471eca5c8a0f2d7014206f0c606c9002511e6e3143c002626ada0176803",
            projected["cargo"]["lockSha256"],
        )
        source_files = {
            entry["path"]: entry["sha256"] for entry in config["source"]["files"]
        }
        self.assertEqual(25, len(source_files))
        self.assertEqual(
            projected["cargo"]["lockSha256"], source_files["source/Cargo.lock"]
        )
        self.assertEqual(
            projected["cargo"]["tomlSha256"], source_files["source/Cargo.toml"]
        )

    def test_closed_top_level_and_duplicate_json_keys(self) -> None:
        raw: dict[str, object] = json.loads(CONFIG.read_text())
        extra = self.modified(("extra",), 0)
        with self.assertRaises(ValueError):
            wiring.native_config(extra)
        for key in raw:
            missing = dict(raw)
            del missing[key]
            extra.write_text(json.dumps(missing), encoding="utf-8")
            with self.subTest(missing=key), self.assertRaises(ValueError):
                wiring.native_config(extra)
        for wire in ('{"x":1,"x":1}', '{"x":NaN}', '{"x":Infinity}', "[]", "{} {}"):
            extra.write_text(wire, encoding="utf-8")
            with self.subTest(wire=wire), self.assertRaises(ValueError):
                wiring.obj(extra)

    def test_version_engine_api_and_profile_mutations_are_rejected(self) -> None:
        cases: list[tuple[tuple[str | int, ...], object]] = [
            (("version",), True),
            (("apiVersion",), 9),
            (("engineRevision",), "0" * 40),
            (("profile", "offline"), False),
            (("profile", "frozen"), False),
            (("profile", "jobs"), 2),
            (("profile", "release"), False),
            (("profile", "defaultFeatures"), False),
            (("profile", "lto"), True),
            (("profile", "cpuOverrides"), True),
            (("profile", "features"), []),
            (("profile", "rustflags"), ["-C", "target-cpu=native"]),
            (("profile", "extra"), "flag"),
            (("ndk", "version"), "27.0"),
            (("ndk", "api"), 34),
            (("ndk", "extra"), 1),
        ]
        for path, value in cases:
            with self.subTest(path=path, value=value), self.assertRaises(ValueError):
                wiring.native_config(self.modified(path, value))

    def test_source_archive_inventory_header_and_cargo_schema_refuse_corruption(
        self,
    ) -> None:
        cases: list[tuple[tuple[str | int, ...], object]] = [
            (("source", "archiveBytes"), 191679),
            (("source", "archiveSha256"), "0" * 64),
            (("source", "inventorySha256"), "0" * 64),
            (("source", "files"), []),
            (("source", "files", 0, "path"), "source/changed"),
            (("source", "files", 0, "extra"), 1),
            (("header", "path"), "include/other.h"),
            (("header", "bytes"), 12692),
            (("header", "sha256"), "0" * 64),
            (("cargo", "extra"), 1),
        ]
        for path, value in cases:
            with self.subTest(path=path), self.assertRaises(ValueError):
                wiring.native_config(self.modified(path, value))
        cargo_config = self.modified(("cargo",), {"tomlSha256": "0" * 64})
        with self.assertRaises(ValueError):
            wiring.native_config(cargo_config)

    def test_two_abi_and_host_toolchain_projection_refuse_missing_or_changed_profiles(
        self,
    ) -> None:
        cases: list[tuple[tuple[str | int, ...], object]] = [
            (("hosts",), {}),
            (("hosts", "unsupported"), {}),
            (("hosts", DARWIN, "rustVersion"), "stable"),
            (("hosts", DARWIN, "ndkFiles"), []),
            (("hosts", DARWIN, "toolchainInventorySha256"), "missing"),
            (("hosts", DARWIN, "buildEvidenceSha256"), None),
            (("hosts", DARWIN, "archives"), {}),
            (("hosts", DARWIN, "archives", "armeabi-v7a"), {}),
            (
                ("hosts", DARWIN, "archives", "arm64-v8a", "target"),
                "x86_64-linux-android",
            ),
            (("hosts", DARWIN, "archives", "x86_64", "path"), "elsewhere/libtinyasr.a"),
            (("hosts", DARWIN, "extra"), 0),
        ]
        for path, value in cases:
            modified = self.modified(path, value)
            with self.subTest(path=path), self.assertRaises(ValueError):
                config = wiring.native_config(modified)
                wiring.expected_native_manifest(config, "1" * 64, DARWIN)

    def test_missing_linux_profile_hard_fails_and_never_uses_darwin_archives(
        self,
    ) -> None:
        config = wiring.native_config(CONFIG)
        self.assertNotIn(LINUX, config["hosts"])
        with self.assertRaises(ValueError):
            wiring.expected_native_manifest(config, "1" * 64, LINUX)
        with mock.patch.object(platform, "system", return_value="Linux"):
            with mock.patch.object(platform, "machine", return_value="x86_64"):
                self.assertEqual(LINUX, wiring.host_id())
                receipt = self.root / "receipt.json"
                with self.assertRaises(ValueError):
                    wiring.verify_native(
                        CONFIG, self.root, self.root, self.root / "header.h", receipt
                    )
                self.assertFalse(receipt.exists())

    def test_unknown_host_is_refused_without_build_or_download(self) -> None:
        for system, machine in (
            ("Windows", "AMD64"),
            ("Linux", "aarch64"),
            ("Darwin", "x86_64"),
        ):
            with mock.patch.object(platform, "system", return_value=system):
                with mock.patch.object(platform, "machine", return_value=machine):
                    with (
                        self.subTest(system=system, machine=machine),
                        self.assertRaises(ValueError),
                    ):
                        wiring.host_id()

    def test_generic_checked_file_verifies_every_byte_and_size(self) -> None:
        payload = bytes(range(256)) * 5000
        path = self.root / "fixture.dat"
        path.write_bytes(payload)
        entry = {
            "path": "fixture.dat",
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest(),
        }
        self.assertEqual(path, wiring.checked_file(self.root, entry))
        path.write_bytes(payload[:-1] + bytes([payload[-1] ^ 1]))
        with self.assertRaises(ValueError):
            wiring.checked_file(self.root, entry)
        path.write_bytes(payload[:-1])
        with self.assertRaises(ValueError):
            wiring.checked_file(self.root, entry)

    def test_file_entry_schema_paths_size_hash_and_symlinks_are_closed(self) -> None:
        path = self.root / "fixture.dat"
        path.write_bytes(b"abc")
        valid: dict[str, object] = {
            "path": "fixture.dat",
            "bytes": 3,
            "sha256": hashlib.sha256(b"abc").hexdigest(),
        }
        cases: list[tuple[str, object]] = [
            ("path", "../fixture.dat"),
            ("path", "/fixture.dat"),
            ("path", "a/../fixture.dat"),
            ("path", "a//fixture.dat"),
            ("path", "a\\fixture.dat"),
            ("bytes", True),
            ("bytes", 0),
            ("bytes", -1),
            ("bytes", 2.5),
            ("sha256", "A" * 64),
            ("sha256", "bad"),
            ("extra", 0),
        ]
        for key, value in cases:
            invalid = dict(valid)
            invalid[key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                wiring.checked_file(self.root, invalid)
        for key in valid:
            invalid = dict(valid)
            del invalid[key]
            with self.assertRaises(ValueError):
                wiring.checked_file(self.root, invalid)
        link = self.root / "alias"
        link.symlink_to(path)
        with self.assertRaises(ValueError):
            wiring.checked_file(self.root, {**valid, "path": "alias"})

    def test_absolute_paths_regular_files_and_read_cap_are_enforced(self) -> None:
        path = self.root / "data"
        path.write_bytes(b"abcd")
        self.assertEqual(b"abcd", wiring.read(path, 4))
        for value in (Path("relative"), self.root / ".." / "outside", self.root):
            with self.subTest(path=value), self.assertRaises(ValueError):
                wiring.read(value)
        with self.assertRaises(ValueError):
            wiring.read(path, 3)
        link = self.root / "linked-root"
        link.symlink_to(self.root, target_is_directory=True)
        with self.assertRaises(ValueError):
            wiring.read(link / "data")

    def test_atomic_generic_receipt_publication_and_equal_content_are_stable(
        self,
    ) -> None:
        receipt = self.root / "receipt.json"
        value = {"version": 1, "scope": "synthetic generic receipt only"}
        wiring.write_json(receipt, value)
        before = receipt.stat()
        self.assertEqual(value, json.loads(receipt.read_bytes()))
        wiring.write_json(receipt, value)
        self.assertEqual(before.st_ino, receipt.stat().st_ino)
        self.assertEqual(before.st_mtime_ns, receipt.stat().st_mtime_ns)
        with mock.patch.object(
            os, "replace", side_effect=OSError("synthetic publication failure")
        ):
            with self.assertRaises(OSError):
                wiring.write_json(receipt, {"version": 2})
        self.assertEqual(value, json.loads(receipt.read_bytes()))
        self.assertEqual([], list(self.root.glob(".tinyasr-receipt-*")))

    def test_receipt_refuses_directory_and_symlink_without_replacing_user_data(
        self,
    ) -> None:
        sentinel = self.root / "sentinel"
        sentinel.write_bytes(b"keep")
        alias = self.root / "alias"
        alias.symlink_to(sentinel)
        for target in (self.root, alias):
            with self.assertRaises(ValueError):
                wiring.write_json(target, {"version": 1})
        self.assertEqual(b"keep", sentinel.read_bytes())

    def test_asset_cli_bad_manifest_preserves_unowned_output_and_publishes_no_receipt(
        self,
    ) -> None:
        output = self.root / "generated"
        output.mkdir()
        (output / "personal-note").write_bytes(b"keep")
        manifest = self.root / "manifest.json"
        manifest.write_text("{}", encoding="utf-8")
        receipt = self.root / "receipt.json"
        arguments = [
            "verify_tinyasr_inputs",
            "assets",
            "--manifest",
            str(manifest),
            "--inputs",
            str(self.root),
            "--notices",
            str(self.root),
            "--output",
            str(output),
            "--receipt",
            str(receipt),
        ]
        with mock.patch.object(sys, "argv", arguments):
            with self.assertRaises(ValueError):
                wiring.main()
        self.assertEqual({"personal-note"}, {p.name for p in output.iterdir()})
        self.assertEqual(b"keep", (output / "personal-note").read_bytes())
        self.assertFalse(receipt.exists())

    def test_native_cli_rejects_missing_inputs_without_synthetic_success(self) -> None:
        receipt = self.root / "receipt.json"
        arguments = [
            "verify_tinyasr_inputs",
            "native",
            "--config",
            str(CONFIG),
            "--root",
            str(self.root),
            "--ndk",
            str(self.root),
            "--jni-header",
            str(self.root / "header.h"),
            "--receipt",
            str(receipt),
        ]
        with mock.patch.object(sys, "argv", arguments):
            with self.assertRaises(ValueError):
                wiring.main()
        self.assertFalse(receipt.exists())

    def test_static_helper_contains_no_process_network_or_toolchain_setup_entry(
        self,
    ) -> None:
        tree = ast.parse((REPO / "tools/verify_tinyasr_inputs.py").read_text())
        imported: set[str] = set()
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                imported.update(alias.name.split(".")[0] for alias in node.names)
            elif isinstance(node, ast.ImportFrom) and node.module:
                imported.add(node.module.split(".")[0])
            elif isinstance(node, ast.Call) and isinstance(node.func, ast.Name):
                self.assertNotIn(node.func.id, {"eval", "exec", "__import__"})
            elif isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute):
                if isinstance(node.func.value, ast.Name) and node.func.value.id == "os":
                    self.assertNotIn(node.func.attr, {"system", "popen", "spawn"})
        self.assertTrue(
            imported.isdisjoint(
                {"socket", "subprocess", "urllib", "requests", "http", "ftplib"}
            )
        )
        calls = {
            node.func.attr
            for node in ast.walk(tree)
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute)
        }
        self.assertTrue(calls.isdisjoint({"popen", "spawn", "urlopen", "urlretrieve"}))

    def test_static_gradle_cmake_local_inputs_marker_and_16k_flags_are_not_runtime_proof(
        self,
    ) -> None:
        gradle = (REPO / "app/build.gradle.kts").read_text()
        cmake = (REPO / "app/src/main/cpp/CMakeLists.txt").read_text()
        local = gradle[gradle.index("val tinyAsrNativeRoot") :]
        self.assertIn('"tools.verify_tinyasr_inputs", "native"', local)
        self.assertIn('"tools.verify_tinyasr_inputs", "assets"', local)
        self.assertIn("outputs.upToDateWhen { false }", local)
        self.assertIn("androidResources.ignoreAssetsPatterns.clear()", local)
        patterns = local[
            local.index("androidResources.ignoreAssetsPatterns +=") : local.index(
                "defaultConfig.externalNativeBuild"
            )
        ]
        self.assertNotRegex(patterns, r'"!?[.]\*"')
        self.assertIn(
            "dependsOn(packageTinyAsrAssets, verifyTinyAsrNativeInputs)", local
        )
        self.assertIn(
            'if (name.startsWith("configureCMake")) dependsOn(verifyTinyAsrNativeInputs)',
            local,
        )
        self.assertIn("file(SHA256", cmake)
        self.assertIn("fullLocalIntegrityVerified", cmake)
        self.assertIn(
            'target_link_options(samantha_asr PRIVATE "-Wl,--no-undefined"', cmake
        )
        for flag in ('"-Wl,-z,max-page-size=16384"', '"-Wl,-z,common-page-size=16384"'):
            self.assertIn(flag, cmake)
        executable_cmake = "\n".join(
            line.split("#", 1)[0] for line in cmake.splitlines()
        )
        self.assertNotRegex(
            executable_cmake,
            r"(?i)FetchContent|ExternalProject|file\s*\(\s*DOWNLOAD|execute_process|\bcargo\b|\brustup\b|\bcurl\b|\bwget\b",
        )
        self.assertNotRegex(
            local, r'(?i)https?://|commandLine\s*\(\s*"(?:cargo|rustup|curl|wget)"'
        )


if __name__ == "__main__":
    unittest.main()
