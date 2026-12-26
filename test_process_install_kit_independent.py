"""Independent #40v2 oracles; synthetic tests do not certify signed APK provenance."""

from __future__ import annotations

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from typing import Any

ROOT = Path(__file__).resolve().parent


class IndependentCliContractTests(unittest.TestCase):
    """Closed public CLI: arguments are rejected before environment/tool work."""

    def invoke(self, arguments: list[str]) -> subprocess.CompletedProcess[str]:
        return subprocess.run(  # noqa: S603
            [sys.executable, str(ROOT / "tools/prepare_install_kit.py"), *arguments],
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
        )

    def assert_error(self, arguments: list[str], code: str, exit_code: int) -> None:
        result = self.invoke(arguments)
        self.assertEqual(exit_code, result.returncode, result.stdout + result.stderr)
        self.assertTrue(result.stdout.endswith("\n"))
        value = json.loads(result.stdout)
        self.assertEqual({"ok", "errors"}, set(value))
        self.assertIs(value["ok"], False)
        self.assertTrue(value["errors"])
        for item in value["errors"]:
            self.assertEqual({"code", "message"}, set(item))
            self.assertIsInstance(item["message"], str)
        self.assertIn(code, [item["code"] for item in value["errors"]])
        self.assertNotIn("Traceback", result.stderr + result.stdout)

    def test_closed_argument_shapes(self) -> None:
        for arguments in (
            [],
            ["unknown"],
            ["validate"],
            ["prepare"],
            ["validate", "--unknown", "secret"],
            ["validate", "extra-positional"],
            [
                "validate",
                "--source-repo",
                ".",
                "--sdk-root",
                ".",
                "--kit",
                ".",
                "--kit",
                ".",
            ],
            [
                "validate",
                "--source-repo",
                ".",
                "--sdk-root",
                ".",
                "--kit",
                ".",
                "--model-cache",
                "x",
            ],
        ):
            with self.subTest(arguments=arguments):
                self.assert_error(arguments, "E_SCHEMA", 2)

    def test_existing_output_is_never_deleted_on_bad_prepare(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary) / "existing"
            output.mkdir()
            sentinel = output / "owned-by-someone-else"
            sentinel.write_bytes(b"preserve-me")
            result = self.invoke(
                [
                    "prepare",
                    "--source-repo",
                    temporary,
                    "--sdk-root",
                    temporary,
                    "--current-apk",
                    "missing",
                    "--rollback-apk",
                    "missing",
                    "--current-commit",
                    "0" * 40,
                    "--rollback-commit",
                    "1" * 40,
                    "--kit-commit",
                    "2" * 40,
                    "--output",
                    str(output),
                ]
            )
            self.assertNotEqual(0, result.returncode)
            self.assertEqual(b"preserve-me", sentinel.read_bytes())
            self.assertEqual([sentinel], list(output.iterdir()))


class IndependentResourceTests(unittest.TestCase):
    """Real host children exercise aggregate counts and bounded output, not SDK proof."""

    def test_sixteen_children_allowed_seventeenth_refused(self) -> None:
        from tools.install_kit.common import Budget, Failure

        budget = Budget()
        for _ in range(16):
            self.assertEqual(
                b"ok", budget.run([sys.executable, "-c", "print('ok', end='')"])
            )
        with self.assertRaises(Failure) as raised:
            budget.run([sys.executable, "-c", "raise RuntimeError('must not launch')"])
        self.assertEqual("E_LIMIT", raised.exception.code)

    def test_combined_stdout_stderr_boundary(self) -> None:
        from tools.install_kit.common import Budget, Failure

        for extra in (0, 1):
            with self.subTest(extra=extra):
                script = f"import os;os.write(1,b'x'*524288);os.write(2,b'y'*{524288 + extra})"
                if extra:
                    with self.assertRaises(Failure) as raised:
                        Budget().run([sys.executable, "-c", script])
                    self.assertEqual("E_LIMIT", raised.exception.code)
                else:
                    result = Budget().run([sys.executable, "-c", script])
                    self.assertEqual(b"x" * 524288, result)
                    # Combined stdout+stderr is a limit, not a merged return format.

    def test_deadline_is_shared_not_reset_per_phase(self) -> None:
        from unittest.mock import patch
        from tools.install_kit.common import Budget, Failure

        with patch("tools.install_kit.common.time.monotonic", return_value=100.0):
            budget = Budget()
        with patch("tools.install_kit.common.time.monotonic", return_value=399.0):
            self.assertGreater(budget.tick(), 0)
        with patch("tools.install_kit.common.time.monotonic", return_value=400.001):
            with self.assertRaises(Failure) as raised:
                budget.tick()
        self.assertEqual("E_LIMIT", raised.exception.code)

    def test_read_and_digest_limits_with_real_bytes(self) -> None:
        import hashlib
        from tools.install_kit.common import Budget, Failure, digest, read

        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary).resolve() / "input"
            path.write_bytes(b"abc")
            self.assertEqual(b"abc", read(path, Budget(), 3))
            self.assertEqual(
                (3, hashlib.sha256(b"abc").hexdigest()), digest(path, Budget(), 3)
            )
            for call in (read, digest):
                with self.subTest(operation=call.__name__):
                    with self.assertRaises(Failure) as raised:
                        call(path, Budget(), 2)
                    self.assertEqual("E_LIMIT", raised.exception.code)

    def test_symlink_file_and_parent_are_both_rejected(self) -> None:
        from tools.install_kit.common import Budget, Failure, read

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            real = root / "real"
            real.mkdir()
            file = real / "input"
            file.write_bytes(b"safe")
            link = root / "file-link"
            link.symlink_to(file)
            parent = root / "dir-link"
            parent.symlink_to(real, target_is_directory=True)
            for path in (link, parent / "input"):
                with self.subTest(path=path):
                    with self.assertRaises(Failure):
                        read(path, Budget())
            self.assertEqual(b"safe", file.read_bytes())


