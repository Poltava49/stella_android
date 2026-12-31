"""Independent BA01-BA16 source tests. No real HTTP/native/build invocation.

Exact-pair positives are optional and explicitly NOT_RUN without an existing
verified local compressed pair (TINYASR_VERIFIED_BUILD_INPUTS). No pins patched.
Synthetic download() cases exercise its public low-level stream boundary only;
they do not prove official acquisition. Slow DNS/TLS/socket parsing and actual
foreign-UID processes remain OPEN; no fake transport claims physical proof.
"""

from __future__ import annotations

from contextlib import ExitStack
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import socket
import time
import tempfile
from typing import BinaryIO
import unittest
from unittest import mock

from tools import acquire_tinyasr_build_inputs as helper
from tools import prepare_tinyasr_assets as assets

MANIFEST_SHA = "4adb0ae30e7d4cdd10f59de2caaff8b21dc97615cc4cfb9cdadf70ac7ba11857"
PAIR = (
    (
        "asr.gz",
        "en-ru-uk.tzf.gz",
        33400935,
        "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
    ),
    (
        "vad.gz",
        "silero_vad.onnx.gz",
        1936861,
        "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
    ),
)
KEY_INPUT = (
    "tinyasr-build-input-v1\n" + MANIFEST_SHA + "\n"
    "33400935:5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53\n"
    "1936861:4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13\n"
)
KEY = hashlib.sha256(KEY_INPUT.encode("ascii")).hexdigest()
ORIGIN = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
MARKER = ".samantha-tinyasr-input-v1"
OWNER = b"samantha-tinyasr-build-input-v1\n"


