"""Finite diagnostics regressions. Local toy files only; no bootstrap or native run."""

from __future__ import annotations

from contextlib import ExitStack
import hashlib
import json
from pathlib import Path
import tempfile
from typing import Any
import unittest
from unittest.mock import patch

from tools import prepare_tinyasr_native as subject

REPO = Path(__file__).resolve().parent
LINUX = "x86_64-unknown-linux-gnu"


def digest(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def finite_limits() -> dict[str, int]:
    return {
        "overallSeconds": 30, "getSeconds": 1, "unpackSeconds": 1,
        "installSeconds": 1, "buildSeconds": 1, "stopGraceSeconds": 1,
        "maxEntries": 32, "maxExpandedBytes": 1048576,
        "maxRawMetadataBytes": 32768, "maxPathBytes": 4096,
        "maxCompressionRatio": 100, "maxDiskBytes": 2**31,
        "minFreeBytes": 1, "maxCommandOutputBytes": 4096,
    }


class LinuxDiagnosticIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory(prefix="linux-diagnostic-independent-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve(strict=True)
        self.stack = ExitStack()
        self.addCleanup(self.stack.close)
        self.stack.enter_context(patch("socket.create_connection", side_effect=AssertionError("No HTTP")))
        self.stack.enter_context(patch("subprocess.Popen", side_effect=AssertionError("No external command")))
        self.original_helper = (REPO / "tools/prepare_tinyasr_native.py").read_bytes()
        self.pins = {name: (REPO / name).read_bytes() for name in (
            "config/tinyasr/toolchain-inputs.json", "config/tinyasr/native-inputs.json")}

    def tearDown(self) -> None:
        self.assertEqual(self.original_helper, (REPO / "tools/prepare_tinyasr_native.py").read_bytes())
        for name, raw in self.pins.items():
            self.assertEqual(raw, (REPO / name).read_bytes())

    def forbidden_runner(self, *args: Any, **kwargs: Any) -> Any:
        self.fail("No installer/compiler/tool command is allowed")

    def forbidden_fetch(self, *args: Any, **kwargs: Any) -> Any:
        self.fail("No acquisition is allowed")

    def write_json(self, path: Path, value: Any) -> bytes:
        path.parent.mkdir(parents=True, exist_ok=True)
        raw = json.dumps(value, sort_keys=True).encode()
        path.write_bytes(raw)
        return raw

    def fixture(self, name: str) -> tuple[Path, Path, Path, Path, Path]:
        root = self.root / name
        root.mkdir()
        toy = root / "toy-repo"
        toy.mkdir()
        sdk = root / "sdk"
        cache = root / "cache"
        output = root / "output"
        protocol = root / "protocol.json"
        self.write_json(protocol, {"version": 1, "inputsSha256": subject.INPUT_SHA,
            "host": LINUX, "mode": "measurement", "limits": finite_limits()})
        return toy, sdk, cache, output, protocol

    def source_input(self, toy: Path, *, wrong_inventory_pin: bool) -> dict[str, Any]:
        archive = toy / "source.bin"
        archive.write_bytes(b"not extracted in this fixture")
        lock = toy / "Cargo.lock"
        lock.write_bytes(b"toy bounded lock")
        inventory = self.write_json(toy / "inventory.json", {
            "files": [{"path": f"unused-{i}"} for i in range(23)]})
        return {"source": {"archive": archive.name, "bytes": archive.stat().st_size,
            "sha256": digest(archive.read_bytes()), "manifest": "inventory.json",
            "manifestSha256": digest(b"different accepted input") if wrong_inventory_pin else digest(inventory),
            "lock": lock.name, "lockBytes": lock.stat().st_size,
            "lockSha256": digest(lock.read_bytes())}}

    def run_failure(
        self, toy: Path, sdk: Path, cache: Path, output: Path, protocol: Path,
        config: dict[str, Any], predicate: str, *, skip_source: bool = False,
    ) -> dict[str, Any]:
        """Real prepare receipt + real build/stage bodies; only explicit toy data differ.

        Preflight uses untouched official repo/config/pins. The build delegate calls
        the original build body with explicit leaf-fixture inputs. No verifier,
        expected checksum constant, need predicate or diagnostic output is patched.
        """
        actual_build = subject.build
        calls: list[str] = []

        def delegate(*args: Any, **kwargs: Any) -> dict[str, Any]:
            calls.append("build")
            return actual_build(config, cache, sdk, output, {},
                REPO / "config/tinyasr/native-inputs.json", toy, LINUX, True,
                finite_limits(), subject.Deadline(10), self.forbidden_runner)

        with ExitStack() as stack:
            stack.enter_context(patch.object(subject, "build", side_effect=delegate))
            stack.enter_context(patch.object(subject, "installed_toolchain", return_value=self.root / "unexecuted-prefix"))
            if skip_source:
                stack.enter_context(patch.object(subject, "source_tree", return_value=toy))
            with self.assertRaises(ValueError) as caught:
                subject.prepare("build", REPO, sdk, cache, output, protocol,
                    digest(protocol.read_bytes()), measurement=True, host=LINUX,
                    runner=self.forbidden_runner, fetch=self.forbidden_fetch)
        # Prove the intended existing predicate was reached before diagnostic assertions.
        self.assertEqual(predicate, str(caught.exception))
        self.assertEqual(["build"], calls)
        self.assertFalse(output.exists())
        self.assertFalse((cache / "measurement.json").exists())
        self.assertFalse((cache / ".lock").exists())
        receipt = json.loads((cache / "failure-build.json").read_bytes())
        self.assertEqual(1, receipt["version"])
        self.assertEqual("build", receipt["phase"])
        self.assertEqual("ValueError", receipt["errorType"])
        self.assertEqual("FAILED_OR_UNKNOWN_NO_RETRY", receipt["status"])
        return receipt

    def assert_diagnostic(self, receipt: dict[str, Any], stage: str, code: str) -> None:
        self.assertEqual({"version", "phase", "errorType", "status", "diagnostic"}, set(receipt))
        diagnostic = receipt["diagnostic"]
        self.assertEqual({"version": 1, "stage": stage, "code": code, "type": "ValueError"}, diagnostic)
        self.assertIs(type(diagnostic["version"]), int)

    def test_LD01_two_actual_source_predicates_have_distinct_codes(self) -> None:
        for name, wrong, predicate, code in (
            ("pin", True, "Source inventory pin", "SOURCE_INVENTORY_PIN"),
            ("count", False, "Exact24 source files", "SOURCE_FILE_COUNT"),
        ):
            with self.subTest(case=name):
                toy, sdk, cache, output, protocol = self.fixture(name)
                receipt = self.run_failure(toy, sdk, cache, output, protocol,
                    self.source_input(toy, wrong_inventory_pin=wrong), predicate)
                self.assert_diagnostic(receipt, "SOURCE_TREE", code)

    def test_LD02_actual_ndk_revision_predicate_has_other_stage(self) -> None:
        toy, sdk, cache, output, protocol = self.fixture("ndk")
        subject.owned_cache(cache, LINUX, finite_limits()["maxDiskBytes"],
            digest((REPO / "config/tinyasr/native-inputs.json").read_bytes()))
        archives = cache / "archives"
        archives.mkdir()
        archive = archives / "toy-ndk.zip"
        archive.write_bytes(b"never extracted")
        ndk = sdk / "ndk/28.2.13676358"
        bins = ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin"
        bins.mkdir(parents=True)
        for name in ("aarch64-linux-android33-clang", "clang-19", "lld", "llvm-ar",
            "llvm-nm", "llvm-readobj", "x86_64-linux-android33-clang"):
            (bins / name).write_bytes(b"not executable")
        (ndk / "source.properties").write_text("Pkg.Revision = 27.0.0\n")
        self.write_json(ndk / subject.MARKER, {"version": 1,
            "inputsSha256": subject.INPUT_SHA, "archiveSha256": digest(archive.read_bytes()), "host": LINUX})
        config = {"hosts": {LINUX: {"ndk": {"archive": {
            "filename": archive.name, "bytes": archive.stat().st_size,
            "checksum": {"algorithm": "sha256", "value": digest(archive.read_bytes())}}}}}}
        receipt = self.run_failure(toy, sdk, cache, output, protocol,
            config, "NDK revision mismatch", skip_source=True)
        self.assert_diagnostic(receipt, "NDK_PREPARATION", "NDK_REVISION")
