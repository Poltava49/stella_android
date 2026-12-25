"""Independent black-box acceptance tests for the accepted #31 contract.

Expected states, digests and limits come from the specification, not production.
No network, phone, real GitHub credentials or user repository mutations are used.
"""

from __future__ import annotations

import copy
import json
import os
import shutil
import stat
import threading
import unittest
from typing import Any, cast
from unittest.mock import patch

from tools.process import Observation
from tools.process import store as journal

from test_process_fixtures import (
    EVENTS,
    STAGES,
    JsonObject,
    RepositoryFixture,
    bytes_digest,
    canonical,
    digest,
)


def error_codes(result: JsonObject) -> set[str]:
    return {str(error["code"]) for error in result["errors"]}


class ProcessCase(unittest.TestCase):
    def setUp(self) -> None:
        self.fx = RepositoryFixture(self)

    def assert_error(self, result: JsonObject, code: str) -> None:
        self.assertIs(result["ok"], False, result)
        self.assertIn(code, error_codes(result), result)
        errors = result["errors"]
        self.assertEqual(errors, sorted(errors, key=lambda e: (e["path"], e["code"])))

    def cli_result(
        self, operation: str, request: JsonObject | bytes, expected_exit: int
    ) -> JsonObject:
        completed = self.fx.cli(operation, request)
        self.assertEqual(completed.returncode, expected_exit, completed.stderr)
        self.assertNotIn(b"Traceback", completed.stderr)
        result = cast(JsonObject, json.loads(completed.stdout))
        self.assertEqual(completed.stdout, canonical(result) + b"\n")
        return result

    def record(self, name: str, *, provider: object = ...) -> JsonObject:
        result = self.fx.call(
            "record_evidence", self.fx.request(name, record=True), provider=provider
        )
        if result.get("result") and "state" in result["result"]:
            self.fx.state = copy.deepcopy(result["result"]["state"])
            self.fx.head_hash = str(result["result"]["head_hash"])
        return result