def independent_manifest() -> dict[str, Any]:
    """Literal oracle data from accepted040, not generated by production code."""
    current = {
        "file": "samantha-0.5.0.apk",
        "bytes": 123,
        "sha256": "a" * 64,
        "certificate_sha256": "b" * 64,
        "build_commit": "0aedae66fe1d7550e5e7ea0ea14d672d3a052284",
        "software_base_commit": "757187eac6b4dda2e450b1627c80d19e5ded8ef9",
        "version_code": 5,
        "version_name": "0.5.0",
        "min_sdk": 33,
        "abis": ["arm64-v8a", "x86_64"],
    }
    rollback = dict(
        current,
        file="samantha-0.4.0-rollback.6.apk",
        bytes=456,
        build_commit="c" * 40,
        software_base_commit="e92350dd06a1a0c5fd72697b58f7135bb523f4e1",
        version_code=6,
        version_name="0.4.0-rollback.6",
    )
    return {
        "schema_version": 1,
        "application_id": "com.samantha.assistant",
        "apks": {"current": current, "rollback": rollback},
        "model": {
            "file": "Qwen3-1.7B-Q4_K_M.gguf",
            "url": "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf",
            "revision": "daeb8e2d528a760970442092f6bf1e55c3b659eb",
            "bytes": 1282439264,
            "sha256": "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5",
            "included_in_kit": False,
            "downloaded": False,
        },
        "build": {
            "jdk": "17",
            "sdk": "36",
            "build_tools": "35.0.0",
            "ndk": "28.2.13676358",
            "cmake": "3.31.6",
            "gradle_wrapper": "https://services.gradle.org/distributions/gradle-8.14.9-bin.zip",
            "rollback_version_patch_sha256": "d" * 64,
            "kit_commit": "e" * 40,
        },
        "acceptance": {
            "software_ci_url": "https://github.com/Poltava49/stella_android/actions/runs/51802572541",
            "software_candidate_commit": "0aedae66fe1d7550e5e7ea0ea14d672d3a052284",
            "hardware_status": "pending",
            "installed_certificate_status": "unverified",
        },
    }


