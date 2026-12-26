"""Author tests: pipeline final-byte ordering and publication failure boundaries."""

from __future__ import annotations

import contextlib
import copy
import io
import json
import tempfile
import struct
import zipfile
import unittest
from typing import Any
from pathlib import Path
from unittest.mock import patch

from tools import prepare_install_kit as cli
from tools.install_kit import apk, kit, pins, publish, schema, source
from tools.install_kit.common import Budget, Failure, digest


def manifest() -> dict[str, Any]:
    value: dict[str, Any] = {
        "schema_version": 1,
        "application_id": pins.APP,
        "apks": {},
        "model": {**pins.MODEL, "downloaded": False},
        "build": {
            **pins.BUILD,
            "rollback_version_patch_sha256": "a" * 64,
            "kit_commit": "b" * 40,
        },
        "acceptance": {
            "software_ci_url": pins.URL,
            "software_candidate_commit": pins.T,
            "hardware_status": "pending",
            "installed_certificate_status": "unverified",
        },
    }
    for role, filename, version, name, base, commit in (
        ("current", pins.CURRENT, 5, "0.5.0", pins.BASE, pins.T),
        (
            "rollback",
            pins.ROLLBACK,
            6,
            "0.4.0-rollback.6",
            pins.ROLLBACK_BASE,
            "c" * 40,
        ),
    ):
        value["apks"][role] = dict(
            file=filename,
            bytes=3,
            sha256="d" * 64,
            certificate_sha256="e" * 64,
            build_commit=commit,
            software_base_commit=base,
            version_code=version,
            version_name=name,
            min_sdk=33,
            abis=["arm64-v8a"],
        )
    return value


