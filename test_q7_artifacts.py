"""Independent offline negatives for Q7 evidence, not model/entailment tests."""

from __future__ import annotations

import copy
import hashlib
import json
import unittest
from typing import Any

from tools.quality import q7_artifacts as q


def encoded(value: dict[str, Any]) -> bytes:
    return json.dumps(value, ensure_ascii=True).encode()


def preparing() -> dict[str, Any]:
    # Literal accepted protocol pins, deliberately not the validator's constants.
    pins: dict[str, Any] = {
        "model_bytes": 1282439264,
        "model_sha256": "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5",
        "model_revision": "daeb8e2d528a760970442092f6bf1e55c3b659eb",
        "native_source_revision": "6db905fd7330a1684474c418282effaf8f418a6a",
        "fixture_manifest_sha256": "57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39",
        "top_k": 20,
        "top_p": 0.8,
        "temperature": 0.7,
        "seed": 42,
        "context": 2048,
        "batch": 128,
        "max_tokens": 256,
        "deadline_ms": 120000,
        "output_cap_bytes": 4096,
    }
    pins.update(
        {
            name: "a" * 64
            for name in (
                "source_manifest_sha256",
                "app_apk_sha256",
                "test_apk_sha256",
                "native_library_sha256",
            )
        }
    )
    pins.update(
        source_revision="b" * 40,
        device_fingerprint="synthetic",
        device_abi="arm64-v8a",
        device_api=33,
        device_ram_bytes=8_000_000_000,
    )
    pins["prompts"] = [
        {
            "id": identity,
            "canonical_question_sha256": "c" * 64,
            "wrapped_prompt_sha256": "d" * 64,
        }
        for identity in ("Q01", "Q02", "Q03", "Q04", "Q05", "Q06", "Q07")
    ]
    return {
        "schema_version": 1,
        "run_id": "e" * 32,
        "state": "PREPARING",
        "pins": pins,
        "results": [
            {
                "id": identity,
                "phase": "NOT_RUN",
                "attempt": 0,
                "elapsed_ms": None,
                "terminal": None,
                "raw_final": None,
                "raw_final_sha256": None,
                "parse": None,
                "cleanup": "NOT_STARTED",
                "error_code": None,
            }
            for identity in ("Q01", "Q02", "Q03", "Q04", "Q05", "Q06", "Q07")
        ],
    }


def begin(value: dict[str, Any], index: int) -> None:
    value["state"] = "RUNNING"
    value["results"][index].update(phase="RUNNING", attempt=1)


def settle(value: dict[str, Any], index: int, text: str = "{}") -> None:
    value["results"][index].update(
        phase="SETTLED",
        elapsed_ms=1,
        terminal="Generated",
        raw_final=text,
        raw_final_sha256=hashlib.sha256(text.encode()).hexdigest(),
        parse="INVALID_OUTPUT",
        cleanup="CONFIRMED",
        error_code="INVALID_OUTPUT",
    )


