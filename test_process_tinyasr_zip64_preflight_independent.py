"""PN03 delegation-boundary regression; the real ZIP parser is never constructed."""

from __future__ import annotations

from pathlib import Path
import struct
import tempfile
import unittest
import zipfile
from unittest.mock import patch

from tools import prepare_tinyasr_native as subject


class ParserBoundaryReached(Exception):
    """Stop before any standard-library ZIP parsing or allocation."""


class TinyAsrZipPreflightIndependentTest(unittest.TestCase):
    def test_PN03_zip64_marker_refused_before_parser_delegation(self) -> None:
        # Only42 metadata bytes: unsupported-format marker and ordinary empty EOCD.
        # No ZIP64 end record, member, payload, large count/offset or resource bomb.
        # The spy below prevents ALL actual ZipFile construction for this input.
        metadata = (
            b"PK\x06\x07"
            + b"\x00" * 16
            + struct.pack("<4s4H2LH", b"PK\x05\x06", 0, 0, 0, 0, 0, 0, 0)
        )
        self.assertEqual(42, len(metadata))
        temporary_parent = Path(tempfile.gettempdir()).resolve(strict=True)
        with tempfile.TemporaryDirectory(
            prefix="pn03-safe-boundary-", dir=temporary_parent
        ) as temporary:
            root = Path(temporary)
            archive = root / "metadata-only.bin"
            archive.write_bytes(metadata)
            archive.chmod(0o600)
            limits = {
                "maxEntries": 1,
                "maxRawMetadataBytes": 128,
                "maxExpandedBytes": 1024,
                "maxPathBytes": 128,
                "maxCompressionRatio": 1,
            }
            refused = False
            with patch.object(
                zipfile, "ZipFile", side_effect=ParserBoundaryReached
            ) as parser:
                try:
                    subject.unpack_zip(archive, root / "stage", limits, "unused")
                except ValueError as failure:
                    self.assertIn(
                        "ZIP", str(failure), "Fixture failed before ZIP preflight"
                    )
                    refused = True
                except ParserBoundaryReached:
                    # Control-flow observation, never treated as product refusal.
                    pass
            self.assertEqual(
                0,
                parser.call_count,
                "Unsupported ZIP64 marker reached parser delegation before refusal",
            )
            self.assertTrue(refused, "Preflight must explicitly refuse representation")


if __name__ == "__main__":
    unittest.main()
