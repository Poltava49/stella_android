"""Finite pure diagnostic checks; no producer entrypoint or external operations."""

from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from tools import prepare_tinyasr_native as p


class NdkDiagnosticAuthorTests(unittest.TestCase):
    def setUp(self):
        token = p._FAILURE.set(None)
        self.addCleanup(p._FAILURE.reset, token)

    def test_exact_reserve_boundaries(self):
        limits = {"maxDiskBytes": 10, "minFreeBytes": 4}
        for amount, free, code, calls in (
            (11, 99, "NDK_RESERVE_CAP", 0),
            (10, 13, "NDK_RESERVE_FREE", 1),
            (10, 14, None, 1),
            (10, 15, None, 1),
        ):
            with self.subTest(amount=amount, free=free):
                p._FAILURE.set(None)
                original = []
                need = p.need

                def capture(*args, **kwargs):
                    try:
                        need(*args, **kwargs)
                    except ValueError as error:
                        original.append(error)
                        raise

                with (
                    patch.object(
                        p.shutil, "disk_usage", return_value=SimpleNamespace(free=free)
                    ) as usage,
                    patch.object(p, "need", side_effect=capture),
                ):
                    try:
                        with p.DiagnosticScope(
                            "NDK_PREPARATION", "NDK_RESERVE_UNKNOWN"
                        ):
                            p.reserve(
                                Path("/synthetic"), amount, limits, ndk_diagnostic=True
                            )
                    except ValueError as error:
                        self.assertIs(error, original[0])
                        self.assertEqual(p.error_diagnostic(error)["code"], code)
                    else:
                        self.assertIsNone(code)
                    self.assertEqual(usage.call_count, calls)

    def test_reserve_exception_and_non_ndk(self):
        sentinel = OSError("synthetic")
        with patch.object(p.shutil, "disk_usage", side_effect=sentinel):
            with self.assertRaises(OSError) as caught:
                with p.DiagnosticScope("NDK_PREPARATION", "NDK_RESERVE_UNKNOWN"):
                    p.reserve(
                        Path("/synthetic"), 1, {"maxDiskBytes": 2}, ndk_diagnostic=True
                    )
        self.assertIs(caught.exception, sentinel)
        self.assertEqual(p.error_diagnostic(sentinel)["code"], "NDK_RESERVE_UNKNOWN")
        with p.DiagnosticScope("NDK_PREPARATION"):
            with self.assertRaises(ValueError) as caught:
                p.reserve(Path("/synthetic"), 3, {"maxDiskBytes": 2})
            self.assertEqual(
                p.error_diagnostic(caught.exception)["code"], "UNCLASSIFIED"
            )

    def test_area_types_and_exception_identity(self):
        for code in p._NDK_AREA_CODES:
            for kind in p._DIAGNOSTIC_TYPES:
                self.assertTrue(
                    p.valid_diagnostic(
                        dict(version=1, stage="NDK_PREPARATION", code=code, type=kind)
                    )
                )
            sentinel = OSError("synthetic")
            p._FAILURE.set(None)
            with self.assertRaises(OSError) as caught:
                with p.DiagnosticScope("NDK_PREPARATION", code):
                    raise sentinel
            self.assertIs(caught.exception, sentinel)
            self.assertEqual(p.error_diagnostic(sentinel)["code"], code)
        for code in ("NDK_RESERVE_CAP", "NDK_RESERVE_FREE"):
            for kind in p._DIAGNOSTIC_TYPES:
                self.assertEqual(
                    p.valid_diagnostic(
                        dict(version=1, stage="NDK_PREPARATION", code=code, type=kind)
                    ),
                    kind == "ValueError",
                )

    def test_worker_fallback_and_specific_priority(self):
        for initial, expected in (
            ("UNCLASSIFIED", "UNCLASSIFIED"),
            ("NDK_REVISION", "NDK_REVISION"),
        ):
            p._FAILURE.set(None)
            sentinel = ValueError("synthetic wrapper")
            with self.assertRaises(ValueError) as caught:
                with p.DiagnosticScope("NDK_PREPARATION", "NDK_UNPACK"):
                    p.remember_failure(
                        sentinel,
                        diagnostic=dict(
                            version=1,
                            stage="NDK_PREPARATION",
                            code=initial,
                            type="ValueError",
                        ),
                    )
                    raise sentinel
            self.assertIs(caught.exception, sentinel)
            self.assertEqual(p.error_diagnostic(sentinel)["code"], expected)

    def test_child_action_scope_before_receipt(self):
        sentinel = OSError("synthetic child")

        @p.diagnostic_stage("NDK_PREPARATION", "NDK_UNPACK")
        def action():
            raise sentinel

        with self.assertRaises(OSError) as caught:
            action()
        self.assertIs(caught.exception, sentinel)
        self.assertEqual(p.error_diagnostic(sentinel)["code"], "NDK_UNPACK")

    def test_telemetry_failure_does_not_mask_primary(self):
        sentinel = OSError("synthetic")

        def broken_get():
            raise RuntimeError("synthetic telemetry")

        with patch.object(p, "_FAILURE", SimpleNamespace(get=broken_get)):
            with self.assertRaises(OSError) as caught:
                with p.DiagnosticScope("NDK_PREPARATION", "NDK_CLOSURE"):
                    raise sentinel
            self.assertIs(caught.exception, sentinel)
            self.assertEqual(p.error_diagnostic(sentinel)["code"], "UNCLASSIFIED")


if __name__ == "__main__":
    unittest.main()