class IndependentManifestTests(unittest.TestCase):
    def validate(self, value: object) -> object:
        from tools.install_kit.schema import validate_manifest

        return validate_manifest(value)

    def reject(self, value: object) -> None:
        from tools.install_kit.common import Failure

        with self.assertRaises(Failure):
            self.validate(value)

    def test_literal_positive_and_downloaded_history(self) -> None:
        value = independent_manifest()
        self.validate(value)
        value["model"]["downloaded"] = True
        self.validate(value)  # Generation history must not search a local cache.

    def test_every_closed_object_field_missing_or_extra(self) -> None:
        import copy

        original = independent_manifest()
        paths = [
            (),
            ("apks",),
            ("apks", "current"),
            ("apks", "rollback"),
            ("model",),
            ("build",),
            ("acceptance",),
        ]
        for path in paths:
            obj = original
            for key in path:
                obj = obj[key]
            for field in [*obj, "unexpected_command"]:
                value = copy.deepcopy(original)
                node = value
                for key in path:
                    node = node[key]
                if field in node:
                    del node[field]
                else:
                    node[field] = "touch SHOULD_NOT_EXIST"
                with self.subTest(path=path, field=field):
                    self.reject(value)

    def test_integer_fields_reject_bool_float_string_zero_negative(self) -> None:
        import copy

        for path in [
            ("schema_version",),
            ("apks", "current", "bytes"),
            ("apks", "rollback", "version_code"),
            ("apks", "current", "min_sdk"),
            ("model", "bytes"),
        ]:
            for bad in (True, False, 1.0, "1", 0, -1, None):
                value = copy.deepcopy(independent_manifest())
                node = value
                for key in path[:-1]:
                    node = node[key]
                node[path[-1]] = bad
                with self.subTest(path=path, bad=bad):
                    self.reject(value)

    def test_build_values_exact_strings(self) -> None:
        import copy

        original = independent_manifest()
        for key in original["build"]:
            for bad in (17, True, None, "wrong"):
                value = copy.deepcopy(original)
                value["build"][key] = bad
                with self.subTest(key=key, bad=bad):
                    self.reject(value)

    def test_paths_abis_and_hash_shapes(self) -> None:
        import copy

        mutations: dict[str, list[Any]] = {
            "file": ["", "../a.apk", "/a.apk", "a/b.apk", "a\\b.apk", "x\x00.apk"],
            "abis": [
                [],
                ["x86_64"],
                ["arm64-v8a", "arm64-v8a"],
                ["arm64-v8a", "riscv64"],
            ],
            "sha256": ["A" * 64, "a" * 63, "g" * 64],
            "certificate_sha256": ["B" * 64, "b" * 65],
            "build_commit": ["0" * 40, "0A" * 20],
            "software_base_commit": ["0" * 40],
            "min_sdk": [32, 34],
            "version_code": [4, 6],
            "version_name": ["0.4.0"],
        }
        for key, bad_values in mutations.items():
            for bad in bad_values:
                value = copy.deepcopy(independent_manifest())
                value["apks"]["current"][key] = bad
                with self.subTest(key=key, bad=bad):
                    self.reject(value)

    def test_model_and_acceptance_pins_cannot_be_replaced(self) -> None:
        import copy

        for section in ("model", "acceptance"):
            original = independent_manifest()
            for key, old in original[section].items():
                # downloaded accepts either boolean; certificate-status has two legal values.
                bad = "touch SHOULD_NOT_EXIST" if isinstance(old, str) else 1
                value = copy.deepcopy(original)
                value[section][key] = bad
                with self.subTest(section=section, field=key):
                    self.reject(value)

    def test_json_duplicate_keys_each_object_nonfinite_and_utf8(self) -> None:
        from tools.install_kit.common import Failure
        from tools.install_kit.schema import parse_manifest

        value = independent_manifest()
        raw = json.dumps(value, separators=(",", ":"))
        for name in (
            "schema_version",
            "current",
            "file",
            "downloaded",
            "jdk",
            "hardware_status",
        ):
            marker = json.dumps(name) + ":"
            offset = raw.index(marker)
            mutated = raw[:offset] + marker + "null," + raw[offset:]
            with self.subTest(duplicate=name), self.assertRaises(Failure):
                parse_manifest(mutated.encode())
        for bad in (b"\xff", b"{", b"NaN", b"Infinity", b"-Infinity"):
            with self.subTest(raw=bad), self.assertRaises(Failure):
                parse_manifest(bad)

    def test_manifest_size_boundary(self) -> None:
        from tools.install_kit.common import Failure
        from tools.install_kit.schema import parse_manifest

        raw = json.dumps(independent_manifest()).encode()
        parse_manifest(raw + b" " * (1048576 - len(raw)))
        with self.assertRaises(Failure) as raised:
            parse_manifest(raw + b" " * (1048577 - len(raw)))
        self.assertEqual("E_LIMIT", raised.exception.code)


