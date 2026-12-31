"""Final literal BA02/03/06/09 variants; source-only until separate ROOT grant."""

from __future__ import annotations

from contextlib import ExitStack
import os
from pathlib import Path
import shutil
import stat
import socket
import subprocess
import tempfile
import time
import unittest
from unittest import mock

import test_process_tinyasr_build_inputs_independent as original
import test_process_tinyasr_build_inputs_remaining as remaining
from tools import acquire_tinyasr_build_inputs as helper


class TinyAsrBuildInputsLiteralTest(unittest.TestCase):
    def setUp(self) -> None:
        # Compose fixture helpers, without inheriting or discovering older tests.
        evidence = os.environ.get("TINYASR_109_LITERAL_EVIDENCE")
        if evidence:
            self.root = Path(evidence).resolve() / self._testMethodName
            self.root.mkdir(mode=0o700)
        else:
            temporary = tempfile.TemporaryDirectory(prefix="109-literal-")
            self.addCleanup(temporary.cleanup)
            self.root = Path(temporary.name).resolve()
        self.manifest = (
            Path(__file__).resolve().parent / "config/tinyasr/model-manifest.json"
        )
        self.clock = original.Clock()
        self.fixture = remaining.TinyAsrBuildInputsRemainingTest()
        self.fixture.root = self.root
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

    def cache(self, name: str) -> tuple[Path, Path]:
        return self.fixture.cache(name)

    def pair(self) -> dict[str, Path]:
        return self.fixture.pair()

    def retain(self, name: str, value: object) -> None:
        self.fixture.retain(name, value)

    def test_BA02_valid_first_final_then_second_wrong_sha_or_size(self) -> None:
        pair = self.pair()
        for index, kind in enumerate(("sha", "size-1", "size+1")):
            with self.subTest(kind=kind):
                root, output = self.cache(f"second-{index}")
                for name, source in pair.items():
                    shutil.copyfile(source, output / name)
                second = output / "vad.gz"
                with second.open("r+b") as stream:
                    if kind == "sha":
                        stream.seek(20)
                        value = stream.read(1)
                        stream.seek(20)
                        stream.write(bytes([value[0] ^ 1]))
                    else:
                        stream.truncate(
                            original.PAIR[1][2] + (-1 if kind == "size-1" else 1)
                        )
                before = {
                    name: (
                        (output / name).stat().st_ino,
                        original.file_sha(output / name),
                    )
                    for name in pair
                }
                wire = original.Transport([])
                with self.assertRaises(ValueError):
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock
                    )
                self.assertEqual([], wire.calls)
                self.assertEqual(
                    before,
                    {
                        name: (
                            (output / name).stat().st_ino,
                            original.file_sha(output / name),
                        )
                        for name in pair
                    },
                )
                self.assertFalse((output / ".lock").exists())
                self.retain(
                    f"second-{index}",
                    {"kind": kind, "before_after": before, "calls": wire.calls},
                )

    def test_BA03_empty_and_both_partial_official_pair_exact_two_one_one(self) -> None:
        pair = self.pair()
        for index, present in enumerate(((), ("asr.gz",), ("vad.gz",))):
            root, output = self.cache(f"missing-{index}")
            for name in present:
                shutil.copyfile(pair[name], output / name)
            before = {
                name: ((output / name).stat().st_ino, original.file_sha(output / name))
                for name in present
            }
            missing = [entry for entry in original.PAIR if entry[0] not in present]
            responses = [
                original.Response(
                    pair[name].open("rb"), headers=[("Content-Length", str(size))]
                )
                for name, _, size, _ in missing
            ]
            for response in responses:
                self.addCleanup(response.close)
            wire = original.Transport(responses)
            self.assertEqual(
                output,
                helper.acquire(self.manifest, root, transport=wire, clock=self.clock),
            )
            self.assertEqual((2, 1, 1)[index], len(wire.calls))
            self.assertEqual(
                [original.ORIGIN + source for _, source, _, _ in missing],
                [url for url, _ in wire.calls],
            )
            self.assertEqual(
                before,
                {
                    name: (
                        (output / name).stat().st_ino,
                        original.file_sha(output / name),
                    )
                    for name in present
                },
            )
            for name, _, size, digest in original.PAIR:
                path = output / name
                self.assertEqual(
                    (size, digest), (path.stat().st_size, original.file_sha(path))
                )
                if name not in present:
                    self.assertEqual(0o600, stat.S_IMODE(path.stat().st_mode))
            self.assertTrue(all(response.closed for response in responses))
            self.assertFalse((output / ".lock").exists())
            self.assertFalse(
                any(path.name.endswith(".stage") for path in output.iterdir())
            )
            self.retain(f"missing-{index}", {"present": present, "calls": wire.calls})

    def test_BA06_declared_path_links_specials_and_traversal_are_preserved(
        self,
    ) -> None:
        foreign = self.root / "foreign"
        foreign.mkdir()
        sentinel = foreign / "sentinel"
        sentinel.write_bytes(b"foreign-preserved")
        kinds = (
            "parent",
            "root",
            "key",
            "marker",
            "asr-final",
            "vad-final",
            "asr-stage",
            "vad-stage",
            "hardlink",
            "fifo",
            "directory",
            "traversal",
        )
        for index, kind in enumerate(kinds):
            root, output = self.cache(f"path-{index}")
            selected = root
            if kind == "parent":
                alias = self.root / f"parent-alias-{index}"
                alias.symlink_to(self.root, target_is_directory=True)
                selected = alias / root.name
            elif kind == "root":
                selected = self.root / f"root-alias-{index}"
                selected.symlink_to(root, target_is_directory=True)
            elif kind == "key":
                output.rmdir()
                output.symlink_to(foreign, target_is_directory=True)
            elif kind == "marker":
                (root / original.MARKER).unlink()
                (root / original.MARKER).symlink_to(sentinel)
            elif kind.endswith("-final"):
                (output / (kind.split("-")[0] + ".gz")).symlink_to(sentinel)
            elif kind.endswith("-stage"):
                (output / ("." + kind.split("-")[0] + ".gz.stage")).symlink_to(sentinel)
            elif kind == "hardlink":
                os.link(sentinel, output / "asr.gz")
            elif kind == "fifo":
                os.mkfifo(output / "asr.gz")
            elif kind == "directory":
                (output / "asr.gz").mkdir()
            else:
                selected = root / ".." / root.name
            sentinel_identity = (sentinel.stat().st_ino, sentinel.read_bytes())
            entries = {
                path.name: (path.lstat().st_ino, path.lstat().st_mode)
                for path in root.iterdir()
            }
            output_entries = (
                {}
                if output.is_symlink()
                else {
                    path.name: (path.lstat().st_ino, path.lstat().st_mode)
                    for path in output.iterdir()
                }
            )
            wire = original.Transport([])
            with self.assertRaises(ValueError):
                helper.acquire(
                    self.manifest, selected, transport=wire, clock=self.clock
                )
            self.assertEqual([], wire.calls)
            self.assertEqual(
                sentinel_identity, (sentinel.stat().st_ino, sentinel.read_bytes())
            )
            self.assertEqual(
                entries,
                {
                    path.name: (path.lstat().st_ino, path.lstat().st_mode)
                    for path in root.iterdir()
                },
            )
            if not output.is_symlink():
                self.assertEqual(
                    output_entries,
                    {
                        path.name: (path.lstat().st_ino, path.lstat().st_mode)
                        for path in output.iterdir()
                    },
                )
            self.retain(
                f"path-{index}",
                {"kind": kind, "calls": wire.calls, "sentinel": sentinel_identity[0]},
            )

    def test_BA09_literal_redirect_counts_origin_cdn_and_forbidden_targets(
        self,
    ) -> None:
        pair = self.pair()
        cdn = "https://us.aws.cdn.hf.co/frozen-object?signature=never-log-this"
        for redirects in (0, 3, 4):
            root, output = self.cache(f"redirect-{redirects}")
            shutil.copyfile(pair["vad.gz"], output / "vad.gz")
            chain = [
                original.Response(status=302, headers=[("Location", cdn)])
                for _ in range(redirects)
            ]
            body = original.Response(
                pair["asr.gz"].open("rb"),
                headers=[("Content-Length", str(original.PAIR[0][2]))],
            )
            self.addCleanup(body.close)
            wire = original.Transport([*chain, body])
            if redirects == 4:
                with self.assertRaises(ValueError):
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock
                    )
                self.assertEqual(4, len(wire.calls))
                self.assertFalse(body.reads)
                self.assertFalse((output / "asr.gz").exists())
            else:
                self.assertEqual(
                    output,
                    helper.acquire(
                        self.manifest, root, transport=wire, clock=self.clock
                    ),
                )
                self.assertEqual(redirects + 1, len(wire.calls))
                self.assertEqual(
                    original.PAIR[0][3], original.file_sha(output / "asr.gz")
                )
                if redirects:
                    self.assertEqual(
                        [cdn] * redirects, [url for url, _ in wire.calls[1:]]
                    )
                    self.assertNotIn(
                        "never-log-this", (output / "receipt.json").read_text()
                    )
            self.assertTrue(
                all(response.closed and not response.reads for response in chain)
            )
            self.retain(
                f"redirect-{redirects}",
                {"redirects": redirects, "exchanges": len(wire.calls)},
            )
        targets = (
            "https://example.invalid/object",
            "http://huggingface.co/object",
            "https://huggingface.co:444/object",
            "https://user:password@huggingface.co/object",
        )
        for index, target in enumerate(targets):
            root, output = self.cache(f"forbidden-{index}")
            response = original.Response(status=302, headers=[("Location", target)])
            wire = original.Transport([response])
            with self.assertRaises(ValueError):
                helper.acquire(self.manifest, root, transport=wire, clock=self.clock)
            self.assertEqual(1, len(wire.calls))
            self.assertEqual(original.ORIGIN + "en-ru-uk.tzf.gz", wire.calls[0][0])
            self.assertTrue(response.closed)
            self.assertFalse(response.reads)
            self.assertFalse((output / "asr.gz").exists())
            self.retain(
                f"forbidden-{index}", {"kind": index, "exchanges": len(wire.calls)}
            )


if __name__ == "__main__":
    unittest.main()