class IndependentSchemaTests(ProcessCase):
    def test_valid_spec_and_plan_have_independent_hashes(self) -> None:
        result = self.fx.call("validate_spec", self.fx.validation())
        self.assertTrue(result["ok"], result)
        self.assertEqual(
            result["result"],
            {
                "task_id": 32,
                "spec_hash": digest(self.fx.spec),
                "document_sha256": bytes_digest(self.fx.spec_bytes),
            },
        )
        result = self.fx.call("validate_test_plan", self.fx.validation(plan=True))
        self.assertTrue(result["ok"], result)
        self.assertEqual(
            result["result"],
            {
                "task_id": 32,
                "spec_hash": digest(self.fx.spec),
                "plan_hash": digest(self.fx.plan),
                "ac_count": 1,
                "case_count": 1,
            },
        )

    def test_api_cli_same_context_and_deterministic_canonical_output(self) -> None:
        for operation, with_plan in (
            ("validate_spec", False),
            ("validate_test_plan", True),
        ):
            with self.subTest(operation=operation):
                request = self.fx.validation(plan=with_plan)
                original = copy.deepcopy(request)
                expected = self.fx.call(operation, request, provider=None)
                self.assertEqual(self.cli_result(operation, request, 0), expected)
                self.assertEqual(
                    self.fx.call(operation, request, provider=None), expected
                )
                self.assertEqual(request, original)
                reverse = dict(reversed(list(request.items())))
                self.assertEqual(
                    self.fx.call(operation, reverse, provider=None), expected
                )

    def test_record_api_cli_equivalence_on_identical_copied_git_context(self) -> None:
        clone = self.fx.base / "same-context"
        shutil.copytree(self.fx.repo, clone)
        request = self.fx.request("prepare_spec", record=True)
        expected = self.fx.call("record_evidence", request, provider=None)
        original_repo = self.fx.repo
        try:
            self.fx.repo = clone
            actual = self.cli_result("record_evidence", request, 0)
        finally:
            self.fx.repo = original_repo
        self.assertEqual(actual, expected)

    def test_each_closed_spec_object_rejects_missing_and_unknown_fields(self) -> None:
        paths = [
            (),
            ("bundle",),
            ("bundle", "spec"),
            ("bundle", "spec", "document"),
            ("bundle", "spec", "roles"),
            ("bundle", "spec", "ac", 0),
        ]
        for path in paths:
            request = self.fx.validation()
            target: Any = request
            for key in path:
                target = target[key]
            for field in tuple(target):
                with self.subTest(path=path, missing=field):
                    mutated = copy.deepcopy(request)
                    node: Any = mutated
                    for key in path:
                        node = node[key]
                    del node[field]
                    self.assert_error(
                        self.fx.call("validate_spec", mutated), "E_SCHEMA"
                    )
            with self.subTest(path=path, unknown=True):
                target["unexpected_command"] = "touch SHOULD_NOT_EXIST"
                self.assert_error(self.fx.call("validate_spec", request), "E_SCHEMA")

    def test_each_closed_plan_object_rejects_extra_fields(self) -> None:
        for part in ("plan", "document", "case"):
            with self.subTest(part=part):
                request = self.fx.validation(plan=True)
                plan = request["bundle"]["plan"]
                target = (
                    plan
                    if part == "plan"
                    else (plan["document"] if part == "document" else plan["cases"][0])
                )
                target["unexpected"] = True
                self.assert_error(
                    self.fx.call("validate_test_plan", request), "E_SCHEMA"
                )

    def test_strict_python_types_and_cycles(self) -> None:
        class ForeignDict(dict[str, object]):
            pass

        class ForeignList(list[object]):
            pass

        mutations: list[tuple[str, object]] = [
            ("schema_version", True),
            ("schema_version", "1"),
            ("schema_version", None),
            ("bundle", ForeignDict(self.fx.validation()["bundle"])),
            ("bundle", ()),
            ("bundle", b"bytes"),
        ]
        for field, value in mutations:
            with self.subTest(field=field, value=type(value).__name__):
                request = self.fx.validation()
                request[field] = value
                self.assert_error(self.fx.call("validate_spec", request), "E_SCHEMA")
        for value in (ForeignList(["safe"]), ("safe",), b"safe", None):
            with self.subTest(scope=type(value).__name__):
                request = self.fx.validation()
                request["bundle"]["spec"]["scope"] = value
                self.assert_error(self.fx.call("validate_spec", request), "E_SCHEMA")
        cycle: JsonObject = {}
        cycle["self"] = cycle
        self.assert_error(self.fx.call("validate_spec", cycle), "E_SCHEMA")

    def test_bool_is_not_int_and_int_is_not_bool(self) -> None:
        for field in ("version",):
            request = self.fx.validation()
            request["bundle"]["spec"][field] = True
            self.assert_error(self.fx.call("validate_spec", request), "E_SCHEMA")
        request = self.fx.validation()
        request["bundle"]["spec"]["ac"][0]["required"] = 1
        self.assert_error(self.fx.call("validate_spec", request), "E_SCHEMA")

    def test_cli_malformed_json_duplicate_keys_and_nonfinite(self) -> None:
        for raw in (
            b'{"schema_version":1,"schema_version":1}',
            b'{"x":NaN}',
            b'{"x":Infinity}',
            b'{"x":1.0}',
            b"{}{}",
            b"\xff",
            b"\xef\xbb\xbf{}",
            b"{",
        ):
            with self.subTest(raw=raw):
                result = self.cli_result("validate_spec", raw, 2)
                self.assert_error(result, "E_JSON")

    def test_cli_usage_rejects_duplicates_and_unknown_operation(self) -> None:
        for extra in (("--repo", str(self.fx.repo)), ("--unknown", "x"), ("extra",)):
            with self.subTest(extra=extra):
                response = self.fx.cli(
                    "validate_spec", self.fx.validation(), extra=extra
                )
                self.assertEqual(response.returncode, 2)
                self.assert_error(
                    cast(JsonObject, json.loads(response.stdout)), "E_USAGE"
                )
        response = self.fx.cli("execute", self.fx.validation())
        self.assertEqual(response.returncode, 2)
        output = cast(JsonObject, json.loads(response.stdout))
        self.assertIsNone(output["operation"])
        self.assert_error(output, "E_USAGE")

    def test_input_byte_limit_includes_whitespace(self) -> None:
        body = canonical(self.fx.validation())
        padded = body + b" " * (1_048_576 - len(body))
        self.assertTrue(self.cli_result("validate_spec", padded, 0)["ok"])
        self.assert_error(self.cli_result("validate_spec", padded + b" ", 2), "E_LIMIT")

    def test_depth_and_node_limits_fail_before_git(self) -> None:
        raw: object = 0
        for _ in range(17):
            raw = [raw]
        self.assert_error(
            self.cli_result("validate_spec", canonical(raw), 2), "E_LIMIT"
        )
        raw = {"nodes": [0] * 20_001}
        self.assert_error(
            self.cli_result("validate_spec", canonical(raw), 2), "E_LIMIT"
        )

    def test_api_canonical_request_byte_limit_is_not_only_a_cli_check(self) -> None:
        request = self.fx.validation()
        request["bundle"]["spec"]["goal"] = "x" * 1_048_576
        self.assert_error(self.fx.call("validate_spec", request), "E_LIMIT")

    def test_text_limits_controls_and_command_looking_text(self) -> None:
        for size in (1, 8192):
            request = self.fx.validation()
            request["bundle"]["spec"]["goal"] = "я" * size
            self.assertTrue(self.fx.call("validate_spec", request)["ok"])
        for value in ("", "x" * 8193, "bad\x00", "bad\r", "bad\x7f", "\ud800"):
            with self.subTest(value=repr(value[:20])):
                request = self.fx.validation()
                request["bundle"]["spec"]["goal"] = value
                expected_code = "E_LIMIT" if len(value) in (0, 8193) else "E_SCHEMA"
                self.assert_error(self.fx.call("validate_spec", request), expected_code)
        request = self.fx.validation()
        request["bundle"]["spec"]["goal"] = (
            "touch SHOULD_NOT_EXIST; $(touch SHOULD_NOT_EXIST)\nData only"
        )
        self.assertTrue(self.fx.call("validate_spec", request)["ok"])
        self.assertFalse((self.fx.repo / "SHOULD_NOT_EXIST").exists())
        request["bundle"]["spec"]["scope"] = ["not\nordinary"]
        self.assert_error(self.fx.call("validate_spec", request), "E_SCHEMA")

    def test_versions_scope_and_developer_bounds(self) -> None:
        for version in (1, 999):
            request = self.fx.validation()
            request["bundle"]["spec"]["version"] = version
            self.assertTrue(self.fx.call("validate_spec", request)["ok"])
        for field, value in (("scope", []), ("risks", ["x"] * 33), ("version", 1000)):
            request = self.fx.validation()
            request["bundle"]["spec"][field] = value
            self.assertFalse(self.fx.call("validate_spec", request)["ok"])
        request = self.fx.validation()
        request["bundle"]["spec"]["roles"]["developers"] = [f"dev{i}" for i in range(8)]
        self.assertTrue(self.fx.call("validate_spec", request)["ok"])
        request["bundle"]["spec"]["roles"]["developers"].append("dev8")
        self.assert_error(self.fx.call("validate_spec", request), "E_LIMIT")

    def test_every_prohibited_role_conflict(self) -> None:
        for role in (
            "technical_writer",
            "architect",
            "tester",
            "integrator",
            "developers",
        ):
            request = self.fx.validation()
            roles = request["bundle"]["spec"]["roles"]
            roles["reviewer"] = roles[role][0] if role == "developers" else roles[role]
            self.assert_error(self.fx.call("validate_spec", request), "E_ROLE")
        for role in ("technical_writer", "developers"):
            request = self.fx.validation()
            roles = request["bundle"]["spec"]["roles"]
            roles["tester"] = roles[role][0] if role == "developers" else roles[role]
            self.assert_error(self.fx.call("validate_spec", request), "E_ROLE")
        request = self.fx.validation()
        request["bundle"]["spec"]["roles"]["architect"] = "integrator"
        self.assertTrue(self.fx.call("validate_spec", request)["ok"])

    def test_v2_writer_must_be_separate_from_integrator(self) -> None:
        request = self.fx.validation()
        roles = request["bundle"]["spec"]["roles"]
        roles["technical_writer"] = roles["integrator"]
        self.assert_error(self.fx.call("validate_spec", request), "E_ROLE")

    def test_128_acceptance_criteria_and_512_cases_are_supported(self) -> None:
        self.fx.spec["ac"] = [
            {
                "id": f"AC-{i:03}",
                "statement": f"Requirement {i}",
                "required": True,
                "kind": "automated",
            }
            for i in range(128)
        ]
        self.fx.plan["spec_hash"] = digest(self.fx.spec)
        self.fx.plan["cases"] = [
            {
                "id": f"CASE-{i:03}",
                "ac_id": f"AC-{i % 128:03}",
                "scenario": "Input",
                "expected": "Expected",
                "evidence": "Report",
                "method": "automated",
                "command_id": "process_check",
            }
            for i in range(512)
        ]
        self.assertTrue(
            self.fx.call("validate_test_plan", self.fx.validation(plan=True))["ok"]
        )
        self.fx.plan["cases"].append({**self.fx.plan["cases"][0], "id": "CASE-512"})
        self.assert_error(
            self.fx.call("validate_test_plan", self.fx.validation(plan=True)), "E_LIMIT"
        )

    def test_plan_rejects_wrong_hash_unknown_missing_and_duplicate_cases(self) -> None:
        for mutation, code in (
            ("hash", "E_BINDING"),
            ("unknown", "E_COVERAGE"),
            ("missing", "E_COVERAGE"),
            ("duplicate", "E_SCHEMA"),
            ("method", "E_COVERAGE"),
        ):
            with self.subTest(mutation=mutation):
                request = self.fx.validation(plan=True)
                plan = request["bundle"]["plan"]
                if mutation == "hash":
                    plan["spec_hash"] = "0" * 64
                elif mutation == "unknown":
                    plan["cases"][0]["ac_id"] = "AC-99"
                elif mutation == "missing":
                    request["bundle"]["spec"]["ac"].append(
                        {
                            "id": "AC-02",
                            "statement": "Uncovered",
                            "required": True,
                            "kind": "automated",
                        }
                    )
                    plan["spec_hash"] = digest(request["bundle"]["spec"])
                elif mutation == "duplicate":
                    plan["cases"].append(copy.deepcopy(plan["cases"][0]))
                else:
                    plan["cases"][0]["method"] = "manual"
                self.assert_error(self.fx.call("validate_test_plan", request), code)

    def test_invalid_paths_are_rejected_before_use(self) -> None:
        for path in (
            "../outside",
            "/etc/passwd",
            ".git/config",
            "a//b",
            "./spec.md",
            "a/../spec.md",
            "a\\b",
            "a:b",
            "a" * 241,
        ):
            with self.subTest(path=path):
                request = self.fx.validation()
                request["bundle"]["spec"]["document"]["path"] = path
                self.assert_error(self.fx.call("validate_spec", request), "E_PATH")