class IndependentXmlTests(unittest.TestCase):
    GOOD = (
        "N: android=http://schemas.android.com/apk/res/android (line=2)\n"
        "  E: manifest (line=2)\n"
        "    A: http://schemas.android.com/apk/res/android:versionCode(0x0101021b)=5\n"
        "      E: uses-sdk (line=7)\n"
        "        A: android:minSdkVersion(0x0101020c)=33\n"
        "      E: application (line=9)\n"
    )

    def test_real_sdk_style_variable_indent_and_alias_positive(self) -> None:
        from tools.install_kit.apk import validate_xml

        validate_xml(self.GOOD)
        validate_xml(
            self.GOOD.replace("android=", "alias=").replace(
                "android:minSdk", "alias:minSdk"
            )
        )

    def test_forbidden_markers_regardless_of_value_or_namespace(self) -> None:
        from tools.install_kit.apk import validate_xml
        from tools.install_kit.common import Failure

        for attribute in (
            "http://schemas.android.com/apk/res/android:testOnly",
            "android:testOnly",
        ):
            for value in ("true", "false", "0", '"false"'):
                text = self.GOOD + f"        A: {attribute}={value}\n"
                with (
                    self.subTest(attribute=attribute, value=value),
                    self.assertRaises(Failure),
                ):
                    validate_xml(text)
        for namespace in ("", "android:"):
            with self.subTest(namespace=namespace), self.assertRaises(Failure):
                validate_xml(self.GOOD + f"      E: {namespace}instrumentation\n")

    def test_closed_grammar_and_direct_application_parent(self) -> None:
        from tools.install_kit.apk import validate_xml
        from tools.install_kit.common import Failure

        negatives = [
            self.GOOD.replace("E: manifest", "E: android:manifest"),
            self.GOOD.replace("E: application", "E: android:application"),
            self.GOOD.replace(
                "      E: application", "      E: activity\n        E: application"
            ),
            self.GOOD.replace("      E: application", "     E: application"),
            self.GOOD.replace("android:minSdkVersion", "android:x:minSdkVersion"),
            self.GOOD.replace("android:minSdkVersion", "unbound:minSdkVersion"),
            self.GOOD.replace("(line=2)", "(line=NaN)"),
            self.GOOD.replace(
                "A: http://schemas.android.com/apk/res/android:versionCode",
                "A: https://schemas.android.com/apk/res/android:versionCode",
            ),
            self.GOOD + "N: android=http://schemas.android.com/apk/res/android\n",
            self.GOOD + "      E: application\n",
            self.GOOD + "???\n",
        ]
        for text in negatives:
            with self.subTest(text=text), self.assertRaises(Failure):
                validate_xml(text)

    def test_namespace_alias_and_prefix_android_cannot_hide_testonly(self) -> None:
        from tools.install_kit.apk import validate_xml
        from tools.install_kit.common import Failure

        variants = [
            self.GOOD.replace("N: android=", "N: alias=").replace(
                "android:minSdkVersion", "alias:minSdkVersion"
            )
            + "        A: alias:testOnly=false\n",
            self.GOOD.replace(
                "N: android=http://schemas.android.com/apk/res/android",
                "N: android=urn:other",
            )
            + "        A: android:testOnly=false\n",
        ]
        for text in variants:
            with self.subTest(text=text), self.assertRaises(Failure):
                validate_xml(text)

    def test_attribute_command_looking_value_remains_data(self) -> None:
        from tools.install_kit.apk import validate_xml

        with tempfile.TemporaryDirectory() as temporary:
            marker = Path(temporary) / "SHOULD_NOT_EXIST"
            validate_xml(self.GOOD + f"        A: android:label=touch {marker}\n")
            self.assertFalse(marker.exists())

    def test_all_ascii_controls_except_record_lf_are_rejected_before_splitlines(
        self,
    ) -> None:
        from tools.install_kit.apk import validate_xml
        from tools.install_kit.common import Failure

        for number in [*range(0, 10), *range(11, 32), 127]:
            value = self.GOOD + f"        A: android:label=safe{chr(number)}value\n"
            with self.subTest(control=number), self.assertRaises(Failure):
                validate_xml(value)
        validate_xml(self.GOOD)

    def test_unicode_line_separators_are_data_not_element_boundaries(self) -> None:
        from tools.install_kit.apk import validate_xml
        from tools.install_kit.common import Failure

        for separator in ("\u2028", "\u2029"):
            text = "E: manifest\n  A: label=foo" + separator + "  E: application"
            with self.subTest(separator=repr(separator)), self.assertRaises(Failure):
                validate_xml(text)
            # Legal Unicode VALUE data is not a new token and must stay legal.
            validate_xml(
                self.GOOD + "        A: android:label=foo" + separator + "bar\n"
            )


class IndependentPublicationTests(unittest.TestCase):
    def test_no_replace_foreign_file_directory_or_symlink(self) -> None:
        from tools.install_kit.common import Failure
        from tools.install_kit.publish import publish_noreplace

        for kind in ("file", "directory", "symlink"):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary).resolve()
                stage = root / "stage"
                stage.mkdir()
                (stage / "own").write_bytes(b"new")
                output = root / "output"
                target = root / "target"
                target.write_bytes(b"foreign")
                if kind == "file":
                    output.write_bytes(b"foreign")
                elif kind == "directory":
                    output.mkdir()
                    (output / "foreign").write_bytes(b"foreign")
                else:
                    output.symlink_to(target)
                with self.assertRaises(Failure):
                    publish_noreplace(stage, output)
                self.assertEqual(b"foreign", target.read_bytes())
                if kind == "file":
                    self.assertEqual(b"foreign", output.read_bytes())
                elif kind == "directory":
                    self.assertEqual(b"foreign", (output / "foreign").read_bytes())
                else:
                    self.assertTrue(output.is_symlink())

    def test_atomic_first_publication_keeps_exact_payload(self) -> None:
        from tools.install_kit.publish import publish_noreplace

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            stage, output = root / "stage", root / "output"
            stage.mkdir()
            (stage / "own").write_bytes(b"exact")
            publish_noreplace(stage, output)
            self.assertFalse(stage.exists())
            self.assertEqual(b"exact", (output / "own").read_bytes())