def file_sha(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        while block := source.read(65536):
            digest.update(block)
    return digest.hexdigest()


class Clock:
    def __init__(self) -> None:
        self.value = 0.0

    def __call__(self) -> float:
        return self.value


class Response:
    """File/BytesIO body with observable bounded read/close, no wire effects."""

    def __init__(
        self,
        body: BinaryIO | None = None,
        *,
        status: int = 200,
        headers: list[tuple[str, str]] | None = None,
        header_bytes: int = 100,
    ) -> None:
        self.status = status
        self.headers = headers if headers is not None else [("content-length", "3")]
        self.header_bytes = header_bytes
        self.body = body if body is not None else io.BytesIO(b"abc")
        self.reads: list[int] = []
        self.closed = False
        self.advance: tuple[Clock, float] | None = None
        self.over_return = False
        self.close_failure: OSError | None = None

    def read(self, maximum: int) -> bytes:
        self.reads.append(maximum)
        if self.advance is not None:
            self.advance[0].value = self.advance[1]
        if self.over_return:
            return b"x" * (maximum + 1)
        return self.body.read(maximum)

    def close(self) -> None:
        self.closed = True
        self.body.close()
        if self.close_failure is not None:
            raise self.close_failure


class Transport:
    def __init__(self, responses: list[Response]) -> None:
        self.responses = responses
        self.calls: list[tuple[str, float]] = []
        self.failure: OSError | None = None

    def open(self, url: str, deadline: float, budget: helper.Budget) -> Response:
        self.calls.append((url, deadline))
        if self.failure is not None:
            raise self.failure
        if len(self.calls) > len(self.responses):
            raise AssertionError("Unexpected HTTP attempt/retry")
        budget.remaining(deadline)
        return self.responses[len(self.calls) - 1]


class Ops(helper.FileOps):
    def __init__(self) -> None:
        self.free_bytes = 1024 * 1024 * 1024
        self.fail: str | None = None
        self.failure = OSError("independent injected IO failure")
        self.events: list[tuple[str, str]] = []
        self.publish_competitor: bytes | None = None
        self.second_actor: tuple[Path, Path] | None = None
        self.second_refused = False

    def point(self, event: str, path: str = "") -> None:
        self.events.append((event, path))
        if self.fail == event:
            raise self.failure

    def free(self, path: Path) -> int:
        self.point("free", str(path))
        return self.free_bytes

    def open_exclusive(self, path: Path) -> int:
        self.point("open", path.name)
        return super().open_exclusive(path)

    def write(self, fd: int, data: bytes) -> None:
        self.point("write")
        super().write(fd, data)

    def fsync(self, fd: int) -> None:
        self.point("fsync")
        super().fsync(fd)

    def publish(self, stage: Path, final: Path) -> None:
        self.point("publish", final.name)
        if self.publish_competitor is not None:
            final.write_bytes(self.publish_competitor)
        super().publish(stage, final)

    def directory_fsync(self, path: Path) -> None:
        self.point("directory_fsync", path.name)
        # An actor arriving while the owner holds its lock cannot enter HTTP or
        # release the first actor's lock. This is a fixed interleaving, no threads.
        if self.second_actor is not None and (path / ".lock").exists():
            manifest, root = self.second_actor
            self.second_actor = None
            wire = Transport([])
            try:
                helper.acquire(manifest, root, transport=wire, clock=Clock(), ops=Ops())
            except FileExistsError:
                self.second_refused = True
            else:
                raise AssertionError("Second actor passed exclusive lock")
            if wire.calls or not (path / ".lock").exists():
                raise AssertionError("Second actor mutated another owner's lock")
        super().directory_fsync(path)

    def unlink_owned(self, path: Path, identity: tuple[int, int]) -> None:
        self.point("unlink", path.name)
        super().unlink_owned(path, identity)


class TinyAsrBuildInputsIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory(prefix="109-independent-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.manifest = (
            Path(__file__).resolve().parent / "config/tinyasr/model-manifest.json"
        )
        self.clock = Clock()
        # A forgotten injected transport must fail before any actual resolution,
        # socket, process, sleep, producer, model or build effect.
        guards = ExitStack()
        self.addCleanup(guards.close)
        for name in ("getaddrinfo", "socket"):
            guards.enter_context(
                mock.patch.object(
                    socket,
                    name,
                    side_effect=AssertionError("Real network forbidden"),
                )
            )
        guards.enter_context(
            mock.patch.object(
                time, "sleep", side_effect=AssertionError("Real sleep forbidden")
            )
        )
        guards.enter_context(
            mock.patch.object(
                assets,
                "prepare_assets",
                side_effect=AssertionError("Producer/model/build forbidden"),
            )
        )

    def cache(self, name: str = "cache") -> tuple[Path, Path]:
        root = self.root / name
        root.mkdir(mode=0o700)
        (root / MARKER).write_bytes(OWNER)
        output = root / KEY
        output.mkdir(mode=0o700)
        return root, output

    def pair(self) -> dict[str, Path]:
        location = os.environ.get("TINYASR_VERIFIED_BUILD_INPUTS")
        if location is None:
            self.skipTest(
                "NOT_RUN: provide already acquired local compressed pair; no download"
            )
        directory = Path(location).resolve(strict=True)
        result: dict[str, Path] = {}
        for name, _, size, sha in PAIR:
            path = directory / name
            self.assertEqual(size, path.stat().st_size)
            digest = hashlib.sha256()
            with path.open("rb") as source:
                while block := source.read(65536):
                    digest.update(block)
            self.assertEqual(sha, digest.hexdigest())
            result[name] = path
        return result

    def direct(
        self,
        response: Response,
        *,
        ledger: helper.Ledger | None = None,
        wire: Transport | None = None,
        ops: Ops | None = None,
    ) -> tuple[Transport, helper.Ledger]:
        wire = Transport([response]) if wire is None else wire
        ledger = helper.Ledger() if ledger is None else ledger
        io_ops = Ops() if ops is None else ops
        with (self.root / "stream-stage").open("wb") as destination:
            helper.download(
                ORIGIN + "en-ru-uk.tzf.gz",
                3,
                hashlib.sha256(b"abc").hexdigest(),
                destination.fileno(),
                helper.Budget(self.clock),
                wire,
                ledger,
                io_ops,
            )
        return wire, ledger

    def test_literal_manifest_key_and_pins_are_independent(self) -> None:
        raw = self.manifest.read_bytes()
        self.assertEqual(MANIFEST_SHA, hashlib.sha256(raw).hexdigest())
        self.assertEqual(KEY_INPUT, helper.CACHE_KEY_INPUT)
        self.assertEqual(KEY, helper.CACHE_KEY)
        models = helper.pinned_manifest(self.manifest)
        self.assertEqual(
            [(size, sha) for _, _, size, sha in PAIR],
            [
                (entry["compressedBytes"], entry["compressedSha256"])
                for entry in models["files"]
            ],
        )
        invalid = self.root / "manifest.json"
        invalid.write_bytes(raw + b"\n")
        wire = Transport([])
        with self.assertRaises(ValueError):
            helper.acquire(invalid, self.root / "bad", transport=wire, clock=self.clock)
        self.assertEqual([], wire.calls)
        self.assertFalse((self.root / "bad").exists())

    def test_verified_pair_hits_twice_with_zero_http_and_unchanged_identities(
        self,
    ) -> None:
        pair = self.pair()
        root, output = self.cache()
        for name, source in pair.items():
            shutil.copyfile(source, output / name)
        before = {
            name: ((output / name).stat().st_ino, (output / name).stat().st_mtime_ns)
            for name in pair
        }
        wire = Transport([])
        for _ in range(2):
            self.assertEqual(
                output,
                helper.acquire(self.manifest, root, transport=wire, clock=self.clock),
            )
            self.assertFalse((output / ".lock").exists())
        self.assertEqual([], wire.calls)
        self.assertEqual(
            before,
            {
                name: (
                    (output / name).stat().st_ino,
                    (output / name).stat().st_mtime_ns,
                )
                for name in pair
            },
        )

    def test_empty_and_each_partial_cache_fetch_only_exact_missing_files(self) -> None:
        pair = self.pair()
        for index, present in enumerate((set(), {"asr.gz"}, {"vad.gz"})):
            with self.subTest(present=present):
                root, output = self.cache(f"cache-{index}")
                missing = [item for item in PAIR if item[0] not in present]
                for name in present:
                    shutil.copyfile(pair[name], output / name)
                responses = [
                    Response(
                        pair[name].open("rb"), headers=[("Content-Length", str(size))]
                    )
                    for name, _, size, _ in missing
                ]
                wire = Transport(responses)
                ops = Ops()
                self.assertEqual(
                    output,
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock, ops=ops
                    ),
                )
                self.assertEqual(
                    [ORIGIN + source for _, source, _, _ in missing],
                    [url for url, _ in wire.calls],
                )
                self.assertTrue(all(response.closed for response in responses))
                self.assertTrue(
                    all(
                        0 < count <= 65536
                        for response in responses
                        for count in response.reads
                    )
                )
                receipt = json.loads((output / "receipt.json").read_text())
                self.assertEqual(len(missing), receipt["logicalGets"])
                self.assertEqual(sum(item[2] for item in missing), receipt["bodyBytes"])
                for name in pair:
                    self.assertEqual(file_sha(pair[name]), file_sha(output / name))
                self.assertFalse(
                    any(path.name.endswith(".stage") for path in output.iterdir())
                )
                self.assertFalse((output / ".lock").exists())

    def test_wrong_size_or_hash_final_refuses_before_http_without_overwrite(
        self,
    ) -> None:
        for index, size in enumerate((0, PAIR[0][2] - 1, PAIR[0][2], PAIR[0][2] + 1)):
            root, output = self.cache(f"bad-{index}")
            path = output / "asr.gz"
            with path.open("wb") as stream:
                stream.truncate(
                    size
                )  # sparse negative; never presented as valid official bytes.
            before = path.stat()
            wire = Transport([])
            with self.assertRaises(ValueError):
                helper.acquire(self.manifest, root, transport=wire, clock=self.clock)
            self.assertEqual([], wire.calls)
            self.assertEqual(
                (before.st_ino, before.st_size, before.st_mtime_ns),
                (path.stat().st_ino, path.stat().st_size, path.stat().st_mtime_ns),
            )

    def test_absent_wrong_marker_extra_entry_and_existing_lock_are_preserved(
        self,
    ) -> None:
        for index, kind in enumerate(("absent", "wrong", "extra", "lock", "stage")):
            root, output = self.cache(f"ownership-{index}")
            if kind == "absent":
                (root / MARKER).unlink()
            elif kind == "wrong":
                (root / MARKER).write_bytes(b"foreign")
            elif kind == "extra":
                (output / "foreign").write_bytes(b"keep")
            elif kind == "lock":
                (output / ".lock").write_bytes(b"other-actor")
            else:
                (output / ".asr.gz.stage").write_bytes(b"ambiguous")
            before = {
                str(path.relative_to(root)): path.read_bytes()
                for path in root.rglob("*")
                if path.is_file()
            }
            wire = Transport([])
            with self.assertRaises((ValueError, FileExistsError, FileNotFoundError)):
                helper.acquire(self.manifest, root, transport=wire, clock=self.clock)
            self.assertEqual([], wire.calls)
            self.assertEqual(
                before,
                {
                    str(path.relative_to(root)): path.read_bytes()
                    for path in root.rglob("*")
                    if path.is_file()
                },
            )

    def test_root_permissions_foreign_uid_and_flat_key_are_refused(self) -> None:
        for index, kind in enumerate(("mode", "uid", "wrong-key")):
            root, _ = self.cache(f"root-{index}")
            wire = Transport([])
            guards = ExitStack()
            with guards:
                if kind == "mode":
                    root.chmod(0o755)
                elif kind == "uid":
                    guards.enter_context(
                        mock.patch.object(os, "getuid", return_value=os.getuid() + 1)
                    )
                else:
                    (root / "another-key").mkdir()
                with self.assertRaises(ValueError):
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock
                    )
            self.assertEqual([], wire.calls)

    def test_symlink_hardlink_directory_and_traversal_refuse_without_foreign_mutation(
        self,
    ) -> None:
        sentinel = self.root / "foreign"
        sentinel.write_bytes(b"do-not-touch")
        for index, kind in enumerate(("symlink", "hardlink", "directory")):
            root, output = self.cache(f"paths-{index}")
            final = output / "asr.gz"
            if kind == "symlink":
                final.symlink_to(sentinel)
            elif kind == "hardlink":
                os.link(sentinel, final)
            else:
                final.mkdir()
            wire = Transport([])
            with self.assertRaises(ValueError):
                helper.acquire(self.manifest, root, transport=wire, clock=self.clock)
            self.assertEqual([], wire.calls)
            self.assertEqual(b"do-not-touch", sentinel.read_bytes())
        linked = self.root / "linked-root"
        linked.symlink_to(self.root, target_is_directory=True)
        for path in (linked / "new", self.root / ".." / "new", Path("relative")):
            with self.assertRaises(ValueError):
                helper.safe(path)

    def test_second_actor_before_owner_http_cannot_remove_first_lock(self) -> None:
        root, output = self.cache()
        ops = Ops()
        ops.second_actor = (self.manifest, root)
        wire = Transport([])
        wire.failure = OSError("stop first actor at its only dispatch")
        with self.assertRaises(OSError) as caught:
            helper.acquire(
                self.manifest, root, transport=wire, clock=self.clock, ops=ops
            )
        self.assertIs(wire.failure, caught.exception)
        self.assertTrue(ops.second_refused)
        self.assertEqual(1, len(wire.calls))
        self.assertFalse((output / ".lock").exists())
        self.assertTrue((output / ".asr.gz.stage").exists())

    def test_space_exact_boundary_reaches_http_minus_one_does_not(self) -> None:
        required = 35337796 + 65536 + 32 * 1024 * 1024
        for index, difference in enumerate((-1, 0)):
            root, _ = self.cache(f"space-{index}")
            ops = Ops()
            ops.free_bytes = required + difference
            wire = Transport([])
            wire.failure = OSError("bounded source dispatch sentinel")
            if difference < 0:
                with self.assertRaises(ValueError):
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock, ops=ops
                    )
                self.assertEqual([], wire.calls)
            else:
                with self.assertRaises(OSError) as caught:
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock, ops=ops
                    )
                self.assertIs(wire.failure, caught.exception)
                self.assertEqual(1, len(wire.calls))
        self.assertLessEqual(35337796 + 2 * 65536, 72 * 1024 * 1024)

    def test_existing_oversize_receipt_refuses_before_http(self) -> None:
        root, output = self.cache()
        (output / "receipt.json").write_bytes(b"x" * 65537)
        wire = Transport([])
        with self.assertRaises(ValueError):
            helper.acquire(self.manifest, root, transport=wire, clock=self.clock)
        self.assertEqual([], wire.calls)
        self.assertEqual(65537, (output / "receipt.json").stat().st_size)

    def test_allowed_three_redirects_do_not_read_bodies_and_close_all(self) -> None:
        redirects = [
            Response(status=code, headers=[("location", location)])
            for code, location in (
                (301, "/one"),
                (307, "https://us.aws.cdn.hf.co/two?token=not-real"),
                (308, "https://huggingface.co/three"),
            )
        ]
        final = Response()
        wire = Transport([*redirects, final])
        _, ledger = self.direct(final, wire=wire)
        self.assertEqual(4, ledger.exchanges)
        self.assertEqual(1, ledger.logical_gets)
        self.assertTrue(
            all(response.closed and not response.reads for response in redirects)
        )
        self.assertTrue(final.closed)
        self.assertEqual([120.0] * 4, [deadline for _, deadline in wire.calls])

    def test_fourth_redirect_or_duplicate_location_refuses_without_body(self) -> None:
        for duplicate in (False, True):
            redirects = [
                Response(status=302, headers=[("location", "/next")]) for _ in range(4)
            ]
            if duplicate:
                redirects[0].headers.append(("Location", "/other"))
            wire = Transport(redirects)
            with self.assertRaises(ValueError):
                self.direct(redirects[0], wire=wire)
            self.assertEqual(1 if duplicate else 4, len(wire.calls))
            self.assertTrue(all(not response.reads for response in redirects))

    def test_forbidden_redirect_target_never_connects(self) -> None:
        for target in (
            "http://huggingface.co/x",
            "https://evil.example/x",
            "https://huggingface.co:444/x",
            "https://user:pass@huggingface.co/x",
            "https://huggingface.co/x#fragment",
        ):
            with self.subTest(target=target):
                response = Response(status=302, headers=[("location", target)])
                wire = Transport([response])
                with self.assertRaises(ValueError):
                    self.direct(response, wire=wire)
                self.assertEqual(1, len(wire.calls))
                self.assertEqual([], response.reads)
                self.assertTrue(response.closed)

    def test_invalid_status_and_framing_refuse_before_body(self) -> None:
        variants = [
            (206, [("content-length", "3")]),
            (404, [("content-length", "3")]),
            (200, []),
            (200, [("content-length", "3"), ("Content-Length", "3")]),
            (200, [("content-length", "2")]),
            (200, [("content-length", "03")]),
            (200, [("content-length", "3"), ("content-encoding", "gzip")]),
            (200, [("content-length", "3"), ("transfer-encoding", "chunked")]),
        ]
        for status, headers in variants:
            with self.subTest(status=status, headers=headers):
                response = Response(status=status, headers=headers)
                with self.assertRaises(ValueError):
                    self.direct(response)
                self.assertEqual([], response.reads)
                self.assertTrue(response.closed)

    def test_header_body_and_aggregate_caps_and_exact_framing(self) -> None:
        response = Response(header_bytes=65536)
        _, ledger = self.direct(response)
        self.assertEqual((65536, 3), (ledger.headers, ledger.body))
        self.assertEqual(
            [3], response.reads
        )  # never probe EOF after exact framed body.
        for size in (-1, 65537):
            response = Response(header_bytes=size)
            with self.assertRaises(ValueError):
                self.direct(response)
            self.assertEqual([], response.reads)
        response = Response()
        with self.assertRaises(ValueError):
            self.direct(response, ledger=helper.Ledger(headers=35862084))
        self.assertEqual([], response.reads)
        response = Response()
        with self.assertRaises(ValueError):
            self.direct(response, ledger=helper.Ledger(body=35337795))
        self.assertTrue(response.closed)

    def test_truncated_overreturned_and_wrong_hash_streams_never_report_success(
        self,
    ) -> None:
        for body, over in ((b"ab", False), (b"abc", True), (b"abd", False)):
            response = Response(io.BytesIO(body))
            response.over_return = over
            with self.assertRaises(ValueError):
                self.direct(response)
            self.assertTrue(response.closed)
            self.assertLessEqual(len(response.reads), 2)

    def test_get_deadline_and_whole_budget_are_not_progress_renewed(self) -> None:
        response = Response()
        response.advance = (self.clock, 120.0)
        with self.assertRaises(ValueError):
            self.direct(response)
        self.assertEqual([3], response.reads)
        self.assertTrue(response.closed)
        self.clock.value = 0.0
        budget = helper.Budget(self.clock)
        self.clock.value = 239.999
        self.assertGreater(budget.remaining(), 0)
        self.clock.value = 240.0
        with self.assertRaises(ValueError):
            budget.remaining()
        for invalid in (-1.0, float("nan"), float("inf")):
            self.clock.value = 0.0
            budget = helper.Budget(self.clock)
            self.clock.value = invalid
            with self.assertRaises(ValueError):
                budget.remaining()

    def test_two_get_and_eight_exchange_caps_refuse_before_extra_open(self) -> None:
        for ledger in (helper.Ledger(logical_gets=2), helper.Ledger(exchanges=8)):
            response = Response()
            wire = Transport([response])
            with self.assertRaises(ValueError):
                self.direct(response, ledger=ledger, wire=wire)
            self.assertEqual([], wire.calls)
            self.assertEqual([], response.reads)
            response.close()

    def test_original_failure_survives_response_close_failure_without_retry(
        self,
    ) -> None:
        response = Response(status=404)
        response.close_failure = OSError("secondary close failure")
        wire = Transport([response])
        with self.assertRaisesRegex(ValueError, "Expected HTTP200") as caught:
            self.direct(response, wire=wire)
        self.assertEqual(1, len(wire.calls))
        self.assertTrue(
            any("Cleanup failed" in note for note in caught.exception.__notes__)
        )
        self.assertTrue(response.closed)

    def test_fault_ports_preserve_first_failure_and_stage_for_inspection(self) -> None:
        for index, fault in enumerate(
            ("open", "write", "fsync", "directory_fsync", "unlink")
        ):
            root, output = self.cache(f"io-{index}")
            ops = Ops()
            ops.fail = fault
            wire = Transport([])
            wire.failure = OSError("first source failure")
            with self.assertRaises(OSError) as caught:
                helper.acquire(
                    self.manifest, root, transport=wire, clock=self.clock, ops=ops
                )
            self.assertIs(
                wire.failure if fault == "unlink" else ops.failure, caught.exception
            )
            self.assertLessEqual(len(wire.calls), 1)
            if fault == "unlink":
                self.assertTrue((output / ".lock").exists())
                self.assertTrue((output / ".asr.gz.stage").exists())

    def test_actual_short_write_is_an_error_and_original_stage_is_not_repaired(
        self,
    ) -> None:
        response = Response()
        with mock.patch.object(os, "write", return_value=2):
            with self.assertRaisesRegex(ValueError, "Short cache write"):
                self.direct(response)
        self.assertTrue(response.closed)
        self.assertEqual([3], response.reads)

    def test_competing_final_before_publish_preserves_both_names_and_no_retry(
        self,
    ) -> None:
        pair = self.pair()
        root, output = self.cache()
        shutil.copyfile(pair["vad.gz"], output / "vad.gz")
        asr = PAIR[0]
        response = Response(
            pair["asr.gz"].open("rb"), headers=[("content-length", str(asr[2]))]
        )
        wire = Transport([response])
        ops = Ops()
        ops.publish_competitor = b"foreign-final"
        with self.assertRaises(FileExistsError):
            helper.acquire(
                self.manifest, root, transport=wire, clock=self.clock, ops=ops
            )
        self.assertEqual(1, len(wire.calls))
        self.assertEqual(b"foreign-final", (output / "asr.gz").read_bytes())
        self.assertEqual(file_sha(pair["asr.gz"]), file_sha(output / ".asr.gz.stage"))
        again = Transport([])
        with self.assertRaises(ValueError):
            helper.acquire(self.manifest, root, transport=again, clock=self.clock)
        self.assertEqual([], again.calls)
        self.assertEqual(b"foreign-final", (output / "asr.gz").read_bytes())

    def test_verified_file_checks_stream_hash_and_ownership_without_fake_pins(
        self,
    ) -> None:
        path = self.root / "local-small"
        path.write_bytes(b"abc")
        helper.verified_file(
            path, 3, hashlib.sha256(b"abc").hexdigest(), helper.Budget(self.clock)
        )
        with self.assertRaises(ValueError):
            helper.verified_file(path, 3, "0" * 64, helper.Budget(self.clock))
        linked = self.root / "second-name"
        os.link(path, linked)
        with self.assertRaises(ValueError):
            helper.verified_file(
                path, 3, hashlib.sha256(b"abc").hexdigest(), helper.Budget(self.clock)
            )
        self.assertEqual(b"abc", path.read_bytes())

    def test_ci_explicit_success_path_offline_gradle_and_root_discovery(self) -> None:
        repo = Path(__file__).resolve().parent
        workflow = (repo / ".github/workflows/check.yml").read_text()
        self.assertIn("tools.acquire_tinyasr_build_inputs", workflow)
        self.assertLess(
            workflow.index("tools.acquire_tinyasr_build_inputs"),
            workflow.index("make android-check"),
        )
        self.assertIn("tinyAsrInputDir", workflow)
        makefile = (repo / "Makefile").read_text()
        self.assertIn("test_process*.py", makefile.split("\n", 2)[1])
        self.assertTrue(Path(__file__).name.startswith("test_process"))
        producer = (repo / "tools/prepare_tinyasr_assets.py").read_text()
        for forbidden in ("urlopen(", "requests.get(", "urllib.request", "subprocess."):
            self.assertNotIn(forbidden, producer)


if __name__ == "__main__":
    unittest.main()
