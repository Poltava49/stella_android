"""Independent remaining #109 P vectors. Written only; execution needs ROOT grant.

Official gzip bytes are file-backed and never loaded into an engine. The BA16
producer is the unchanged local decompressor/paired publisher, not native ASR.
"""

from __future__ import annotations

from contextlib import ExitStack, redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock

import test_process_tinyasr_build_inputs_independent as original
from tools import acquire_tinyasr_build_inputs as helper
from tools import prepare_tinyasr_assets as assets

REPO = Path(__file__).resolve().parent
PINS = {
    "tools/prepare_tinyasr_assets.py": "d82cd2e22ebdd7f5937c5597fa1cfff691d3e1e2feb18d9bad78549fa9aedf0d",
    "licenses/tinyasr/ENGINE-Apache-2.0.txt": "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
    "licenses/tinyasr/MODEL-Apache-2.0.txt": "58d1e17ffe5109a7ae296caafcadfdbe6a7d176f0bc4ab01e12a689b0499d8bd",
    "licenses/tinyasr/NOTICE.md": "12c106e207a342b6de914e9723176c96015ffa134adccfbfeca99ef4b9f110f9",
    "licenses/tinyasr/Silero-MIT.txt": "2e63e9a38b6e8fc0c7bc37ce174caca1862870856c6daf5697cfb785e925520b",
    "licenses/tinyasr/provenance.json": "ae0857e62651f6229bd0aa03ec52f7f14643435f8705484f10e11fa5b495d1c4",
    "licenses/ASR-NOTICES.md": "caeb929a0f24f57925c58ea904d6c1fa00e2474c461dd62986c37b73a1aac0f3",
}
RAW = {
    "asr.tzf": (
        38257705,
        "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69",
    ),
    "vad.onnx": (
        2204103,
        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
    ),
}


class PlacedOps(original.Ops):
    """Existing FileOps port; records exact FD placement instead of global hooks."""

    def __init__(self) -> None:
        super().__init__()
        self.descriptors: dict[int, str] = {}
        self.at: str | None = None
        self.clock: original.Clock | None = None
        self.arrival: str | None = None
        self.arrival_inputs: tuple[Path, Path] | None = None
        self.arrivals = 0

    def actor(self, placement: str) -> None:
        if self.arrival != placement or self.arrival_inputs is None:
            return
        self.arrival = None
        manifest, root = self.arrival_inputs
        wire = original.Transport([])
        lock = root / original.KEY / ".lock"
        before = (lock.stat().st_ino, lock.read_bytes())
        try:
            helper.acquire(manifest, root, transport=wire, clock=original.Clock())
        except (FileExistsError, ValueError):
            # After-stage actors meet the closed unfinished-entry refusal before
            # the lock call; both valid refusal paths must preserve the owner.
            pass
        else:
            raise AssertionError("Second actor passed exclusive lock")
        if wire.calls or before != (lock.stat().st_ino, lock.read_bytes()):
            raise AssertionError("Second actor mutated lock or dispatched HTTP")
        self.arrivals += 1
        self.events.append(("second_actor_refused", placement))

    def open_exclusive(self, path: Path) -> int:
        if path.name.endswith(".stage") and self.at == "stage_open":
            raise self.failure
        descriptor = super().open_exclusive(path)
        self.descriptors[descriptor] = path.name
        return descriptor

    def write(self, fd: int, data: bytes) -> None:
        if self.descriptors.get(fd, "").endswith(".stage"):
            self.events.append(("stage_write", str(len(data))))
            if self.at == "stage_write":
                raise self.failure
            super().write(fd, data)
            self.actor("after_stage_write")
            if self.clock is not None:
                self.clock.value = 240.0
            return
        super().write(fd, data)

    def fsync(self, fd: int) -> None:
        if self.descriptors.get(fd, "").endswith(".stage"):
            self.events.append(("stage_fsync", ""))
            if self.at == "stage_fsync":
                raise self.failure
        super().fsync(fd)

    def publish(self, stage: Path, final: Path) -> None:
        self.actor("before_publish")
        if self.at == "before_publish":
            raise self.failure
        super().publish(stage, final)
        if self.at == "after_link":
            raise self.failure

    def directory_fsync(self, path: Path) -> None:
        stage, final = path / ".asr.gz.stage", path / "asr.gz"
        if final.exists():
            position = (
                "post_link_directory_fsync"
                if stage.exists()
                else "post_unlink_directory_fsync"
            )
            self.events.append((position, ""))
            if self.at == position:
                raise self.failure
        super().directory_fsync(path)


