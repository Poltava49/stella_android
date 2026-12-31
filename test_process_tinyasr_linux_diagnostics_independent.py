"""Finite diagnostics regressions. Local toy files only; no bootstrap or native run."""

from __future__ import annotations

from collections.abc import Callable, Iterator
from contextlib import ExitStack, contextmanager, redirect_stderr, redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import time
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
        "overallSeconds": 30,
        "getSeconds": 1,
        "unpackSeconds": 1,
        "installSeconds": 1,
        "buildSeconds": 1,
        "stopGraceSeconds": 1,
        "maxEntries": 32,
        "maxExpandedBytes": 1048576,
        "maxRawMetadataBytes": 32768,
        "maxPathBytes": 4096,
        "maxCompressionRatio": 100,
        "maxDiskBytes": 2**31,
        "minFreeBytes": 1,
        "maxCommandOutputBytes": 4096,
    }


class LinuxDiagnosticIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory(prefix="linux-diagnostic-independent-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve(strict=True)
        self.stack = ExitStack()
        self.addCleanup(self.stack.close)
        self.stack.enter_context(
            patch("socket.create_connection", side_effect=AssertionError("No HTTP"))
        )
        self.stack.enter_context(
            patch("subprocess.Popen", side_effect=AssertionError("No external command"))
        )
        self.original_helper = (REPO / "tools/prepare_tinyasr_native.py").read_bytes()
        self.pins = {
            name: (REPO / name).read_bytes()
            for name in (
                "config/tinyasr/toolchain-inputs.json",
                "config/tinyasr/native-inputs.json",
            )
        }

    def tearDown(self) -> None:
        self.assertEqual(
            self.original_helper,
            (REPO / "tools/prepare_tinyasr_native.py").read_bytes(),
        )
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
        self.write_json(
            protocol,
            {
                "version": 1,
                "inputsSha256": subject.INPUT_SHA,
                "host": LINUX,
                "mode": "measurement",
                "limits": finite_limits(),
            },
        )
        return toy, sdk, cache, output, protocol

    def source_input(self, toy: Path, *, wrong_inventory_pin: bool) -> dict[str, Any]:
        archive = toy / "source.bin"
        archive.write_bytes(b"not extracted in this fixture")
        lock = toy / "Cargo.lock"
        lock.write_bytes(b"toy bounded lock")
        inventory = self.write_json(
            toy / "inventory.json",
            {"files": [{"path": f"unused-{i}"} for i in range(23)]},
        )
        return {
            "source": {
                "archive": archive.name,
                "bytes": archive.stat().st_size,
                "sha256": digest(archive.read_bytes()),
                "manifest": "inventory.json",
                "manifestSha256": digest(b"different accepted input")
                if wrong_inventory_pin
                else digest(inventory),
                "lock": lock.name,
                "lockBytes": lock.stat().st_size,
                "lockSha256": digest(lock.read_bytes()),
            }
        }

    def run_failure(
        self,
        toy: Path,
        sdk: Path,
        cache: Path,
        output: Path,
        protocol: Path,
        config: dict[str, Any],
        predicate: str | None,
        *,
        skip_source: bool = False,
        expected_type: type[BaseException] = ValueError,
        outer_type: str = "ValueError",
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
            return actual_build(
                config,
                cache,
                sdk,
                output,
                {},
                REPO / "config/tinyasr/native-inputs.json",
                toy,
                LINUX,
                True,
                finite_limits(),
                subject.Deadline(10),
                self.forbidden_runner,
            )

        with ExitStack() as stack:
            stack.enter_context(patch.object(subject, "build", side_effect=delegate))
            stack.enter_context(
                patch.object(
                    subject,
                    "installed_toolchain",
                    return_value=self.root / "unexecuted-prefix",
                )
            )
            if skip_source:
                stack.enter_context(
                    patch.object(subject, "source_tree", return_value=toy)
                )
            with self.assertRaises(expected_type) as caught:
                subject.prepare(
                    "build",
                    REPO,
                    sdk,
                    cache,
                    output,
                    protocol,
                    digest(protocol.read_bytes()),
                    measurement=True,
                    host=LINUX,
                    runner=self.forbidden_runner,
                    fetch=self.forbidden_fetch,
                )
        # Prove the intended existing predicate was reached before diagnostic assertions.
        self.last_failure = caught.exception
        if predicate is not None:
            self.assertEqual(predicate, str(caught.exception))
        self.assertEqual(["build"], calls)
        self.assertFalse(output.exists())
        self.assertFalse((cache / "measurement.json").exists())
        self.assertFalse((cache / ".lock").exists())
        receipt = json.loads((cache / "failure-build.json").read_bytes())
        self.assertEqual(1, receipt["version"])
        self.assertEqual("build", receipt["phase"])
        self.assertEqual(outer_type, receipt["errorType"])
        self.assertEqual("FAILED_OR_UNKNOWN_NO_RETRY", receipt["status"])
        return receipt

    def assert_diagnostic(self, receipt: dict[str, Any], stage: str, code: str) -> None:
        self.assertEqual(
            {"version", "phase", "errorType", "status", "diagnostic"}, set(receipt)
        )
        diagnostic = receipt["diagnostic"]
        self.assertEqual(
            {"version": 1, "stage": stage, "code": code, "type": "ValueError"},
            diagnostic,
        )
        self.assertIs(type(diagnostic["version"]), int)

    @contextmanager
    def toy_archive_fault(self, toy: Path, action: Callable[[], Any]) -> Iterator[None]:
        actual_verify = subject.verify_file

        def verify(
            path: Path, row: dict[str, Any], deadline: subject.Deadline | None = None
        ) -> None:
            if path == toy / "source.bin":
                action()
                return
            actual_verify(path, row, deadline)

        # Keep the actual source_tree entry/decorator; inject only its explicit IO leaf.
        with patch.object(subject, "verify_file", side_effect=verify):
            yield

    def test_LD01_two_actual_source_predicates_have_distinct_codes(self) -> None:
        for name, wrong, predicate, code in (
            ("pin", True, "Source inventory pin", "SOURCE_INVENTORY_PIN"),
            ("count", False, "Exact24 source files", "SOURCE_FILE_COUNT"),
        ):
            with self.subTest(case=name):
                toy, sdk, cache, output, protocol = self.fixture(name)
                receipt = self.run_failure(
                    toy,
                    sdk,
                    cache,
                    output,
                    protocol,
                    self.source_input(toy, wrong_inventory_pin=wrong),
                    predicate,
                )
                self.assert_diagnostic(receipt, "SOURCE_TREE", code)

    def test_LD02_actual_ndk_revision_predicate_has_other_stage(self) -> None:
        toy, sdk, cache, output, protocol = self.fixture("ndk")
        subject.owned_cache(
            cache,
            LINUX,
            finite_limits()["maxDiskBytes"],
            digest((REPO / "config/tinyasr/native-inputs.json").read_bytes()),
        )
        archives = cache / "archives"
        archives.mkdir()
        archive = archives / "toy-ndk.zip"
        archive.write_bytes(b"never extracted")
        ndk = sdk / "ndk/28.2.13676358"
        bins = ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin"
        bins.mkdir(parents=True)
        for name in (
            "aarch64-linux-android33-clang",
            "clang-19",
            "lld",
            "llvm-ar",
            "llvm-nm",
            "llvm-readobj",
            "x86_64-linux-android33-clang",
        ):
            (bins / name).write_bytes(b"not executable")
        (ndk / "source.properties").write_text("Pkg.Revision = 27.0.0\n")
        self.write_json(
            ndk / subject.MARKER,
            {
                "version": 1,
                "inputsSha256": subject.INPUT_SHA,
                "archiveSha256": digest(archive.read_bytes()),
                "host": LINUX,
            },
        )
        config = {
            "hosts": {
                LINUX: {
                    "ndk": {
                        "archive": {
                            "filename": archive.name,
                            "bytes": archive.stat().st_size,
                            "checksum": {
                                "algorithm": "sha256",
                                "value": digest(archive.read_bytes()),
                            },
                        }
                    }
                }
            }
        }
        receipt = self.run_failure(
            toy,
            sdk,
            cache,
            output,
            protocol,
            config,
            "NDK revision mismatch",
            skip_source=True,
        )
        self.assert_diagnostic(receipt, "NDK_PREPARATION", "NDK_REVISION")

    def test_LD03_actual_ambient_cargo_predicate_is_pre_cargo(self) -> None:
        toy, sdk, cache, output, protocol = self.fixture("ambient")
        (toy / ".cargo").mkdir()
        (toy / ".cargo/config.toml").write_text("# never parsed or executed\n")
        with patch.object(
            subject, "installed_ndk", return_value=(self.root / "unused-ndk", [])
        ):
            receipt = self.run_failure(
                toy,
                sdk,
                cache,
                output,
                protocol,
                {},
                "Ambient ancestor Cargo configuration refused",
                skip_source=True,
            )
        self.assert_diagnostic(receipt, "PRE_CARGO", "AMBIENT_CARGO_CONFIG")

    def test_LD04_safe_categories_unknown_names_and_message_spoof_do_not_leak(
        self,
    ) -> None:
        sentinel = "PRIVATE_секрет_" + str(self.root)
        unknown = type("PRIVATE_class_секрет", (Exception,), {})
        subtype = type("PRIVATE_value_class", (ValueError,), {})
        cases = [
            (TimeoutError(sentinel), "TimeoutError"),
            (OSError(sentinel), "OSError"),
            (ValueError(sentinel), "ValueError"),
            (RuntimeError(sentinel), "RuntimeError"),
            (unknown(sentinel), "OtherError"),
            (subtype(sentinel), "ValueError"),
            (ValueError("Source inventory pin"), "ValueError"),
        ]
        for index, (error, safe_type) in enumerate(cases):
            with self.subTest(case=index):
                toy, sdk, cache, output, protocol = self.fixture(
                    "unknown-" + str(index)
                )
                config = self.source_input(toy, wrong_inventory_pin=False)
                stdout_path = self.root / f"case-{index}-stdout.log"
                stderr_path = self.root / f"case-{index}-stderr.log"
                # File-backed streams plus descriptor capture also observe the real fork child.
                with (
                    stdout_path.open("w", buffering=1) as stdout,
                    stderr_path.open("w", buffering=1) as stderr,
                ):
                    sys.stdout.flush()
                    sys.stderr.flush()
                    old_stdout, old_stderr = os.dup(1), os.dup(2)
                    try:
                        os.dup2(stdout.fileno(), 1)
                        os.dup2(stderr.fileno(), 2)
                        with redirect_stdout(stdout), redirect_stderr(stderr):
                            if safe_type == "OtherError":
                                # Observe the real child->parent envelope without changing its bytes.
                                wire = self.root / "unknown-worker-wire.json"
                                actual_write = subject.os.write

                                def raise_unknown() -> Any:
                                    raise error

                                def observe_write(fd: int, raw: bytes) -> int:
                                    with wire.open("ab") as stream:
                                        stream.write(raw)
                                    return actual_write(fd, raw)

                                def worker(*args: Any, **kwargs: Any) -> Any:
                                    with patch.object(
                                        subject.os, "write", side_effect=observe_write
                                    ):
                                        return subject.bounded_operation(
                                            raise_unknown, 1, 0.1
                                        )

                                with self.toy_archive_fault(toy, worker):
                                    receipt = self.run_failure(
                                        toy,
                                        sdk,
                                        cache,
                                        output,
                                        protocol,
                                        config,
                                        None,
                                        expected_type=ValueError,
                                        outer_type="ValueError",
                                    )
                                envelope = json.loads(wire.read_bytes())
                                self.assertEqual(
                                    {"ok", "errorType", "message", "diagnostic"},
                                    set(envelope),
                                )
                                self.assertIs(False, envelope["ok"])
                                self.assertEqual("OtherError", envelope["errorType"])
                                self.assertEqual("redacted", envelope["message"])
                                self.assertNotIn("PRIVATE_", wire.read_text())
                                self.assertNotIn(str(self.root), wire.read_text())
                            else:

                                def reject() -> None:
                                    raise error

                                with self.toy_archive_fault(toy, reject):
                                    receipt = self.run_failure(
                                        toy,
                                        sdk,
                                        cache,
                                        output,
                                        protocol,
                                        config,
                                        str(error),
                                        expected_type=type(error),
                                        outer_type=safe_type,
                                    )
                                self.assertIs(error, self.last_failure)
                    finally:
                        stdout.flush()
                        stderr.flush()
                        try:
                            os.dup2(old_stdout, 1)
                        finally:
                            os.dup2(old_stderr, 2)
                            os.close(old_stdout)
                            os.close(old_stderr)
                self.assertEqual(
                    {
                        "version": 1,
                        "stage": "SOURCE_TREE",
                        "code": "UNCLASSIFIED",
                        "type": safe_type,
                    },
                    receipt["diagnostic"],
                )
                raw = (cache / "failure-build.json").read_text()
                for forbidden in (
                    sentinel,
                    str(self.root),
                    "PRIVATE_class",
                    "PRIVATE_value_class",
                ):
                    self.assertNotIn(forbidden, raw)
                    self.assertNotIn(forbidden, stdout_path.read_text())
                    self.assertNotIn(forbidden, stderr_path.read_text())

    def test_LD05_secondary_receipt_or_cleanup_failure_preserves_direct_primary(
        self,
    ) -> None:
        fatal_type = type("PRIVATE_fatal_type", (BaseException,), {})
        for index, primary in enumerate(
            (ValueError("PRIVATE_primary"), fatal_type("PRIVATE_primary"))
        ):
            for site in ("receipt", "cleanup"):
                with self.subTest(primary=index, site=site):
                    _, sdk, cache, output, protocol = self.fixture(
                        f"secondary-{index}-{site}"
                    )
                    original_args = primary.args
                    secondary = type("PRIVATE_secondary_type", (OSError,), {})(
                        "PRIVATE_secondary_message"
                    )
                    actual_write = subject.write_json
                    actual_sync = subject.fsync_dir
                    sync_count = 0

                    def write(path: Path, value: Any) -> None:
                        if path.name == "failure-build.json" and site == "receipt":
                            raise secondary
                        actual_write(path, value)

                    def sync(path: Path) -> None:
                        nonlocal sync_count
                        if path == cache:
                            sync_count += 1
                            if sync_count == 2 and site == "cleanup":
                                raise secondary
                        actual_sync(path)

                    with (
                        patch.object(subject, "build", side_effect=primary),
                        patch.object(subject, "write_json", side_effect=write),
                        patch.object(subject, "fsync_dir", side_effect=sync),
                    ):
                        with self.assertRaises(type(primary)) as caught:
                            subject.prepare(
                                "build",
                                REPO,
                                sdk,
                                cache,
                                output,
                                protocol,
                                digest(protocol.read_bytes()),
                                measurement=True,
                                host=LINUX,
                                runner=self.forbidden_runner,
                                fetch=self.forbidden_fetch,
                            )
                    self.assertIs(primary, caught.exception)
                    self.assertEqual(original_args, primary.args)
                    self.assertFalse(output.exists())
                    notes = "\n".join(getattr(primary, "__notes__", []))
                    self.assertIn("OSError", notes)
                    self.assertNotIn("PRIVATE_secondary", notes)
                    if site == "cleanup":
                        receipt = json.loads(
                            (cache / "failure-build.json").read_bytes()
                        )
                        self.assertEqual("UNSCOPED", receipt["diagnostic"]["stage"])
                        self.assertEqual("UNCLASSIFIED", receipt["diagnostic"]["code"])

    def test_LD06_invalid_worker_envelopes_use_parent_fallback_and_old_cap(
        self,
    ) -> None:
        valid = {
            "ok": False,
            "errorType": "ValueError",
            "message": "redacted",
            "diagnostic": {
                "version": 1,
                "stage": "SOURCE_TREE",
                "code": "UNCLASSIFIED",
                "type": "ValueError",
            },
        }
        variants: list[dict[str, Any]] = []
        for key, value in (
            ("stage", "PRIVATE_stage"),
            ("stage", "NDK_PREPARATION"),
            ("code", "PRIVATE_code"),
            ("type", "PRIVATE_type"),
            ("extra", "PRIVATE_extra"),
            ("code", "NDK_REVISION"),
            ("version", True),
        ):
            mutated = json.loads(json.dumps(valid))
            mutated["diagnostic"][key] = value
            variants.append(mutated)
        mutated = json.loads(json.dumps(valid))
        mutated["diagnostic"] = None
        variants.append(mutated)
        payloads = [json.dumps(value).encode() for value in variants] + [
            b"x" * (1048576 + 1)
        ]
        for index, raw in enumerate(payloads):
            with self.subTest(case=index):
                toy, sdk, cache, output, protocol = self.fixture("worker-" + str(index))

                config = self.source_input(toy, wrong_inventory_pin=False)

                def action() -> Any:
                    # Synthetic worker IO only; no real fork or foreign PID is signalled.
                    with (
                        patch.object(subject.os, "fork", return_value=47821),
                        patch.object(subject.os, "read", side_effect=[raw, b""]),
                        patch.object(subject.os, "waitpid", return_value=(47821, 0)),
                        patch.object(subject.os, "killpg"),
                        patch.object(subject.os, "kill"),
                    ):
                        return subject.bounded_operation(lambda: None, 1, 0.1)

                with self.toy_archive_fault(toy, action):
                    receipt = self.run_failure(
                        toy, sdk, cache, output, protocol, config, None
                    )
                self.assert_diagnostic(receipt, "SOURCE_TREE", "UNCLASSIFIED")
                self.assertNotIn("PRIVATE_", (cache / "failure-build.json").read_text())

    def test_LD07_success_result_and_closed_cli_line_preserve_existing_behavior(
        self,
    ) -> None:
        _, sdk, cache, output, protocol = self.fixture("success")
        value = {"status": "TOY_SUCCESS", "bounded": [1, 2]}
        with patch.object(subject, "build", return_value=value):
            result = subject.prepare(
                "build",
                REPO,
                sdk,
                cache,
                output,
                protocol,
                digest(protocol.read_bytes()),
                measurement=True,
                host=LINUX,
                runner=self.forbidden_runner,
                fetch=self.forbidden_fetch,
            )
        self.assertIs(value, result)
        self.assertFalse((cache / "failure-build.json").exists())
        toy, sdk, cache, output, protocol = self.fixture("cli")
        self.run_failure(
            toy,
            sdk,
            cache,
            output,
            protocol,
            self.source_input(toy, wrong_inventory_pin=True),
            "Source inventory pin",
        )
        args = [
            "prepare_tinyasr_native.py",
            "build",
            "--repo",
            str(REPO),
            "--sdk-root",
            str(sdk),
            "--cache-dir",
            str(cache),
            "--output-dir",
            str(output),
            "--protocol",
            str(protocol),
            "--protocol-sha256",
            digest(protocol.read_bytes()),
            "--offline",
        ]
        stdout, stderr = io.StringIO(), io.StringIO()
        with (
            patch("sys.argv", args),
            patch.object(subject, "prepare", side_effect=self.last_failure) as leaf,
            redirect_stdout(stdout),
            redirect_stderr(stderr),
        ):
            code = subject.main()
        self.assertEqual(1, code)
        self.assertEqual(1, leaf.call_count)
        self.assertEqual("", stdout.getvalue())
        self.assertEqual(
            "TinyASR preparation refused: ValueError; stage=SOURCE_TREE; "
            "code=SOURCE_INVENTORY_PIN; type=ValueError; no retry or repair\n",
            stderr.getvalue(),
        )

    def test_LD08_original_worker_timeout_reaps_only_own_child_without_next_action(
        self,
    ) -> None:
        own: list[int] = []
        actual_fork = subject.os.fork

        def observe_fork() -> int:
            pid = actual_fork()
            if pid > 0:
                own.append(pid)
            return pid

        start = time.monotonic()
        with patch.object(subject.os, "fork", side_effect=observe_fork):
            with self.assertRaises(TimeoutError):
                subject.bounded_operation(lambda: time.sleep(60), 0.05, 0.1)
        self.assertLess(time.monotonic() - start, 2.0)
        self.assertEqual(1, len(own))
        with self.assertRaises(ChildProcessError):
            subject.os.waitpid(own[0], subject.os.WNOHANG)
