"""Explicit pinned TinyASR toolchain preparation; Gradle never calls this helper."""

from __future__ import annotations

import argparse
from contextvars import ContextVar, Token
from functools import wraps
import gzip
import hashlib
import json
import lzma
import math
import os
from pathlib import Path, PurePosixPath
import platform
import re
import select
import selectors
import shutil
import signal
import socket
import ssl
import stat
import sys
import subprocess
import tarfile
import threading
import time
from typing import Any, Callable, ParamSpec, Protocol, TypeVar, cast
from urllib.parse import urlsplit
import zipfile

INPUT_SHA = "c7c6ee1f7b28e30ece4d9f0bf56be71000a2a002dcbaca222386cfabd2ae8a97"
SOURCE_SHA = "9bbfa29b139b428333898263ab2e1cc62465ea51c54a44485dc5b6e06f1986a7"
LOCK_SHA = "ab2c0471eca5c8a0f2d7014206f0c606c9002511e6e3143c002626ada0176803"
ENGINE = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
PROFILE: dict[str, Any] = {
    "targets": ["aarch64-linux-android", "x86_64-linux-android"],
    "features": ["c-api"],
    "defaultFeatures": True,
    "release": True,
    "frozen": True,
    "offline": True,
    "jobs": 1,
    "lto": False,
    "rustflags": ["-C", "relocation-model=pic", "-C", "embed-bitcode=no"],
    "cpuOverrides": False,
}
LIMIT_FIELDS = {
    "overallSeconds",
    "getSeconds",
    "unpackSeconds",
    "installSeconds",
    "buildSeconds",
    "stopGraceSeconds",
    "maxEntries",
    "maxExpandedBytes",
    "maxRawMetadataBytes",
    "maxPathBytes",
    "maxCompressionRatio",
    "maxDiskBytes",
    "minFreeBytes",
    "maxCommandOutputBytes",
}
MARKER = ".samantha-tinyasr-prepare-v1"
READY = ".samantha-tinyasr-native-v1"
MEASUREMENT = ".samantha-tinyasr-measurement-v1"
CHUNK = 65536


# Closed reporting metadata only; operation predicates and exception objects stay intact.
_DIAGNOSTIC_STAGES = {"UNSCOPED", "SOURCE_TREE", "NDK_PREPARATION", "PRE_CARGO"}
_DIAGNOSTIC_CODES = {
    "SOURCE_INVENTORY_PIN": "SOURCE_TREE",
    "SOURCE_FILE_COUNT": "SOURCE_TREE",
    "NDK_REVISION": "NDK_PREPARATION",
    "AMBIENT_CARGO_CONFIG": "PRE_CARGO",
}
_NDK_AREA_CODES = {
    "NDK_SDK_OWNERSHIP",
    "NDK_ARCHIVE_VERIFY",
    "NDK_RESERVE_UNKNOWN",
    "NDK_UNPACK",
    "NDK_MARKER",
    "NDK_CLOSURE",
}
_DIAGNOSTIC_CODES.update(
    {code: "NDK_PREPARATION" for code in _NDK_AREA_CODES}
    | {"NDK_RESERVE_CAP": "NDK_PREPARATION", "NDK_RESERVE_FREE": "NDK_PREPARATION"}
)
_DIAGNOSTIC_TYPES = {
    "TimeoutError",
    "OSError",
    "ValueError",
    "RuntimeError",
    "OtherError",
}
_STAGE: ContextVar[str] = ContextVar("tinyasr_diagnostic_stage", default="UNSCOPED")
_FAILURE: ContextVar[tuple[BaseException, dict[str, Any]] | None] = ContextVar(
    "tinyasr_diagnostic_failure", default=None
)
_Params = ParamSpec("_Params")
_Return = TypeVar("_Return")


def diagnostic_type(error: BaseException) -> str:
    try:
        for category in (TimeoutError, OSError, ValueError, RuntimeError):
            if isinstance(error, category):
                return category.__name__
    except BaseException:
        return "OtherError"
    return "OtherError"


def valid_diagnostic(value: Any, stage: str | None = None) -> bool:
    if type(value) is not dict or set(value) != {"version", "stage", "code", "type"}:
        return False
    if type(value["version"]) is not int or value["version"] != 1:
        return False
    if any(type(value[key]) is not str for key in ("stage", "code", "type")):
        return False
    if (
        value["stage"] not in _DIAGNOSTIC_STAGES
        or value["type"] not in _DIAGNOSTIC_TYPES
    ):
        return False
    if stage is not None and value["stage"] != stage:
        return False
    return bool(
        value["code"] == "UNCLASSIFIED"
        or (
            _DIAGNOSTIC_CODES.get(value["code"]) == value["stage"]
            and (value["code"] in _NDK_AREA_CODES or value["type"] == "ValueError")
        )
    )


def error_diagnostic(error: BaseException) -> dict[str, Any]:
    try:
        saved = _FAILURE.get()
        if saved is not None and saved[0] is error and valid_diagnostic(saved[1]):
            return dict(saved[1])
    except BaseException:
        saved = None
    try:
        stage = _STAGE.get()
    except BaseException:
        stage = "UNSCOPED"
    return {
        "version": 1,
        "stage": stage,
        "code": "UNCLASSIFIED",
        "type": diagnostic_type(error),
    }


def remember_failure(
    error: BaseException,
    code: str = "UNCLASSIFIED",
    diagnostic: dict[str, Any] | None = None,
) -> None:
    # Never invoke arbitrary exception attribute hooks, nor mask the primary object.
    try:
        saved = _FAILURE.get()
        if saved is not None and saved[0] is error:
            if not (
                code in _NDK_AREA_CODES
                and valid_diagnostic(saved[1], "NDK_PREPARATION")
                and saved[1]["code"] == "UNCLASSIFIED"
            ):
                return
        value = diagnostic if diagnostic is not None else error_diagnostic(error)
        if (
            diagnostic is None
            and _DIAGNOSTIC_CODES.get(code) == value["stage"]
            and (code in _NDK_AREA_CODES or value["type"] == "ValueError")
        ):
            value["code"] = code
        if valid_diagnostic(value):
            _FAILURE.set((error, dict(value)))
    except BaseException:
        return


class DiagnosticScope:
    def __init__(self, stage: str, code: str = "UNCLASSIFIED") -> None:
        self.code = code
        self.stage = stage if stage in _DIAGNOSTIC_STAGES else "UNSCOPED"
        self.token: Token[str] | None = None

    def __enter__(self) -> None:
        try:
            self.token = _STAGE.set(self.stage)
        except BaseException:
            self.token = None

    def __exit__(
        self, kind: object, error: BaseException | None, trace: object
    ) -> None:
        try:
            if error is not None:
                remember_failure(error, self.code)
        except BaseException:
            return
        finally:
            if self.token is not None:
                try:
                    _STAGE.reset(self.token)
                except BaseException:
                    return


def diagnostic_stage(
    stage: str,
) -> Callable[[Callable[_Params, _Return]], Callable[_Params, _Return]]:
    def decorate(action: Callable[_Params, _Return]) -> Callable[_Params, _Return]:
        @wraps(action)
        def scoped(*args: _Params.args, **kwargs: _Params.kwargs) -> _Return:
            with DiagnosticScope(stage):
                return action(*args, **kwargs)

        return scoped

    return decorate


def safe_secondary_note(
    primary: BaseException, prefix: str, secondary: BaseException
) -> None:
    try:
        BaseException.add_note(primary, prefix + diagnostic_type(secondary))
    except BaseException:
        return


def need(ok: bool, message: str, *, diagnostic_code: str | None = None) -> None:
    if not ok:
        error = ValueError(message)
        if diagnostic_code is not None:
            remember_failure(error, diagnostic_code)
        raise error


def canon(value: Any) -> bytes:
    return json.dumps(value, sort_keys=True, separators=(",", ":")).encode()


