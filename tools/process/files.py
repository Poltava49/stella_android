"""Descriptor-relative filesystem operations without symlink following."""

from __future__ import annotations

import os
import stat
from pathlib import Path
from typing import Callable

from .common import Budget, Failure


def directory(path: Path, create: bool = False, budget: Budget | None = None) -> int:
    current = os.open("/", os.O_RDONLY | os.O_DIRECTORY)
    try:
        for part in path.absolute().parts[1:]:
            if part in (".", ".."):
                raise Failure("E_PATH")
            if budget:
                budget.check()
            made = False
            try:
                child = os.open(
                    part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=current
                )
            except FileNotFoundError:
                if not create:
                    raise
                try:
                    os.mkdir(part, mode=0o700, dir_fd=current)
                    made = True
                except FileExistsError:
                    pass
                child = os.open(
                    part, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=current
                )
            except OSError as exc:
                if stat.S_ISLNK(
                    os.stat(part, dir_fd=current, follow_symlinks=False).st_mode
                ):
                    raise Failure("E_PATH") from exc
                raise
            if made:
                try:
                    os.fsync(child)
                    os.fsync(current)
                except BaseException:
                    os.close(child)
                    raise
            os.close(current)
            current = child
        return current
    except BaseException:
        os.close(current)
        raise


def read_file(
    fd: int, name: str, maximum: int, budget: Budget, *, count_entry: bool = False
) -> bytes:
    budget.check()
    try:
        file_fd = os.open(name, os.O_RDONLY | os.O_NOFOLLOW, dir_fd=fd)
    except OSError as exc:
        try:
            mode = os.stat(name, dir_fd=fd, follow_symlinks=False).st_mode
        except OSError:
            raise exc
        if stat.S_ISLNK(mode):
            raise Failure("E_PATH") from exc
        raise
    try:
        metadata = os.fstat(file_fd)
        if not stat.S_ISREG(metadata.st_mode):
            raise Failure("E_PATH")
        if metadata.st_size > maximum:
            raise Failure("E_STORAGE_LIMIT" if maximum > 1_048_576 else "E_LIMIT")
        chunks: list[bytes] = []
        total = 0
        while True:
            budget.check()
            data = os.read(file_fd, min(65536, maximum + 1 - total))
            if not data:
                break
            if count_entry:
                budget.read_entry(len(data))
            total += len(data)
            if total > maximum:
                raise Failure("E_STORAGE_LIMIT" if maximum > 1_048_576 else "E_LIMIT")
            chunks.append(data)
        budget.check()
        return b"".join(chunks)
    finally:
        os.close(file_fd)


def write_file(
    fd: int,
    name: str,
    data: bytes,
    budget: Budget,
    on_create: Callable[[], None] | None = None,
) -> None:
    budget.check()
    file_fd = os.open(
        name,
        os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
        mode=0o600,
        dir_fd=fd,
    )
    try:
        if on_create is not None:
            on_create()
        view = memoryview(data)
        while view:
            budget.check()
            size = os.write(file_fd, view)
            if size <= 0:
                raise OSError("write failed")
            view = view[size:]
        os.fsync(file_fd)
        budget.check()
    finally:
        os.close(file_fd)