class IndependentSourcePatchTests(unittest.TestCase):
    """Fixed trusted Git transport isolates patch validation, not real ancestry proof."""

    def collect_with_patch(
        self,
        patch: bytes,
        base_blob: bytes | None = None,
        rollback_blob: bytes | None = None,
    ) -> object:
        from tools.install_kit.common import Budget
        from tools.install_kit.source import collect

        licenses = [
            "licenses/ASR-NOTICES.md",
            "licenses/OpenBLAS-v0.3.20-LICENSE.txt",
            "licenses/JNA-5.18.1-LICENSE.txt",
            "licenses/Apache-2.0.txt",
            "licenses/llm/NOTICE.md",
            "licenses/llm/fixture_license.txt",
            "licenses/llm/llama_license.txt",
            "licenses/llm/qwen_license.txt",
        ]
        files = {path: b"license" for path in licenses}
        files["docs/install-kit.md"] = b"instructions"
        files["gradle/wrapper/gradle-wrapper.properties"] = (
            b"distributionSha256Sum=a74b0d619ee5e00f660528209c00d653b176ff2bdd98f449573c5817c74cb8ff\n"
        )
        removed = [
            line[1:]
            for line in patch.splitlines()
            if line.startswith(b"-") and not line.startswith(b"---")
        ]
        added = [
            line[1:]
            for line in patch.splitlines()
            if line.startswith(b"+") and not line.startswith(b"+++")
        ]
        if base_blob is None:
            base_blob = b"\n".join(removed) + b"\n"
            for field in (b"versionCode = 4", b'versionName = "0.4.0"'):
                if field not in base_blob:
                    base_blob += field + b"\n"
        if rollback_blob is None:
            rollback_blob = base_blob
            for before, after in zip(removed, added):
                rollback_blob = rollback_blob.replace(before, after, 1)
        files["app/build.gradle.kts"] = base_blob
        directories: dict[str, dict[str, bool]] = {}
        for path in files:
            parts = path.split("/")
            for i, name in enumerate(parts):
                directories.setdefault("/".join(parts[:i]), {})[name] = (
                    i < len(parts) - 1
                )

        class Transport(Budget):
            def run(
                self,
                args: list[str],
                *,
                env: dict[str, str] | None = None,
                stdin: bytes = b"",
                allow_one: bool = False,
            ) -> bytes:
                if env is None:
                    raise AssertionError("Git environment must be explicit")
                for name in (
                    "GIT_DIR",
                    "GIT_WORK_TREE",
                    "GIT_CONFIG_COUNT",
                    "GIT_CONFIG_KEY_0",
                    "GIT_CONFIG_VALUE_0",
                ):
                    if name in env:
                        raise AssertionError("Ambient Git override leaked: " + name)
                for name, expected in {
                    "GIT_NO_LAZY_FETCH": "1",
                    "GIT_NO_REPLACE_OBJECTS": "1",
                    "GIT_TERMINAL_PROMPT": "0",
                }.items():
                    if env.get(name) != expected:
                        raise AssertionError("Missing offline Git protection: " + name)
                if (
                    "--no-replace-objects" not in args
                    or "core.fsmonitor=false" not in args
                ):
                    raise AssertionError("Git hooks/fsmonitor protection missing")
                if "diff" in args and (
                    "--no-ext-diff" not in args or "--no-textconv" not in args
                ):
                    raise AssertionError("External Git diff execution not disabled")
                if "merge-base" in args:
                    return b""
                if "--name-only" in args:
                    prefix = "app/src/androidTest/java/com/samantha/assistant/"
                    return "\n".join(
                        prefix + name
                        for name in (
                            "VoiceQuestionRuntimeTest.kt",
                            "VoiceRuntimeDiagnostics.kt",
                            "VoiceRuntimeDiagnosticsIndependentTest.kt",
                            "VoiceRuntimeDiagnosticsTest.kt",
                        )
                    ).encode()
                if "diff" in args:
                    return patch
                if "cat-file" not in args:
                    raise AssertionError("Unexpected Git command")
                output = bytearray()
                for query in stdin.decode().splitlines():
                    commit, path = query.split(":", 1)
                    if path == "app/build.gradle.kts":
                        kind, data = (
                            "blob",
                            base_blob
                            if commit == "e92350dd06a1a0c5fd72697b58f7135bb523f4e1"
                            else rollback_blob,
                        )
                        if data is None:
                            raise AssertionError(
                                "Missing independent source fixture blob"
                            )
                    elif path in files:
                        kind, data = "blob", files[path]
                    else:
                        kind = "tree"
                        data = b"".join(
                            ("40000" if directory else "100644").encode()
                            + b" "
                            + name.encode()
                            + b"\0"
                            + b"\0" * 20
                            for name, directory in sorted(directories[path].items())
                        )
                    output.extend(
                        f"{'0' * 40} {kind} {len(data)}\n".encode() + data + b"\n"
                    )
                return bytes(output)

        with tempfile.TemporaryDirectory() as temporary:
            return collect(
                Path(temporary).resolve(),
                "0aedae66fe1d7550e5e7ea0ea14d672d3a052284",
                "c" * 40,
                "e" * 40,
                Transport(),
            )

    def test_exact_two_field_patch_positive_control(self) -> None:
        self.collect_with_patch(
            b"diff --git a/app/build.gradle.kts b/app/build.gradle.kts\n"
            b"--- a/app/build.gradle.kts\n+++ b/app/build.gradle.kts\n"
            b'@@ -1,2 +1,2 @@\n-versionCode = 4\n-versionName = "0.4.0"\n'
            b'+versionCode = 6\n+versionName = "0.4.0-rollback.6"\n'
        )

    def test_single_version_field_patch_is_not_exact_rollback(self) -> None:
        from tools.install_kit.common import Failure

        for removed, added in (
            (b"versionCode = 4", b"versionCode = 6"),
            (b'versionName = "0.4.0"', b'versionName = "0.4.0-rollback.6"'),
        ):
            patch = (
                b"diff --git a/app/build.gradle.kts b/app/build.gradle.kts\n"
                b"--- a/app/build.gradle.kts\n+++ b/app/build.gradle.kts\n"
                b"@@ -1 +1 @@\n-" + removed + b"\n+" + added + b"\n"
            )
            with self.subTest(removed=removed):
                with self.assertRaises(Failure) as raised:
                    self.collect_with_patch(patch)
                self.assertEqual("E_SOURCE", raised.exception.code)

    def test_ambient_git_config_is_removed_at_transport_boundary(self) -> None:
        from unittest.mock import patch

        with patch.dict(
            "os.environ",
            {
                "GIT_CONFIG_COUNT": "1",
                "GIT_CONFIG_KEY_0": "core.fsmonitor",
                "GIT_CONFIG_VALUE_0": "touch SHOULD_NOT_EXIST",
                "GIT_DIR": "/nonexistent",
                "GIT_WORK_TREE": "/nonexistent",
            },
        ):
            self.test_exact_two_field_patch_positive_control()

    def test_both_version_fields_on_one_physical_line_are_valid(self) -> None:
        self.collect_with_patch(
            b"diff --git a/app/build.gradle.kts b/app/build.gradle.kts\n"
            b"--- a/app/build.gradle.kts\n+++ b/app/build.gradle.kts\n"
            b'@@ -1 +1 @@\n-defaultConfig { versionCode = 4; versionName = "0.4.0" }\n'
            b'+defaultConfig { versionCode = 6; versionName = "0.4.0-rollback.6" }\n'
        )

    def test_changed_context_or_extra_edit_in_whole_blob_is_rejected(self) -> None:
        from tools.install_kit.common import Failure

        base = b'prefix\nversionCode = 4\nversionName = "0.4.0"\nsuffix\n'
        changed = b'prefix\nversionCode = 6\nversionName = "0.4.0-rollback.6"\nsuffix\n'
        patch = (
            b"diff --git a/app/build.gradle.kts b/app/build.gradle.kts\n"
            b"--- a/app/build.gradle.kts\n+++ b/app/build.gradle.kts\n"
            b'@@ -2,2 +2,2 @@\n-versionCode = 4\n-versionName = "0.4.0"\n'
            b'+versionCode = 6\n+versionName = "0.4.0-rollback.6"\n'
        )
        for bad in (
            changed.replace(b"prefix", b"extraEdit"),
            changed.replace(b"prefix\n", b"") + b"prefix\n",
        ):
            with self.subTest(blob=bad), self.assertRaises(Failure):
                self.collect_with_patch(patch, base, bad)


