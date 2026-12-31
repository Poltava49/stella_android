"""Explicit build-only acquisition of two pinned TinyASR compressed inputs."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import queue
import shutil
import socket
import ssl
import sys
import threading
from typing import Protocol
from urllib.parse import urljoin, urlsplit

import hashlib
import math
import os
from pathlib import Path
import stat
import time
from typing import Callable, cast

from tools import prepare_tinyasr_assets as assets

MANIFEST_SHA = "4adb0ae30e7d4cdd10f59de2caaff8b21dc97615cc4cfb9cdadf70ac7ba11857"
CACHE_KEY_INPUT = (
    "tinyasr-build-input-v1\n" + MANIFEST_SHA + "\n"
    "33400935:5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53\n"
    "1936861:4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13\n"
)
CACHE_KEY = hashlib.sha256(CACHE_KEY_INPUT.encode("ascii")).hexdigest()
CHUNK = 65536
METADATA_LIMIT = 65536
AGGREGATE_LIMIT = 72 * 1024 * 1024
RESERVE = 32 * 1024 * 1024
OWNER = b"samantha-tinyasr-build-input-v1\n"
MARKER = ".samantha-tinyasr-input-v1"
BASE_URL = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
SOURCES = (("asr.gz", "en-ru-uk.tzf.gz"), ("vad.gz", "silero_vad.onnx.gz"))


def cleanup(action: Callable[[], None]) -> None:
    primary = sys.exception()
    try:
        action()
    except BaseException as error:
        if primary is None:
            raise
        primary.add_note("Cleanup failed: " + type(error).__name__)


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


class Budget:
    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self.clock = clock
        self.last = self.clock()
        require(math.isfinite(self.last), "Invalid clock")
        self.deadline = self.last + 240.0

    def remaining(self, deadline: float | None = None) -> float:
        now = self.clock()
        require(math.isfinite(now) and now >= self.last, "Invalid/backward clock")
        self.last = now
        left = (
            min(self.deadline, deadline if deadline is not None else self.deadline)
            - now
        )
        require(left > 0, "TinyASR input deadline expired")
        return left


def safe(path: Path) -> Path:
    require(
        path.is_absolute()
        and ".." not in path.parts
        and all(ord(ch) >= 32 for ch in str(path)),
        "Canonical absolute cache path required",
    )
    for node in (path, *path.parents):
        require(not node.is_symlink(), "Symlink cache component refused")
    return path


def regular(path: Path) -> os.stat_result:
    safe(path)
    value = path.lstat()
    require(
        stat.S_ISREG(value.st_mode)
        and value.st_uid == os.getuid()
        and value.st_nlink == 1,
        "Unowned/nonregular/hardlinked cache input",
    )
    return value


def verified_file(path: Path, size: int, sha256: str, budget: Budget) -> None:
    before = regular(path)
    require(before.st_size == size, "Cached TinyASR input size mismatch")
    digest = hashlib.sha256()
    count = 0
    with path.open("rb") as source:
        opened = os.fstat(source.fileno())
        require(
            (opened.st_dev, opened.st_ino) == (before.st_dev, before.st_ino),
            "Cache identity changed",
        )
        while True:
            budget.remaining()
            block = source.read(CHUNK)
            if not block:
                break
            count += len(block)
            require(count <= size, "Cached TinyASR input overflow")
            digest.update(block)
        after = os.fstat(source.fileno())
    require(
        (
            before.st_dev,
            before.st_ino,
            before.st_size,
            before.st_mtime_ns,
            before.st_ctime_ns,
        )
        == (
            after.st_dev,
            after.st_ino,
            after.st_size,
            after.st_mtime_ns,
            after.st_ctime_ns,
        ),
        "Cache input changed while hashing",
    )
    require(
        count == size and digest.hexdigest() == sha256,
        "Cached TinyASR input SHA mismatch",
    )
    current = regular(path)
    require(
        (
            current.st_dev,
            current.st_ino,
            current.st_size,
            current.st_mtime_ns,
            current.st_ctime_ns,
        )
        == (
            before.st_dev,
            before.st_ino,
            before.st_size,
            before.st_mtime_ns,
            before.st_ctime_ns,
        ),
        "Cached final path changed while hashing",
    )
    budget.remaining()


def pinned_manifest(path: Path) -> assets.Manifest:
    safe(path.absolute())
    require(
        path.is_file() and path.stat().st_size <= METADATA_LIMIT, "Oversize manifest"
    )
    with path.open("rb") as source:
        raw = source.read(METADATA_LIMIT + 1)
    require(
        len(raw) < METADATA_LIMIT and hashlib.sha256(raw).hexdigest() == MANIFEST_SHA,
        "Exact canonical TinyASR manifest required",
    )
    return assets.load_manifest(path)


# Explicit ports support independent fake HTTP/clock/filesystem tests.


class Response(Protocol):
    status: int
    headers: list[tuple[str, str]]
    header_bytes: int

    def read(self, maximum: int) -> bytes: ...
    def close(self) -> None: ...


class Transport(Protocol):
    def open(self, url: str, deadline: float, budget: Budget) -> Response: ...


def approved_url(url: str) -> tuple[str, str]:
    parsed = urlsplit(url)
    require(
        parsed.scheme == "https"
        and parsed.hostname in {"huggingface.co", "us.aws.cdn.hf.co"}
        and parsed.port in (None, 443)
        and parsed.username is None
        and parsed.password is None
        and not parsed.fragment
        and "\r" not in url
        and "\n" not in url,
        "Forbidden TinyASR redirect target",
    )
    require(parsed.hostname is not None, "Missing HTTPS host")
    return cast(str, parsed.hostname), (parsed.path or "/") + (
        "?" + parsed.query if parsed.query else ""
    )


@dataclass
class SocketResponse:
    connection: ssl.SSLSocket
    status: int
    headers: list[tuple[str, str]]
    header_bytes: int
    deadline: float
    budget: Budget

    def read(self, maximum: int) -> bytes:
        require(0 < maximum <= CHUNK, "Bounded body read required")
        self.connection.settimeout(self.budget.remaining(self.deadline))
        result = self.connection.recv(maximum)
        self.budget.remaining(self.deadline)
        return result

    def close(self) -> None:
        self.connection.close()


class HttpsTransport:
    """One direct HTTPS exchange. No environment proxies, cookies or HTTP retries."""

    def open(self, url: str, deadline: float, budget: Budget) -> Response:
        host, target = approved_url(url)
        # getaddrinfo itself has no portable timeout. Bound the caller's wait; this
        # daemon resolves only and can never connect or issue a late HTTP request.
        answers: queue.Queue[object] = queue.Queue(maxsize=1)

        def resolve() -> None:
            try:
                answers.put(socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM))
            except OSError as error:
                answers.put(error)

        threading.Thread(target=resolve, daemon=True).start()
        found = answers.get(timeout=budget.remaining(deadline))
        budget.remaining(deadline)
        if isinstance(found, OSError):
            raise found
        require(isinstance(found, list) and bool(found), "No HTTPS address")
        family, kind, protocol, _, address = cast(
            list[tuple[int, int, int, str, tuple[str, int]]], found
        )[0]
        raw = socket.socket(family, kind, protocol)
        connection: ssl.SSLSocket | None = None
        try:
            raw.settimeout(budget.remaining(deadline))
            raw.connect(address)
            raw.settimeout(budget.remaining(deadline))
            connection = ssl.create_default_context().wrap_socket(
                raw, server_hostname=host
            )
            connection.settimeout(budget.remaining(deadline))
            request = f"GET {target} HTTP/1.1\r\nHost: {host}\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n".encode(
                "ascii"
            )
            require(len(request) <= METADATA_LIMIT, "Oversize HTTP request")
            connection.sendall(request)
            header = bytearray()
            while not header.endswith(b"\r\n\r\n"):
                require(len(header) < METADATA_LIMIT, "Oversize HTTP headers")
                connection.settimeout(budget.remaining(deadline))
                piece = connection.recv(
                    1
                )  # Never read body bytes before framing validation.
                require(bool(piece), "Truncated HTTP headers")
                header.extend(piece)
            budget.remaining(deadline)
            lines = header.decode("iso-8859-1").split("\r\n")
            status_fields = lines[0].split(" ", 2)
            require(
                len(status_fields) >= 2
                and status_fields[0] in {"HTTP/1.1", "HTTP/1.0"}
                and len(status_fields[1]) == 3
                and status_fields[1].isdigit(),
                "Invalid HTTP status",
            )
            headers = []
            for line in lines[1:-2]:
                require(
                    ":" in line and not line.startswith((" ", "\t")),
                    "Invalid HTTP header",
                )
                name, value = line.split(":", 1)
                require(
                    name.isascii()
                    and all(ch.isalnum() or ch in "!#$%&'*+-.^_`|~" for ch in name)
                    and bool(name),
                    "Invalid HTTP header name",
                )
                headers.append((name.lower(), value.strip()))
            return SocketResponse(
                connection,
                int(status_fields[1]),
                headers,
                len(header),
                deadline,
                budget,
            )
        except BaseException:
            if connection is not None:
                cleanup(connection.close)
            else:
                cleanup(raw.close)
            raise


@dataclass
class Ledger:
    logical_gets: int = 0
    exchanges: int = 0
    headers: int = 0
    body: int = 0


class FileOps:
    """Small explicit OS boundary; production cache checks remain in acquire()."""

    def free(self, path: Path) -> int:
        return shutil.disk_usage(path).free

    def open_exclusive(self, path: Path) -> int:
        return os.open(
            path, os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW, 0o600
        )

    def write(self, fd: int, data: bytes) -> None:
        require(os.write(fd, data) == len(data), "Short cache write")

    def fsync(self, fd: int) -> None:
        os.fsync(fd)

    def publish(self, stage: Path, final: Path) -> None:
        # link() atomically refuses an existing final. Keep stage on any unknown
        # outcome; unlink it only after successful link and directory fsync.
        os.link(stage, final, follow_symlinks=False)

    def directory_fsync(self, path: Path) -> None:
        fd = os.open(path, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
        try:
            self.fsync(fd)
        finally:
            os.close(fd)

    def unlink_owned(self, path: Path, identity: tuple[int, int]) -> None:
        current = regular(path)
        require(
            (current.st_dev, current.st_ino) == identity, "Owned cache identity changed"
        )
        path.unlink()


def limited_write(ops: FileOps, fd: int, raw: bytes) -> None:
    require(len(raw) <= METADATA_LIMIT, "Oversize cache metadata")
    ops.write(fd, raw)
    ops.fsync(fd)


def download(
    url: str,
    size: int,
    sha256: str,
    fd: int,
    budget: Budget,
    transport: Transport,
    ledger: Ledger,
    ops: FileOps,
) -> None:
    budget.remaining()
    ledger.logical_gets += 1
    require(ledger.logical_gets <= 2, "Logical GET budget exceeded")
    deadline = budget.last + 120.0
    total = 0
    hashed = hashlib.sha256()
    for redirects in range(4):
        approved_url(url)
        budget.remaining(deadline)
        ledger.exchanges += 1
        require(ledger.exchanges <= 8, "HTTP exchange budget exceeded")
        response = transport.open(url, deadline, budget)
        try:
            budget.remaining(deadline)
            require(
                0 <= response.header_bytes <= METADATA_LIMIT, "Oversize HTTP headers"
            )
            ledger.headers += response.header_bytes
            require(
                ledger.headers + ledger.body <= 35862084,
                "HTTP aggregate budget exceeded",
            )
            if response.status in {301, 302, 303, 307, 308}:
                locations = [v for k, v in response.headers if k.lower() == "location"]
                require(
                    redirects < 3 and len(locations) == 1,
                    "Redirect budget/location refused",
                )
                url = urljoin(url, locations[0])
                approved_url(url)
                continue  # Redirect bodies are never read.
            require(response.status == 200, "Expected HTTP200")
            lengths = [v for k, v in response.headers if k.lower() == "content-length"]
            encodings = [
                v.lower()
                for k, v in response.headers
                if k.lower() == "content-encoding"
            ]
            require(
                lengths == [str(size)]
                and encodings in ([], ["identity"])
                and not any(
                    k.lower() == "transfer-encoding" for k, _ in response.headers
                ),
                "Invalid HTTP framing",
            )
            while total < size:
                budget.remaining(deadline)
                block = response.read(min(CHUNK, size - total))
                require(
                    bool(block) and len(block) <= min(CHUNK, size - total),
                    "Truncated/overflow HTTP body",
                )
                total += len(block)
                ledger.body += len(block)
                require(
                    ledger.body <= 35337796
                    and ledger.headers + ledger.body <= 35862084,
                    "HTTP body/aggregate budget exceeded",
                )
                hashed.update(block)
                ops.write(fd, block)
                budget.remaining(deadline)
            # Exact Content-Length is HTTP framing: never consume an extra byte.
            require(
                hashed.hexdigest() == sha256, "Downloaded TinyASR input SHA mismatch"
            )
            ops.fsync(fd)
            budget.remaining(deadline)
            return
        finally:
            cleanup(response.close)
    raise ValueError("Redirect budget exceeded")


def acquire(
    manifest: Path,
    cache_root: Path,
    *,
    transport: Transport | None = None,
    clock: Callable[[], float] = time.monotonic,
    ops: FileOps | None = None,
) -> Path:
    budget = Budget(clock)
    models = pinned_manifest(manifest)
    cache_root = safe(cache_root)
    io = ops if ops is not None else FileOps()
    wire = transport if transport is not None else HttpsTransport()
    budget.remaining()
    require(
        io.free(cache_root if cache_root.exists() else cache_root.parent)
        >= METADATA_LIMIT + RESERVE,
        "Insufficient metadata space/reserve",
    )
    if not cache_root.exists():
        cache_root.mkdir(mode=0o700)  # Existing parents are caller-provisioned.
        marker_fd = io.open_exclusive(cache_root / MARKER)
        try:
            limited_write(io, marker_fd, OWNER)
        finally:
            cleanup(lambda: os.close(marker_fd))
        io.directory_fsync(cache_root)
    root_stat = cache_root.lstat()
    require(
        stat.S_ISDIR(root_stat.st_mode)
        and root_stat.st_uid == os.getuid()
        and stat.S_IMODE(root_stat.st_mode) == 0o700,
        "Unowned cache root",
    )
    marker = cache_root / MARKER
    require(regular(marker).st_size == len(OWNER), "Unowned cache marker")
    with marker.open("rb") as marker_file:
        require(marker_file.read(len(OWNER) + 1) == OWNER, "Unowned cache marker")
    require(
        {p.name for p in cache_root.iterdir()} <= {MARKER, CACHE_KEY},
        "Extra cache root entry",
    )
    output = safe(cache_root / CACHE_KEY)
    if not output.exists():
        output.mkdir(mode=0o700)
        io.directory_fsync(cache_root)
    directory = output.lstat()
    require(
        stat.S_ISDIR(directory.st_mode)
        and directory.st_uid == os.getuid()
        and stat.S_IMODE(directory.st_mode) == 0o700,
        "Unowned cache key directory",
    )
    allowed = {"asr.gz", "vad.gz", "receipt.json", ".lock"}
    require(
        {p.name for p in output.iterdir()} <= allowed, "Extra/unfinished cache entry"
    )
    for entry in output.iterdir():
        regular(entry)
    if (output / "receipt.json").exists():
        require(
            regular(output / "receipt.json").st_size <= METADATA_LIMIT,
            "Oversize cache receipt",
        )
    lock = output / ".lock"
    fd = io.open_exclusive(lock)  # One attempt only; never wait on another actor.
    lock_stat = os.fstat(fd)
    lock_identity = (lock_stat.st_dev, lock_stat.st_ino)
    require(
        stat.S_ISREG(lock_stat.st_mode)
        and lock_stat.st_uid == os.getuid()
        and lock_stat.st_nlink == 1,
        "Unsafe exclusive lock",
    )
    ledger = Ledger()
    primary: BaseException | None = None
    try:
        limited_write(io, fd, b"samantha-tinyasr-build-input-lock-v1\n")
        io.directory_fsync(output)
        budget.remaining()
        # Validate every present final before the first network operation.
        missing = []
        for item, (name, source) in zip(models["files"], SOURCES, strict=True):
            target = output / name
            if target.exists() or target.is_symlink():
                verified_file(
                    target, item["compressedBytes"], item["compressedSha256"], budget
                )
            else:
                missing.append((item, name, source))
        metadata_bytes = regular(marker).st_size + os.fstat(fd).st_size
        if (output / "receipt.json").exists():
            metadata_bytes += regular(output / "receipt.json").st_size
        require(metadata_bytes <= METADATA_LIMIT, "Cache metadata budget exceeded")
        payload_bytes = sum(item["compressedBytes"] for item in models["files"])
        require(
            payload_bytes + 2 * METADATA_LIMIT <= AGGREGATE_LIMIT,
            "Cache aggregate budget exceeded",
        )
        remaining = sum(item["compressedBytes"] for item, _, _ in missing)
        require(
            io.free(output) >= remaining + METADATA_LIMIT + RESERVE,
            "Insufficient cache space/reserve",
        )
        for item, name, source in missing:
            budget.remaining()
            stage = safe(output / ("." + name + ".stage"))
            stage_fd = io.open_exclusive(stage)
            stage_stat = os.fstat(stage_fd)
            identity = (stage_stat.st_dev, stage_stat.st_ino)
            require(
                stat.S_ISREG(stage_stat.st_mode)
                and stage_stat.st_uid == os.getuid()
                and stage_stat.st_nlink == 1,
                "Unsafe exclusive stage",
            )
            try:
                download(
                    BASE_URL + source,
                    item["compressedBytes"],
                    item["compressedSha256"],
                    stage_fd,
                    budget,
                    wire,
                    ledger,
                    io,
                )
            finally:
                cleanup(lambda: os.close(stage_fd))
            budget.remaining()
            # Refuse overwrites, including races after the initial cache validation.
            io.publish(stage, output / name)
            io.directory_fsync(output)
            # Successful link leaves two names for our inode; recheck both before
            # removing only our stage name. No error path removes the stage.
            a = stage.lstat()
            b = (output / name).lstat()
            require(
                stat.S_ISREG(a.st_mode)
                and a.st_uid == os.getuid()
                and (a.st_dev, a.st_ino) == identity == (b.st_dev, b.st_ino)
                and a.st_nlink == b.st_nlink == 2,
                "Ambiguous cache publication",
            )
            stage.unlink()
            io.directory_fsync(output)
            verified_file(
                output / name, item["compressedBytes"], item["compressedSha256"], budget
            )
        budget.remaining()
        receipt = (
            json.dumps(
                {
                    "version": 1,
                    "manifestSha256": MANIFEST_SHA,
                    "cacheKey": CACHE_KEY,
                    "logicalGets": ledger.logical_gets,
                    "httpExchanges": ledger.exchanges,
                    "headerBytes": ledger.headers,
                    "bodyBytes": ledger.body,
                    "verified": [name for name, _ in SOURCES],
                },
                sort_keys=True,
            ).encode()
            + b"\n"
        )
        require(
            metadata_bytes + (0 if (output / "receipt.json").exists() else len(receipt))
            <= METADATA_LIMIT,
            "Cache metadata budget exceeded",
        )
        # Existing receipt is preserved on hits; stdout reports this invocation.
        if not (output / "receipt.json").exists():
            receipt_fd = io.open_exclusive(output / "receipt.json")
            try:
                limited_write(io, receipt_fd, receipt)
            finally:
                cleanup(lambda: os.close(receipt_fd))
            io.directory_fsync(output)
        budget.remaining()
    except BaseException as error:
        primary = error
        raise
    finally:
        try:
            os.close(fd)
            io.unlink_owned(lock, lock_identity)
            io.directory_fsync(output)
            budget.remaining()
        except BaseException as cleanup_error:
            if primary is None:
                raise
            primary.add_note(
                "Cache lock cleanup failed; ownership/cleanup requires inspection"
            )
            primary.add_note(type(cleanup_error).__name__)
    return output


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--cache-root", type=Path, required=True)
    args = parser.parse_args()
    try:
        output = acquire(args.manifest, args.cache_root)
    except (OSError, ValueError, TimeoutError, queue.Empty):
        print(
            "TinyASR build input acquisition failed; no retry or repair performed",
            file=sys.stderr,
        )
        return 1
    print(output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