def sha(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def unique(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    out: dict[str, Any] = {}
    for key, value in pairs:
        need(key not in out, "Duplicate JSON key")
        out[key] = value
    return out


def closed(value: Any, keys: set[str]) -> dict[str, Any]:
    need(type(value) is dict and set(value) == keys, "Closed schema required")
    return cast(dict[str, Any], value)


def safe(path: Path) -> Path:
    need(
        path.is_absolute() and ".." not in path.parts,
        "Canonical absolute path required",
    )
    for p in (path, *path.parents):
        need(not p.is_symlink(), "Symlink path refused")
    return path


def regular(path: Path) -> os.stat_result:
    safe(path)
    s = path.lstat()
    need(
        stat.S_ISREG(s.st_mode) and s.st_uid == os.getuid() and s.st_nlink == 1,
        "Unowned/nonregular/hardlinked file",
    )
    return s


def read_json(path: Path) -> dict[str, Any]:
    need(regular(path).st_size <= 1024 * 1024, "Metadata cap")
    with path.open("rb") as f:
        raw = f.read(1024 * 1024 + 1)
    need(len(raw) <= 1024 * 1024, "Metadata cap")
    value = json.loads(
        raw,
        object_pairs_hook=unique,
        parse_constant=lambda _: (_ for _ in ()).throw(ValueError("Nonfinite JSON")),
    )
    need(type(value) is dict, "JSON object required")
    return cast(dict[str, Any], value)


def write_json(path: Path, value: Any) -> None:
    safe(path)
    raw = json.dumps(value, sort_keys=True, ensure_ascii=False).encode() + b"\n"
    need(len(raw) <= 1024 * 1024, "Receipt cap")
    with path.open("xb") as f:
        need(f.write(raw) == len(raw), "Short metadata write")
        f.flush()
        os.fsync(f.fileno())


class Deadline:
    def __init__(
        self, seconds: float, clock: Callable[[], float] = time.monotonic
    ) -> None:
        self.clock = clock
        self.last = self.clock()
        need(math.isfinite(self.last) and seconds > 0, "Invalid clock/deadline")
        self.end = self.last + seconds
        need(math.isfinite(self.end), "Deadline overflow")

    def left(self, maximum: float | None = None) -> float:
        now = self.clock()
        need(math.isfinite(now) and now >= self.last, "Invalid/backward clock")
        self.last = now
        left = self.end - now
        need(left > 0, "Original phase deadline expired")
        return min(left, maximum) if maximum is not None else left


def checksum(
    path: Path, algorithm: str = "sha256", deadline: Deadline | None = None
) -> str:
    need(algorithm in {"sha256", "sha1"}, "Unsupported published checksum")
    before = regular(path)
    h = hashlib.new(algorithm, usedforsecurity=False)
    with path.open("rb") as f:
        while True:
            if deadline is not None:
                deadline.left()
            part = f.read(CHUNK)
            if not part:
                break
            h.update(part)
    after = regular(path)
    need(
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
        "Input changed",
    )
    return h.hexdigest()


def verify_file(
    path: Path, row: dict[str, Any], deadline: Deadline | None = None
) -> None:
    need(
        type(row["bytes"]) is int
        and row["bytes"] > 0
        and regular(path).st_size == row["bytes"],
        "Exact byte pin required",
    )
    pin = closed(row["checksum"], {"algorithm", "value"})
    need(
        type(pin["value"]) is str
        and re.fullmatch(
            "[0-9a-f]{" + ("40" if pin["algorithm"] == "sha1" else "64") + "}",
            pin["value"],
        )
        is not None,
        "Missing checksum pin",
    )
    need(
        checksum(path, pin["algorithm"], deadline) == pin["value"],
        "Published checksum mismatch",
    )


def host_id() -> str:
    key = (platform.system(), platform.machine().lower())
    hosts = {
        ("Darwin", "arm64"): "aarch64-apple-darwin",
        ("Darwin", "aarch64"): "aarch64-apple-darwin",
        ("Linux", "x86_64"): "x86_64-unknown-linux-gnu",
    }
    need(key in hosts, "Unsupported host")
    return hosts[key]


def load_inputs(path: Path) -> dict[str, Any]:
    c = read_json(path)
    closed(
        c,
        {
            "version",
            "officialManifest",
            "engineRevision",
            "rustVersion",
            "apiVersion",
            "androidApi",
            "source",
            "profile",
            "executionProtocolRequired",
            "hosts",
        },
    )
    need(checksum(path) == INPUT_SHA, "Unaccepted toolchain input manifest")
    need(
        type(c["version"]) is int
        and c["version"] == 1
        and c["engineRevision"] == ENGINE
        and c["rustVersion"] == "1.99.1"
        and type(c["apiVersion"]) is int
        and c["apiVersion"] == 10
        and type(c["androidApi"]) is int
        and c["androidApi"] == 33
        and c["executionProtocolRequired"] is True
        and canon(c["profile"]) == canon(PROFILE),
        "Source/version/API/profile mismatch",
    )
    need(
        set(c["hosts"]) == {"aarch64-apple-darwin", "x86_64-unknown-linux-gnu"},
        "Exact two hosts",
    )
    for host, h in c["hosts"].items():
        closed(h, {"rust", "ndk"})
        need(
            type(h["rust"]) is list and len(h["rust"]) == 5, "Exact five Rust archives"
        )
        targets = [(r["package"], r["target"]) for r in h["rust"]]
        need(
            targets
            == [
                ("rustc", host),
                ("cargo", host),
                ("rust-std", host),
                ("rust-std", "aarch64-linux-android"),
                ("rust-std", "x86_64-linux-android"),
            ],
            "Component target order",
        )
        for r in h["rust"]:
            closed(r, {"package", "target", "url", "bytes", "checksum", "filename"})
            need(
                type(r["bytes"]) is int
                and r["bytes"] > 0
                and r["filename"] == r["url"].rsplit("/", 1)[-1],
                "Archive size/path",
            )
    need(
        c["source"]["sha256"] == SOURCE_SHA and c["source"]["lockSha256"] == LOCK_SHA,
        "Source/lock pins",
    )
    return c


def load_protocol(
    path: Path, expected_sha: str, host: str, measurement: bool
) -> dict[str, Any]:
    need(
        re.fullmatch("[0-9a-f]{64}", expected_sha) is not None
        and checksum(path) == expected_sha,
        "Exact external protocol required",
    )
    p = closed(read_json(path), {"version", "inputsSha256", "host", "mode", "limits"})
    need(
        type(p["version"]) is int
        and p["version"] == 1
        and p["inputsSha256"] == INPUT_SHA
        and p["host"] == host
        and p["mode"] == ("measurement" if measurement else "strict"),
        "Protocol binding mismatch",
    )
    limits = closed(p["limits"], LIMIT_FIELDS)
    for key, value in limits.items():
        need(
            type(value) is int and 0 < value <= 64 * 1024**3,
            "Finite positive integer limit required: " + key,
        )
    need(
        limits["getSeconds"] <= 90
        and limits["unpackSeconds"] <= 30
        and limits["stopGraceSeconds"] <= 4
        and limits["maxCommandOutputBytes"] <= 4 * 1024**2
        and limits["maxEntries"] <= 1000000
        and limits["maxPathBytes"] <= 4096,
        "Protocol exceeds reviewed primitive safety ceilings",
    )
    return p


def snapshot(
    root: Path, cap: int, deadline: Deadline | None = None
) -> list[dict[str, Any]]:
    safe(root)
    rows: list[dict[str, Any]] = []
    total = 0
    for p in sorted(root.rglob("*")):
        safe(p)
        if deadline is not None:
            deadline.left()
        if p.is_file():
            s = regular(p)
            total += s.st_size
            need(total <= cap and len(rows) < 1000000, "Inventory cap")
            rows.append(
                {
                    "path": p.relative_to(root).as_posix(),
                    "bytes": s.st_size,
                    "sha256": checksum(p, deadline=deadline),
                }
            )
        else:
            need(p.is_dir(), "Special inventory entry")
    return rows


def check_snapshot(
    root: Path, rows: list[dict[str, Any]], cap: int, deadline: Deadline
) -> None:
    need(
        canon(snapshot(root, cap, deadline)) == canon(rows),
        "Installed inventory changed",
    )


def owned_cache(root: Path, host: str, cap: int, native_sha: str | None = None) -> Path:
    safe(root)
    marker = {
        "version": 1,
        "host": host,
        "inputsSha256": INPUT_SHA,
        "uid": os.getuid(),
        "nativeInputsSha256": native_sha,
        "cacheKey": sha(
            canon(
                {
                    "host": host,
                    "inputsSha256": INPUT_SHA,
                    "nativeInputsSha256": native_sha,
                }
            )
        ),
    }
    if not root.exists():
        root.mkdir(mode=0o700)
        write_json(root / MARKER, marker)
    s = root.stat()
    need(
        stat.S_ISDIR(s.st_mode)
        and s.st_uid == os.getuid()
        and stat.S_IMODE(s.st_mode) == 0o700,
        "Unowned cache",
    )
    need(canon(read_json(root / MARKER)) == canon(marker), "Foreign cache marker")
    allowed = {
        MARKER,
        "archives",
        "install",
        "source",
        "target",
        "logs",
        "cargo-home",
        "tmp",
        "install.json",
        "acquire.json",
        "failure-acquire.json",
        "failure-build.json",
        ".lock",
        *["rust-stage-" + str(i) for i in range(5)],
    }
    need(
        {p.name for p in root.iterdir()} <= allowed, "Extra/unfinished cache root entry"
    )
    need(
        not (root / "failure-acquire.json").exists()
        and not (root / "failure-build.json").exists(),
        "Prior failed invocation needs inspection; no replay",
    )
    need(
        not (root / "install").exists() or (root / "install.json").exists(),
        "Unknown partial installation",
    )
    disk_guard([root], cap)
    return root


def disk_guard(roots: list[Path], maximum: int) -> None:
    # Finite, best-effort stat inventory; not an OS disk quota. The separate
    # command watchdog remains active even while this inventory runs.
    checked: list[Path] = []
    total = 0
    count = 0
    until = time.monotonic() + 2
    for root in sorted(roots, key=lambda p: len(p.parts)):
        if not root.exists() or any(root.is_relative_to(old) for old in checked):
            continue
        safe(root)
        checked.append(root)
        for path in root.rglob("*"):
            need(time.monotonic() < until, "Disk inventory deadline")
            safe(path)
            count += 1
            need(count <= 1000000, "Disk inventory count cap")
            if path.is_file():
                total += regular(path).st_size
                need(total <= maximum, "Owned cache/output disk cap")
            else:
                need(path.is_dir(), "Special storage entry")


def reserve(
    root: Path,
    amount: int,
    limits: dict[str, Any],
    *,
    ndk_diagnostic: bool = False,
) -> None:
    if ndk_diagnostic:
        # The right operand records only that it was reached, without reevaluation.
        code = "NDK_RESERVE_CAP"
        need(
            amount <= limits["maxDiskBytes"]
            and (
                (code := "NDK_RESERVE_FREE"),
                shutil.disk_usage(root).free >= amount + limits["minFreeBytes"],
            )[1],
            "Insufficient disk reserve",
            diagnostic_code=code,
        )
    else:
        need(
            amount <= limits["maxDiskBytes"]
            and shutil.disk_usage(root).free >= amount + limits["minFreeBytes"],
            "Insufficient disk reserve",
        )


# Bounded worker/header/ELF parsing adapted from independently accepted v2 executor6521.
def bounded_operation(
    action: Callable[[], Any], seconds: float, stop_grace: float = 4.0
) -> Any:
    """Parent-enforced wall deadline includes DNS, TLS, parser and decompressor C calls.

    This is an explicit Python worker fork, not a toolchain/external-command budget slot.
    Parent never dispatches another step after timeout/unknown termination.
    """
    if threading.current_thread() is not threading.main_thread():
        raise ValueError("Operation worker requires main thread")
    stage = _STAGE.get()
    read_fd, write_fd = os.pipe()
    deadline = time.monotonic() + seconds
    pid = os.fork()
    if pid == 0:
        os.close(read_fd)
        try:
            os.setsid()
            try:
                payload = {"ok": True, "result": action()}
            except BaseException as error:
                diagnostic = error_diagnostic(error)
                payload = {
                    "ok": False,
                    "errorType": diagnostic["type"],
                    "message": "redacted",
                    "diagnostic": diagnostic,
                }
            encoded = json.dumps(payload).encode()
            if len(encoded) > 1048576:
                raise ValueError("Operation receipt overflow")
            offset = 0
            while offset < len(encoded):
                offset += os.write(write_fd, encoded[offset:])
            os.close(write_fd)
            os._exit(0)
        except BaseException:
            os._exit(125)
    os.close(write_fd)
    raw = bytearray()
    reaped = False
    try:
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError("Absolute operation deadline")
            ready, _, _ = select.select([read_fd], [], [], min(0.05, remaining))
            if ready:
                chunk = os.read(read_fd, 65536)
                if not chunk:
                    break
                raw.extend(chunk)
                if len(raw) > 1048576:
                    raise ValueError("Operation receipt overflow")
        # EOF alone does not establish worker termination.
        while time.monotonic() < deadline:
            done, status = os.waitpid(pid, os.WNOHANG)
            if done:
                reaped = True
                if not os.WIFEXITED(status) or os.WEXITSTATUS(status) != 0:
                    raise RuntimeError("Operation worker failed")
                result = json.loads(raw)
                if (
                    type(result) is dict
                    and set(result) == {"ok", "result"}
                    and result["ok"] is True
                ):
                    return result["result"]
                valid = (
                    type(result) is dict
                    and set(result) == {"ok", "errorType", "message", "diagnostic"}
                    and result["ok"] is False
                    and result["message"] == "redacted"
                    and valid_diagnostic(result["diagnostic"], stage)
                    and result["errorType"] == result["diagnostic"]["type"]
                )
                diagnostic = (
                    result["diagnostic"]
                    if valid
                    else {
                        "version": 1,
                        "stage": stage,
                        "code": "UNCLASSIFIED",
                        "type": "ValueError",
                    }
                )
                wrapper_error = ValueError(
                    "Operation refused: " + diagnostic["type"]
                    if valid
                    else "Invalid operation receipt"
                )
                remember_failure(wrapper_error, diagnostic=diagnostic)
                raise wrapper_error
            time.sleep(0.005)
        raise TimeoutError("Absolute worker completion deadline")
    finally:
        os.close(read_fd)
        if not reaped:
            # Worker setsid may race immediate parent failure: signal group and own PID.
            for sig in (signal.SIGTERM, signal.SIGKILL):
                for target, send in ((pid, os.killpg), (pid, os.kill)):
                    try:
                        send(target, sig)
                    except ProcessLookupError:
                        pass
                stop_deadline = time.monotonic() + stop_grace / 2
                while time.monotonic() < stop_deadline:
                    done, _ = os.waitpid(pid, os.WNOHANG)
                    if done:
                        reaped = True
                        break
                    time.sleep(0.005)
                if reaped:
                    break
            if not reaped:
                raise RuntimeError("UNKNOWN operation worker termination")


def http_header(stream: Any, expected_bytes: int) -> dict[bytes, list[bytes]]:
    header = bytearray()
    while not header.endswith(b"\r\n\r\n"):
        piece = stream.recv(1)
        if not piece:
            raise ValueError("Truncated HTTP header")
        header.extend(piece)
        if len(header) > 32768:
            raise ValueError("HTTP total header cap")
    lines = bytes(header[:-4]).split(b"\r\n")
    if len(lines) > 101 or any(len(line) > 8192 for line in lines):
        raise ValueError("HTTP line/count cap")
    status = lines[0].split(b" ", 2)
    if (
        len(status) < 2
        or status[0] not in (b"HTTP/1.1", b"HTTP/1.0")
        or status[1] != b"200"
    ):
        raise ValueError("HTTP status; no redirect/retry")
    fields: dict[bytes, list[bytes]] = {}
    for line in lines[1:]:
        if not line or line[:1] in (b" ", b"\t") or b":" not in line:
            raise ValueError("HTTP malformed/folded header")
        name, value = line.split(b":", 1)
        if not name or any(
            byte
            not in b"!#$%&'*+-.^_`|~0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
            for byte in name
        ):
            raise ValueError("HTTP invalid field name")
        fields.setdefault(name.lower(), []).append(value.strip(b" \t"))
    lengths = fields.get(b"content-length", [])
    if (
        len(lengths) != 1
        or not lengths[0].isdigit()
        or len(lengths[0]) > 20
        or int(lengths[0]) != expected_bytes
    ):
        raise ValueError("HTTP exact single Content-Length required")
    if b"transfer-encoding" in fields or fields.get(
        b"content-encoding", [b"identity"]
    ) != [b"identity"]:
        raise ValueError("HTTP transfer/content encoding forbidden")
    return fields


def validate_elf_archive(text: str, abi: str) -> int:
    if "Mach-O" in text or not text.strip():
        raise ValueError("Non-ELF archive output")
    # llvm-readelf emits one File: archive(member) and ELF Header: block per member.
    sections = re.split(r"^File:\s*", text, flags=re.MULTILINE)
    if sections[0].strip() or len(sections) < 2:
        raise ValueError("Missing per-member archive file headers")
    expected = "AArch64" if abi == "arm64-v8a" else "Advanced Micro Devices X86-64"
    members = []
    for section in sections[1:]:
        lines = section.splitlines()
        identity = lines[0].strip() if lines else ""
        if not identity or "(" not in identity or not identity.endswith(")"):
            raise ValueError("Missing archive member identity")
        members.append(identity)
        if len(re.findall(r"^ELF Header:", section, re.MULTILINE)) != 1:
            raise ValueError("Missing/multiple ELF headers")
        for field, required in (("Class", "ELF64"), ("Machine", expected)):
            values = re.findall(
                r"^\s*" + field + r":\s*([^\n]+)", section, re.MULTILINE
            )
            if len(values) != 1 or values[0].strip() != required:
                raise ValueError("Archive ELF " + field + " mismatch")
        types = re.findall(r"^\s*Type:\s*([^\n]+)", section, re.MULTILINE)
        if len(types) != 1 or types[0].strip() != "REL (Relocatable file)":
            raise ValueError("Archive member is not ELF relocatable")
    return len(members)


def stream_exact(
    source: Any, destination: Path, size: int, algorithm: str, expected: str
) -> None:
    need(
        type(size) is int and size > 0 and algorithm in {"sha256", "sha1"},
        "Pinned stream required",
    )
    value = hashlib.new(algorithm, usedforsecurity=False)
    count = 0
    fd = os.open(
        safe(destination), os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600
    )
    with os.fdopen(fd, "wb") as out:
        while count < size:
            part = source.read(min(CHUNK, size - count))
            need(
                bool(part) and len(part) <= min(CHUNK, size - count),
                "Truncated/overflow stream",
            )
            count += len(part)
            need(out.write(part) == len(part), "Short payload write")
            value.update(part)
        out.flush()
        os.fsync(out.fileno())
    need(value.hexdigest() == expected, "Published checksum mismatch")


class SocketBody:
    def __init__(self, stream: ssl.SSLSocket) -> None:
        self.stream = stream

    def read(self, size: int) -> bytes:
        return self.stream.recv(size)


def get_exact(
    row: dict[str, Any], destination: Path, seconds: float, stop_grace: float = 4.0
) -> None:
    parsed = urlsplit(row["url"])
    need(
        parsed.scheme == "https"
        and parsed.hostname in {"static.rust-lang.org", "dl.google.com"}
        and parsed.port in (None, 443)
        and parsed.username is None
        and parsed.password is None
        and not parsed.query
        and not parsed.fragment
        and all(32 < ord(ch) < 127 for ch in parsed.path),
        "Closed official HTTPS URL",
    )

    def action() -> None:
        with socket.create_connection(
            (cast(str, parsed.hostname), 443), timeout=seconds
        ) as raw:
            with ssl.create_default_context().wrap_socket(
                raw, server_hostname=parsed.hostname
            ) as stream:
                request = (
                    "GET "
                    + parsed.path
                    + " HTTP/1.1\r\nHost: "
                    + cast(str, parsed.hostname)
                    + "\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n"
                ).encode("ascii")
                stream.sendall(request)
                http_header(stream, row["bytes"])
                stream_exact(
                    SocketBody(stream),
                    destination,
                    row["bytes"],
                    row["checksum"]["algorithm"],
                    row["checksum"]["value"],
                )

    bounded_operation(action, seconds, stop_grace)


class Fetch(Protocol):
    def __call__(
        self, row: dict[str, Any], destination: Path, seconds: float
    ) -> None: ...


def fsync_dir(path: Path) -> None:
    fd = os.open(safe(path), os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def no_overwrite_publish(stage: Path, final: Path) -> None:
    original = regular(stage)
    os.link(stage, final, follow_symlinks=False)
    fsync_dir(final.parent)
    left = stage.lstat()
    right = final.lstat()
    need(
        (left.st_dev, left.st_ino)
        == (right.st_dev, right.st_ino)
        == (original.st_dev, original.st_ino)
        and left.st_nlink == right.st_nlink == 2,
        "Ambiguous publication; stage preserved",
    )
    stage.unlink()
    fsync_dir(final.parent)


def ndk_rows(native: dict[str, Any], host: str) -> list[dict[str, Any]]:
    need(host in native["hosts"], "Host output/NDK closure not admitted")
    return cast(list[dict[str, Any]], native["hosts"][host]["ndkFiles"])


def check_ndk(root: Path, rows: list[dict[str, Any]], deadline: Deadline) -> None:
    for r in rows:
        verify_file(
            root / r["path"],
            {
                "bytes": r["bytes"],
                "checksum": {"algorithm": "sha256", "value": r["sha256"]},
            },
            deadline,
        )
    need(
        re.search(
            r"(?m)^Pkg.Revision\s*=\s*28[.]2[.]13676358\s*$",
            (root / "source.properties").read_text(),
        )
        is not None,
        "NDK revision mismatch",
    )


def acquisition_plan(
    c: dict[str, Any], host: str, ndk_present: bool
) -> list[dict[str, Any]]:
    h = c["hosts"][host]
    result = list(h["rust"])
    if not ndk_present:
        need(
            h["ndk"]["archive"] is not None,
            "This host requires separately verified existing NDK",
        )
        result.append(h["ndk"]["archive"])
    need(len(result) <= 6, "Finite acquisition plan")
    return result


def acquire(
    c: dict[str, Any],
    cache: Path,
    sdk: Path,
    native: dict[str, Any],
    host: str,
    measurement: bool,
    limits: dict[str, Any],
    budget: Deadline,
    fetch: Fetch = get_exact,
) -> dict[str, Any]:
    ndk = sdk / "ndk/28.2.13676358"
    if ndk.exists():
        check_ndk(ndk, ndk_rows(native, host), budget)
    plan = acquisition_plan(c, host, ndk.exists())
    archives = cache / "archives"
    if not archives.exists():
        archives.mkdir(mode=0o700)
    need(
        {p.name for p in archives.iterdir()} <= {r["filename"] for r in plan},
        "Unknown/partial acquisition entry",
    )
    missing = []
    for row in plan:
        p = archives / row["filename"]
        if p.exists() or p.is_symlink():
            verify_file(p, row, budget)
        else:
            missing.append(row)
    reserve(cache, sum(r["bytes"] for r in missing), limits)
    for row in missing:
        budget.left()
        stage = archives / (row["filename"] + ".stage")
        if fetch is get_exact:
            get_exact(
                row,
                stage,
                budget.left(limits["getSeconds"]),
                limits["stopGraceSeconds"],
            )
        else:
            fetch(row, stage, budget.left(limits["getSeconds"]))
        verify_file(stage, row, budget)
        no_overwrite_publish(stage, archives / row["filename"])
    result = {
        "version": 1,
        "host": host,
        "inputsSha256": INPUT_SHA,
        "logicalGets": len(missing),
        "archives": [
            {
                "filename": r["filename"],
                "bytes": r["bytes"],
                "sha256": checksum(archives / r["filename"], deadline=budget),
            }
            for r in plan
        ],
    }
    # The receipt is observation, never a cache hit oracle or replacement permission.
    if not (cache / "acquire.json").exists():
        write_json(cache / "acquire.json", result)
    return result


def relative_name(name: str, maximum: int) -> PurePosixPath:
    p = PurePosixPath(name)
    need(
        bool(name)
        and len(name.encode()) <= maximum
        and not p.is_absolute()
        and ".." not in p.parts
        and "\\" not in name
        and str(p) == name.rstrip("/")
        and all(ord(ch) >= 32 for ch in name),
        "Archive path refused",
    )
    return p


class BoundedTarInfo(tarfile.TarInfo):
    def _proc_pax(self, archive: Any) -> Any:
        need(self.size <= 65536, "PAX metadata cap")
        return cast(Any, super())._proc_pax(archive)

    def _proc_gnulong(self, archive: Any) -> Any:
        need(self.size <= 65536, "GNU metadata cap")
        return cast(Any, super())._proc_gnulong(archive)


class RawBudget:
    def __init__(self, stream: Any, maximum: int) -> None:
        self.stream = stream
        self.remaining = maximum

    def read(self, count: int) -> bytes:
        need(count >= 0, "Unbounded tar read")
        value = self.stream.read(min(count, self.remaining + 1))
        self.remaining -= len(value)
        need(self.remaining >= 0, "Raw expanded/metadata cap")
        return cast(bytes, value)


def copy_bounded(source: Any, target: Path, size: int) -> None:
    fd = os.open(
        safe(target), os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW, 0o600
    )
    with os.fdopen(fd, "wb") as out:
        remaining = size
        while remaining:
            data = source.read(min(CHUNK, remaining))
            need(
                bool(data) and len(data) <= remaining,
                "Truncated/overflow archive member",
            )
            need(out.write(data) == len(data), "Short extraction write")
            remaining -= len(data)
        out.flush()
        os.fsync(out.fileno())


def unpack_tar(
    archive: Path,
    stage: Path,
    limits: dict[str, Any],
    expected: dict[str, Any] | None = None,
) -> dict[str, int]:
    safe(stage).mkdir(mode=0o700)
    count = 0
    expanded = 0
    names: set[str] = set()
    opener = lzma.open if archive.name.endswith(".xz") else gzip.open
    with (
        opener(archive, "rb") as decoded,
        tarfile.open(
            fileobj=cast(
                Any,
                RawBudget(
                    decoded, limits["maxExpandedBytes"] + limits["maxRawMetadataBytes"]
                ),
            ),
            mode="r|",
            tarinfo=BoundedTarInfo,
        ) as source,
    ):
        for member in source:
            count += 1
            name = relative_name(member.name, limits["maxPathBytes"])
            need(
                name.as_posix() not in names
                and count <= limits["maxEntries"]
                and not member.issparse(),
                "Duplicate/count/sparse archive entry",
            )
            names.add(name.as_posix())
            target = stage / name
            safe(target)
            if expected is not None:
                row = expected.get(name.as_posix())
                need(
                    row is not None
                    and member.isfile()
                    and member.size == row["bytes"]
                    and member.mode == 0o644,
                    "Exact source member mismatch",
                )
            if member.isdir():
                target.mkdir(mode=0o700, parents=True, exist_ok=True)
            elif member.isfile():
                need(
                    0 <= member.size <= limits["maxExpandedBytes"] - expanded,
                    "Expanded tar cap",
                )
                expanded += member.size
                need(
                    expanded
                    <= regular(archive).st_size * limits["maxCompressionRatio"],
                    "Tar expansion ratio",
                )
                target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                data = source.extractfile(member)
                need(data is not None, "Missing regular member stream")
                with cast(Any, data) as incoming:
                    copy_bounded(incoming, target, member.size)
                target.chmod(member.mode & 0o777 & ~0o022)
                if expected is not None:
                    need(
                        checksum(target) == cast(dict[str, Any], row)["sha256"],
                        "Exact source member hash mismatch",
                    )
            else:
                raise ValueError("Link/special archive entry refused")
    need(expected is None or names == set(expected), "Exact source inventory mismatch")
    fsync_dir(stage)
    return {"members": count, "expandedBytes": expanded}


def unpack_zip(
    archive: Path, stage: Path, limits: dict[str, Any], strip_root: str
) -> dict[str, int]:
    # Bound central-directory allocation before ZipFile parses it. ZIP64 is not
    # silently accepted without a separately admitted representation protocol.
    s = regular(archive)
    tail_start = max(0, s.st_size - 65557)
    with archive.open("rb") as f:
        f.seek(tail_start)
        tail = f.read(65557)
    index = tail.rfind(b"PK\x05\x06")
    need(index >= 0 and len(tail) - index >= 22, "Missing ZIP end directory")
    end = tail[index:]
    eocd_offset = tail_start + index
    if eocd_offset >= 20:
        # CPython consults this locator even when ordinary fields have no sentinel.
        # Read it separately: a maximum-length comment can leave it outside tail.
        with archive.open("rb") as f:
            f.seek(eocd_offset - 20)
            locator = f.read(20)
        need(
            len(locator) == 20 and locator[:4] != b"PK\x06\x07", "ZIP64 locator refused"
        )
    need(end[4:8] == b"\0" * 4, "Multidisk ZIP refused")
    count = int.from_bytes(end[10:12], "little")
    central = int.from_bytes(end[12:16], "little")
    need(
        count != 65535
        and end[8:10] != b"\xff\xff"
        and end[16:20] != b"\xff" * 4
        and central != 0xFFFFFFFF
        and count <= limits["maxEntries"]
        and central <= limits["maxRawMetadataBytes"]
        and len(end) == 22 + int.from_bytes(end[20:22], "little"),
        "ZIP metadata/count/ZIP64 cap",
    )
    safe(stage).mkdir(mode=0o700)
    seen: set[str] = set()
    expanded = 0
    with zipfile.ZipFile(archive) as source:
        entries = source.infolist()
        need(len(entries) == count, "ZIP directory count mismatch")
        for member in entries:
            name = relative_name(member.filename, limits["maxPathBytes"])
            need(
                name.parts[0] == strip_root and name.as_posix() not in seen,
                "ZIP root/duplicate path",
            )
            seen.add(name.as_posix())
            mode = member.external_attr >> 16
            need(
                not member.flag_bits & 1
                and stat.S_IFMT(mode) in {0, stat.S_IFREG, stat.S_IFDIR},
                "ZIP encryption/link/special entry",
            )
            need(
                0 <= member.file_size <= limits["maxExpandedBytes"] - expanded,
                "ZIP expanded cap",
            )
            expanded += member.file_size
            need(
                expanded <= s.st_size * limits["maxCompressionRatio"],
                "ZIP expansion ratio",
            )
            if len(name.parts) == 1:
                need(member.is_dir(), "ZIP root must be directory")
                continue
            target = stage / Path(*name.parts[1:])
            safe(target)
            if member.is_dir():
                target.mkdir(mode=0o700, parents=True, exist_ok=True)
            else:
                target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                with source.open(member) as incoming:
                    copy_bounded(incoming, target, member.file_size)
                    need(incoming.read(1) == b"", "ZIP member size/CRC mismatch")
                target.chmod((mode & 0o777 & ~0o022) or 0o600)
    fsync_dir(stage)
    return {"members": len(seen), "expandedBytes": expanded}


class Runner(Protocol):
    def __call__(
        self,
        argv: list[str],
        env: dict[str, str],
        cwd: Path,
        log: Path,
        seconds: float,
        output_cap: int,
    ) -> str: ...


def stop_group(process: subprocess.Popen[bytes], grace: float = 4.0) -> None:
    for sig in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(process.pid, sig)
        except ProcessLookupError:
            pass
        until = time.monotonic() + grace / 2
        while time.monotonic() < until:
            process.poll()
            try:
                os.killpg(process.pid, 0)
            except ProcessLookupError:
                return
            time.sleep(0.005)
    raise RuntimeError("UNKNOWN process-group termination")


def run_command(
    argv: list[str],
    env: dict[str, str],
    cwd: Path,
    log: Path,
    seconds: float,
    output_cap: int,
    monitor: Callable[[], None] | None = None,
    stop_grace: float = 4.0,
) -> str:
    need(
        not log.exists() and bool(argv) and Path(argv[0]).is_absolute(),
        "Fresh command/absolute executable required",
    )
    end = time.monotonic() + seconds
    process: subprocess.Popen[bytes] | None = None
    watchdog: threading.Timer | None = None
    expired = threading.Event()
    watchdog_errors: list[str] = []
    result: dict[str, Any] = {"argv": argv, "timeoutSeconds": seconds, "exit": None}
    captured = bytearray()

    def expire() -> None:
        expired.set()
        if process is not None:
            try:
                stop_group(process, stop_grace)
            except BaseException as error:
                watchdog_errors.append(type(error).__name__)

    try:
        with log.open("xb") as output:
            process = subprocess.Popen(  # noqa: S603 - fixed adapter argv; absolute executable validated above
                argv,
                cwd=cwd,
                env=env,
                stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )
            watchdog = threading.Timer(max(0, end - time.monotonic()), expire)
            watchdog.daemon = True
            watchdog.start()
            pipe = process.stdout
            need(pipe is not None, "Missing process output")
            pipe = cast(Any, pipe)
            os.set_blocking(pipe.fileno(), False)
            with selectors.DefaultSelector() as selector:
                selector.register(pipe, selectors.EVENT_READ)
                eof = False
                while process.poll() is None or not eof:
                    need(
                        not expired.is_set() and time.monotonic() < end,
                        "Absolute command deadline",
                    )
                    if monitor is not None:
                        monitor()
                    need(
                        not expired.is_set() and time.monotonic() < end,
                        "Deadline during storage inventory",
                    )
                    for key, _ in selector.select(
                        min(0.25, max(0, end - time.monotonic()))
                    ):
                        data = os.read(key.fd, CHUNK)
                        if not data:
                            eof = True
                            selector.unregister(key.fileobj)
                            break
                        need(
                            len(captured) + len(data) <= output_cap,
                            "Command output cap",
                        )
                        captured.extend(data)
                        output.write(data)
            result["exit"] = process.wait(timeout=max(0.001, end - time.monotonic()))
            need(
                not expired.is_set() and time.monotonic() <= end,
                "Absolute command deadline",
            )
            need(result["exit"] == 0, "External command failed")
            try:
                os.killpg(process.pid, 0)
            except ProcessLookupError:
                pass
            else:
                raise RuntimeError("Unexpected surviving process group")
            output.flush()
            os.fsync(output.fileno())
    except BaseException as error:
        result["errorType"] = type(error).__name__
        if process is not None:
            try:
                stop_group(process, stop_grace)
            except BaseException as secondary:
                result["terminationError"] = type(secondary).__name__
        raise
    finally:
        if watchdog is not None:
            watchdog.cancel()
            watchdog.join(timeout=stop_grace + 0.1)
            if watchdog.is_alive() or watchdog_errors:
                result["termination"] = "UNKNOWN"
        original = sys.exception()
        try:
            write_json(log.with_suffix(".json"), result)
        except BaseException as receipt_error:
            if original is None:
                raise
            original.add_note("Command receipt failed: " + type(receipt_error).__name__)
    need(
        not watchdog_errors and result.get("termination") != "UNKNOWN",
        "UNKNOWN watchdog completion",
    )
    return captured.decode("utf-8", errors="strict")


def clean_env(prefix: Path, ndk: Path, cache: Path, target: str) -> dict[str, str]:
    hostdir = "darwin-x86_64" if platform.system() == "Darwin" else "linux-x86_64"
    tools = ndk / "toolchains/llvm/prebuilt" / hostdir / "bin"
    wrapper = (
        "aarch64-linux-android33-clang"
        if target.startswith("aarch64")
        else "x86_64-linux-android33-clang"
    )
    env = {
        "PATH": str(prefix / "bin") + ":" + str(tools) + ":/usr/bin:/bin",
        "RUSTC": str(prefix / "bin/rustc"),
        "CARGO_HOME": str(cache / "cargo-home"),
        "CARGO_NET_OFFLINE": "true",
        "CARGO_BUILD_JOBS": "1",
        "CARGO_PROFILE_RELEASE_LTO": "false",
        "RUSTFLAGS": "-C relocation-model=pic -C embed-bitcode=no",
        "CARGO_TARGET_" + target.upper().replace("-", "_") + "_LINKER": str(
            tools / wrapper
        ),
        "AR": str(tools / "llvm-ar"),
        "TMPDIR": str(cache / "tmp"),
        "LC_ALL": "C",
    }
    if "HOME" in os.environ:
        env["HOME"] = os.environ["HOME"]
    return env


def installed_toolchain(
    c: dict[str, Any],
    cache: Path,
    limits: dict[str, Any],
    budget: Deadline,
    host: str,
    runner: Runner,
) -> Path:
    prefix = cache / "install"
    record = cache / "install.json"
    if prefix.exists():
        need(record.exists(), "Unfinished/unknown installation")
        r = closed(read_json(record), {"version", "host", "inputsSha256", "files"})
        need(
            r["version"] == 1 and r["host"] == host and r["inputsSha256"] == INPUT_SHA,
            "Installation binding",
        )
        check_snapshot(prefix, r["files"], limits["maxDiskBytes"], budget)
        return prefix
    reserve(cache, limits["maxExpandedBytes"], limits)
    prefix.mkdir(mode=0o700)
    logs = cache / "logs"
    logs.mkdir(mode=0o700, exist_ok=True)
    env = {"PATH": "/usr/bin:/bin", "LC_ALL": "C"}
    for index, row in enumerate(c["hosts"][host]["rust"]):
        archive = cache / "archives" / row["filename"]
        verify_file(archive, row, budget)
        stage = cache / ("rust-stage-" + str(index))
        bounded_operation(
            lambda: unpack_tar(archive, stage, limits),
            budget.left(limits["unpackSeconds"]),
            limits["stopGraceSeconds"],
        )
        package = stage / row["filename"].removesuffix(".tar.xz")
        regular(package / "install.sh")
        runner(
            [
                "/bin/sh",
                str(package / "install.sh"),
                "--prefix=" + str(prefix),
                "--disable-ldconfig",
            ],
            env,
            package,
            logs / ("install-" + str(index) + ".log"),
            budget.left(limits["installSeconds"]),
            limits["maxCommandOutputBytes"],
        )
        # Do not delete installed sources/stages; their owned prefix stays auditable.
    files = snapshot(prefix, limits["maxDiskBytes"], budget)
    write_json(
        record, {"version": 1, "host": host, "inputsSha256": INPUT_SHA, "files": files}
    )
    return prefix


@diagnostic_stage("SOURCE_TREE")
def source_tree(
    repo: Path, c: dict[str, Any], cache: Path, limits: dict[str, Any], budget: Deadline
) -> Path:
    source = c["source"]
    verify_file(
        repo / source["archive"],
        {
            "bytes": source["bytes"],
            "checksum": {"algorithm": "sha256", "value": source["sha256"]},
        },
        budget,
    )
    need(
        checksum(repo / source["manifest"], deadline=budget)
        == source["manifestSha256"],
        "Source inventory pin",
        diagnostic_code="SOURCE_INVENTORY_PIN",
    )
    verify_file(
        repo / source["lock"],
        {
            "bytes": source["lockBytes"],
            "checksum": {"algorithm": "sha256", "value": source["lockSha256"]},
        },
        budget,
    )
    manifest = read_json(repo / source["manifest"])
    files = manifest["files"]
    need(len(files) == 24, "Exact24 source files", diagnostic_code="SOURCE_FILE_COUNT")
    base = "tinyasr-" + ENGINE
    tree = cache / "source" / base
    if not tree.exists():
        need(not (cache / "source").exists(), "Unknown source stage")
        expected = {base + "/" + r["path"]: r for r in files}
        bounded_operation(
            lambda: unpack_tar(
                repo / source["archive"], cache / "source", limits, expected
            ),
            budget.left(limits["unpackSeconds"]),
            limits["stopGraceSeconds"],
        )
        with (repo / source["lock"]).open("rb") as incoming:
            copy_bounded(incoming, tree / "Cargo.lock", source["lockBytes"])
    names = {p.relative_to(tree).as_posix() for p in tree.rglob("*") if p.is_file()}
    need(names == {r["path"] for r in files} | {"Cargo.lock"}, "Source25 inventory")
    for row in files:
        verify_file(
            tree / row["path"],
            {
                "bytes": row["bytes"],
                "checksum": {"algorithm": "sha256", "value": row["sha256"]},
            },
            budget,
        )
    need(
        checksum(tree / "Cargo.lock", deadline=budget) == LOCK_SHA,
        "Frozen lock changed",
    )
    return tree


def ndk_closure(root: Path, host: str, budget: Deadline) -> list[dict[str, Any]]:
    directory = "darwin-x86_64" if host == "aarch64-apple-darwin" else "linux-x86_64"
    base = "toolchains/llvm/prebuilt/" + directory + "/bin/"
    names = [
        "source.properties",
        *[
            base + n
            for n in [
                "aarch64-linux-android33-clang",
                "clang-19",
                "lld",
                "llvm-ar",
                "llvm-nm",
                "llvm-readobj",
                "x86_64-linux-android33-clang",
            ]
        ],
    ]
    result = []
    for name in sorted(names):
        p = root / name
        s = regular(p)
        result.append(
            {"path": name, "bytes": s.st_size, "sha256": checksum(p, deadline=budget)}
        )
    need(
        re.search(
            r"(?m)^Pkg.Revision\s*=\s*28[.]2[.]13676358\s*$",
            (root / "source.properties").read_text(),
        )
        is not None,
        "NDK revision mismatch",
        diagnostic_code="NDK_REVISION",
    )
    return result


@diagnostic_stage("NDK_PREPARATION")
def installed_ndk(
    c: dict[str, Any],
    native: dict[str, Any],
    host: str,
    sdk: Path,
    cache: Path,
    measurement: bool,
    limits: dict[str, Any],
    budget: Deadline,
) -> tuple[Path, list[dict[str, Any]]]:
    with DiagnosticScope("NDK_PREPARATION", "NDK_SDK_OWNERSHIP"):
        safe(sdk)
        if not sdk.exists():
            sdk.mkdir(mode=0o700)
        need(sdk.is_dir() and sdk.stat().st_uid == os.getuid(), "Unowned SDK root")
        parent = sdk / "ndk"
        if not parent.exists():
            parent.mkdir(mode=0o700)
        safe(parent)
        need(parent.stat().st_uid == os.getuid(), "Unowned NDK parent")
        ndk = parent / "28.2.13676358"
    with DiagnosticScope("NDK_PREPARATION", "NDK_SDK_OWNERSHIP"):
        missing = not ndk.exists()
    if missing:
        with DiagnosticScope("NDK_PREPARATION", "NDK_ARCHIVE_VERIFY"):
            row = c["hosts"][host]["ndk"]["archive"]
            need(row is not None, "Existing verified NDK required")
            archive = cache / "archives" / row["filename"]
            verify_file(archive, row, budget)
        with DiagnosticScope("NDK_PREPARATION", "NDK_RESERVE_UNKNOWN"):
            reserve(parent, limits["maxExpandedBytes"], limits, ndk_diagnostic=True)
        with DiagnosticScope("NDK_PREPARATION", "NDK_UNPACK"):
            bounded_operation(
                lambda: unpack_zip(archive, ndk, limits, "android-ndk-r28c"),
                budget.left(limits["unpackSeconds"]),
                limits["stopGraceSeconds"],
            )
        with DiagnosticScope("NDK_PREPARATION", "NDK_MARKER"):
            write_json(
                ndk / MARKER,
                {
                    "version": 1,
                    "inputsSha256": INPUT_SHA,
                    "archiveSha256": checksum(archive, deadline=budget),
                    "host": host,
                },
            )
    elif measurement:
        with DiagnosticScope("NDK_PREPARATION", "NDK_MARKER"):
            # Never bless an arbitrary preinstalled SDK directory by version name.
            marker = read_json(ndk / MARKER)
            row = c["hosts"][host]["ndk"]["archive"]
            need(
                row is not None
                and marker["inputsSha256"] == INPUT_SHA
                and marker["host"] == host,
                "Unknown bootstrap NDK",
            )
        with DiagnosticScope("NDK_PREPARATION", "NDK_ARCHIVE_VERIFY"):
            verify_file(cache / "archives" / row["filename"], row, budget)
        with DiagnosticScope("NDK_PREPARATION", "NDK_MARKER"):
            need(
                marker["archiveSha256"]
                == checksum(cache / "archives" / row["filename"], deadline=budget),
                "NDK provenance mismatch",
            )
    with DiagnosticScope("NDK_PREPARATION", "NDK_CLOSURE"):
        rows = ndk_closure(ndk, host, budget)
        if not measurement:
            check_ndk(ndk, ndk_rows(native, host), budget)
    return ndk, rows


def copy_file(source: Path, destination: Path, deadline: Deadline) -> None:
    s = regular(source)
    safe(destination).parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with source.open("rb") as incoming:
        copy_bounded(incoming, destination, s.st_size)
    need(
        checksum(source, deadline=deadline) == checksum(destination, deadline=deadline),
        "Published copy mismatch",
    )


def build(
    c: dict[str, Any],
    cache: Path,
    sdk: Path,
    output: Path,
    native: dict[str, Any],
    native_path: Path,
    repo: Path,
    host: str,
    measurement: bool,
    limits: dict[str, Any],
    budget: Deadline,
    runner: Runner = run_command,
) -> dict[str, Any]:
    safe(output)
    if output.exists():
        need(not measurement, "Measurement output already exists; no replay")
        from tools.verify_tinyasr_inputs import verify_native

        receipt = cache / "logs" / ("cache-verify-" + str(time.time_ns()) + ".json")
        receipt.parent.mkdir(mode=0o700, exist_ok=True)
        verify_native(
            native_path,
            output,
            sdk / "ndk/28.2.13676358",
            repo / "app/src/main/cpp/tinyasr/tinyasr.h",
            receipt,
        )
        budget.left()
        return {
            "status": "VERIFIED_NATIVE_CACHE_HIT",
            "host": host,
            "output": str(output),
        }
    if not measurement:
        ndk_rows(native, host)
    prefix = installed_toolchain(c, cache, limits, budget, host, runner)
    source = source_tree(repo, c, cache, limits, budget)
    ndk, ndk_files = installed_ndk(
        c, native, host, sdk, cache, measurement, limits, budget
    )
    with DiagnosticScope("PRE_CARGO"):
        for name in ["target", "logs", "cargo-home", "tmp"]:
            (cache / name).mkdir(mode=0o700, exist_ok=True)
        for ancestor in (source, *source.parents):
            need(
                not (ancestor / ".cargo/config").exists()
                and not (ancestor / ".cargo/config.toml").exists(),
                "Ambient ancestor Cargo configuration refused",
                diagnostic_code="AMBIENT_CARGO_CONFIG",
            )
        before = snapshot(source, limits["maxDiskBytes"], budget)
        archive_rows = {}
        inspections = {}
        tools = (
            ndk
            / "toolchains/llvm/prebuilt"
            / c["hosts"][host]["ndk"]["hostDirectory"]
            / "bin"
        )
    for index, (abi, target) in enumerate(
        zip(("arm64-v8a", "x86_64"), PROFILE["targets"], strict=True)
    ):
        with DiagnosticScope("PRE_CARGO" if index == 0 else "UNSCOPED"):
            env = clean_env(prefix, ndk, cache, target)
        args = [
            str(prefix / "bin/cargo"),
            "build",
            "--manifest-path",
            str(source / "Cargo.toml"),
            "--frozen",
            "--offline",
            "--release",
            "--lib",
            "--features",
            "c-api",
            "--jobs",
            "1",
            "--target",
            target,
            "--target-dir",
            str(cache / "target"),
        ]
        runner(
            args,
            env,
            source,
            cache / "logs" / ("cargo-" + str(index) + ".log"),
            budget.left(limits["buildSeconds"]),
            limits["maxCommandOutputBytes"],
        )
        archive = cache / "target" / target / "release/libtinyasr.a"
        regular(archive)
        ar_text = runner(
            [str(tools / "llvm-ar"), "t", str(archive)],
            env,
            source,
            cache / "logs" / ("ar-" + str(index) + ".log"),
            budget.left(limits["buildSeconds"]),
            limits["maxCommandOutputBytes"],
        )
        elf_text = runner(
            [
                str(tools / "llvm-readobj"),
                "--elf-output-style=GNU",
                "--file-headers",
                str(archive),
            ],
            env,
            source,
            cache / "logs" / ("elf-" + str(index) + ".log"),
            budget.left(limits["buildSeconds"]),
            limits["maxCommandOutputBytes"],
        )
        members = validate_elf_archive(elf_text, abi)
        need(
            members == len(ar_text.splitlines()) and members > 0,
            "ar/ELF object count mismatch",
        )
        symbols = runner(
            [str(tools / "llvm-nm"), "--defined-only", "--extern-only", str(archive)],
            env,
            source,
            cache / "logs" / ("symbols-" + str(index) + ".log"),
            budget.left(limits["buildSeconds"]),
            limits["maxCommandOutputBytes"],
        )
        actual = {line.split()[-1] for line in symbols.splitlines() if line.split()}
        required = {
            "tinyasr_version",
            "tinyasr_load_file",
            "tinyasr_free",
            "tinyasr_session_new",
            "tinyasr_session_push",
            "tinyasr_session_finish",
            "tinyasr_session_free",
        }
        need(required <= actual, "Missing API10 required symbols")
        archive_rows[abi] = {
            "path": abi + "/libtinyasr.a",
            "target": target,
            "bytes": archive.stat().st_size,
            "sha256": checksum(archive, deadline=budget),
        }
        inspections[abi] = {
            "members": members,
            "elf": "ELF64/REL/expectedMachine",
            "symbols": sorted(required),
        }
    check_snapshot(source, before, limits["maxDiskBytes"], budget)
    installed = read_json(cache / "install.json")["files"]
    observed = {
        "version": 1,
        "host": host,
        "inputsSha256": INPUT_SHA,
        "apiVersion": 10,
        "engineRevision": ENGINE,
        "profile": PROFILE,
        "sourceFiles": before,
        "installedFiles": installed,
        "ndkFiles": ndk_files,
        "archives": archive_rows,
        "inspections": inspections,
        "toolchainInventorySha256": sha(
            canon({r["path"]: r["sha256"] for r in installed})
        ),
        "status": "MEASUREMENT_NOT_ADMITTED"
        if measurement
        else "STRICT_BUILD_NOT_INDEPENDENT_ACCEPTANCE",
    }
    from tools.verify_tinyasr_inputs import expected_native_manifest

    if not measurement:
        profile = native["hosts"][host]
        need(
            canon(archive_rows) == canon(profile["archives"]),
            "Observed archive differs from expected; config unchanged",
        )
        need(
            observed["toolchainInventorySha256"] == profile["toolchainInventorySha256"],
            "Installed toolchain identity differs from expected",
        )
        manifest = expected_native_manifest(native, checksum(native_path), host)
    else:
        manifest = observed
    reserve(
        output.parent,
        sum(r["bytes"] for r in archive_rows.values())
        + sum(r["bytes"] for r in before)
        + 12693
        + 1024 * 1024,
        limits,
    )
    output.mkdir(mode=0o700)
    for row in before:
        copy_file(source / row["path"], output / "source" / row["path"], budget)
    copy_file(
        source / "include/tinyasr.h", output / "include/tinyasr/tinyasr.h", budget
    )
    for abi, row in archive_rows.items():
        copy_file(
            cache / "target" / row["target"] / "release/libtinyasr.a",
            output / row["path"],
            budget,
        )
    write_json(output / "manifest.json", manifest)
    marker = MEASUREMENT if measurement else READY
    with (output / marker).open("xb") as f:
        raw = (
            b"samantha-tinyasr-measurement-v1\n"
            if measurement
            else b"samantha-tinyasr-native-v1\n"
        )
        f.write(raw)
        f.flush()
        os.fsync(f.fileno())
    fsync_dir(output)
    if not measurement:
        from tools.verify_tinyasr_inputs import verify_native

        verify_native(
            native_path,
            output,
            ndk,
            repo / "app/src/main/cpp/tinyasr/tinyasr.h",
            cache / "logs/final-verification.json",
        )
    budget.left()
    return observed


def prepare(
    action: str,
    repo: Path,
    sdk: Path,
    cache: Path,
    output: Path,
    protocol_path: Path,
    protocol_sha: str,
    measurement: bool = False,
    *,
    host: str | None = None,
    fetch: Fetch = get_exact,
    runner: Runner = run_command,
    clock: Callable[[], float] = time.monotonic,
) -> dict[str, Any]:
    actual_host = host if host is not None else host_id()
    repo = safe(repo)
    sdk = safe(sdk)
    cache = safe(cache)
    output = safe(output)
    c = load_inputs(repo / "config/tinyasr/toolchain-inputs.json")
    need(actual_host in c["hosts"], "Unsupported host")
    protocol = load_protocol(protocol_path, protocol_sha, actual_host, measurement)
    need(
        not measurement or actual_host == "x86_64-unknown-linux-gnu",
        "Measurement bootstrap is Linux only",
    )
    limits = protocol["limits"]
    budget = Deadline(limits["overallSeconds"], clock)
    selected_runner = runner
    if runner is run_command:

        def guarded_runner(
            argv: list[str],
            env: dict[str, str],
            cwd: Path,
            log: Path,
            seconds: float,
            output_cap: int,
        ) -> str:
            return run_command(
                argv,
                env,
                cwd,
                log,
                seconds,
                output_cap,
                lambda: disk_guard(
                    [cache, output, sdk / "ndk/28.2.13676358"], limits["maxDiskBytes"]
                ),
                limits["stopGraceSeconds"],
            )

        selected_runner = guarded_runner
    from tools.verify_tinyasr_inputs import native_config

    native_path = repo / "config/tinyasr/native-inputs.json"
    native = native_config(native_path)
    if not measurement:
        ndk_rows(native, actual_host)  # Before HTTP: no future-hash bootstrap cycle.
    source = c["source"]
    verify_file(
        repo / source["archive"],
        {
            "bytes": source["bytes"],
            "checksum": {"algorithm": "sha256", "value": source["sha256"]},
        },
        budget,
    )
    need(
        checksum(repo / source["manifest"], deadline=budget)
        == source["manifestSha256"],
        "Source inventory differs",
    )
    verify_file(
        repo / source["lock"],
        {
            "bytes": source["lockBytes"],
            "checksum": {"algorithm": "sha256", "value": source["lockSha256"]},
        },
        budget,
    )
    need(action in {"acquire", "build"}, "Explicit preparation mode required")
    owned_cache(cache, actual_host, limits["maxDiskBytes"], checksum(native_path))
    budget.left()
    lock = cache / ".lock"
    fd = os.open(lock, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    identity = os.fstat(fd)
    primary: BaseException | None = None
    try:
        raw = (INPUT_SHA + "\n" + actual_host + "\n").encode()
        need(os.write(fd, raw) == len(raw), "Short lock write")
        os.fsync(fd)
        fsync_dir(cache)
        if action == "acquire":
            result = acquire(
                c, cache, sdk, native, actual_host, measurement, limits, budget, fetch
            )
        else:
            result = build(
                c,
                cache,
                sdk,
                output,
                native,
                native_path,
                repo,
                actual_host,
                measurement,
                limits,
                budget,
                selected_runner,
            )
        budget.left()
        return result
    except BaseException as error:
        primary = error
        remember_failure(error)
        try:
            write_json(
                cache / ("failure-" + action + ".json"),
                {
                    "version": 1,
                    "phase": action,
                    "errorType": diagnostic_type(error),
                    "status": "FAILED_OR_UNKNOWN_NO_RETRY",
                    "diagnostic": error_diagnostic(error),
                },
            )
        except BaseException as receipt_error:
            safe_secondary_note(error, "Failure receipt unavailable: ", receipt_error)
        raise
    finally:
        try:
            os.close(fd)
            current = regular(lock)
            need(
                (current.st_dev, current.st_ino) == (identity.st_dev, identity.st_ino),
                "Lock ownership changed",
            )
            lock.unlink()
            fsync_dir(cache)
        except BaseException as secondary:
            if primary is None:
                raise
            safe_secondary_note(primary, "Owned lock cleanup failed: ", secondary)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["acquire", "build"])
    parser.add_argument(
        "--repo", type=Path, default=Path(__file__).resolve().parents[1]
    )
    parser.add_argument("--sdk-root", type=Path, required=True)
    parser.add_argument("--cache-dir", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--protocol", type=Path, required=True)
    parser.add_argument("--protocol-sha256", required=True)
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--measurement-only", action="store_true")
    args = parser.parse_args()
    try:
        need(
            args.action != "build" or args.offline,
            "Build must explicitly select --offline",
        )
        need(
            args.action != "acquire" or not args.offline,
            "Acquisition is an explicit separate network phase",
        )
        result = prepare(
            args.action,
            args.repo,
            args.sdk_root,
            args.cache_dir,
            args.output_dir,
            args.protocol,
            args.protocol_sha256,
            args.measurement_only,
        )
        print(json.dumps(result, sort_keys=True))
        return 0
    except (OSError, ValueError, RuntimeError, TimeoutError) as error:
        diagnostic = error_diagnostic(error)
        print(
            "TinyASR preparation refused: "
            + diagnostic_type(error)
            + "; stage="
            + diagnostic["stage"]
            + "; code="
            + diagnostic["code"]
            + "; type="
            + diagnostic["type"]
            + "; no retry or repair",
            file=__import__("sys").stderr,
        )
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
