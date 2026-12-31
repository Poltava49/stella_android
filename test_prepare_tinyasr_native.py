"""Author synthetic checks; no network, compiler or accepted Linux measurement."""

from __future__ import annotations

import copy
import hashlib
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import yaml

from tools import prepare_tinyasr_native as p
from tools.process.android_policy import valid_jobs

REPO = Path(__file__).resolve().parent


def fixture_limits() -> dict[str, int]:
    return {
        "overallSeconds": 60,
        "getSeconds": 1,
        "unpackSeconds": 1,
        "installSeconds": 1,
        "buildSeconds": 1,
        "stopGraceSeconds": 1,
        "maxEntries": 4,
        "maxExpandedBytes": 4096,
        "maxRawMetadataBytes": 32768,
        "maxPathBytes": 200,
        "maxCompressionRatio": 100,
        "maxDiskBytes": 65536,
        "minFreeBytes": 1,
        "maxCommandOutputBytes": 4096,
    }


class PortableNativeAuthorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory(prefix="portable106-author-")
        self.root = Path(self.temp.name).resolve()
        self.sentinel = patch(
            "socket.create_connection",
            side_effect=AssertionError("Real socket forbidden"),
        )
        self.sentinel.start()
        self.process = patch(
            "subprocess.Popen", side_effect=AssertionError("Real process forbidden")
        )
        self.process.start()

    def tearDown(self) -> None:
        self.process.stop()
        self.sentinel.stop()
        self.temp.cleanup()

    def test_exact_input_matrix_and_mutant_before_any_effect(self) -> None:
        data = p.load_inputs(REPO / "config/tinyasr/toolchain-inputs.json")
        self.assertEqual(
            {"aarch64-apple-darwin", "x86_64-unknown-linux-gnu"}, set(data["hosts"])
        )
        self.assertEqual(5, len(data["hosts"]["x86_64-unknown-linux-gnu"]["rust"]))
        bad = self.root / "input.json"
        data["androidApi"] = True
        bad.write_text(json.dumps(data))
        with self.assertRaises(ValueError):
            p.load_inputs(bad)

    def test_cold_plan_has_exact_five_plus_optional_ndk(self) -> None:
        data = p.load_inputs(REPO / "config/tinyasr/toolchain-inputs.json")
        self.assertEqual(
            6, len(p.acquisition_plan(data, "x86_64-unknown-linux-gnu", False))
        )
        self.assertEqual(
            5, len(p.acquisition_plan(data, "x86_64-unknown-linux-gnu", True))
        )
        ndk = p.acquisition_plan(data, "x86_64-unknown-linux-gnu", False)[-1]
        self.assertEqual(722261334, ndk["bytes"])
        self.assertEqual("sha1", ndk["checksum"]["algorithm"])
        self.assertEqual(
            "a7b54a5de87fecd125a17d54f73c446199e72a64", ndk["checksum"]["value"]
        )

    def test_stream_real_hash_and_short_body_preserve_partial(self) -> None:
        raw = b"synthetic toolchain bytes"
        out = self.root / "ok"
        p.stream_exact(
            io.BytesIO(raw), out, len(raw), "sha256", hashlib.sha256(raw).hexdigest()
        )
        self.assertEqual(raw, out.read_bytes())
        bad = self.root / "partial"
        with self.assertRaises(ValueError):
            p.stream_exact(
                io.BytesIO(raw[:-1]),
                bad,
                len(raw),
                "sha256",
                hashlib.sha256(raw).hexdigest(),
            )
        self.assertEqual(raw[:-1], bad.read_bytes())
        wrong = self.root / "wrong"
        with self.assertRaises(ValueError):
            p.stream_exact(io.BytesIO(raw), wrong, len(raw), "sha256", "0" * 64)

    def test_owned_cache_foreign_marker_and_no_overwrite(self) -> None:
        cache = self.root / "cache"
        p.owned_cache(cache, "x86_64-unknown-linux-gnu", 4096)
        marker = (cache / p.MARKER).read_bytes()
        with self.assertRaises(ValueError):
            p.owned_cache(cache, "aarch64-apple-darwin", 4096)
        self.assertEqual(marker, (cache / p.MARKER).read_bytes())
        stage = self.root / "stage"
        final = self.root / "final"
        stage.write_bytes(b"new")
        final.write_bytes(b"foreign")
        with self.assertRaises(FileExistsError):
            p.no_overwrite_publish(stage, final)
        self.assertEqual(b"foreign", final.read_bytes())
        self.assertEqual(b"new", stage.read_bytes())

    def tar(self, name: str) -> Path:
        out = self.root / "fixture.tar.gz"
        with tarfile.open(out, "w:gz") as archive:
            info = tarfile.TarInfo(name)
            info.size = 3
            info.mode = 0o644
            archive.addfile(info, io.BytesIO(b"abc"))
        return out

    def test_tar_regular_fixture_and_traversal_refusal(self) -> None:
        result = p.unpack_tar(
            self.tar("pkg/file"), self.root / "valid", fixture_limits()
        )
        self.assertEqual({"members": 1, "expandedBytes": 3}, result)
        self.assertEqual(b"abc", (self.root / "valid/pkg/file").read_bytes())
        other = self.root / "unsafe.tar.gz"
        self.tar("../foreign").rename(other)
        with self.assertRaises(ValueError):
            p.unpack_tar(other, self.root / "unsafe", fixture_limits())
        self.assertFalse((self.root / "foreign").exists())

    def test_zip_regular_fixture_and_traversal_refusal(self) -> None:
        archive = self.root / "fixture.zip"
        with zipfile.ZipFile(archive, "w") as z:
            z.writestr("ndk/file", b"abc")
        self.assertEqual(
            {"members": 1, "expandedBytes": 3},
            p.unpack_zip(archive, self.root / "zip", fixture_limits(), "ndk"),
        )
        bad = self.root / "bad.zip"
        with zipfile.ZipFile(bad, "w") as z:
            z.writestr("ndk/../foreign", b"abc")
        with self.assertRaises(ValueError):
            p.unpack_zip(bad, self.root / "badzip", fixture_limits(), "ndk")
        self.assertFalse((self.root / "foreign").exists())

    def test_elf_member_parser_requires_exact_class_machine_rel(self) -> None:
        good = "File: archive(member.o)\nELF Header:\n  Class: ELF64\n  Type: REL (Relocatable file)\n  Machine: AArch64\n"
        self.assertEqual(1, p.validate_elf_archive(good, "arm64-v8a"))
        for bad in [
            good.replace("ELF64", "ELF32"),
            good.replace("REL (Relocatable file)", "DYN (Shared object file)"),
            good.replace("AArch64", "Other"),
        ]:
            with self.assertRaises(ValueError):
                p.validate_elf_archive(bad, "arm64-v8a")

    def test_linux_normal_refuses_without_future_profile_before_effects(self) -> None:
        protocol = {
            "version": 1,
            "inputsSha256": p.INPUT_SHA,
            "host": "x86_64-unknown-linux-gnu",
            "mode": "strict",
            "limits": fixture_limits(),
        }
        path = self.root / "protocol.json"
        path.write_text(json.dumps(protocol))
        with self.assertRaisesRegex(ValueError, "not admitted"):
            p.prepare(
                "acquire",
                REPO,
                self.root / "sdk",
                self.root / "cache",
                self.root / "native",
                path,
                hashlib.sha256(path.read_bytes()).hexdigest(),
                host="x86_64-unknown-linux-gnu",
            )
        self.assertFalse((self.root / "cache").exists())

    def test_env_flags_and_original_clock_are_closed(self) -> None:
        with patch.dict(
            "os.environ", {"RUSTFLAGS": "host cpu", "RUSTUP_TOOLCHAIN": "other"}
        ):
            env = p.clean_env(
                self.root / "rust",
                self.root / "ndk",
                self.root,
                "aarch64-linux-android",
            )
        self.assertEqual(
            "-C relocation-model=pic -C embed-bitcode=no", env["RUSTFLAGS"]
        )
        self.assertEqual("true", env["CARGO_NET_OFFLINE"])
        self.assertNotIn("RUSTUP_TOOLCHAIN", env)
        times = iter([1.0, 0.0])
        budget = p.Deadline(1, lambda: next(times))
        with self.assertRaises(ValueError):
            budget.left()

    def test_workflow_bootstrap_has_no_gradle_and_policy_rejects_drop(self) -> None:
        jobs = yaml.safe_load((REPO / ".github/workflows/check.yml").read_text())[
            "jobs"
        ]
        self.assertTrue(valid_jobs(jobs))
        bootstrap = jobs["tinyasr-linux-bootstrap"]
        run = bootstrap["steps"][1]["run"]
        self.assertIn("--measurement-only", run)
        self.assertNotIn("gradlew", run)
        self.assertNotIn("verify_tinyasr_inputs", run)
        mutant = copy.deepcopy(jobs)
        del mutant["android"]["steps"][1]
        self.assertFalse(valid_jobs(mutant))