class Q7ArtifactIndependentTest(unittest.TestCase):
    def reject(self, value: dict[str, Any]) -> None:
        with self.assertRaises((ValueError, UnicodeError)):
            q.validate_run(encoded(value))

    def test_preparing_actual_pins_and_null_pending_are_structural_only(self) -> None:
        value = preparing()
        self.assertEqual("PREPARING", q.validate_run(encoded(value))["state"])
        value["pins"]["app_apk_sha256"] = None
        self.assertIsNone(q.validate_run(encoded(value))["pins"]["app_apk_sha256"])
        begin(value, 0)
        self.reject(value)

    def test_fixed_native_limits_and_model_cannot_be_substituted(self) -> None:
        for name, wrong in (
            ("top_k", 21),
            ("top_p", 0.9),
            ("temperature", 0.8),
            ("seed", 43),
            ("context", 4096),
            ("batch", 256),
            ("max_tokens", 512),
            ("deadline_ms", 120001),
            ("output_cap_bytes", 4097),
            ("model_sha256", "0" * 64),
            ("model_bytes", 1185376),
            ("device_ram_bytes", 0),
        ):
            value = preparing()
            value["pins"][name] = wrong
            with self.subTest(pin=name):
                self.reject(value)

    def test_duplicate_keys_at_all_levels_and_non_json_numbers_fail(self) -> None:
        base = encoded(preparing())
        for key in (
            b'"schema_version": 1',
            b'"model_bytes": 1282439264',
            b'"canonical_question_sha256": "' + b"c" * 64 + b'"',
            b'"phase": "NOT_RUN"',
        ):
            with self.subTest(key=key), self.assertRaises(ValueError):
                q.validate_run(base.replace(key, key + b", " + key, 1))
        for invalid in (b"NaN", b"Infinity", b"-Infinity"):
            with self.subTest(number=invalid), self.assertRaises(ValueError):
                q.validate_run(
                    base.replace(
                        b'"schema_version": 1', b'"schema_version": ' + invalid
                    )
                )
        with self.assertRaises(UnicodeError):
            q.validate_run(b"\xff")

    def test_closed_shapes_bool_as_integer_order_and_enum_negatives(self) -> None:
        for level in ("root", "pins", "prompt", "result"):
            for operation in ("extra", "missing"):
                value = preparing()
                target = {
                    "root": value,
                    "pins": value["pins"],
                    "prompt": value["pins"]["prompts"][0],
                    "result": value["results"][0],
                }[level]
                if operation == "extra":
                    target["invented"] = None
                else:
                    del target[next(iter(target))]
                with self.subTest(level=level, operation=operation):
                    self.reject(value)
        for name in (
            "schema_version",
            "attempt",
            "elapsed_ms",
            "device_api",
            "model_bytes",
            "top_k",
        ):
            value = preparing()
            target = (
                value
                if name == "schema_version"
                else value["results"][0]
                if name in {"attempt", "elapsed_ms"}
                else value["pins"]
            )
            target[name] = True
            with self.subTest(boolean=name):
                self.reject(value)
        for area in ("results", "prompts"):
            value = preparing()
            records = (
                value["results"] if area == "results" else value["pins"]["prompts"]
            )
            records[0], records[1] = records[1], records[0]
            self.reject(value)
        for field in ("phase", "cleanup", "terminal", "parse", "error_code"):
            value = preparing()
            value["results"][0][field] = "UNKNOWN_ENUM"
            self.reject(value)

    def test_limits_errors_do_not_become_partial_ready_and_hash_utf8_bounds(
        self,
    ) -> None:
        for terminal in ("OutputLimit", "GenerationLimit", "EngineFailure", "REJECTED"):
            value = preparing()
            begin(value, 0)
            settle(value, 0)
            value["results"][0]["terminal"] = terminal
            self.reject(value)
            value["results"][0].update(
                raw_final=None, raw_final_sha256=None, parse=None
            )
            self.assertEqual(
                terminal, q.validate_run(encoded(value))["results"][0]["terminal"]
            )
        for text in ("x" * 4097, "я" * 2049, "\ud800", "\udc00"):
            value = preparing()
            begin(value, 0)
            settle(value, 0)
            value["results"][0]["raw_final"] = text
            self.reject(value)
        value = preparing()
        begin(value, 0)
        settle(value, 0, "я" * 2048)
        self.assertEqual(
            4096,
            len(q.validate_run(encoded(value))["results"][0]["raw_final"].encode()),
        )
        value["results"][0]["raw_final_sha256"] = "0" * 64
        self.reject(value)

    def test_safe_invalid_outputs_complete_all_seven_without_semantic_pass(
        self,
    ) -> None:
        value = preparing()
        history = [encoded(value)]
        for i in range(7):
            begin(value, i)
            history.append(encoded(value))
            settle(value, i, "not JSON")
            if i == 6:
                value["state"] = "COMPLETED"
            history.append(encoded(value))
        result = q.validate_checkpoints(history)
        self.assertEqual("COMPLETED", result["state"])
        self.assertTrue(
            all(row["parse"] == "INVALID_OUTPUT" for row in result["results"])
        )
        self.assertNotIn("pass", result)

    def test_quarantine_unknown_and_unsafe_sequential_metadata(self) -> None:
        value = preparing()
        begin(value, 0)
        value["state"] = "STOPPED"
        value["results"][0].update(
            phase="UNKNOWN",
            terminal="CleanupUnknown",
            cleanup="UNKNOWN",
            error_code="CLEANUP_UNKNOWN",
        )
        self.assertEqual(
            "UNKNOWN", q.validate_run(encoded(value))["results"][0]["phase"]
        )
        for field, change in (
            ("phase", "SETTLED"),
            ("cleanup", "CONFIRMED"),
            ("attempt", 0),
        ):
            broken = copy.deepcopy(value)
            broken["results"][0][field] = change
            self.reject(broken)
        value = preparing()
        begin(value, 1)
        self.reject(value)
        value = preparing()
        begin(value, 0)
        value["state"] = "COMPLETED"
        self.reject(value)
        value = preparing()
        value["results"][0]["elapsed_ms"] = 0
        self.reject(value)

    def test_complete_checkpoint_history_cannot_begin_after_generation_started(
        self,
    ) -> None:
        running = preparing()
        begin(running, 0)
        settled = copy.deepcopy(running)
        settle(settled, 0)
        completed = preparing()
        for index in range(7):
            begin(completed, index)
            settle(completed, index)
        completed["state"] = "COMPLETED"
        for value in (running, settled, completed):
            with self.subTest(state=value["state"], phase=value["results"][0]["phase"]):
                q.validate_run(encoded(value))
                with self.assertRaises(ValueError):
                    q.validate_checkpoints([encoded(value)])

    def test_preparing_then_stop_before_generation_keeps_all_seven_not_run(
        self,
    ) -> None:
        initial = preparing()
        initial["pins"]["app_apk_sha256"] = None
        stopped = copy.deepcopy(initial)
        stopped["state"] = "STOPPED"
        actual = q.validate_checkpoints([encoded(initial), encoded(stopped)])
        self.assertTrue(all(row["phase"] == "NOT_RUN" for row in actual["results"]))
        self.assertIsNone(actual["pins"]["app_apk_sha256"])

    def test_checkpoint_freeze_before_generation_first_errors_and_no_resume(
        self,
    ) -> None:
        initial = preparing()
        running = copy.deepcopy(initial)
        begin(running, 0)
        final = copy.deepcopy(running)
        settle(final, 0)
        self.assertEqual(
            "SETTLED",
            q.validate_checkpoints(
                [encoded(initial), encoded(running), encoded(final)]
            )["results"][0]["phase"],
        )
        mutations = []
        changed = copy.deepcopy(final)
        changed["pins"]["app_apk_sha256"] = "0" * 64
        mutations.append([initial, running, changed])
        changed = copy.deepcopy(final)
        changed["run_id"] = "f" * 32
        mutations.append([initial, running, changed])
        changed = copy.deepcopy(final)
        changed["results"][0]["error_code"] = "ENGINE_FAILURE"
        mutations.append([initial, running, final, changed])
        mutations.extend([[initial, final], [initial, running, initial]])
        stopped = copy.deepcopy(initial)
        stopped["state"] = "STOPPED"
        mutations.append([initial, stopped, initial])
        for history in mutations:
            with self.subTest(history=history), self.assertRaises(ValueError):
                q.validate_checkpoints([encoded(v) for v in history])