class IndependentGitTests(ProcessCase):
    def test_documents_are_read_from_commit_not_dirty_worktree(self) -> None:
        (self.fx.repo / "spec.md").write_bytes(b"not the committed document")
        result = self.fx.call("validate_spec", self.fx.validation())
        self.assertTrue(result["ok"], result)
        request = self.fx.validation()
        request["bundle"]["spec"]["document"]["sha256"] = bytes_digest(
            b"not the committed document"
        )
        self.assert_error(self.fx.call("validate_spec", request), "E_DOCUMENT")

    def test_missing_blob_and_symlink_blob_are_not_documents(self) -> None:
        request = self.fx.validation()
        request["bundle"]["spec"]["document"]["path"] = "missing.md"
        self.assert_error(self.fx.call("validate_spec", request), "E_DOCUMENT")
        link = self.fx.repo / "linked.md"
        link.symlink_to("spec.md")
        self.fx.git("add", "--", "linked.md")
        commit = self.fx.commit("symlink is not regular document")
        request = self.fx.validation()
        request["bundle"]["document_commit"] = commit
        request["bundle"]["spec"]["document"] = {
            "path": "linked.md",
            "sha256": bytes_digest(b"spec.md"),
        }
        self.assertFalse(self.fx.call("validate_spec", request)["ok"])

    def test_ambient_git_repository_and_command_config_are_not_trusted(self) -> None:
        marker = self.fx.base / "SHOULD_NOT_EXIST"
        hostile = {
            "GIT_DIR": str(self.fx.base / "missing"),
            "GIT_WORK_TREE": str(self.fx.base),
            "GIT_CONFIG_COUNT": "1",
            "GIT_CONFIG_KEY_0": "core.fsmonitor",
            "GIT_CONFIG_VALUE_0": f"touch {marker}",
        }
        with patch.dict(os.environ, hostile):
            result = self.fx.call("validate_spec", self.fx.validation())
        self.assertTrue(result["ok"], result)
        self.assertFalse(marker.exists())

    def test_start_rejects_non_strict_ancestry_and_dirty_head(self) -> None:
        self.fx.advance_to("authorized")
        request = self.fx.request("start")
        request["bundle"]["first_implementation_sha"] = self.fx.document_commit
        self.assert_error(self.fx.call("check_transition", request), "E_ANCESTRY")
        request = self.fx.request("start")
        request["bundle"]["candidate_sha"] = self.fx.first_sha
        self.assert_error(self.fx.call("check_transition", request), "E_STALE")
        (self.fx.repo / "untracked.txt").write_text("dirty")
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("start")), "E_DIRTY"
        )

    def test_unrelated_first_commit_and_missing_object_fail_closed(self) -> None:
        self.fx.advance_to("authorized")
        self.fx.git("checkout", "-q", "--orphan", "unrelated")
        unrelated = self.fx.commit("independent root")
        self.fx.git("checkout", "-q", "--detach", self.fx.candidate_sha)
        request = self.fx.request("start")
        request["bundle"]["first_implementation_sha"] = unrelated
        self.assert_error(self.fx.call("check_transition", request), "E_ANCESTRY")
        request["bundle"]["first_implementation_sha"] = "f" * 40
        self.assertFalse(self.fx.call("check_transition", request)["ok"])


