"""Independent finite offline acceptance fixtures for LLM asset publication reuse."""

from __future__ import annotations

from contextlib import ExitStack, contextmanager
import hashlib
import io
import os
from pathlib import Path
import shutil
import stat
import tarfile
import tempfile
from typing import Any, Iterator
import unittest
import urllib.request
from unittest.mock import patch

from tools import prepare_llm_assets as assets


def inventory(root: Path) -> dict[str, tuple[Any, ...]]:
    """Record links without following them; atime deliberately is not an oracle."""
    result: dict[str, tuple[Any, ...]] = {}
    if not root.exists() and not root.is_symlink():
        return result
    pending = [root]
    while pending:
        item = pending.pop()
        info = item.lstat()
        mode = stat.S_IFMT(info.st_mode)
        content: bytes | str | None = None
        if stat.S_ISREG(info.st_mode):
            content = item.read_bytes()
        elif stat.S_ISLNK(info.st_mode):
            content = os.readlink(item)
        elif stat.S_ISDIR(info.st_mode):
            pending.extend(item.iterdir())
        result[str(item.relative_to(root))] = (
            mode,
            content,
            info.st_dev,
            info.st_ino,
            info.st_mtime_ns,
            info.st_mode,
        )
    return result


def contents(root: Path) -> dict[str, tuple[Any, ...]]:
    return {name: row[:2] for name, row in inventory(root).items()}


@contextmanager
def mutations(root: Path) -> Iterator[list[tuple[str, str, str]]]:
    """Observe real filesystem operations, never emulate publication."""
    trace: list[tuple[str, str, str]] = []
    with ExitStack() as stack:
        for name in ("rename", "replace", "unlink", "touch", "chmod", "mkdir", "open"):
            original = getattr(Path, name)

            def observed(
                path: Path,
                *args: Any,
                _name: str = name,
                _original: Any = original,
                **kwargs: Any,
            ) -> Any:
                target = str(args[0]) if args else ""
                writable = _name != "open" or any(
                    flag in str(args[0] if args else kwargs.get("mode", "r"))
                    for flag in "wax+"
                )
                if writable and (
                    path == root
                    or path.is_relative_to(root)
                    or (_name in ("rename", "replace") and Path(target) == root)
                ):
                    trace.append((_name, str(path), target))
                return _original(path, *args, **kwargs)

            stack.enter_context(patch.object(Path, name, observed))
        yield trace


@contextmanager
def comparison_bounds(
    destination: Path, stage: Path
) -> Iterator[tuple[list[str], dict[str, int]]]:
    """Count comparison I/O until replacement begins; cleanup is outside comparison."""
    expected = inventory(stage)
    maximum_entries = len(expected)
    visited: list[str] = []
    read: dict[str, int] = {}
    publishing = False
    original_scandir, original_open, original_rename = os.scandir, io.open, Path.rename

    class Scan:
        def __init__(self, path: Any) -> None:
            self.handle = original_scandir(path)
            self.count = (
                not publishing
                and isinstance(path, (str, bytes, os.PathLike))
                and (
                    Path(os.fsdecode(path)) == destination
                    or Path(os.fsdecode(path)).is_relative_to(destination)
                )
            )

        def __iter__(self) -> Scan:
            return self

        def __next__(self) -> Any:
            entry = next(self.handle)
            if self.count:
                visited.append(str(entry.path))
                if len(visited) > maximum_entries:
                    raise AssertionError(
                        "destination traversal exceeded stage entries plus one"
                    )
            return entry

        def close(self) -> None:
            self.handle.close()

        def __enter__(self) -> Scan:
            return self

        def __exit__(self, *args: Any) -> None:
            self.close()

    class Reader:
        def __init__(self, handle: Any, relative: str, limit: int) -> None:
            self.handle, self.relative, self.limit = handle, relative, limit
            self.total = 0

        def read(self, *args: Any, **kwargs: Any) -> Any:
            block = self.handle.read(*args, **kwargs)
            self.total += len(block)
            read[self.relative] = read.get(self.relative, 0) + len(block)
            if self.total > self.limit:
                raise AssertionError(
                    "destination file read exceeded expected size plus one"
                )
            return block

        def __getattr__(self, name: str) -> Any:
            return getattr(self.handle, name)

        def __enter__(self) -> Reader:
            self.handle.__enter__()
            return self

        def __exit__(self, *args: Any) -> Any:
            return self.handle.__exit__(*args)

    def opening(path: Any, *args: Any, **kwargs: Any) -> Any:
        handle = original_open(path, *args, **kwargs)
        if publishing or not isinstance(path, (str, bytes, os.PathLike)):
            return handle
        item = Path(os.fsdecode(path))
        if not item.is_relative_to(destination):
            return handle
        relative = str(item.relative_to(destination))
        entry = expected.get(relative)
        if entry is not None and entry[0] == stat.S_IFREG:
            return Reader(handle, relative, len(entry[1]) + 1)
        return handle

    def rename(path: Path, target: Path) -> Path:
        nonlocal publishing
        publishing = True
        return original_rename(path, target)

    with (
        patch.object(os, "scandir", Scan),
        patch.object(io, "open", opening),
        patch.object(Path, "rename", rename),
    ):
        yield visited, read


class BuildReuseIndependentTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def tree(self, name: str) -> Path:
        root = self.root / name
        (root / "include").mkdir(parents=True)
        (root / "nested").mkdir()
        (root / "empty").mkdir()
        (root / assets.MARKER).write_text(assets.MARKER_CONTENT)
        (root / "include/a.txt").write_bytes(b"abcd")
        (root / "nested/b.bin").write_bytes(b"\x00\x01")
        return root

    def artifact(self, name: str, data: bytes) -> assets.Artifact:
        return assets.Artifact(
            name,
            "https://example.test/never-fetch",
            hashlib.sha256(data).hexdigest(),
            len(data),
        )

    def prepared(
        self, name: str, *, unsafe: bool = False, missing: bool = False
    ) -> tuple[Path, Path, Path, assets.Artifact, assets.Artifact]:
        area = self.root / name
        cache = area / "cache"
        cache.mkdir(parents=True)
        archive = cache / "runtime.tar.gz"
        prefix = f"llama.cpp-{assets.RUNTIME_REVISION}"
        files = [(f"{prefix}/LICENSE", b"MIT")]
        if not missing:
            files.append((f"{prefix}/include/llama.h", b"header"))
        if unsafe:
            files.append((f"{prefix}/../outside", b"unsafe"))
        with tarfile.open(archive, "w:gz") as output:
            for path, data in files:
                info = tarfile.TarInfo(path)
                info.size = len(data)
                output.addfile(info, io.BytesIO(data))
        fixture = cache / "fixture.gguf"
        fixture.write_bytes(b"synthetic-only")
        runtime = self.artifact(archive.name, archive.read_bytes())
        tiny = self.artifact(fixture.name, fixture.read_bytes())
        source = area / "source"
        (source / "include").mkdir(parents=True)
        (source / "include/llama.h").write_bytes(b"header")
        (source / "LICENSE").write_bytes(b"MIT")
        (source / assets.MARKER).write_text(assets.MARKER_CONTENT)
        tests = area / "tests"
        tests.mkdir()
        (tests / assets.FIXTURE.name).write_bytes(fixture.read_bytes())
        return cache, source, tests, runtime, tiny

    def test_ac01_two_independent_equal_stages_leave_every_destination_stat(
        self,
    ) -> None:
        destination = self.tree("destination")
        before = inventory(destination)
        for number in range(2):
            stage = self.tree(f"stage-{number}")
            for path in [stage, *stage.rglob("*")]:
                os.utime(path, ns=(1_000_000_000, 1_000_000_000))
            with mutations(destination) as effects:
                assets.publish(stage, destination)
            self.assertEqual(effects, [], "equal publication mutated destination")
            self.assertEqual(inventory(destination), before)
            self.assertFalse(destination.with_name("destination.previous").exists())
            shutil.rmtree(stage)
            self.assertEqual(inventory(destination), before)

    def test_ac01_hardlink_bytes_and_mode_are_not_replacement_reasons(self) -> None:
        destination = self.tree("destination")
        stage = self.tree("stage")
        path = destination / "include/a.txt"
        path.unlink()
        os.link(stage / "include/a.txt", path)
        path.chmod(0o600)
        (stage / "nested/b.bin").chmod(0o644)
        (destination / "nested/b.bin").chmod(0o600)
        before = inventory(destination)
        with mutations(destination) as effects:
            assets.publish(stage, destination)
        self.assertEqual(effects, [])
        self.assertEqual(inventory(destination), before)

    def test_ac02_five_ordinary_mismatches_publish_full_stage(self) -> None:
        for case in ("bytes", "missing", "extra", "empty-directory", "type"):
            with self.subTest(case=case):
                destination = self.tree(f"destination-{case}")
                stage = self.tree(f"stage-{case}")
                expected = contents(stage)
                path = destination / "include/a.txt"
                if case == "bytes":
                    path.write_bytes(b"abce")
                elif case == "missing":
                    path.unlink()
                elif case == "extra":
                    (destination / "extra.txt").write_bytes(b"extra")
                elif case == "empty-directory":
                    (destination / "nested/extra-empty").mkdir()
                else:
                    path.unlink()
                    path.mkdir()
                with mutations(destination) as effects:
                    assets.publish(stage, destination)
                self.assertEqual(contents(destination), expected)
                moves = [(p, t) for kind, p, t in effects if kind == "rename"]
                self.assertEqual(
                    moves,
                    [
                        (str(destination), str(destination) + ".previous"),
                        (str(stage), str(destination)),
                    ],
                )
                self.assertFalse(Path(str(destination) + ".previous").exists())

    def test_ac02_missing_destination_uses_first_publication(self) -> None:
        stage = self.tree("stage")
        expected = contents(stage)
        destination = self.root / "new"
        assets.publish(stage, destination)
        self.assertEqual(contents(destination), expected)
        self.assertFalse(stage.exists())

    def test_ac03_verification_and_extraction_fail_before_equal_reuse(self) -> None:
        for case in ("corrupt-archive", "corrupt-fixture", "unsafe", "missing-header"):
            with self.subTest(case=case):
                cache, source, tests, runtime, tiny = self.prepared(
                    case, unsafe=case == "unsafe", missing=case == "missing-header"
                )
                if case.startswith("corrupt"):
                    name = runtime.name if case == "corrupt-archive" else tiny.name
                    path = cache / name
                    data = bytearray(path.read_bytes())
                    data[-1] ^= 1
                    path.write_bytes(data)
                before = inventory(source), inventory(tests), inventory(cache)
                with (
                    patch.object(
                        urllib.request,
                        "urlopen",
                        side_effect=AssertionError("network prohibited"),
                    ) as network,
                    patch.object(assets, "verify", wraps=assets.verify) as verify,
                    patch.object(
                        assets, "extract_source", wraps=assets.extract_source
                    ) as extract,
                    patch.object(assets, "publish", wraps=assets.publish) as publish,
                    self.assertRaises((ValueError, tarfile.TarError)),
                ):
                    assets.prepare_assets(cache, source, tests, runtime, tiny)
                network.assert_not_called()
                publish.assert_not_called()
                self.assertGreaterEqual(verify.call_count, 1)
                self.assertEqual(
                    extract.call_count, 0 if case.startswith("corrupt") else 1
                )
                self.assertEqual(
                    (inventory(source), inventory(tests), inventory(cache)), before
                )

    def test_ac04_six_ownership_and_backup_refusals(self) -> None:
        for case in (
            "foreign",
            "missing",
            "empty",
            "backup",
            "backup-link",
            "stage-marker",
        ):
            with self.subTest(case=case):
                destination = self.tree(f"destination-{case}")
                stage = self.tree(f"stage-{case}")
                backup = Path(str(destination) + ".previous")
                if case == "foreign":
                    (destination / assets.MARKER).write_text("foreign\n")
                elif case == "missing":
                    (destination / assets.MARKER).unlink()
                elif case == "empty":
                    shutil.rmtree(destination)
                    destination.mkdir()
                elif case == "backup":
                    backup.mkdir()
                    (backup / "sentinel").write_bytes(b"keep")
                elif case == "backup-link":
                    backup.symlink_to(self.root / "absent")
                else:
                    (stage / assets.MARKER).unlink()
                before = inventory(destination), inventory(backup)
                with mutations(destination) as effects, self.assertRaises(ValueError):
                    assets.publish(stage, destination)
                self.assertEqual(effects, [])
                self.assertEqual((inventory(destination), inventory(backup)), before)

    def test_ac04_backup_refusal_has_precedence_over_invalid_stage_and_output(
        self,
    ) -> None:
        stage = self.root / "stage"
        stage.mkdir()
        destination = self.root / "destination"
        destination.mkdir()
        backup = Path(str(destination) + ".previous")
        backup.mkdir()
        with (
            patch.object(
                assets,
                "owned_directory",
                side_effect=AssertionError("must refuse backup first"),
            ),
            self.assertRaisesRegex(ValueError, "Previous.*inspection"),
        ):
            assets.publish(stage, destination)

    def test_ac05_six_unsafe_types_refuse_without_reading_targets(self) -> None:
        for case in ("root", "marker", "file", "directory", "dangling", "fifo"):
            with self.subTest(case=case):
                destination = self.tree(f"destination-{case}")
                stage = self.tree(f"stage-{case}")
                sentinel = self.root / f"sentinel-{case}"
                sentinel.write_bytes(b"outside-sentinel")
                path = destination / "include/a.txt"
                if case == "root":
                    shutil.rmtree(destination)
                    destination.symlink_to(stage, target_is_directory=True)
                elif case == "marker":
                    path = destination / assets.MARKER
                    path.unlink()
                    path.symlink_to(stage / assets.MARKER)
                elif case == "directory":
                    path = destination / "include"
                    shutil.rmtree(path)
                    path.symlink_to(stage / "include", target_is_directory=True)
                else:
                    path.unlink()
                    if case == "fifo":
                        os.mkfifo(path)
                    else:
                        path.symlink_to(
                            self.root / "absent" if case == "dangling" else sentinel
                        )
                before = inventory(destination), inventory(sentinel), inventory(stage)
                original = Path.open

                def no_target_open(item: Path, *args: Any, **kwargs: Any) -> Any:
                    if item == sentinel or item == path or item.is_relative_to(path):
                        raise AssertionError("unsafe target was opened")
                    return original(item, *args, **kwargs)

                with (
                    patch.object(Path, "open", no_target_open),
                    mutations(destination) as effects,
                    self.assertRaises((ValueError, OSError)),
                ):
                    assets.publish(stage, destination)
                self.assertEqual(effects, [])
                self.assertEqual(
                    (inventory(destination), inventory(sentinel), inventory(stage)),
                    before,
                )

    def test_ac05_comparison_lstat_and_read_errors_are_not_replacement(self) -> None:
        for operation in ("lstat", "open"):
            with self.subTest(operation=operation):
                destination = self.tree(f"destination-{operation}")
                stage = self.tree(f"stage-{operation}")
                denied = destination / "include/a.txt"
                before = inventory(destination)
                original = getattr(Path, operation)

                def fail(
                    item: Path, *args: Any, _original: Any = original, **kwargs: Any
                ) -> Any:
                    if item == denied:
                        raise PermissionError("independent comparison fault")
                    return _original(item, *args, **kwargs)

                with (
                    patch.object(Path, operation, fail),
                    patch.object(
                        Path,
                        "rename",
                        side_effect=AssertionError(
                            "comparison failure must not publish"
                        ),
                    ),
                    self.assertRaises(OSError),
                ):
                    assets.publish(stage, destination)
                self.assertEqual(inventory(destination), before)

    def test_ac05_oversize_file_and_excess_entries_cannot_be_equal(self) -> None:
        for case in ("oversize", "entries"):
            with self.subTest(case=case):
                destination = self.tree(f"destination-{case}")
                stage = self.tree(f"stage-{case}")
                expected = contents(stage)
                if case == "oversize":
                    (destination / "include/a.txt").write_bytes(b"abcde")
                else:
                    for number in range(10):
                        (destination / f"extra-{number}").write_bytes(b"extra")
                assets.publish(stage, destination)
                self.assertEqual(contents(destination), expected)

    def test_ac05_bounded_comparison_and_complete_reads_for_equal_hit(self) -> None:
        for case in ("equal", "oversize", "entries"):
            with self.subTest(case=case):
                destination = self.tree(f"bounded-destination-{case}")
                stage = self.tree(f"bounded-stage-{case}")
                expected = contents(stage)
                if case == "oversize":
                    (destination / "include/a.txt").write_bytes(b"abcde")
                elif case == "entries":
                    for number in range(10):
                        (destination / f"extra-{number}").write_bytes(b"extra")
                with comparison_bounds(destination, stage) as (visited, read):
                    assets.publish(stage, destination)
                self.assertEqual(contents(destination), expected)
                self.assertGreater(
                    len(visited), 0, "comparison traversal was not observed"
                )
                self.assertLessEqual(len(visited), len(expected))
                if case == "equal":
                    for relative, (kind, data) in expected.items():
                        if kind == stat.S_IFREG:
                            self.assertGreaterEqual(read.get(relative, 0), len(data))

    def test_ac06_primary_rename_failure_rolls_back_once_or_exposes_residual(
        self,
    ) -> None:
        for rollback_fails in (False, True):
            with self.subTest(rollback_fails=rollback_fails):
                destination = self.tree(f"destination-{rollback_fails}")
                stage = self.tree(f"stage-{rollback_fails}")
                (stage / "include/a.txt").write_bytes(b"NEW!")
                before = inventory(destination)
                backup = Path(str(destination) + ".previous")
                original = Path.rename
                trace: list[tuple[Path, Path]] = []
                primary = OSError("stage rename fault")
                secondary = OSError("rollback fault")

                def rename(item: Path, target: Path) -> Path:
                    trace.append((item, target))
                    if item == stage:
                        raise primary
                    if item == backup and rollback_fails:
                        raise secondary
                    return original(item, target)

                with (
                    patch.object(Path, "rename", rename),
                    self.assertRaises(OSError) as caught,
                ):
                    assets.publish(stage, destination)
                self.assertIs(
                    caught.exception, secondary if rollback_fails else primary
                )
                self.assertEqual(
                    trace,
                    [
                        (destination, backup),
                        (stage, destination),
                        (backup, destination),
                    ],
                )
                self.assertEqual(
                    inventory(backup if rollback_fails else destination), before
                )
                self.assertEqual(destination.exists(), not rollback_fails)
                self.assertEqual(backup.exists(), rollback_fails)
                self.assertTrue(stage.exists())

    def test_ac07_equal_fixture_preserves_inode_mtime_without_replace(self) -> None:
        source = self.root / "source"
        output = self.root / "fixture"
        source.write_bytes(b"fixture")
        output.write_bytes(b"fixture")
        artifact = self.artifact("fixture", b"fixture")
        before = inventory(output)
        with mutations(output) as effects:
            assets.install_file(source, output, artifact)
        self.assertEqual(effects, [])
        self.assertEqual(inventory(output), before)

    def test_ac07_changed_fixture_verified_temporary_precedes_replace(self) -> None:
        source = self.root / "source"
        output = self.root / "fixture"
        source.write_bytes(b"fixture")
        output.write_bytes(b"changed")
        artifact = self.artifact("fixture", b"fixture")
        original_verify, original_replace = assets.verify, Path.replace
        verified: list[Path] = []
        replacements: list[Path] = []

        def verify(path: Path, item: assets.Artifact) -> None:
            original_verify(path, item)
            verified.append(path)

        def replace(path: Path, target: Path) -> Path:
            self.assertIn(path, verified)
            self.assertNotEqual(path, source)
            replacements.append(path)
            return original_replace(path, target)

        with (
            patch.object(assets, "verify", verify),
            patch.object(Path, "replace", replace),
        ):
            assets.install_file(source, output, artifact)
        self.assertEqual(output.read_bytes(), b"fixture")
        self.assertEqual(len(replacements), 1)
        self.assertEqual(verified[0], source)
        self.assertEqual(list(self.root.glob(".llm-copy-*")), [])

    def test_ac07_source_validation_precedes_symlink_equal_and_same_path_cases(
        self,
    ) -> None:
        for case in ("symlink", "corrupt", "same-path", "corrupt-same-path"):
            with self.subTest(case=case):
                source = self.root / f"source-{case}"
                output = self.root / f"output-{case}"
                source.write_bytes(b"fixture")
                output.write_bytes(b"fixture")
                artifact = self.artifact("fixture", b"fixture")
                if "same-path" in case:
                    output = source
                if case == "symlink":
                    output.unlink()
                    output.symlink_to(source)
                if "corrupt" in case:
                    source.write_bytes(b"corrupt")
                before = inventory(output)
                with patch.object(assets, "verify", wraps=assets.verify) as verify:
                    if case == "same-path":
                        assets.install_file(source, output, artifact)
                    else:
                        with self.assertRaises(ValueError):
                            assets.install_file(source, output, artifact)
                self.assertEqual(verify.call_args_list[0].args, (source, artifact))
                self.assertEqual(inventory(output), before)

    def test_ac07_fixture_replace_failure_does_not_rollback_published_source(
        self,
    ) -> None:
        cache, source, tests, runtime, tiny = self.prepared("partial")
        (source / "include/llama.h").write_bytes(b"old-header")
        fixture = tests / assets.FIXTURE.name
        fixture.write_bytes(b"old-fixture")
        before = inventory(fixture)
        original = Path.replace
        primary = OSError("fixture replace fault")
        seen: list[Path] = []

        def fail(path: Path, target: Path) -> Path:
            if target == fixture:
                self.assertEqual((source / "include/llama.h").read_bytes(), b"header")
                seen.append(path)
                raise primary
            return original(path, target)

        with (
            patch.object(
                urllib.request,
                "urlopen",
                side_effect=AssertionError("network prohibited"),
            ) as network,
            patch.object(Path, "replace", fail),
            self.assertRaises(OSError) as caught,
        ):
            assets.prepare_assets(cache, source, tests, runtime, tiny)
        self.assertIs(caught.exception, primary)
        self.assertEqual(len(seen), 1)
        self.assertFalse(seen[0].exists())
        self.assertEqual(inventory(fixture), before)
        self.assertEqual((source / "include/llama.h").read_bytes(), b"header")
        self.assertFalse(Path(str(source) + ".previous").exists())
        network.assert_not_called()


if __name__ == "__main__":
    unittest.main()
