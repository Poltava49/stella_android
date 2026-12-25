"""Author tests for process tools; independent acceptance tests are separate."""

from __future__ import annotations

import copy
import hashlib
import json
import os
import shutil
import subprocess
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from typing import Any, Callable, cast
from unittest.mock import patch

from tools.process import (
    Observation,
    check_transition,
    record_evidence,
    validate_spec,
    validate_test_plan,
    verify_candidate,
)
from tools.process.common import Failure, canonical, exit_code, json_tree, parse_json
from tools.process.store import read_journal


def hashed(value: object) -> str:
    return hashlib.sha256(
        json.dumps(
            value, sort_keys=True, ensure_ascii=False, separators=(",", ":")
        ).encode()
    ).hexdigest()


class Provider:
    def __init__(self, bundle: dict[str, Any]) -> None:
        self.observations = {
            hashed(item): Observation(
                hashed(item),
                "verified",
                "github_api"
                if item["kind"] in ("ci", "main_ci")
                else "integrator_record",
            )
            for item in bundle["evidence"]
        }

    def lookup(self, evidence_hash: str) -> Observation:
        return self.observations[evidence_hash]


class ProcessAuthorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.root = Path(self.enterContext(TemporaryDirectory())).resolve()
        self.env = {
            key: value
            for key, value in os.environ.items()
            if not key.startswith("GIT_")
        }
        self.git("init", "-q")
        self.git("config", "user.name", "Process Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        (self.root / "spec.md").write_text("# Synthetic contract\n")
        (self.root / "plan.md").write_text("# Synthetic plan\n")
        self.git("add", ".")
        self.git("commit", "-qm", "documents")
        self.documents = self.git("rev-parse", "HEAD").strip()
        self.spec: dict[str, Any] = {
            "version": 1,
            "document": {
                "path": "spec.md",
                "sha256": hashlib.sha256(
                    (self.root / "spec.md").read_bytes()
                ).hexdigest(),
            },
            "goal": "Synthetic goal",
            "scope": ["One task"],
            "exclusions": ["No product changes"],
            "risks": ["Fixture only"],
            "rollback": "New revert commit",
            "roles": {
                "technical_writer": "writer",
                "architect": "architect",
                "developers": ["developer"],
                "tester": "tester",
                "reviewer": "reviewer",
                "integrator": "integrator",
            },
            "ac": [
                {
                    "id": "AC-01",
                    "statement": "Correct result",
                    "required": True,
                    "kind": "automated",
                }
            ],
        }
        self.plan: dict[str, Any] = {
            "version": 1,
            "document": {
                "path": "plan.md",
                "sha256": hashlib.sha256(
                    (self.root / "plan.md").read_bytes()
                ).hexdigest(),
            },
            "spec_hash": hashed(self.spec),
            "cases": [
                {
                    "id": "CASE-001",
                    "ac_id": "AC-01",
                    "scenario": "A normal input",
                    "expected": "Expected result",
                    "evidence": "Synthetic output",
                    "method": "automated",
                    "command_id": "make_check",
                }
            ],
        }
        (self.root / "code.txt").write_text("synthetic implementation\n")
        self.git("add", ".")
        self.git("commit", "-qm", "implementation")
        self.first = self.git("rev-parse", "HEAD").strip()
        self.bundle: dict[str, Any] = {
            "task_id": 31,
            "document_commit": self.documents,
            "spec": self.spec,
            "plan": None,
            "first_implementation_sha": None,
            "candidate_sha": None,
            "evidence": [],
        }

    def git(self, *args: str) -> str:
        # Only fixture commands and temporary repository data are passed as argv.
        executable = shutil.which("git")
        self.assertIsNotNone(executable)
        result = subprocess.run(  # noqa: S603 - Fixed fixture commands; never a shell.
            [str(executable), "-C", str(self.root), *args],
            check=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            env=self.env,
        )
        return result.stdout.decode()

    def response_code(self, response: dict[str, object], code: str) -> None:
        self.assertFalse(response["ok"], response)
        errors = response["errors"]
        self.assertIsInstance(errors, list)
        self.assertTrue(
            any(error["code"] == code for error in cast(list[dict[str, Any]], errors)),
            response,
        )

    def add_evidence(
        self,
        kind: str,
        subject: str | None = None,
        status: str = "pass",
        identity: str | None = None,
    ) -> None:
        roles = self.spec["roles"]
        actor = (
            roles["reviewer"]
            if kind in ("spec_review", "code_review")
            else roles["tester"]
            if kind == "test_report"
            else roles["integrator"]
        )
        item = {
            "id": identity or kind,
            "kind": kind,
            "actor": actor,
            "subject_sha": subject
            or (self.documents if kind == "spec_review" else self.first),
            "spec_hash": hashed(self.spec),
            "plan_hash": hashed(self.plan),
            "status": status,
            "ac_ids": ["AC-01"] if kind == "test_report" else [],
            "source": {
                "kind": "external",
                "reference": "https://github.com/Poltava49/stella_android/pull/1",
                "sha256": "0" * 64,
            },
        }
        self.bundle["evidence"].append(item)

    def record(
        self, name: str, actor: str, *, trusted: bool = True, reason: str | None = None
    ) -> dict[str, object]:
        snap = read_journal(self.root, 31)
        request = {
            "schema_version": 1,
            "bundle": self.bundle,
            "event": {"name": name, "actor": actor, "reason": reason},
            "expected_revision": snap.state["revision"],
            "expected_head_hash": snap.head_hash,
        }
        return record_evidence(
            request, repo=self.root, provider=Provider(self.bundle) if trusted else None
        )

    def progress(self, stage: str = "accepted") -> None:
        steps = [
            ("prepare_spec", "writer", "spec_ready"),
            ("prepare_checks", "tester", "checks_ready"),
            ("authorize", "reviewer", "authorized"),
            ("start", "developer", "implementation"),
            ("mark_tested", "tester", "tested"),
            ("accept", "reviewer", "accepted"),
        ]
        for name, actor, target in steps:
            if name == "prepare_checks":
                self.bundle["plan"] = self.plan
            elif name == "authorize":
                self.add_evidence("spec_review")
            elif name == "start":
                self.bundle.update(
                    first_implementation_sha=self.first, candidate_sha=self.first
                )
            elif name == "mark_tested":
                self.add_evidence("test_report")
            elif name == "accept":
                self.add_evidence("code_review")
                self.add_evidence("ci")
            result = self.record(name, actor)
            self.assertTrue(result["ok"], result)
            self.assertEqual(read_journal(self.root, 31).state["stage"], target)
            if target == stage:
                return

    def transition(
        self, name: str, actor: str, reason: str | None = None
    ) -> dict[str, object]:
        return check_transition(
            {
                "schema_version": 1,
                "bundle": self.bundle,
                "state": read_journal(self.root, 31).state,
                "event": {"name": name, "actor": actor, "reason": reason},
            },
            repo=self.root,
            provider=Provider(self.bundle),
        )

    def test_validate_spec_and_plan(self) -> None:
        result = validate_spec(
            {"schema_version": 1, "bundle": self.bundle}, repo=self.root
        )
        self.assertTrue(result["ok"], result)
        self.bundle["plan"] = self.plan
        result = validate_test_plan(
            {"schema_version": 1, "bundle": self.bundle}, repo=self.root
        )
        self.assertTrue(result["ok"], result)

    def test_complete_cycle_and_candidate(self) -> None:
        self.progress()
        request = {
            "schema_version": 1,
            "bundle": self.bundle,
            "state": read_journal(self.root, 31).state,
        }
        result = verify_candidate(
            request, repo=self.root, provider=Provider(self.bundle)
        )
        self.assertTrue(result["ok"], result)
        self.assertEqual(result["result"]["verdict"], "eligible")  # type: ignore[index]
        self.response_code(verify_candidate(request, repo=self.root), "E_UNVERIFIED")

    def test_candidate_formal_readiness_checks_all_proofs_before_provider(self) -> None:
        self.progress("tested")
        request = {
            "schema_version": 1,
            "bundle": self.bundle,
            "state": read_journal(self.root, 31).state,
        }
        result = verify_candidate(request, repo=self.root)
        self.response_code(result, "E_EVIDENCE")
        self.assertFalse(result["result"]["formal_ready"])  # type: ignore[index]
        self.add_evidence("code_review")
        self.add_evidence("ci")
        result = verify_candidate(request, repo=self.root)
        self.response_code(result, "E_UNVERIFIED")
        self.assertTrue(result["result"]["formal_ready"])  # type: ignore[index]
        self.assertFalse(result["result"]["externally_verified"])  # type: ignore[index]

    def test_integrate_requires_real_descendant_and_both_proofs(self) -> None:
        self.progress()
        (self.root / "merged.txt").write_text("merge fixture\n")
        self.git("add", ".")
        self.git("commit", "-qm", "merged")
        merged = self.git("rev-parse", "HEAD").strip()
        self.git("checkout", "-q", "--detach", self.first)
        self.add_evidence("merge_report", merged)
        self.add_evidence("main_ci", merged)
        result = self.record("integrate", "integrator")
        self.assertTrue(result["ok"], result)
        self.response_code(
            self.record("block", "integrator", reason="Stop"), "E_TRANSITION"
        )

    def test_schema_unknown_fields_and_types(self) -> None:
        for key, value in (
            ("schema_version", True),
            ("schema_version", 2),
            ("extra", "ignored"),
        ):
            with self.subTest(key=key, value=value):
                request = {"schema_version": 1, "bundle": self.bundle, key: value}
                result = validate_spec(request, repo=self.root)
                self.assertEqual(exit_code(result), 2)

    def test_nested_schema_cases(self) -> None:
        mutations: list[Callable[[dict[str, Any]], None]] = [
            (lambda b: b["spec"].update(unknown=True)),
            (lambda b: b["spec"].update(version=False)),
            (lambda b: b["spec"].update(scope=[])),
            (lambda b: b["spec"].update(scope=["x", "x"])),
            (lambda b: b["spec"]["ac"].append(copy.deepcopy(b["spec"]["ac"][0]))),
            (lambda b: b["spec"]["document"].update(path="../outside")),
            (lambda b: b["spec"].update(goal="\u0000")),
            (lambda b: b["spec"].update(goal="\ud800")),
        ]
        for mutation in mutations:
            bundle = copy.deepcopy(self.bundle)
            mutation(bundle)
            with self.subTest(bundle=bundle):
                self.assertEqual(
                    exit_code(
                        validate_spec(
                            {"schema_version": 1, "bundle": bundle}, repo=self.root
                        )
                    ),
                    2,
                )

    def test_role_conflicts(self) -> None:
        for key, value in (
            ("tester", "writer"),
            ("tester", "developer"),
            ("reviewer", "integrator"),
        ):
            bundle = copy.deepcopy(self.bundle)
            bundle["spec"]["roles"][key] = value
            self.response_code(
                validate_spec({"schema_version": 1, "bundle": bundle}, repo=self.root),
                "E_ROLE",
            )

    def test_document_hash_and_blob_only(self) -> None:
        (self.root / "spec.md").write_text("changed only in working tree\n")
        self.assertTrue(
            validate_spec({"schema_version": 1, "bundle": self.bundle}, repo=self.root)[
                "ok"
            ]
        )
        self.spec["document"]["sha256"] = "0" * 64
        self.response_code(
            validate_spec({"schema_version": 1, "bundle": self.bundle}, repo=self.root),
            "E_DOCUMENT",
        )

    def test_plan_bindings_coverage_and_method(self) -> None:
        self.bundle["plan"] = self.plan
        mutations: list[tuple[Callable[[dict[str, Any]], None], str]] = [
            (lambda p: p.update(spec_hash="0" * 64), "E_BINDING"),
            (lambda p: p["cases"][0].update(ac_id="AC-02"), "E_COVERAGE"),
            (lambda p: p["cases"][0].update(command_id="manual"), "E_COVERAGE"),
        ]
        for mutation, code in mutations:
            bundle = copy.deepcopy(self.bundle)
            mutation(bundle["plan"])
            self.response_code(
                validate_test_plan(
                    {"schema_version": 1, "bundle": bundle}, repo=self.root
                ),
                code,
            )

    def test_spec_text_never_executes(self) -> None:
        self.spec["goal"] = "touch SHOULD_NOT_EXIST; $(touch SHOULD_NOT_EXIST)"
        self.assertTrue(
            validate_spec({"schema_version": 1, "bundle": self.bundle}, repo=self.root)[
                "ok"
            ]
        )
        self.assertFalse((self.root / "SHOULD_NOT_EXIST").exists())

    def test_read_missing_store_is_read_only(self) -> None:
        snap = read_journal(self.root, 31)
        self.assertEqual(snap.state["revision"], 0)
        self.assertIsNone(snap.head_hash)
        self.assertFalse((self.root / ".git/process-tools").exists())

    def test_forbidden_transition_records_denial(self) -> None:
        result = self.record("accept", "reviewer")
        self.response_code(result, "E_TRANSITION")
        snap = read_journal(self.root, 31)
        self.assertEqual(snap.state["revision"], 1)
        self.assertEqual(snap.state["stage"], "spec_draft")

    def test_wrong_actor_and_stale_state(self) -> None:
        self.response_code(self.transition("prepare_spec", "developer"), "E_ROLE")
        state = read_journal(self.root, 31).state
        state["revision"] = 1
        result = check_transition(
            {
                "schema_version": 1,
                "bundle": self.bundle,
                "state": state,
                "event": {"name": "prepare_spec", "actor": "writer", "reason": None},
            },
            repo=self.root,
        )
        self.response_code(result, "E_STALE")

    def test_block_and_recover(self) -> None:
        self.progress("authorized")
        self.assertTrue(self.record("block", "integrator", reason="Pause")["ok"])
        self.assertEqual(
            read_journal(self.root, 31).state["blocked_from"], "authorized"
        )
        self.assertTrue(self.record("recover", "integrator", reason="Continue")["ok"])
        self.assertEqual(read_journal(self.root, 31).state["stage"], "authorized")

    def test_block_draft_and_recover(self) -> None:
        self.assertTrue(self.record("block", "integrator", reason="Pause")["ok"])
        self.assertTrue(self.record("recover", "integrator", reason="Continue")["ok"])
        self.assertEqual(read_journal(self.root, 31).state["stage"], "spec_draft")

    def test_document_invalidation(self) -> None:
        self.progress("authorized")
        self.spec["goal"] = "A changed contract"
        self.plan["spec_hash"] = hashed(self.spec)
        self.assertTrue(
            self.record("invalidate_documents", "writer", reason="Changed contract")[
                "ok"
            ]
        )
        state = read_journal(self.root, 31).state
        self.assertEqual(state["stage"], "spec_draft")
        self.assertIsNone(state["spec_hash"])

    def test_candidate_update_and_dirty_head(self) -> None:
        self.progress("tested")
        (self.root / "new.txt").write_text("changed\n")
        self.response_code(self.transition("accept", "reviewer"), "E_DIRTY")
        self.git("add", ".")
        self.git("commit", "-qm", "updated candidate")
        self.bundle["candidate_sha"] = self.git("rev-parse", "HEAD").strip()
        self.assertTrue(
            self.record("update_candidate", "developer", reason="New candidate")["ok"]
        )
        self.assertEqual(read_journal(self.root, 31).state["stage"], "implementation")

    def test_default_provider_denies_authorization(self) -> None:
        self.progress("checks_ready")
        self.add_evidence("spec_review")
        result = self.record("authorize", "reviewer", trusted=False)
        self.response_code(result, "E_UNVERIFIED")
        self.assertEqual(read_journal(self.root, 31).state["stage"], "checks_ready")

    def test_historical_fail_cannot_be_omitted(self) -> None:
        self.progress("implementation")
        self.add_evidence("test_report", status="fail", identity="failed_test")
        self.response_code(self.record("mark_tested", "tester"), "E_EVIDENCE_CONFLICT")
        self.bundle["evidence"] = [
            item for item in self.bundle["evidence"] if item["id"] != "failed_test"
        ]
        self.add_evidence("test_report", identity="different_pass")
        self.response_code(self.record("mark_tested", "tester"), "E_EVIDENCE_CONFLICT")

    def test_changed_evidence_id_is_audited(self) -> None:
        self.progress("authorized")
        self.bundle["evidence"][0]["source"]["sha256"] = "1" * 64
        self.response_code(
            self.record("block", "integrator", reason="Pause"), "E_EVIDENCE_CONFLICT"
        )
        self.assertEqual(read_journal(self.root, 31).state["stage"], "authorized")

    def test_lock_and_cas_conflict(self) -> None:
        self.progress("spec_ready")
        request = {
            "schema_version": 1,
            "bundle": self.bundle,
            "event": {"name": "block", "actor": "integrator", "reason": "Pause"},
            "expected_revision": 0,
            "expected_head_hash": None,
        }
        self.response_code(record_evidence(request, repo=self.root), "E_CONFLICT")
        lock = self.root / ".git/process-tools/31/lock"
        lock.touch()
        self.response_code(
            self.transition("block", "integrator", "Pause"), "E_CONFLICT"
        )
        self.assertTrue(read_journal(self.root, 31).lock_present)

    def test_first_orphan_is_not_accepted(self) -> None:
        def fail(name: str) -> None:
            if name == "after_entry_publish":
                raise OSError("synthetic fault")

        with patch("tools.process.store._checkpoint", side_effect=fail):
            self.response_code(self.record("prepare_spec", "writer"), "E_ENV")
        snap = read_journal(self.root, 31)
        self.assertEqual(snap.state["revision"], 0)
        self.assertIsNotNone(snap.orphan)
        self.assertTrue(self.record("prepare_spec", "writer")["ok"])

    def test_unknown_post_replace_retains_lock(self) -> None:
        def fail(name: str) -> None:
            if name == "after_head_replace":
                raise OSError("synthetic fault")

        with patch("tools.process.store._checkpoint", side_effect=fail):
            response = self.record("prepare_spec", "writer")
        self.response_code(response, "E_OUTCOME_UNKNOWN")
        snap = read_journal(self.root, 31)
        self.assertEqual(snap.state["revision"], 1)
        self.assertTrue(snap.lock_present)
        self.assertEqual(response["result"]["attempt_hash"], snap.head_hash)  # type: ignore[index]

    def test_durable_cleanup_failure(self) -> None:
        def fail(name: str) -> None:
            if name == "before_unlock":
                raise OSError("synthetic fault")

        with patch("tools.process.store._checkpoint", side_effect=fail):
            response = self.record("prepare_spec", "writer")
        self.response_code(response, "E_ENV")
        self.assertTrue(response["result"]["cleanup_required"])  # type: ignore[index]
        self.assertEqual(read_journal(self.root, 31).state["revision"], 1)
        self.assertTrue(read_journal(self.root, 31).lock_present)

    def test_pre_replace_temp_is_cleaned(self) -> None:
        def fail(name: str) -> None:
            if name == "before_head_replace":
                raise OSError("synthetic fault")

        with patch("tools.process.store._checkpoint", side_effect=fail):
            self.response_code(self.record("prepare_spec", "writer"), "E_ENV")
        root = self.root / ".git/process-tools/31"
        self.assertFalse((root / "lock").exists())
        self.assertEqual(list(root.glob("*.tmp")), [])
        self.assertEqual(read_journal(self.root, 31).state["revision"], 0)

    def test_corrupt_head_and_unknown_files(self) -> None:
        self.progress("spec_ready")
        head = self.root / ".git/process-tools/31/HEAD.json"
        head.write_text("{}")
        with self.assertRaises(Failure) as raised:
            read_journal(self.root, 31)
        self.assertEqual(raised.exception.code, "E_CORRUPT")

    def test_store_symlink_rejected(self) -> None:
        outside = Path(self.enterContext(TemporaryDirectory()))
        (self.root / ".git/process-tools").symlink_to(outside, target_is_directory=True)
        request = {
            "schema_version": 1,
            "bundle": self.bundle,
            "event": {"name": "prepare_spec", "actor": "writer", "reason": None},
            "expected_revision": 0,
            "expected_head_hash": None,
        }
        self.response_code(record_evidence(request, repo=self.root), "E_PATH")
        self.assertEqual(list(outside.iterdir()), [])

    def test_partial_write_failure_cleans_own_temp(self) -> None:
        with patch(
            "tools.process.files.os.write",
            side_effect=OSError("synthetic write failure"),
        ):
            result = self.record("prepare_spec", "writer")
        self.response_code(result, "E_ENV")
        snapshot = read_journal(self.root, 31)
        self.assertEqual(snapshot.state["revision"], 0)
        self.assertFalse(snapshot.lock_present)
        self.assertEqual(
            list((self.root / ".git/process-tools/31/entries").iterdir()), []
        )

    def test_entries_symlink_is_rejected(self) -> None:
        outside = Path(self.enterContext(TemporaryDirectory()))
        task = self.root / ".git/process-tools/31"
        task.mkdir(parents=True)
        (task / "entries").symlink_to(outside, target_is_directory=True)
        request = {
            "schema_version": 1,
            "bundle": self.bundle,
            "event": {"name": "prepare_spec", "actor": "writer", "reason": None},
            "expected_revision": 0,
            "expected_head_hash": None,
        }
        self.response_code(record_evidence(request, repo=self.root), "E_PATH")
        self.assertEqual(list(outside.iterdir()), [])

    def test_foreign_replaced_lock_is_not_removed(self) -> None:
        lock = self.root / ".git/process-tools/31/lock"

        def replace_lock(name: str) -> None:
            if name == "before_unlock":
                lock.unlink()
                lock.write_bytes(b"another writer")

        with patch("tools.process.store._checkpoint", side_effect=replace_lock):
            result = self.record("prepare_spec", "writer")
        self.response_code(result, "E_ENV")
        self.assertEqual(lock.read_bytes(), b"another writer")
        self.assertTrue(result["result"]["cleanup_required"])  # type: ignore[index]

    def test_cli_and_parser(self) -> None:
        source = Path(__file__).parent.resolve()
        request_file = self.root / ".git/request.json"
        request_file.write_bytes(
            canonical({"schema_version": 1, "bundle": self.bundle})
        )
        command = [
            sys.executable,
            "-m",
            "tools.process",
            "validate_spec",
            "--input",
            str(request_file),
            "--repo",
            str(self.root),
        ]
        result = subprocess.run(  # noqa: S603 - Fixed Python module with explicit argv.
            command,
            cwd=source,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        expected = validate_spec(
            {"schema_version": 1, "bundle": self.bundle}, repo=self.root
        )
        self.assertEqual(result.stdout, canonical(expected) + b"\n")
        for raw in (
            b'{"x":1,"x":2}',
            b'{"x":NaN}',
            b'{"x":1.0}',
            b"\xff",
            b"{}{}",
            b"\xef\xbb\xbf{}",
        ):
            with self.assertRaises(Failure):
                parse_json(raw)
        with self.assertRaises(Failure):
            json_tree({"x": {1: "bad"}})
        cyclic: list[object] = []
        cyclic.append(cyclic)
        with self.assertRaises(Failure):
            json_tree(cyclic)

    def test_cli_usage(self) -> None:
        source = Path(__file__).parent.resolve()
        for args in (
            [],
            ["unknown"],
            ["validate_spec", "--input", "x", "--input", "y"],
        ):
            result = subprocess.run(  # noqa: S603 - Fixed Python module with explicit argv.
                [sys.executable, "-m", "tools.process", *args],
                cwd=source,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                check=False,
            )
            self.assertEqual(result.returncode, 2)
            self.assertEqual(json.loads(result.stdout)["errors"][0]["code"], "E_USAGE")


if __name__ == "__main__":
    unittest.main()