class IndependentTransitionTests(ProcessCase):
    def test_complete_real_journal_cycle_and_candidate_verification(self) -> None:
        self.fx.advance_to("tested")
        self.fx.add_evidence("code_review")
        self.fx.add_evidence("ci")
        request = {
            "schema_version": 1,
            "bundle": self.fx.bundle(code=True),
            "state": copy.deepcopy(self.fx.state),
        }
        verified = self.fx.call("verify_candidate", request)
        self.assertTrue(verified["ok"], verified)
        self.assertEqual(
            verified["result"],
            {
                "candidate_sha": self.fx.candidate_sha,
                "spec_hash": digest(self.fx.spec),
                "plan_hash": digest(self.fx.plan),
                "formal_ready": True,
                "externally_verified": True,
                "verdict": "eligible",
            },
        )
        accepted = self.record("accept")
        self.assertTrue(accepted["ok"], accepted)
        self.fx.add_evidence("merge_report")
        self.fx.add_evidence("main_ci")
        integrated = self.record("integrate")
        self.assertTrue(integrated["ok"], integrated)
        self.assertEqual(self.fx.state["stage"], "integrated")
        self.assertEqual(self.fx.git("rev-parse", "HEAD"), self.fx.candidate_sha)
        self.assert_error(
            self.fx.call(
                "verify_candidate",
                {
                    "schema_version": 1,
                    "bundle": self.fx.bundle(code=True),
                    "state": self.fx.state,
                },
            ),
            "E_TRANSITION",
        )

    def test_every_forbidden_stage_event_pair(self) -> None:
        allowed = {
            "spec_draft": {"prepare_spec", "block"},
            "spec_ready": {"prepare_checks", "block", "invalidate_documents"},
            "checks_ready": {"authorize", "block", "invalidate_documents"},
            "authorized": {"start", "block", "invalidate_documents"},
            "implementation": {
                "mark_tested",
                "block",
                "invalidate_documents",
                "update_candidate",
            },
            "tested": {"accept", "block", "invalidate_documents", "update_candidate"},
            "accepted": {
                "integrate",
                "block",
                "invalidate_documents",
                "update_candidate",
            },
            "integrated": set(),
        }
        for stage in STAGES:
            with self.subTest(stage=stage):
                fx = RepositoryFixture(self)
                fx.advance_to(stage)
                before = fx.tree_bytes()
                for name in EVENTS:
                    if name in allowed[stage]:
                        continue
                    with self.subTest(stage=stage, event=name):
                        result = fx.call("check_transition", fx.request(name))
                        self.assert_error(result, "E_TRANSITION")
                        self.assertEqual(fx.tree_bytes(), before)

    def test_block_recover_every_nonterminal_stage(self) -> None:
        for stage in STAGES[:-1]:
            with self.subTest(stage=stage):
                fx = RepositoryFixture(self)
                fx.advance_to(stage)
                result = fx.call("record_evidence", fx.request("block", record=True))
                self.assertTrue(result["ok"], result)
                fx.state = copy.deepcopy(result["result"]["state"])
                fx.head_hash = result["result"]["head_hash"]
                self.assertEqual(fx.state["stage"], "blocked")
                self.assertEqual(fx.state["blocked_from"], stage)
                checked = fx.call("check_transition", fx.request("recover"))
                self.assertTrue(checked["ok"], checked)
                self.assertEqual(checked["result"]["next_state"]["stage"], stage)
                self.assertIsNone(checked["result"]["next_state"]["blocked_from"])
                self.assertEqual(
                    checked["result"]["next_state"]["revision"], fx.state["revision"]
                )
                for name in (
                    "prepare_spec",
                    "prepare_checks",
                    "authorize",
                    "start",
                    "mark_tested",
                    "accept",
                    "integrate",
                    "block",
                ):
                    self.assert_error(
                        fx.call("check_transition", fx.request(name)), "E_TRANSITION"
                    )

    def test_document_invalidation_from_every_allowed_source(self) -> None:
        for stage in STAGES[1:-1]:
            with self.subTest(stage=stage):
                fx = RepositoryFixture(self)
                fx.advance_to(stage)
                fx.spec["goal"] = "A deliberately changed document contract"
                fx.plan["spec_hash"] = digest(fx.spec)
                request = fx.request("invalidate_documents")
                result = fx.call("check_transition", request)
                self.assertTrue(result["ok"], result)
                next_state = result["result"]["next_state"]
                self.assertEqual(next_state["stage"], "spec_draft")
                for field in (
                    "document_commit",
                    "spec_hash",
                    "plan_hash",
                    "first_implementation_sha",
                    "candidate_sha",
                ):
                    self.assertIsNone(next_state[field])

    def test_blocked_original_stage_controls_invalidation_and_candidate_events(
        self,
    ) -> None:
        for stage in STAGES[:-1]:
            with self.subTest(stage=stage):
                fx = RepositoryFixture(self)
                fx.advance_to(stage)
                blocked = fx.call("record_evidence", fx.request("block", record=True))
                self.assertTrue(blocked["ok"], blocked)
                fx.state = blocked["result"]["state"]
                fx.head_hash = blocked["result"]["head_hash"]
                if stage not in ("implementation", "tested", "accepted"):
                    self.assert_error(
                        fx.call("check_transition", fx.request("update_candidate")),
                        "E_TRANSITION",
                    )
                fx.spec["goal"] = "Invalidation with an explicit original blocked stage"
                fx.plan["spec_hash"] = digest(fx.spec)
                result = fx.call("check_transition", fx.request("invalidate_documents"))
                if stage == "spec_draft":
                    self.assert_error(result, "E_TRANSITION")
                else:
                    self.assertTrue(result["ok"], result)
                    self.assertEqual(
                        result["result"]["next_state"]["stage"], "spec_draft"
                    )

    def test_candidate_update_from_each_allowed_source_including_blocked(self) -> None:
        for stage in ("implementation", "tested", "accepted"):
            for blocked in (False, True):
                with self.subTest(stage=stage, blocked=blocked):
                    fx = RepositoryFixture(self)
                    fx.advance_to(stage)
                    if blocked:
                        result = fx.call(
                            "record_evidence", fx.request("block", record=True)
                        )
                        self.assertTrue(result["ok"], result)
                        fx.state = result["result"]["state"]
                        fx.head_hash = result["result"]["head_hash"]
                    fx.git("checkout", "-q", "--detach", fx.merge_sha)
                    fx.candidate_sha = fx.merge_sha
                    result = fx.call("check_transition", fx.request("update_candidate"))
                    self.assertTrue(result["ok"], result)
                    self.assertEqual(
                        result["result"]["next_state"]["stage"], "implementation"
                    )
                    self.assertIsNone(result["result"]["next_state"]["blocked_from"])
                    self.assertEqual(
                        result["result"]["next_state"]["candidate_sha"], fx.merge_sha
                    )

    def test_default_cli_cannot_authorize_and_recorded_refusal_is_audited(self) -> None:
        self.fx.advance_to("checks_ready")
        self.fx.add_evidence("spec_review")
        request = self.fx.request("authorize")
        expected = self.fx.call("check_transition", request, provider=None)
        self.assert_error(expected, "E_UNVERIFIED")
        self.assertEqual(self.cli_result("check_transition", request, 1), expected)
        before_revision = self.fx.state["revision"]
        output = self.cli_result(
            "record_evidence", self.fx.request("authorize", record=True), 1
        )
        self.assert_error(output, "E_UNVERIFIED")
        self.assertFalse(output["result"]["transition_allowed"])
        self.assertEqual(output["result"]["state"]["stage"], "checks_ready")
        self.assertEqual(output["result"]["revision"], before_revision + 1)

    def test_closed_transition_state_event_evidence_and_source_forms(self) -> None:
        self.fx.advance_to("checks_ready")
        self.fx.add_evidence("spec_review")
        for path in (
            ("state",),
            ("event",),
            ("bundle", "evidence", 0),
            ("bundle", "evidence", 0, "source"),
        ):
            request = self.fx.request("authorize")
            target: Any = request
            for key in path:
                target = target[key]
            for field in tuple(target):
                with self.subTest(path=path, missing=field):
                    changed = copy.deepcopy(request)
                    node: Any = changed
                    for key in path:
                        node = node[key]
                    del node[field]
                    self.assert_error(
                        self.fx.call("check_transition", changed), "E_SCHEMA"
                    )
            target["verified"] = True
            self.assert_error(self.fx.call("check_transition", request), "E_SCHEMA")

    def test_wrong_actor_and_missing_reason_never_authorize(self) -> None:
        request = self.fx.request("prepare_spec")
        request["event"]["actor"] = "reviewer"
        self.assert_error(self.fx.call("check_transition", request), "E_ROLE")
        request = self.fx.request("block")
        request["event"]["reason"] = None
        self.assert_error(self.fx.call("check_transition", request), "E_SCHEMA")
        self.fx.advance_to("checks_ready")
        request = self.fx.request("authorize")
        request["event"]["reason"] = "not allowed for authorize"
        self.assert_error(self.fx.call("check_transition", request), "E_SCHEMA")

    def test_forged_state_and_snapshot_flags_are_not_trusted(self) -> None:
        request = self.fx.request("prepare_spec")
        request["state"]["revision"] = 1
        self.assert_error(self.fx.call("check_transition", request), "E_STALE")
        for field in ("history_verified", "ancestor", "verified", "provider", "clean"):
            request = self.fx.request("prepare_spec")
            request[field] = True
            self.assert_error(self.fx.call("check_transition", request), "E_SCHEMA")
        self.assertFalse(self.fx.store.exists())

    def test_invalidating_documents_clears_all_approvals_and_bindings(self) -> None:
        self.fx.advance_to("accepted")
        self.fx.spec["goal"] = "Changed accepted contract"
        self.fx.plan["spec_hash"] = digest(self.fx.spec)
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("integrate")), "E_BINDING"
        )
        result = self.record("invalidate_documents")
        self.assertTrue(result["ok"], result)
        state = self.fx.state
        self.assertEqual(state["stage"], "spec_draft")
        for key in (
            "document_commit",
            "spec_hash",
            "plan_hash",
            "first_implementation_sha",
            "candidate_sha",
        ):
            self.assertIsNone(state[key])
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("authorize")),
            "E_TRANSITION",
        )

    def test_update_candidate_invalidates_accepted_result(self) -> None:
        self.fx.advance_to("accepted")
        self.fx.git("checkout", "-q", "--detach", self.fx.merge_sha)
        self.fx.candidate_sha = self.fx.merge_sha
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("integrate")), "E_STALE"
        )
        result = self.record("update_candidate")
        self.assertTrue(result["ok"], result)
        self.assertEqual(self.fx.state["stage"], "implementation")
        self.assertEqual(self.fx.state["candidate_sha"], self.fx.merge_sha)
        request = {
            "schema_version": 1,
            "bundle": self.fx.bundle(code=True),
            "state": self.fx.state,
        }
        self.assertFalse(self.fx.call("verify_candidate", request)["ok"])

    def test_provider_hash_origin_verdict_and_failure_are_checked(self) -> None:
        self.fx.advance_to("checks_ready")
        evidence = self.fx.add_evidence("spec_review")
        evidence_hash = digest(evidence)
        for verdict, origin in (
            ("verified", "local_bytes"),
            ("verified", "github_api"),
            ("unverified", "integrator_record"),
            ("rejected", "integrator_record"),
        ):
            with self.subTest(verdict=verdict, origin=origin):
                self.fx.provider.observations[evidence_hash] = Observation(
                    evidence_hash, verdict, origin
                )
                self.assert_error(
                    self.fx.call("check_transition", self.fx.request("authorize")),
                    "E_UNVERIFIED",
                )
        self.fx.provider.observations[evidence_hash] = Observation(
            "0" * 64, "verified", "integrator_record"
        )
        self.assertFalse(
            self.fx.call("check_transition", self.fx.request("authorize"))["ok"]
        )
        with patch.object(
            self.fx.provider,
            "lookup",
            side_effect=OSError("synthetic provider failure"),
        ):
            self.assert_error(
                self.fx.call("check_transition", self.fx.request("authorize")), "E_ENV"
            )

    def test_provider_exception_does_not_expose_untrusted_message(self) -> None:
        self.fx.advance_to("checks_ready")
        self.fx.add_evidence("spec_review")
        with patch.object(
            self.fx.provider, "lookup", side_effect=OSError("SECRET_SENTINEL_PAYLOAD")
        ):
            result = self.fx.call("check_transition", self.fx.request("authorize"))
        self.assert_error(result, "E_ENV")
        self.assertNotIn("SECRET_SENTINEL_PAYLOAD", json.dumps(result))

    def test_historical_failure_cannot_be_hidden_by_new_id_or_omission(self) -> None:
        self.fx.advance_to("checks_ready")
        failed = self.fx.add_evidence(
            "spec_review", status="fail", identifier="failed-review"
        )
        first = self.record("authorize")
        self.assertFalse(first["ok"], first)
        self.assertEqual(self.fx.state["stage"], "checks_ready")
        self.fx.evidence.remove(failed)
        self.fx.add_evidence("spec_review", identifier="new-pass-id")
        checked = self.fx.call("check_transition", self.fx.request("authorize"))
        self.assert_error(checked, "E_EVIDENCE_CONFLICT")
        attempted = self.record("authorize")
        self.assert_error(attempted, "E_EVIDENCE_CONFLICT")
        contents = b"".join(self.fx.tree_bytes().values())
        self.assertIn(b'"failed-review"', contents)
        self.assertIn(b'"new-pass-id"', contents)

    def test_evidence_id_cannot_be_overwritten_in_later_refusal(self) -> None:
        self.fx.advance_to("authorized")
        item = self.fx.evidence[0]
        original = canonical(item)
        item["status"] = "fail"
        result = self.record("start")
        self.assert_error(result, "E_EVIDENCE_CONFLICT")
        self.fx.evidence[0] = cast(JsonObject, json.loads(original))
        result = self.record("start")
        self.assertTrue(result["ok"], result)
        self.assertEqual(self.fx.state["stage"], "implementation")

    def test_candidate_check_distinguishes_formal_and_external_verification(
        self,
    ) -> None:
        self.fx.advance_to("tested")
        self.fx.add_evidence("code_review")
        self.fx.add_evidence("ci")
        request: JsonObject = {
            "schema_version": 1,
            "bundle": self.fx.bundle(code=True),
            "state": self.fx.state,
        }
        result = self.fx.call("verify_candidate", request, provider=None)
        self.assert_error(result, "E_UNVERIFIED")
        self.assertFalse(result["result"]["externally_verified"])
        self.assertEqual(result["result"]["verdict"], "blocked")
        self.assertEqual(self.cli_result("verify_candidate", request, 1), result)
        request["bundle"]["candidate_sha"] = self.fx.first_sha
        self.assert_error(self.fx.call("verify_candidate", request), "E_STALE")