class TinyAsrBuildInputsRemainingTest(unittest.TestCase):
    def pair(self) -> dict[str, Path]:
        location = os.environ.get("TINYASR_VERIFIED_BUILD_INPUTS")
        if location is None:
            self.skipTest("NOT_RUN: existing verified local gzip pair required")
        directory = Path(location).resolve(strict=True)
        result: dict[str, Path] = {}
        for name, _, size, digest in original.PAIR:
            path = directory / name
            self.assertEqual(size, path.stat().st_size)
            self.assertEqual(digest, original.file_sha(path))
            result[name] = path
        return result

    def cache(self, name: str = "cache") -> tuple[Path, Path]:
        root = self.root / name
        root.mkdir(mode=0o700)
        (root / original.MARKER).write_bytes(original.OWNER)
        output = root / original.KEY
        output.mkdir(mode=0o700)
        return root, output

    def setUp(self) -> None:
        evidence = os.environ.get("TINYASR_109_REMAINING_EVIDENCE")
        if evidence:
            self.root = Path(evidence).resolve() / self._testMethodName
            self.root.mkdir(mode=0o700)
        else:
            temporary = tempfile.TemporaryDirectory(prefix="109-remaining-")
            self.addCleanup(temporary.cleanup)
            self.root = Path(temporary.name).resolve()
        self.manifest = REPO / "config/tinyasr/model-manifest.json"
        self.clock = original.Clock()
        guards = ExitStack()
        self.addCleanup(guards.close)
        for module, name in (
            (socket, "getaddrinfo"),
            (socket, "socket"),
            (subprocess, "Popen"),
            (subprocess, "run"),
            (os, "system"),
            (time, "sleep"),
        ):
            guards.enter_context(
                mock.patch.object(
                    module,
                    name,
                    side_effect=AssertionError("Real external operation forbidden"),
                )
            )

    def retain(self, name: str, value: object) -> None:
        (self.root / (name + ".json")).write_text(
            json.dumps(value, indent=2, sort_keys=True) + "\n"
        )

    def partial(self, name: str) -> tuple[Path, Path, original.Transport]:
        pair = self.pair()
        root, output = self.cache(name)
        shutil.copyfile(pair["vad.gz"], output / "vad.gz")
        response = original.Response(
            pair["asr.gz"].open("rb"),
            headers=[("Content-Length", str(original.PAIR[0][2]))],
        )
        self.addCleanup(response.close)
        return root, output, original.Transport([response])

    def test_BA07_second_actor_after_stage_and_before_publish(self) -> None:
        for index, placement in enumerate(("after_stage_write", "before_publish")):
            root, output, wire = self.partial(f"race-{index}")
            ops = PlacedOps()
            ops.arrival = placement
            ops.arrival_inputs = (self.manifest, root)
            self.assertEqual(
                output,
                helper.acquire(
                    self.manifest, root, transport=wire, clock=self.clock, ops=ops
                ),
            )
            self.assertEqual(1, ops.arrivals)
            self.assertEqual(1, len(wire.calls))
            self.assertFalse((output / ".lock").exists())
            self.assertFalse((output / ".asr.gz.stage").exists())
            self.assertEqual(original.PAIR[0][3], original.file_sha(output / "asr.gz"))
            self.retain(
                f"race-{index}",
                {"placement": placement, "events": ops.events, "calls": wire.calls},
            )

    def test_BA12_cache_hash_uses_original_240_deadline_after_first_chunk(self) -> None:
        pair = self.pair()
        values = iter((0.0, 0.0, 240.0))
        seen: list[float] = []

        def clock() -> float:
            value = next(values)
            seen.append(value)
            return value

        before = pair["asr.gz"].stat()
        with self.assertRaisesRegex(ValueError, "deadline expired"):
            helper.verified_file(
                pair["asr.gz"],
                original.PAIR[0][2],
                original.PAIR[0][3],
                helper.Budget(clock),
            )
        self.assertEqual([0.0, 0.0, 240.0], seen)
        self.assertEqual(
            (before.st_ino, before.st_size, before.st_mtime_ns),
            (
                pair["asr.gz"].stat().st_ino,
                pair["asr.gz"].stat().st_size,
                pair["asr.gz"].stat().st_mtime_ns,
            ),
        )
        self.retain("clock", seen)

    def test_BA12_stage_write_late_refuses_without_publish_or_retry(self) -> None:
        root, output, wire = self.partial("late-write")
        ops = PlacedOps()
        ops.clock = self.clock
        with self.assertRaisesRegex(ValueError, "deadline expired"):
            helper.acquire(
                self.manifest, root, transport=wire, clock=self.clock, ops=ops
            )
        self.assertEqual(1, len(wire.calls))
        self.assertTrue((output / ".asr.gz.stage").exists())
        self.assertFalse((output / "asr.gz").exists())
        self.assertFalse(any(event == "publish" for event, _ in ops.events))
        self.retain(
            "late-write",
            {"events": ops.events, "calls": wire.calls, "clock": self.clock.value},
        )

    def test_BA12_actual_https_transport_connect_tls_headers_deadlines(self) -> None:
        # External socket/SSL boundary fakes, actual HttpsTransport algorithm.
        for placement in ("connect", "tls", "headers"):
            clock = original.Clock()
            events: list[str] = []

            class Connection:
                def __init__(self) -> None:
                    self.header = iter(b"HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\n")

                def settimeout(self, value: float) -> None:
                    events.append("timeout")
                    self_timeout = value
                    if not 0 < self_timeout <= 120:
                        raise AssertionError("Unbounded socket timeout")

                def connect(self, address: object) -> None:
                    events.append("connect")
                    if placement == "connect":
                        clock.value = 120.0

                def sendall(self, request: bytes) -> None:
                    if not request.startswith(b"GET "):
                        raise AssertionError("Unexpected HTTP method")
                    events.append("request")

                def recv(self, maximum: int) -> bytes:
                    events.append("header-read")
                    if maximum != 1:
                        raise AssertionError("Body read before header validation")
                    if placement == "headers":
                        clock.value = 120.0
                    return bytes([next(self.header)])

                def close(self) -> None:
                    events.append("close")

            connection = Connection()

            class Context:
                def wrap_socket(
                    self, raw: object, *, server_hostname: str
                ) -> Connection:
                    if raw is not connection or server_hostname != "huggingface.co":
                        raise AssertionError("Unexpected TLS socket or SNI")
                    events.append("tls")
                    if placement == "tls":
                        clock.value = 120.0
                    return connection

            answers = [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("127.0.0.1", 443))]
            with (
                mock.patch.object(socket, "getaddrinfo", return_value=answers),
                mock.patch.object(socket, "socket", return_value=connection),
                mock.patch.object(
                    ssl, "create_default_context", return_value=Context()
                ),
            ):
                with self.assertRaisesRegex(ValueError, "deadline expired"):
                    helper.HttpsTransport().open(
                        original.ORIGIN + "en-ru-uk.tzf.gz", 120.0, helper.Budget(clock)
                    )
            self.assertEqual(1, events.count("connect"))
            self.assertEqual(1, events.count("close"))
            self.assertEqual(
                0 if placement != "headers" else 1, events.count("request")
            )
            self.retain("transport-" + placement, events)

    def test_BA13_distinct_stage_and_postpublication_io_failures(self) -> None:
        placements = (
            "stage_open",
            "stage_write",
            "stage_fsync",
            "before_publish",
            "after_link",
            "post_link_directory_fsync",
            "post_unlink_directory_fsync",
        )
        for index, placement in enumerate(placements):
            root, output, wire = self.partial(f"io-{index}")
            ops = PlacedOps()
            ops.at = placement
            with self.assertRaises(OSError) as caught:
                helper.acquire(
                    self.manifest, root, transport=wire, clock=self.clock, ops=ops
                )
            self.assertIs(ops.failure, caught.exception)
            self.assertEqual(0 if placement == "stage_open" else 1, len(wire.calls))
            self.assertFalse((output / ".lock").exists())
            stage, final = output / ".asr.gz.stage", output / "asr.gz"
            self.assertEqual(
                placement not in ("stage_open", "post_unlink_directory_fsync"),
                stage.exists(),
            )
            self.assertEqual(
                placement
                in (
                    "after_link",
                    "post_link_directory_fsync",
                    "post_unlink_directory_fsync",
                ),
                final.exists(),
            )
            if final.exists():
                self.assertEqual(original.PAIR[0][3], original.file_sha(final))
            self.assertEqual(original.PAIR[1][3], original.file_sha(output / "vad.gz"))
            self.retain(
                f"fault-{index}",
                {
                    "placement": placement,
                    "events": ops.events,
                    "calls": wire.calls,
                    "stage": stage.exists(),
                    "final": final.exists(),
                    "error": str(caught.exception),
                },
            )

    def test_BA13_body_read_failure_preserves_stage_and_original_exception(
        self,
    ) -> None:
        root, output = self.cache()
        failure = OSError("independent body-read failure")

        class Broken(original.Response):
            def read(self, maximum: int) -> bytes:
                self.reads.append(maximum)
                raise failure

        response = Broken(headers=[("Content-Length", str(original.PAIR[0][2]))])
        wire = original.Transport([response])
        with self.assertRaises(OSError) as caught:
            helper.acquire(self.manifest, root, transport=wire, clock=self.clock)
        self.assertIs(failure, caught.exception)
        self.assertEqual(1, len(wire.calls))
        self.assertEqual([65536], response.reads)
        self.assertTrue(response.closed)
        self.assertTrue((output / ".asr.gz.stage").exists())
        self.assertFalse((output / "asr.gz").exists())
        self.retain(
            "body-read",
            {
                "calls": wire.calls,
                "reads": response.reads,
                "error": str(caught.exception),
            },
        )

    def test_BA15_cli_success_and_failure_route_only_verified_path(self) -> None:
        verified = self.root / "verified-path"
        for outcome in ("success", "failure"):
            stdout, stderr = io.StringIO(), io.StringIO()
            argv = [
                "acquire_tinyasr_build_inputs",
                "--manifest",
                str(self.manifest),
                "--cache-root",
                str(self.root / "cache"),
            ]
            # Public callable boundary only for testing CLI routing; acquisition
            # algorithm remains covered by the original real acquire tests.
            with (
                mock.patch.object(sys, "argv", argv),
                mock.patch.object(
                    helper,
                    "acquire",
                    return_value=verified,
                    side_effect=ValueError("signed-url-must-not-leak")
                    if outcome == "failure"
                    else None,
                ) as acquire,
                redirect_stdout(stdout),
                redirect_stderr(stderr),
            ):
                result = helper.main()
            acquire.assert_called_once_with(self.manifest, self.root / "cache")
            self.assertEqual(0 if outcome == "success" else 1, result)
            self.assertEqual(
                str(verified) + "\n" if outcome == "success" else "", stdout.getvalue()
            )
            self.assertEqual(
                ""
                if outcome == "success"
                else "TinyASR build input acquisition failed; no retry or repair performed\n",
                stderr.getvalue(),
            )
            self.retain(
                "cli-" + outcome,
                {
                    "rc": result,
                    "stdout": stdout.getvalue(),
                    "stderr": stderr.getvalue(),
                },
            )
        workflow = (REPO / ".github/workflows/check.yml").read_text()
        self.assertEqual(
            2,
            workflow.count(
                'verified_dir="$(python3 -m tools.acquire_tinyasr_build_inputs'
            ),
        )
        import yaml

        expected_run = (
            "set -eu\n"
            'verified_dir="$(python3 -m tools.acquire_tinyasr_build_inputs '
            "--manifest config/tinyasr/model-manifest.json "
            '--cache-root "$RUNNER_TEMP/samantha-tinyasr-inputs")"\n'
            "printf 'ORG_GRADLE_PROJECT_tinyAsrInputDir=%s\\n' "
            '"$verified_dir" >> "$GITHUB_ENV"\n'
        )
        jobs = yaml.safe_load(workflow)["jobs"]
        for job, build_command in (
            ("android", "make android-check"),
            (
                "ui",
                "./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest",
            ),
        ):
            steps = jobs[job]["steps"]
            prepare = [
                step
                for step in steps
                if step.get("name") == "Prepare pinned TinyASR build inputs"
            ]
            self.assertEqual(
                [{"name": "Prepare pinned TinyASR build inputs", "run": expected_run}],
                prepare,
            )
            build = [step for step in steps if step.get("run") == build_command]
            self.assertEqual(1, len(build))
            self.assertLess(steps.index(prepare[0]), steps.index(build[0]))
        self.assertEqual(2, workflow.count('"$verified_dir" >> "$GITHUB_ENV"'))
        self.assertIn("ORG_GRADLE_PROJECT_tinyAsrInputDir=", workflow)

    def test_BA16_frozen_producer_notices_and_manifest_raw_pins(self) -> None:
        for name, digest in PINS.items():
            self.assertEqual(digest, original.file_sha(REPO / name))
        manifest = assets.load_manifest(self.manifest)
        self.assertEqual(10, manifest["apiVersion"])
        self.assertEqual(
            {name: (size, digest) for name, (size, digest) in RAW.items()},
            {
                item["path"]: (item["bytes"], item["sha256"])
                for item in manifest["files"]
            },
        )
        self.retain("producer-notices-pins", PINS)

    def test_BA16_existing_offline_producer_exact_raw_pair_and_replacement(
        self,
    ) -> None:
        pair = self.pair()
        output = self.root / "published"
        for _ in range(2):
            assets.prepare_assets(self.manifest, pair["asr.gz"], pair["vad.gz"], output)
            for name, (size, digest) in RAW.items():
                self.assertEqual(size, (output / name).stat().st_size)
                self.assertEqual(digest, original.file_sha(output / name))
            ready = json.loads((output / "ready.json").read_bytes())
            self.assertEqual(1, ready["version"])
            self.assertEqual(
                original.file_sha(output / "manifest.json"), ready["manifestSha256"]
            )
            self.assertEqual(
                {
                    "asr.tzf",
                    "vad.onnx",
                    "manifest.json",
                    "ready.json",
                    ".tinyasr-owned-v1",
                },
                {p.name for p in output.iterdir()},
            )
        self.assertFalse(list(self.root.glob(".tinyasr-stage-*")))
        self.assertFalse((self.root / "published.previous").exists())
        self.retain(
            "offline-pair",
            {
                name: {"bytes": size, "sha256": digest}
                for name, (size, digest) in RAW.items()
            },
        )

    def test_BA16_bad_compressed_or_raw_pin_does_not_replace_valid_pair(self) -> None:
        pair = self.pair()
        output = self.root / "published"
        assets.prepare_assets(self.manifest, pair["asr.gz"], pair["vad.gz"], output)
        before = {
            p.name: (p.stat().st_ino, original.file_sha(p)) for p in output.iterdir()
        }
        corrupt = self.root / "corrupt-asr.gz"
        shutil.copyfile(pair["asr.gz"], corrupt)
        with corrupt.open("r+b") as stream:
            stream.seek(20)
            byte = stream.read(1)
            stream.seek(20)
            stream.write(bytes([byte[0] ^ 1]))
        for kind in ("compressed", "raw"):
            manifest = self.manifest
            source = corrupt if kind == "compressed" else pair["asr.gz"]
            if kind == "raw":
                value = json.loads(self.manifest.read_bytes())
                value["files"][0]["sha256"] = "0" * 64
                manifest = self.root / "bad-raw-manifest.json"
                manifest.write_text(json.dumps(value))
            with self.assertRaises(ValueError):
                assets.prepare_assets(manifest, source, pair["vad.gz"], output)
            self.assertEqual(
                before,
                {
                    p.name: (p.stat().st_ino, original.file_sha(p))
                    for p in output.iterdir()
                },
            )
            self.assertFalse(list(self.root.glob(".tinyasr-stage-*")))
        self.retain("preserved-pair", before)


if __name__ == "__main__":
    unittest.main()