class IndependentApkContentTests(unittest.TestCase):
    def inspect_zip(
        self,
        name: str,
        data: bytes,
        badging: bytes | None = None,
        raw_archive: bytes | None = None,
    ) -> object:
        import zipfile
        from tools.install_kit.apk import inspect
        from tools.install_kit.common import Budget

        class SdkBoundary(Budget):
            def run(
                self,
                args: list[str],
                *,
                env: dict[str, str] | None = None,
                stdin: bytes = b"",
                allow_one: bool = False,
            ) -> bytes:
                if "verify" in args:
                    return (
                        "Signer #1 certificate SHA-256 digest: " + "b" * 64 + "\n"
                    ).encode()
                if "badging" in args:
                    if badging is not None:
                        return badging
                    return (
                        b"package: name='com.samantha.assistant' versionCode='5' versionName='0.5.0'\n"
                        b"minSdkVersion:'33'\nnative-code: 'arm64-v8a'\n"
                    )
                if "xmltree" in args:
                    return IndependentXmlTests.GOOD.encode()
                raise AssertionError("Unexpected SDK operation")

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            (root / "apksigner").write_bytes(b"stub")
            path = root / "current.apk"
            if raw_archive is None:
                with zipfile.ZipFile(path, "w") as archive:
                    archive.writestr(name, data)
            else:
                path.write_bytes(raw_archive)
            return inspect(path, root, {}, SdkBoundary())

    def test_plain_asset_positive_control(self) -> None:
        self.inspect_zip("assets/notice.txt", b"public license")

    def test_renamed_gguf_signature_is_not_allowed_by_extension(self) -> None:
        from tools.install_kit.common import Failure

        with self.assertRaises(Failure):
            self.inspect_zip("assets/innocent.dat", b"GGUF\x03\0\0\0" + b"\0" * 64)

    def test_actual_sdk35_badging_format_positive(self) -> None:
        # Captured real G metadata: format fixture only, NOT APK T provenance.
        raw = b"package: name='com.samantha.assistant' versionCode='5' versionName='0.5.0' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'\nminSdkVersion:'33'\ntargetSdkVersion:'36'\nuses-permission: name='android.permission.RECORD_AUDIO'\nuses-permission: name='android.permission.BLUETOOTH_CONNECT'\nuses-permission: name='android.permission.POST_NOTIFICATIONS'\nuses-permission: name='android.permission.FOREGROUND_SERVICE'\nuses-permission: name='android.permission.FOREGROUND_SERVICE_MICROPHONE'\nuses-permission: name='android.permission.MODIFY_AUDIO_SETTINGS'\nuses-permission: name='android.permission.WAKE_LOCK'\napplication-label:'\xd0\xa1\xd0\xb0\xd0\xbc\xd0\xb0\xd0\xbd\xd1\x82\xd0\xb0'\napplication-icon-160:'res/drawable/ic_samantha.xml'\napplication: label='\xd0\xa1\xd0\xb0\xd0\xbc\xd0\xb0\xd0\xbd\xd1\x82\xd0\xb0' icon='res/drawable/ic_samantha.xml'\napplication-debuggable\nlaunchable-activity: name='com.samantha.assistant.HomeActivity'  label='' icon=''\nfeature-group: label=''\n  uses-feature: name='android.hardware.faketouch'\n  uses-implied-feature: name='android.hardware.faketouch' reason='default feature for all apps'\n  uses-feature: name='android.hardware.microphone'\n  uses-implied-feature: name='android.hardware.microphone' reason='requested android.permission.RECORD_AUDIO permission'\nmain\nother-activities\nother-services\nsupports-screens: 'small' 'normal' 'large' 'xlarge'\nsupports-any-density: 'true'\nlocales: '--_--'\ndensities: '160'\nnative-code: 'arm64-v8a' 'x86_64'\n"
        self.inspect_zip("assets/notice.txt", b"public license", raw)

    def test_invalid_signature_metadata_utf8_is_integrity_failure(self) -> None:
        from unittest.mock import patch
        from tools.install_kit.apk import certificate
        from tools.install_kit.common import Budget, Failure

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            path = root / "current.apk"
            path.write_bytes(b"fixture")
            (root / "apksigner").write_bytes(b"fixture")
            with patch.object(Budget, "run", return_value=b"\xff"):
                with self.assertRaises(Failure) as raised:
                    certificate(path, root, {}, Budget())
                self.assertEqual("E_INTEGRITY", raised.exception.code)

    def test_invalid_utf8_zip_entry_name_is_integrity_failure(self) -> None:
        import io
        import struct
        import zipfile
        from tools.install_kit.common import Failure

        # SDK-success boundary isolates ZIP parser classification, not signature bypass.
        stream = io.BytesIO()
        with zipfile.ZipFile(stream, "w") as archive:
            archive.writestr(
                zipfile.ZipInfo("a", (2020, 1, 1, 0, 0, 0)), b"public-fixture"
            )
        data = bytearray(stream.getvalue())
        for signature, flag_offset, name_offset in (
            (b"PK\x03\x04", 6, 30),
            (b"PK\x01\x02", 8, 46),
        ):
            position = data.index(signature)
            flags = struct.unpack_from("<H", data, position + flag_offset)[0]
            struct.pack_into("<H", data, position + flag_offset, flags | 0x800)
            data[position + name_offset] = 0xFF
        with self.assertRaises(Failure) as raised:
            self.inspect_zip("unused", b"", raw_archive=bytes(data))
        self.assertEqual("E_INTEGRITY", raised.exception.code)


