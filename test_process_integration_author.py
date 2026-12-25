"""Author checks for fixed-host CI proofs and explicitly pinned review receipts."""

from __future__ import annotations

import copy
import hashlib
import json
import unittest
from pathlib import Path
from typing import Any

import test_process_author as fixtures
from tools.process.common import canonical, digest
from tools.process.integration import IntegrationError, collect_provider, fetch_ci_proof


FIXTURE_VALUE = "synthetic-only"


class Transport:
    def __init__(self) -> None:
        self.calls: list[str] = []
        self.run: dict[str, Any] = {
            "id": 12,
            "head_sha": "a" * 40,
            "head_repository": {"full_name": "Poltava49/stella_android"},
            "path": ".github/workflows/check.yml",
            "head_branch": "main",
            "event": "push",
            "status": "completed",
            "conclusion": "success",
        }
        self.jobs: dict[str, Any] = {
            "total_count": 2,
            "jobs": [
                {
                    "id": 2,
                    "name": "check",
                    "status": "completed",
                    "conclusion": "success",
                },
                {
                    "id": 1,
                    "name": "android",
                    "status": "completed",
                    "conclusion": "success",
                },
            ],
        }

    def get(self, path: str, *, token: str, timeout: float, max_bytes: int) -> bytes:
        self.calls.append(path)
        if token != FIXTURE_VALUE or not 0 < timeout <= 10 or max_bytes != 4194304:
            raise AssertionError("Transport contract")
        return json.dumps(self.jobs if "/jobs?" in path else self.run).encode()


class IntegrationAuthorTests(unittest.TestCase):
    def test_projection_is_sorted_and_does_not_retain_token(self) -> None:
        transport = Transport()
        proof = fetch_ci_proof(
            12,
            subject_sha="a" * 40,
            kind="main_ci",
            github_token=FIXTURE_VALUE,
            fetch=transport,
        )
        self.assertEqual(len(transport.calls), 2)
        self.assertNotIn(FIXTURE_VALUE.encode(), proof.canonical_bytes)
        self.assertEqual(json.loads(proof.canonical_bytes)["jobs"][0]["id"], 1)
        self.assertEqual(
            hashlib.sha256(proof.canonical_bytes).hexdigest(), proof.sha256
        )

    def test_skipped_and_stale_or_foreign_runs_fail_closed(self) -> None:
        for field, value in (
            ("head_sha", "b" * 40),
            ("status", "in_progress"),
            ("head_repository", {"full_name": "foreign/repo"}),
        ):
            transport = Transport()
            transport.run[field] = value
            with (
                self.subTest(field=field),
                self.assertRaises(IntegrationError) as caught,
            ):
                fetch_ci_proof(
                    12,
                    subject_sha="a" * 40,
                    kind="ci",
                    github_token=FIXTURE_VALUE,
                    fetch=transport,
                )
            self.assertEqual(caught.exception.code, "I_SOURCE")
        transport = Transport()
        transport.jobs["jobs"][0]["conclusion"] = "skipped"
        with self.assertRaises(IntegrationError):
            fetch_ci_proof(
                12,
                subject_sha="a" * 40,
                kind="ci",
                github_token=FIXTURE_VALUE,
                fetch=transport,
            )

    def test_main_proof_requires_push_and_main(self) -> None:
        transport = Transport()
        transport.run["event"] = "pull_request"
        with self.assertRaises(IntegrationError):
            fetch_ci_proof(
                12,
                subject_sha="a" * 40,
                kind="main_ci",
                github_token=FIXTURE_VALUE,
                fetch=transport,
            )

    def test_missing_token_and_boolean_run_are_rejected(self) -> None:
        for run, token, code in (
            (True, FIXTURE_VALUE, "I_SCHEMA"),
            (12, "", "I_UNVERIFIED"),
        ):
            with self.subTest(code=code), self.assertRaises(IntegrationError) as caught:
                fetch_ci_proof(
                    run,
                    subject_sha="a" * 40,
                    kind="ci",
                    github_token=token,
                    fetch=Transport(),
                )
            self.assertEqual(caught.exception.code, code)

    def test_deadline_prevents_network(self) -> None:
        transport = Transport()
        moments = iter((0.0, 31.0))
        with self.assertRaises(IntegrationError):
            fetch_ci_proof(
                12,
                subject_sha="a" * 40,
                kind="ci",
                github_token=FIXTURE_VALUE,
                fetch=transport,
                clock=lambda: next(moments),
            )
        self.assertFalse(transport.calls)

    def test_explicit_receipt_pin_and_cached_lookup(self) -> None:
        fixture = fixtures.ProcessAuthorTests()
        fixture.setUp()
        self.addCleanup(fixture.doCleanups)
        bundle = copy.deepcopy(fixture.bundle)
        receipt = {
            "schema_version": 1,
            "kind": "spec_review",
            "actor": "reviewer",
            "subject_sha": fixture.documents,
            "spec_hash": "a" * 64,
            "plan_hash": "b" * 64,
            "status": "pass",
            "ac_ids": [],
            "decision": "Accepted synthetic contract",
        }
        raw = canonical(receipt)
        root = Path(fixture.git("rev-parse", "--git-path", "process-artifacts").strip())
        if not root.is_absolute():
            root = fixture.root / root
        root.mkdir()
        target = root / "receipt.json"
        target.write_bytes(raw)
        evidence = {
            key: value
            for key, value in receipt.items()
            if key not in ("schema_version", "decision")
        }
        evidence.update(
            id="review",
            source={
                "kind": "local_artifact",
                "reference": "receipt.json",
                "sha256": hashlib.sha256(raw).hexdigest(),
            },
        )
        bundle["evidence"] = [evidence]
        key = digest(evidence)
        self.assertEqual(
            collect_provider(bundle, repo=fixture.root, review_receipts={})
            .lookup(key)
            .verdict,
            "unverified",
        )
        provider = collect_provider(
            bundle,
            repo=fixture.root,
            review_receipts={key: hashlib.sha256(raw).hexdigest()},
        )
        target.unlink()
        self.assertEqual(provider.lookup(key).verdict, "verified")
        target.write_bytes(b"changed")
        with self.assertRaises(IntegrationError) as caught:
            collect_provider(
                bundle,
                repo=fixture.root,
                review_receipts={key: hashlib.sha256(raw).hexdigest()},
            )
        self.assertEqual(caught.exception.code, "I_SOURCE")
