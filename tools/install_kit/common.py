"""Shared limits and non-executing filesystem boundaries."""

from __future__ import annotations

import hashlib
import os
import selectors
import signal
import stat
import subprocess
import time
from pathlib import Path

MIB = 1048576


class Failure(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


def require(
    ok: bool, code: str = "E_INTEGRITY", message: str = "Artifact verification failed"
) -> None:
    if not ok:
        raise Failure(code, message)


def safe_path(path: Path, *, directory: bool = False) -> Path:
    path = path.absolute()
    for component in (path, *path.parents):
        require(not component.is_symlink(), message="Symlink path rejected")
    require(
        path.is_dir() if directory else path.is_file(),
        "E_ENV",
        "Required regular path unavailable",
    )
    return path


class Budget:
    def __init__(self) -> None:
        self.started = time.monotonic()
        self.calls = 0

    def tick(self) -> float:
        remaining = 300 - (time.monotonic() - self.started)
        require(remaining > 0, "E_LIMIT", "Operation deadline exceeded")
        return remaining

    def run(
        self,
        args: list[str],
        *,
        env: dict[str, str] | None = None,
        stdin: bytes = b"",
        allow_one: bool = False,
    ) -> bytes:
        self.calls += 1
        require(self.calls <= 16, "E_LIMIT", "Subprocess count exceeded")
        require(len(stdin) <= 4096, "E_LIMIT", "Fixed subprocess request exceeded")
        deadline = time.monotonic() + min(60, self.tick())
        # Fixed argv is constructed by trusted adapters, never from manifest commands.
        with subprocess.Popen(  # noqa: S603 - fixed argv adapters only
            args,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            env=env,
            start_new_session=True,
        ) as process:
            if not (
                process.stdin is not None
                and process.stdout is not None
                and process.stderr is not None
            ):
                raise Failure("E_ENV", "Required subprocess pipe unavailable")
            output = bytearray()
            errors = bytearray()
            try:
                process.stdin.write(stdin)
                process.stdin.close()
                with selectors.DefaultSelector() as selector:
                    selector.register(process.stdout, selectors.EVENT_READ)
                    selector.register(process.stderr, selectors.EVENT_READ)
                    while selector.get_map():
                        remaining = min(self.tick(), deadline - time.monotonic())
                        require(
                            remaining > 0, "E_LIMIT", "Subprocess deadline exceeded"
                        )
                        for key, _ in selector.select(min(remaining, 0.1)):
                            block = os.read(
                                key.fd, min(65536, MIB + 1 - len(output) - len(errors))
                            )
                            if block:
                                (
                                    output if key.fileobj is process.stdout else errors
                                ).extend(block)
                                require(
                                    len(output) + len(errors) <= MIB,
                                    "E_LIMIT",
                                    "Subprocess output exceeded",
                                )
                            else:
                                selector.unregister(key.fileobj)
                status = process.wait(
                    timeout=max(0.001, min(self.tick(), deadline - time.monotonic()))
                )
                require(
                    status == 0 or (allow_one and status == 1),
                    "E_ENV",
                    "Required subprocess failed",
                )
                return bytes(output or errors) if status == 0 else b"NOT_ANCESTOR"
            except subprocess.TimeoutExpired as failure:
                raise Failure("E_LIMIT", "Subprocess deadline exceeded") from failure
            finally:
                if process.poll() is None:
                    try:
                        os.killpg(process.pid, signal.SIGKILL)
                    except ProcessLookupError:
                        pass
                    process.wait()


def read(path: Path, budget: Budget, maximum: int = MIB) -> bytes:
    safe_path(path)
    with path.open("rb") as stream:
        budget.tick()
        data = stream.read(maximum + 1)
    require(len(data) <= maximum, "E_LIMIT", "File byte limit exceeded")
    return data


def digest(path: Path, budget: Budget, maximum: int = 512 * MIB) -> tuple[int, str]:
    safe_path(path)
    total = 0
    hashed = hashlib.sha256()
    with path.open("rb") as stream:
        while True:
            budget.tick()
            block = stream.read(MIB)
            if not block:
                break
            total += len(block)
            require(total <= maximum, "E_LIMIT", "Artifact byte limit exceeded")
            hashed.update(block)
    require(total > 0)
    return total, hashed.hexdigest()


def regular_mode(mode: int) -> bool:
    return stat.S_ISREG(mode)