class IndependentJavaEnvironmentTests(unittest.TestCase):
    def test_java_version_stderr_is_valid_jdk_observation(self) -> None:
        from unittest.mock import patch
        from tools.install_kit.apk import environment
        from tools.install_kit.common import Budget

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            java = root / "jdk/bin/java"
            java.parent.mkdir(parents=True)
            java.write_text("#!/bin/sh\nprintf 'openjdk version \"17.0.19\"\\n' >&2\n")
            java.chmod(0o700)
            tools = root / "sdk/build-tools/35.0.0"
            tools.mkdir(parents=True)
            for name in ("apksigner", "aapt2"):
                (tools / name).write_bytes(b"fixture")
            (tools / "source.properties").write_text("Pkg.Revision=35.0.0\n")
            with patch.dict("os.environ", {"JAVA_HOME": str(root / "jdk")}):
                actual, _ = environment(root / "sdk", Budget())
            self.assertEqual(tools, actual)


class IndependentPayloadInventoryTests(unittest.TestCase):
    FILES = (
        "samantha-0.5.0.apk",
        "samantha-0.4.0-rollback.6.apk",
        "manifest.json",
        "INSTALL.md",
        "licenses/ASR-NOTICES.md",
        "licenses/OpenBLAS-v0.3.20-LICENSE.txt",
        "licenses/JNA-5.18.1-LICENSE.txt",
        "licenses/Apache-2.0.txt",
        "licenses/llm/NOTICE.md",
        "licenses/llm/fixture_license.txt",
        "licenses/llm/llama_license.txt",
        "licenses/llm/qwen_license.txt",
    )

    def fill(self, root: Path) -> None:
        for name in self.FILES:
            path = root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"inventory-fixture")

    def test_exact_twelve_files_and_no_extra_empty_directory(self) -> None:
        from tools.install_kit.kit import inventory
        from tools.install_kit.common import Failure

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            self.fill(root)
            inventory(root)
            (root / "unexpected-empty").mkdir()
            with self.assertRaises(Failure):
                inventory(root)

    def test_each_payload_file_required_and_symlink_not_substitute(self) -> None:
        from tools.install_kit.kit import inventory
        from tools.install_kit.common import Failure

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve()
            self.fill(root)
            for name in self.FILES:
                with self.subTest(name=name):
                    path = root / name
                    data = path.read_bytes()
                    path.unlink()
                    with self.assertRaises(Failure):
                        inventory(root)
                    path.symlink_to(
                        root / "INSTALL.md"
                        if name != "INSTALL.md"
                        else root / "manifest.json"
                    )
                    with self.assertRaises(Failure):
                        inventory(root)
                    path.unlink()
                    path.write_bytes(data)
            inventory(root)

    def test_foreign_payload_rejected_without_removing_it(self) -> None:
        from tools.install_kit.kit import inventory
        from tools.install_kit.common import Failure

        for name in (
            "signing.keystore",
            "notes.txt",
            "speech.wav",
            "model.bin",
            "test.apk",
        ):
            with self.subTest(name=name), tempfile.TemporaryDirectory() as temporary:
                root = Path(temporary).resolve()
                self.fill(root)
                foreign = root / name
                foreign.write_bytes(b"private-fixture-not-real-userdata")
                before = {
                    p.relative_to(root).as_posix(): p.read_bytes()
                    for p in root.rglob("*")
                    if p.is_file()
                }
                with self.assertRaises(Failure):
                    inventory(root)
                after = {
                    p.relative_to(root).as_posix(): p.read_bytes()
                    for p in root.rglob("*")
                    if p.is_file()
                }
                self.assertEqual(before, after)
