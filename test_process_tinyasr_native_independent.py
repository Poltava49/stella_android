"""Independent finite portable-input boundaries; no real network/compiler effects."""

from __future__ import annotations

import copy
import hashlib
import io
import json
from pathlib import Path
import shutil
import stat
import tarfile
import tempfile
from typing import Any
import unittest
from unittest.mock import patch
import zipfile

import yaml

from tools import prepare_tinyasr_native as p
from tools.process.android_policy import valid_jobs

REPO = Path(__file__).resolve().parent
LINUX = "x86_64-unknown-linux-gnu"


def limits() -> dict[str, int]:
    return {
        "overallSeconds": 60,
        "getSeconds": 1,
        "unpackSeconds": 1,
        "installSeconds": 1,
        "buildSeconds": 1,
        "stopGraceSeconds": 1,
        "maxEntries": 2,
        "maxExpandedBytes": 4,
        "maxRawMetadataBytes": 32768,
        "maxPathBytes": 120,
        "maxCompressionRatio": 100,
        "maxDiskBytes": 2**31,
        "minFreeBytes": 1,
        "maxCommandOutputBytes": 4096,
    }


class HeaderBytes:
    def __init__(self, value: bytes) -> None:
        self.value = io.BytesIO(value)

    def recv(self, count: int) -> bytes:
        return self.value.read(count)


class PortableNativeIndependentTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory(prefix="portable106-independent-")
        self.root = Path(self.temp.name).resolve()
        self.addCleanup(self.temp.cleanup)
        self.addCleanup(patch.stopall)
        patch(
            "socket.create_connection", side_effect=AssertionError("No real HTTP")
        ).start()
        patch("subprocess.Popen", side_effect=AssertionError("No real process")).start()
        self.sentinel = self.root / "foreign"
        self.sentinel.write_bytes(b"foreign immutable bytes")

    def tearDown(self) -> None:
        self.assertEqual(b"foreign immutable bytes", self.sentinel.read_bytes())

    def test_p01_exact_manifest_mutants_and_duplicate_json_refuse(self) -> None:
        original = (REPO / "config/tinyasr/toolchain-inputs.json").read_bytes()
        accepted = p.load_inputs(REPO / "config/tinyasr/toolchain-inputs.json")
        mutations: list[dict[str, Any]] = []
        for field, replacement in (("extra", 1), ("androidApi", True)):
            bad = copy.deepcopy(accepted)
            bad[field] = replacement
            mutations.append(bad)
        for field in ("sha256", "lockSha256"):
            bad = copy.deepcopy(accepted)
            bad["source"][field] = "0" * 64
            mutations.append(bad)
        bad = copy.deepcopy(accepted)
        bad["hosts"]["unknown-host"] = bad["hosts"].pop(LINUX)
        mutations.append(bad)
        bad = copy.deepcopy(accepted)
        bad["profile"]["targets"] = ["x86_64-linux-android"]
        mutations.append(bad)
        for index, value in enumerate(mutations):
            with self.subTest(mutant=index):
                path = self.root / f"input-{index}.json"
                path.write_text(json.dumps(value))
                with self.assertRaises(ValueError):
                    p.load_inputs(path)
        duplicate = self.root / "duplicate.json"
        duplicate.write_bytes(
            original.replace(b'"version": 1', b'"version": 1, "version": 1', 1)
        )
        self.assertNotEqual(original, duplicate.read_bytes())
        with self.assertRaises(ValueError):
            p.load_inputs(duplicate)
        self.assertEqual(
            original, (REPO / "config/tinyasr/toolchain-inputs.json").read_bytes()
        )

    def test_p02_first_short_fetch_stops_exact_production_plan(self) -> None:
        config = p.load_inputs(REPO / "config/tinyasr/toolchain-inputs.json")
        cache = self.root / "cache"
        cache.mkdir()
        calls: list[dict[str, Any]] = []

        def fetch(row: dict[str, Any], destination: Path, seconds: float) -> None:
            self.assertGreater(seconds, 0)
            calls.append(row)
            destination.write_bytes(b"short")

        with patch(
            "shutil.disk_usage", return_value=shutil._ntuple_diskusage(2**40, 0, 2**40)
        ):
            with self.assertRaisesRegex(ValueError, "Exact byte pin"):
                p.acquire(
                    config,
                    cache,
                    self.root / "sdk",
                    {},
                    LINUX,
                    True,
                    limits(),
                    p.Deadline(10),
                    fetch,
                )
        self.assertEqual([config["hosts"][LINUX]["rust"][0]], calls)
        self.assertEqual(
            [calls[0]["filename"] + ".stage"],
            [x.name for x in (cache / "archives").iterdir()],
        )
        self.assertEqual(b"short", next((cache / "archives").iterdir()).read_bytes())
        self.assertFalse((cache / "acquire.json").exists())

    def test_p02_http_headers_and_expired_clock_stop_before_effect(self) -> None:
        good = b"HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\n"
        self.assertEqual([b"3"], p.http_header(HeaderBytes(good), 3)[b"content-length"])
        for raw in (
            good.replace(b"200", b"302"),
            good.replace(
                b"Content-Length: 3", b"Content-Length: 3\r\nContent-Length: 3"
            ),
            good.replace(b"Content-Length: 3", b"Content-Length: 4"),
            good.replace(b"\r\n\r\n", b"\r\nTransfer-Encoding: chunked\r\n\r\n"),
            good[:-1],
        ):
            with self.subTest(header=raw), self.assertRaises(ValueError):
                p.http_header(HeaderBytes(raw), 3)
        clock = iter((0.0, 1.0))
        budget = p.Deadline(1, lambda: next(clock))
        with self.assertRaisesRegex(ValueError, "expired"):
            budget.left()
        with patch(
            "shutil.disk_usage", return_value=shutil._ntuple_diskusage(100, 99, 1)
        ):
            with self.assertRaisesRegex(ValueError, "reserve"):
                p.reserve(self.root, 1, limits())

    def tar(self, name: str, members: list[tarfile.TarInfo]) -> Path:
        archive = self.root / name
        with tarfile.open(archive, "w:gz") as out:
            for member in members:
                out.addfile(
                    member, io.BytesIO(b"x" * member.size) if member.isfile() else None
                )
        return archive

    def test_p03_tar_duplicate_link_count_and_size_exact_boundaries(self) -> None:
        regular = tarfile.TarInfo("pkg/file")
        regular.size = 4
        good = self.tar("good.tgz", [regular])
        self.assertEqual(
            {"members": 1, "expandedBytes": 4},
            p.unpack_tar(good, self.root / "good", limits()),
        )
        link = tarfile.TarInfo("pkg/link")
        link.type = tarfile.SYMTYPE
        link.linkname = "../../foreign"
        too_big = tarfile.TarInfo("pkg/big")
        too_big.size = 5
        extras = [tarfile.TarInfo(f"pkg/extra-{n}") for n in range(3)]
        for index, members in enumerate(
            ([regular, regular], [link], [too_big], extras)
        ):
            with self.subTest(case=index), self.assertRaises(ValueError):
                p.unpack_tar(
                    self.tar(f"bad-{index}.tgz", members),
                    self.root / f"bad-{index}",
                    limits(),
                )

    def test_p03_zip_crc_duplicate_and_symlink_refuse(self) -> None:
        for index, kind in enumerate(("crc", "duplicate", "link")):
            archive = self.root / f"{kind}.zip"
            with zipfile.ZipFile(archive, "w") as out:
                member = zipfile.ZipInfo("ndk/file")
                member.create_system = 3
                member.external_attr = (
                    (stat.S_IFLNK | 0o777) << 16
                    if kind == "link"
                    else (stat.S_IFREG | 0o644) << 16
                )
                out.writestr(member, b"xyz")
                if kind == "duplicate":
                    out.writestr("ndk/file", b"z")
            if kind == "crc":
                raw = archive.read_bytes()
                self.assertEqual(1, raw.count(b"xyz"))
                archive.write_bytes(raw.replace(b"xyz", b"bad", 1))
            with (
                self.subTest(kind=kind),
                self.assertRaises((ValueError, zipfile.BadZipFile)),
            ):
                p.unpack_zip(archive, self.root / f"zip-{index}", limits(), "ndk")

    def test_p03_publication_fsync_fault_keeps_addressed_paths(self) -> None:
        for after_effect in (False, True):
            with self.subTest(after_effect=after_effect):
                stage = self.root / f"stage-{after_effect}"
                final = self.root / f"final-{after_effect}"
                stage.write_bytes(b"owned")
                original_sync = p.fsync_dir

                def sync(path: Path) -> None:
                    if after_effect:
                        original_sync(path)
                    raise OSError("finite directory sync fault")

                with (
                    patch.object(p, "fsync_dir", side_effect=sync),
                    self.assertRaises(OSError),
                ):
                    p.no_overwrite_publish(stage, final)
                self.assertEqual(b"owned", stage.read_bytes())
                self.assertEqual(b"owned", final.read_bytes())
                self.assertEqual(stage.stat().st_ino, final.stat().st_ino)

    def test_p04_environment_and_real_elf_parser_reject_ambiguous_members(self) -> None:
        for target in ("aarch64-linux-android", "x86_64-linux-android"):
            with patch.dict(
                "os.environ",
                {
                    "RUSTFLAGS": "-C target-cpu=native",
                    "CARGO_ENCODED_RUSTFLAGS": "ambient",
                    "RUSTUP_TOOLCHAIN": "other",
                },
            ):
                env = p.clean_env(
                    self.root / "rust", self.root / "ndk", self.root, target
                )
            self.assertEqual("true", env["CARGO_NET_OFFLINE"])
            self.assertEqual("false", env["CARGO_PROFILE_RELEASE_LTO"])
            self.assertEqual("1", env["CARGO_BUILD_JOBS"])
            self.assertEqual(
                "-C relocation-model=pic -C embed-bitcode=no", env["RUSTFLAGS"]
            )
            self.assertNotIn("CARGO_ENCODED_RUSTFLAGS", env)
            self.assertNotIn("RUSTUP_TOOLCHAIN", env)
        good = "File: a.a(x.o)\nELF Header:\n Class: ELF64\n Type: REL (Relocatable file)\n Machine: AArch64\n"
        for bad in (
            good.replace("x.o)", "x.o"),
            good + "ELF Header:\n",
            good + " Class: ELF32\n",
            "Mach-O\n" + good,
        ):
            with self.subTest(elf=bad), self.assertRaises(ValueError):
                p.validate_elf_archive(bad, "arm64-v8a")

    def test_p05_measurement_protocol_needs_no_future_output_pin(self) -> None:
        protocol = {
            "version": 1,
            "inputsSha256": p.INPUT_SHA,
            "host": LINUX,
            "mode": "measurement",
            "limits": limits(),
        }
        path = self.root / "measurement.json"
        path.write_text(json.dumps(protocol))
        pin = hashlib.sha256(path.read_bytes()).hexdigest()
        self.assertEqual(protocol, p.load_protocol(path, pin, LINUX, True))
        with self.assertRaisesRegex(ValueError, "binding"):
            p.load_protocol(path, pin, LINUX, False)
        before = (REPO / "config/tinyasr/native-inputs.json").read_bytes()
        protocol["mode"] = "strict"
        path.write_text(json.dumps(protocol))
        pin = hashlib.sha256(path.read_bytes()).hexdigest()
        with self.assertRaisesRegex(ValueError, "not admitted"):
            p.prepare(
                "build",
                REPO,
                self.root / "sdk",
                self.root / "cache",
                self.root / "output",
                path,
                pin,
                host=LINUX,
            )
        self.assertFalse((self.root / "output").exists())
        self.assertFalse((self.root / "cache").exists())
        self.assertEqual(
            before, (REPO / "config/tinyasr/native-inputs.json").read_bytes()
        )

    def test_p06_each_normal_job_order_and_bootstrap_substitution(self) -> None:
        jobs = yaml.safe_load((REPO / ".github/workflows/check.yml").read_text())[
            "jobs"
        ]
        self.assertTrue(valid_jobs(jobs))
        for job in ("android", "ui"):
            runs = [step["run"] for step in jobs[job]["steps"] if "run" in step]
            preparation = next(
                run for run in runs if "tools.prepare_tinyasr_native acquire" in run
            )
            self.assertLess(
                preparation.index(" acquire "), preparation.index(" build --offline ")
            )
            self.assertLess(
                preparation.index(" build --offline "),
                preparation.index("tools.verify_tinyasr_inputs native"),
            )
        mutant = copy.deepcopy(jobs)
        run = mutant["tinyasr-linux-bootstrap"]["steps"][1]["run"]
        mutant["tinyasr-linux-bootstrap"]["steps"][1]["run"] = run.replace(
            "build --offline --measurement-only", "build --offline"
        )
        self.assertFalse(valid_jobs(mutant))
