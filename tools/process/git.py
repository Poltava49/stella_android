"""A fixed-argv, bounded, offline Git adapter."""

from __future__ import annotations

import os
import selectors
import shutil
import subprocess
import time
from pathlib import Path

from .common import Budget, Failure, bytes_digest


class Git:
    def __init__(self, repo: Path, budget: Budget | None = None) -> None:
        self.repo = repo.resolve()
        self.budget = budget or Budget()
        self._commits: set[str] = set()
        self._paths: dict[str, Path] = {}
        self._documents: dict[tuple[str, str], bytes] = {}
        self._ancestry: dict[tuple[str, str], bool] = {}
        if self.run(["rev-parse", "--show-toplevel"]).decode().strip() != str(
            self.repo
        ):
            raise Failure("E_ENV")

    def run(self, args: list[str], allow_one: bool = False) -> bytes:
        self.budget.check()
        self.budget.git_calls += 1
        if self.budget.git_calls > 64:
            raise Failure("E_ENV")
        executable = shutil.which("git")
        if executable is None:
            raise Failure("E_ENV")
        command = [
            executable,
            "--no-pager",
            "--no-optional-locks",
            "--no-replace-objects",
            "-c",
            "core.fsmonitor=false",
            "-c",
            "core.hooksPath=/dev/null",
            "-C",
            str(self.repo),
            *args,
        ]
        env = {
            key: value
            for key, value in os.environ.items()
            if not key.startswith("GIT_")
        }
        env.update(
            GIT_TERMINAL_PROMPT="0",
            GIT_CONFIG_NOSYSTEM="1",
            GIT_CONFIG_GLOBAL="/dev/null",
        )
        deadline = min(self.budget.deadline, time.monotonic() + 5.0)
        output = bytearray()
        try:
            # Commands are fixed adapter operations; validated values are separate argv.
            with subprocess.Popen(  # noqa: S603
                command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env
            ) as process:
                if process.stdout is None:
                    raise Failure("E_ENV")
                os.set_blocking(process.stdout.fileno(), False)
                with selectors.DefaultSelector() as selector:
                    selector.register(process.stdout, selectors.EVENT_READ)
                    try:
                        while selector.get_map():
                            remaining = deadline - time.monotonic()
                            if remaining <= 0:
                                raise Failure("E_ENV")
                            for key, _ in selector.select(remaining):
                                chunk = os.read(key.fd, 65536)
                                if not chunk:
                                    selector.unregister(key.fileobj)
                                else:
                                    output.extend(chunk)
                                    if len(output) > 2_097_152:
                                        raise Failure("E_ENV")
                        status = process.wait(
                            timeout=max(0.001, deadline - time.monotonic())
                        )
                    except BaseException:
                        process.kill()
                        process.wait()
                        raise
        except (OSError, subprocess.SubprocessError) as exc:
            raise Failure("E_ENV") from exc
        self.budget.check()
        if status != 0:
            if allow_one and status == 1:
                return b"false"
            raise Failure("E_ENV")
        return bytes(output)

    def commit(self, sha: str) -> None:
        if sha not in self._commits:
            self.run(["cat-file", "-e", sha + "^{commit}"])
            self._commits.add(sha)

    def document(self, sha: str, path: str, expected_hash: str) -> bytes:
        self.commit(sha)
        key = (sha, path)
        if key not in self._documents:
            record = self.run(["ls-tree", "-z", sha, "--", path])
            try:
                metadata, actual_path = record.rstrip(b"\0").split(b"\t", 1)
                mode, kind, _ = metadata.split()
            except ValueError as exc:
                raise Failure("E_DOCUMENT", "/bundle") from exc
            if (
                actual_path != path.encode()
                or mode not in (b"100644", b"100755")
                or kind != b"blob"
            ):
                raise Failure("E_DOCUMENT", "/bundle")
            data = self.run(["show", sha + ":" + path, "--"])
            if len(data) > 1_048_576:
                raise Failure("E_LIMIT", "/bundle")
            self._documents[key] = data
        data = self._documents[key]
        if bytes_digest(data) != expected_hash:
            raise Failure("E_DOCUMENT", "/bundle")
        return data

    def ancestor(self, before: str, after: str, strict: bool = False) -> bool:
        self.commit(before)
        self.commit(after)
        if strict and before == after:
            return False
        key = (before, after)
        if key not in self._ancestry:
            self._ancestry[key] = (
                self.run(["merge-base", "--is-ancestor", before, after], allow_one=True)
                != b"false"
            )
        return self._ancestry[key]

    def clean_candidate(self, sha: str) -> None:
        if self.run(["rev-parse", "HEAD"]).decode().strip() != sha:
            raise Failure("E_STALE", "/bundle/candidate_sha")
        if self.run(["status", "--porcelain=v1", "-z", "--untracked-files=normal"]):
            raise Failure("E_DIRTY", "/environment")

    def metadata_path(self, name: str) -> Path:
        if name not in ("process-tools", "process-artifacts"):
            raise Failure("E_ENV")
        if name in self._paths:
            return self._paths[name]
        raw = Path(self.run(["rev-parse", "--git-path", name]).decode().strip())
        path = raw if raw.is_absolute() else self.repo / raw
        parents: list[Path] = []
        for option in ("--absolute-git-dir", "--git-common-dir"):
            raw_parent = Path(self.run(["rev-parse", option]).decode().strip())
            parents.append(
                (
                    raw_parent if raw_parent.is_absolute() else self.repo / raw_parent
                ).resolve()
            )
        # Git metadata roots themselves are trusted, existing repository locations.
        for parent in parents:
            try:
                relative = path.absolute().relative_to(parent)
            except ValueError:
                continue
            if relative.parts and all(
                part not in (".", "..") for part in relative.parts
            ):
                self._paths[name] = parent / relative
                return self._paths[name]
        raise Failure("E_PATH", "/environment")