class IndependentStorageTests(ProcessCase):
    def test_readonly_bootstrap_and_first_write_permissions(self) -> None:
        snapshot = journal.read_journal(self.fx.repo, self.fx.task_id)
        self.assertEqual(snapshot.state, self.fx.initial_state())
        self.assertIsNone(snapshot.head_hash)
        self.assertFalse(self.fx.store.parent.exists())
        result = self.fx.call("check_transition", self.fx.request("prepare_spec"))
        self.assertTrue(result["ok"], result)
        self.assertFalse(self.fx.store.parent.exists())
        previous_umask = os.umask(0)
        try:
            self.fx.advance_to("spec_ready")
        finally:
            os.umask(previous_umask)
        for path in (self.fx.store.parent, self.fx.store, self.fx.store / "entries"):
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o700)
        for path in (self.fx.head, *list((self.fx.store / "entries").iterdir())):
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)
        self.assertFalse((self.fx.store / "lock").exists())

    def test_record_rejects_ready_made_state_or_verdict(self) -> None:
        for field in ("state", "verdict", "transition_allowed", "store_path"):
            request = self.fx.request("prepare_spec", record=True)
            request[field] = True
            self.assert_error(self.fx.call("record_evidence", request), "E_SCHEMA")
        self.assertFalse(self.fx.head.exists())

    def test_stale_compare_and_swap_preserves_exact_head_and_entries(self) -> None:
        request = self.fx.request("prepare_spec", record=True)
        self.fx.advance_to("spec_ready")
        before = self.fx.tree_bytes()
        self.assert_error(self.fx.call("record_evidence", request), "E_CONFLICT")
        self.assertEqual(self.fx.tree_bytes(), before)
        request = self.fx.request("prepare_checks", record=True)
        request["expected_head_hash"] = "0" * 64
        self.assert_error(self.fx.call("record_evidence", request), "E_CONFLICT")
        self.assertEqual(self.fx.tree_bytes(), before)

    def test_hash_chain_and_recorded_refusal_are_independently_readable(self) -> None:
        self.fx.advance_to("spec_ready")
        result = self.record("prepare_spec")
        self.assert_error(result, "E_TRANSITION")
        head = json.loads(self.fx.head.read_bytes())
        self.assertEqual(head["revision"], 2)
        newest_bytes = (self.fx.store / "entries" / head["entry_file"]).read_bytes()
        newest = json.loads(newest_bytes)
        self.assertEqual(bytes_digest(newest_bytes), head["entry_hash"])
        self.assertEqual(newest_bytes, canonical(newest))
        self.assertFalse(newest["transition_allowed"])
        self.assertEqual(newest["before_state"]["stage"], "spec_ready")
        self.assertEqual(newest["after_state"]["stage"], "spec_ready")
        previous_hash = newest["previous_head_hash"]
        previous_path = self.fx.store / "entries" / f"0000000001-{previous_hash}.json"
        self.assertEqual(bytes_digest(previous_path.read_bytes()), previous_hash)
        self.assertEqual(journal.read_journal(self.fx.repo, 32).state, self.fx.state)

    def test_every_pre_replace_checkpoint_preserves_head(self) -> None:
        self.fx.advance_to("spec_ready")
        old_head = self.fx.head.read_bytes()
        original = journal._checkpoint
        for point in (
            "after_lock",
            "before_entry_publish",
            "after_entry_publish",
            "before_head_replace",
        ):
            with self.subTest(point=point):

                def fault(name: str, selected: str = point) -> None:
                    original(name)
                    if name == selected:
                        raise OSError("synthetic pre-replace failure")

                with patch.object(journal, "_checkpoint", side_effect=fault):
                    result = self.fx.call(
                        "record_evidence",
                        self.fx.request("prepare_checks", record=True),
                    )
                self.assert_error(result, "E_ENV")
                self.assertEqual(self.fx.head.read_bytes(), old_head)
                self.assertFalse((self.fx.store / "lock").exists())
                snapshot = journal.read_journal(self.fx.repo, 32)
                self.assertEqual(snapshot.state, self.fx.state)
        # The same immutable orphan can be reused after a safe failed publication.
        self.fx.advance_one("checks_ready")
        self.assertEqual(len(list((self.fx.store / "entries").glob("*.json"))), 2)

    def test_first_entry_orphan_never_becomes_accepted_by_reading(self) -> None:
        original = journal._checkpoint
        request = self.fx.request("prepare_spec", record=True)

        def fault(name: str) -> None:
            original(name)
            if name == "after_entry_publish":
                raise OSError("first entry durable, HEAD absent")

        with patch.object(journal, "_checkpoint", side_effect=fault):
            result = self.fx.call("record_evidence", request)
        self.assert_error(result, "E_ENV")
        self.assertFalse(self.fx.head.exists())
        snapshot = journal.read_journal(self.fx.repo, 32)
        self.assertEqual(snapshot.state, self.fx.initial_state())
        self.assertIsNone(snapshot.head_hash)
        self.assertEqual(len(list((self.fx.store / "entries").glob("*.json"))), 1)
        changed = copy.deepcopy(request)
        changed["bundle"]["spec"]["goal"] = "Different orphan publication"
        self.assert_error(self.fx.call("record_evidence", changed), "E_CONFLICT")
        result = self.fx.call("record_evidence", request)
        self.assertTrue(result["ok"], result)
        self.assertEqual(result["result"]["state"]["stage"], "spec_ready")

    def test_unknown_post_replace_preserves_lock_and_requires_readonly_reconciliation(
        self,
    ) -> None:
        for point in ("after_head_replace", "before_directory_fsync"):
            with self.subTest(point=point):
                fx = RepositoryFixture(self)
                original = journal._checkpoint

                def fault(name: str, selected: str = point) -> None:
                    original(name)
                    if name == selected:
                        raise OSError("synthetic post-replace failure")

                with patch.object(journal, "_checkpoint", side_effect=fault):
                    result = fx.call(
                        "record_evidence", fx.request("prepare_spec", record=True)
                    )
                self.assert_error(result, "E_OUTCOME_UNKNOWN")
                self.assertTrue(result["result"]["reconciliation_required"])
                self.assertEqual(result["result"]["expected_revision"], 0)
                self.assertTrue((fx.store / "lock").is_file())
                snapshot = journal.read_journal(fx.repo, fx.task_id)
                self.assertEqual(snapshot.state["stage"], "spec_ready")
                self.assertEqual(snapshot.head_hash, result["result"]["attempt_hash"])
                self.assertTrue(snapshot.lock_present)
                self.assert_error(
                    fx.call("record_evidence", fx.request("prepare_spec", record=True)),
                    "E_CONFLICT",
                )

    def test_before_unlock_failure_is_known_durable_commit_not_unknown(self) -> None:
        original = journal._checkpoint

        def fault(name: str) -> None:
            original(name)
            if name == "before_unlock":
                raise OSError("durable commit, cleanup failed")

        with patch.object(journal, "_checkpoint", side_effect=fault):
            result = self.fx.call(
                "record_evidence", self.fx.request("prepare_spec", record=True)
            )
        self.assert_error(result, "E_ENV")
        self.assertNotIn("E_OUTCOME_UNKNOWN", error_codes(result))
        self.assertTrue(result["result"]["cleanup_required"])
        self.assertEqual(result["result"]["revision"], 1)
        self.assertEqual(result["result"]["state"]["stage"], "spec_ready")
        snapshot = journal.read_journal(self.fx.repo, 32)
        self.assertTrue(snapshot.lock_present)
        self.assertEqual(snapshot.head_hash, result["result"]["head_hash"])
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("prepare_spec")),
            "E_CONFLICT",
        )

    def test_actual_replace_and_link_failures_preserve_previous_head(self) -> None:
        self.fx.advance_to("spec_ready")
        before = self.fx.head.read_bytes()
        for function in ("link", "replace"):
            with self.subTest(function=function):
                with patch(
                    f"os.{function}",
                    side_effect=OSError("synthetic actual syscall failure"),
                ):
                    result = self.fx.call(
                        "record_evidence",
                        self.fx.request("prepare_checks", record=True),
                    )
                self.assert_error(result, "E_ENV")
                self.assertEqual(self.fx.head.read_bytes(), before)
                self.assertFalse((self.fx.store / "lock").exists())

    def test_actual_open_and_fsync_failures_do_not_publish_first_head(self) -> None:
        original_open = os.open

        def failing_open(path: Any, flags: int, *args: Any, **kwargs: Any) -> int:
            if os.path.basename(os.fsdecode(path)) == "lock":
                raise OSError("synthetic lock open failure")
            return original_open(path, flags, *args, **kwargs)

        with patch("os.open", side_effect=failing_open):
            result = self.fx.call(
                "record_evidence", self.fx.request("prepare_spec", record=True)
            )
        self.assert_error(result, "E_ENV")
        self.assertFalse(self.fx.head.exists())
        with patch("os.fsync", side_effect=OSError("synthetic actual fsync failure")):
            result = self.fx.call(
                "record_evidence", self.fx.request("prepare_spec", record=True)
            )
        self.assert_error(result, "E_ENV")
        self.assertFalse(self.fx.head.exists())

    def test_concurrent_writer_cannot_remove_or_overwrite_owner_lock(self) -> None:
        acquired = threading.Event()
        release = threading.Event()
        responses: list[JsonObject] = []
        failures: list[BaseException] = []
        original = journal._checkpoint
        owner_ident: list[int] = []

        def checkpoint(name: str) -> None:
            original(name)
            if name == "after_lock" and threading.get_ident() == owner_ident[0]:
                acquired.set()
                if not release.wait(15):
                    raise TimeoutError("test synchronization timed out")

        request = self.fx.request("prepare_spec", record=True)

        def first_writer() -> None:
            owner_ident.append(threading.get_ident())
            try:
                responses.append(self.fx.call("record_evidence", request))
            except BaseException as exc:
                failures.append(exc)

        with patch.object(journal, "_checkpoint", side_effect=checkpoint):
            thread = threading.Thread(target=first_writer, daemon=True)
            thread.start()
            try:
                self.assertTrue(
                    acquired.wait(15), "writer never reached the specified checkpoint"
                )
                contender = self.fx.call("record_evidence", request)
                self.assert_error(contender, "E_CONFLICT")
                self.assertTrue((self.fx.store / "lock").exists())
            finally:
                release.set()
                thread.join(15)
        self.assertFalse(thread.is_alive())
        self.assertEqual(failures, [])
        self.assertEqual(len(responses), 1)
        self.assertTrue(responses[0]["ok"], responses)
        self.assertEqual(len(list((self.fx.store / "entries").glob("*.json"))), 1)

    def test_corrupted_entry_and_missing_head_history_are_not_reset(self) -> None:
        self.fx.advance_to("checks_ready")
        before = self.fx.tree_bytes()
        entry = sorted((self.fx.store / "entries").glob("*.json"))[0]
        entry.write_bytes(entry.read_bytes() + b" ")
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("authorize")), "E_CORRUPT"
        )
        for name, value in before.items():
            (self.fx.store / name).write_bytes(value)
        self.fx.head.unlink()
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("authorize")), "E_CORRUPT"
        )
        self.assertFalse(self.fx.head.exists())
        self.assertEqual(len(list((self.fx.store / "entries").glob("*.json"))), 2)

    def test_oversized_entry_is_rejected_before_hash_or_json_parsing(self) -> None:
        self.fx.advance_to("spec_ready")
        entry = next((self.fx.store / "entries").glob("*.json"))
        with entry.open("r+b") as stream:
            stream.truncate(4_194_305)
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("prepare_checks")),
            "E_STORAGE_LIMIT",
        )

    def test_symlink_store_task_entry_and_lock_fail_closed(self) -> None:
        outside = self.fx.base / "outside"
        outside.mkdir()
        root = self.fx.repo / ".git" / "process-tools"
        root.symlink_to(outside, target_is_directory=True)
        result = self.fx.call(
            "record_evidence", self.fx.request("prepare_spec", record=True)
        )
        self.assert_error(result, "E_PATH")
        self.assertEqual(list(outside.iterdir()), [])
        root.unlink()
        self.fx.advance_to("spec_ready")
        lock = self.fx.store / "lock"
        lock.symlink_to(outside / "foreign")
        self.assert_error(
            self.fx.call(
                "record_evidence", self.fx.request("prepare_checks", record=True)
            ),
            "E_PATH",
        )
        self.assertFalse((outside / "foreign").exists())

    def test_256_entry_boundary_preserves_old_journal_on_limit(self) -> None:
        self.fx.advance_to("spec_ready")
        for _ in range(255):
            result = self.record("prepare_spec")
            self.assert_error(result, "E_TRANSITION")
        self.assertEqual(self.fx.state["revision"], 256)
        before = self.fx.tree_bytes()
        result = self.fx.call(
            "record_evidence", self.fx.request("prepare_spec", record=True)
        )
        self.assert_error(result, "E_STORAGE_LIMIT")
        self.assertEqual(self.fx.tree_bytes(), before)

    def test_store_directory_swap_cannot_write_into_external_target(self) -> None:
        self.fx.advance_to("spec_ready")
        outside = self.fx.base / "outside-race"
        outside.mkdir()
        retained = self.fx.store.parent / "retained-task"
        original = journal._checkpoint
        swapped = False

        def swap(name: str) -> None:
            nonlocal swapped
            original(name)
            if name == "after_lock" and not swapped:
                self.fx.store.rename(retained)
                self.fx.store.symlink_to(outside, target_is_directory=True)
                swapped = True

        with patch.object(journal, "_checkpoint", side_effect=swap):
            result = self.fx.call(
                "record_evidence", self.fx.request("prepare_checks", record=True)
            )
        self.assertTrue(swapped)
        self.assertEqual(list(outside.iterdir()), [])
        if result["ok"]:
            # A pinned directory fd may safely finish in the original directory.
            self.assertTrue((retained / "HEAD.json").is_file())
        else:
            self.assertTrue(
                error_codes(result).intersection(
                    {"E_PATH", "E_ENV", "E_OUTCOME_UNKNOWN"}
                ),
                result,
            )

    def test_unknown_files_and_unowned_temporary_files_are_corruption(self) -> None:
        self.fx.store.mkdir(parents=True)
        unknown = self.fx.store / "unexpected"
        unknown.write_text("not a known journal entry")
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("prepare_spec")),
            "E_CORRUPT",
        )
        unknown.unlink()
        temp = self.fx.store / (".head-" + "0" * 64 + ".tmp")
        temp.write_bytes(b"orphan temporary data without owner lock")
        self.assert_error(
            self.fx.call("check_transition", self.fx.request("prepare_spec")),
            "E_CORRUPT",
        )


if __name__ == "__main__":
    unittest.main()