class PipelineTests(unittest.TestCase):
    def test_prepare_validate_uses_copied_apks_once_and_git_instruction(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            incoming = root / "input.apk"
            incoming.write_bytes(b"apk")
            output = root / "result"
            payload = {name: b"git blob" for name in pins.LICENSES}
            payload["INSTALL.md"] = b"accepted instruction"
            facts = manifest()
            visited = []

            def inspect(
                path: Path, tools: Path, env: dict[str, str], budget: Budget
            ) -> dict[str, Any]:
                self.assertEqual(b"apk", path.read_bytes())
                self.assertNotEqual(path, incoming)
                visited.append(path)
                role = "current" if path.name == pins.CURRENT else "rollback"
                data = copy.deepcopy(facts["apks"][role])
                for key in ("file", "build_commit", "software_base_commit"):
                    del data[key]
                return {**data, "application_id": pins.APP}

            args = {
                "source-repo": str(root),
                "sdk-root": str(root),
                "current-apk": str(incoming),
                "rollback-apk": str(incoming),
                "current-commit": pins.T,
                "rollback-commit": "c" * 40,
                "kit-commit": "b" * 40,
                "output": str(output),
            }
            with (
                patch.object(apk, "environment", return_value=(root, {})),
                patch.object(source, "collect", return_value=(payload, "a" * 64)),
                patch.object(apk, "inspect", side_effect=inspect),
            ):
                kit.prepare(args, Budget())
                self.assertEqual(2, len(visited))
                kit.validate(
                    {
                        "source-repo": str(root),
                        "sdk-root": str(root),
                        "kit": str(output),
                    },
                    Budget(),
                )
                self.assertEqual(4, len(visited))
                self.assertEqual(
                    b"accepted instruction", (output / "INSTALL.md").read_bytes()
                )
                self.assertEqual(b"apk", incoming.read_bytes())
                with self.assertRaises(Failure):
                    kit.prepare(args, Budget())

    def test_failure_removes_only_own_staging(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            incoming = root / "input"
            incoming.write_bytes(b"apk")
            payload = {name: b"license" for name in pins.LICENSES} | {
                "INSTALL.md": b"instruction"
            }
            args = dict(
                output=str(root / "new"),
                **{
                    "source-repo": str(root),
                    "sdk-root": str(root),
                    "current-apk": str(incoming),
                    "rollback-apk": str(incoming),
                    "current-commit": pins.T,
                    "rollback-commit": "c" * 40,
                    "kit-commit": "b" * 40,
                },
            )
            with (
                patch.object(apk, "environment", return_value=(root, {})),
                patch.object(source, "collect", return_value=(payload, "a" * 64)),
                patch.object(
                    apk, "inspect", side_effect=Failure("E_INTEGRITY", "Refused")
                ),
                self.assertRaises(Failure),
            ):
                kit.prepare(args, Budget())
            self.assertEqual([incoming], list(root.iterdir()))

    def test_publication_race_preserves_foreign_empty_directory(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            stage, output = root / "stage", root / "output"
            stage.mkdir()
            (stage / "content").write_bytes(b"ours")
            output.mkdir()
            with self.assertRaises(Failure) as failure:
                publish.publish_noreplace(stage, output)
            self.assertEqual("E_INTEGRITY", failure.exception.code)
            self.assertEqual([], list(output.iterdir()))
            self.assertEqual(b"ours", (stage / "content").read_bytes())

    def test_inventory_rejects_empty_directory_executable_and_symlink(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            for name in pins.PAYLOAD:
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"data")
            kit.inventory(root)
            extra = root / "empty"
            extra.mkdir()
            with self.assertRaises(Failure):
                kit.inventory(root)
            extra.rmdir()
            target = root / "INSTALL.md"
            target.chmod(0o755)
            with self.assertRaises(Failure):
                kit.inventory(root)
            target.unlink()
            target.symlink_to(root / pins.CURRENT)
            with self.assertRaises(Failure):
                kit.inventory(root)

    def test_facts_and_prior_status_are_checked(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            current = manifest()
            with patch.object(kit, "inventory"):
                data = {
                    role: {"application_id": pins.APP, "bytes": 4}
                    for role in ("current", "rollback")
                }
                with self.assertRaises(Failure):
                    kit.verify(root, current, {}, "a" * 64, data, Budget(), None)
                current["acceptance"]["installed_certificate_status"] = (
                    "matches_prior_artifact"
                )
                with self.assertRaises(Failure):
                    kit.verify(root, current, {}, "a" * 64, {}, Budget(), None)


class ParsingTests(unittest.TestCase):
    def test_manifest_roundtrip_and_closed_schema(self) -> None:
        value = manifest()
        self.assertEqual(value, schema.parse_manifest(json.dumps(value).encode()))
        for path in (
            (),
            ("apks",),
            ("apks", "current"),
            ("model",),
            ("build",),
            ("acceptance",),
        ):
            altered = copy.deepcopy(value)
            target = altered
            for key in path:
                target = target[key]
            target["extra"] = True
            with self.subTest(path=path), self.assertRaises(Failure):
                schema.validate_manifest(altered)
        for raw in (
            b'{"schema_version":1,"schema_version":1}',
            b'{"x":NaN}',
            b"\xff",
            b"[]",
            b"null",
        ):
            with self.subTest(raw=raw), self.assertRaises(Failure):
                schema.parse_manifest(raw)

    def test_xml_variable_indentation_and_namespace_bans(self) -> None:
        good = 'N: android=http://schemas.android.com/apk/res/android (line=2)\n  E: manifest\n    A: package="com.samantha.assistant"\n      E: application\n        A: android:label="Samantha"\n          E: activity\n      E: uses-permission\n'
        apk.validate_xml(good)
        for text in (
            good.replace("android:label", "android:testOnly"),
            good.replace("E: activity", "E: android:instrumentation"),
            good.replace("      E: uses-permission", "     E: uses-permission"),
            good.replace("E: application", "E: android:application"),
            good + "  E: manifest\n",
        ):
            with self.subTest(text=text), self.assertRaises(Failure):
                apk.validate_xml(text)

    def test_xml_control_characters_cannot_be_hidden_by_line_splitting(self) -> None:
        for character in ("\x7f", "\v", "\r", "\x85"):
            with self.subTest(codepoint=ord(character)), self.assertRaises(Failure):
                apk.validate_xml(
                    "E: manifest\n  E: application\n    A: label=hello"
                    + character
                    + "    A: label=world\n"
                )
        for value in ("public label", "Саманта"):
            apk.validate_xml(
                "E: manifest\n  E: application\n    A: label=" + value + "\n"
            )

    def test_unicode_value_separators_never_create_manifest_elements(self) -> None:
        for separator in ("\u2028", "\u2029"):
            with self.subTest(codepoint=ord(separator)):
                with self.assertRaises(Failure):
                    apk.validate_xml(
                        "E: manifest\n  A: label=foo" + separator + "  E: application"
                    )
                apk.validate_xml(
                    "E: manifest\n  A: label=foo"
                    + separator
                    + "  E: application\n  E: application\n"
                )

    def test_cli_json_is_one_line_and_private_failure_is_not_printed(self) -> None:
        for args, code in (
            ([], 2),
            (["validate", "--unknown", "secret"], 2),
            (["validate", "--source-repo", ".", "--sdk-root", ".", "--kit", "."], 3),
        ):
            output = io.StringIO()
            with (
                patch.object(kit, "validate", side_effect=OSError("PRIVATE")),
                contextlib.redirect_stdout(output),
            ):
                status = cli.main(args)
            self.assertEqual(code, status)
            self.assertEqual(1, len(output.getvalue().splitlines()))
            self.assertFalse(json.loads(output.getvalue())["ok"])
            self.assertNotIn("PRIVATE", output.getvalue())

    def test_stream_digest_exact_limit(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary).resolve() / "data"
            path.write_bytes(b"abc")
            self.assertEqual(3, digest(path, Budget(), maximum=3)[0])
            with self.assertRaises(Failure) as failure:
                digest(path, Budget(), maximum=2)
            self.assertEqual("E_LIMIT", failure.exception.code)


class ErrorClassificationTests(unittest.TestCase):
    def test_git_ancestry_mismatch_is_source_error(self) -> None:
        with (
            tempfile.TemporaryDirectory() as temporary,
            patch.object(
                Budget,
                "run",
                side_effect=Failure("E_ENV", "Required subprocess failed"),
            ),
            self.assertRaises(Failure) as failure,
        ):
            source.collect(
                Path(temporary).resolve(), pins.T, "c" * 40, "b" * 40, Budget()
            )
        self.assertEqual("E_SOURCE", failure.exception.code)

    def test_certificate_utf8_failure_is_integrity_and_valid_digest_is_preserved(
        self,
    ) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            path = root / "app.apk"
            path.write_bytes(b"apk")
            (root / "apksigner").write_bytes(b"trusted tool fixture")
            certificate = "e" * 64
            output = (
                "Signer #1 certificate SHA-256 digest: " + certificate + "\n"
            ).encode("utf-8")
            with patch.object(Budget, "run", return_value=output):
                self.assertEqual(certificate, apk.certificate(path, root, {}, Budget()))
            with (
                patch.object(Budget, "run", return_value=b"\xff"),
                self.assertRaises(Failure) as failure,
            ):
                apk.certificate(path, root, {}, Budget())
            self.assertEqual("E_INTEGRITY", failure.exception.code)
            self.assertNotIn("\xff", failure.exception.message)

    def test_invalid_utf8_zip_name_is_integrity_with_plain_zip_positive(self) -> None:
        raw = io.BytesIO()
        with zipfile.ZipFile(raw, "w") as archive:
            archive.writestr("a", b"public-fixture")
        damaged = bytearray(raw.getvalue())
        for signature, flag_offset, name_offset in (
            (b"PK\x03\x04", 6, 30),
            (b"PK\x01\x02", 8, 46),
        ):
            position = damaged.index(signature)
            flags = struct.unpack_from("<H", damaged, position + flag_offset)[0]
            struct.pack_into("<H", damaged, position + flag_offset, flags | 0x800)
            damaged[position + name_offset] = 0xFF
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary).resolve() / "component-fixture.apk"
            for content, invalid in ((raw.getvalue(), False), (bytes(damaged), True)):
                path.write_bytes(content)
                outputs = [
                    b"package: name='com.samantha.assistant' versionCode='5' versionName='0.5.0'\nminSdkVersion:'33'\nnative-code: 'arm64-v8a'\n",
                    b"E: manifest\n  E: application\n",
                ]
                # This isolates ZIP classification; it is not signed-APK acceptance.
                with (
                    patch.object(apk, "certificate", return_value="e" * 64),
                    patch.object(Budget, "run", side_effect=outputs),
                ):
                    if invalid:
                        with self.assertRaises(Failure) as failure:
                            apk.inspect(path, path.parent, {}, Budget())
                        self.assertEqual("E_INTEGRITY", failure.exception.code)
                    else:
                        self.assertEqual(
                            pins.APP,
                            apk.inspect(path, path.parent, {}, Budget())[
                                "application_id"
                            ],
                        )

    def test_bad_zip_returns_integrity_error_without_traceback(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary).resolve() / "broken.apk"
            path.write_bytes(b"not a zip")
            outputs = [
                b"package: name='com.samantha.assistant' versionCode='5' versionName='0.5.0'\nminSdkVersion:'33'\nnative-code: 'arm64-v8a'\n",
                b"E: manifest\n  E: application\n",
            ]
            with (
                patch.object(apk, "certificate", return_value="e" * 64),
                patch.object(Budget, "run", side_effect=outputs),
                self.assertRaises(Failure) as failure,
            ):
                apk.inspect(path, path.parent, {}, Budget())
            self.assertEqual("E_INTEGRITY", failure.exception.code)

    def test_sdk_metadata_failure_is_integrity_not_environment(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary).resolve() / "broken.apk"
            path.write_bytes(b"apk")
            with (
                patch.object(apk, "certificate", return_value="e" * 64),
                patch.object(
                    Budget,
                    "run",
                    side_effect=Failure("E_ENV", "Required subprocess failed"),
                ),
                self.assertRaises(Failure) as failure,
            ):
                apk.inspect(path, path.parent, {}, Budget())
            self.assertEqual("E_INTEGRITY", failure.exception.code)


if __name__ == "__main__":
    unittest.main()
