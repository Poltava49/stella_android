"""Independent accepted-contract limits; only disposable repositories are used."""

from __future__ import annotations

import copy
import json
import os
import selectors
import shutil
import subprocess
import time
import unittest
from types import SimpleNamespace
from typing import Any, cast
from unittest.mock import patch

from test_process_fixtures import RepositoryFixture, bytes_digest, canonical, digest
from tools.process import validate_spec
from tools.process import store
from tools.process.common import Budget, Failure
from tools.process.git import Git

JsonObject = dict[str, Any]


def codes(result: JsonObject) -> set[str]:
    return {str(error["code"]) for error in result["errors"]}


class FakeProcess:
    def __init__(self) -> None:
        self.stdout = SimpleNamespace(fileno=lambda: 17)
        self.killed = False
        self.waits: list[float | None] = []

    def __enter__(self) -> FakeProcess:
        return self

    def __exit__(self, *args: object) -> None:
        return None

    def kill(self) -> None:
        self.killed = True

    def wait(self, timeout: float | None = None) -> int:
        self.waits.append(timeout)
        return 0


class FakeSelector:
    def __init__(self) -> None:
        self.active = False
        self.timeouts: list[float] = []
        self.file: object = None

    def __enter__(self) -> FakeSelector:
        return self

    def __exit__(self, *args: object) -> None:
        return None

    def register(self, file: object, events: int) -> None:
        self.file = file
        self.active = True

    def unregister(self, file: object) -> None:
        self.active = False

    def get_map(self) -> dict[int, object]:
        return {17: self.file} if self.active else {}

    def select(self, timeout: float) -> list[tuple[Any, object]]:
        self.timeouts.append(timeout)
        return [(SimpleNamespace(fd=17, fileobj=self.file), None)]


class CoreBoundaryTests(unittest.TestCase):
    def setUp(self) -> None:
        self.fx = RepositoryFixture(self)

    def assert_code(self, result: JsonObject, expected: str) -> None:
        self.assertFalse(result["ok"], result)
        self.assertIn(expected, codes(result), result)

    def test_git_stdout_exact_two_mebibytes_boundary(self) -> None:
        for size in (2_097_151, 2_097_152, 2_097_153):
            with self.subTest(size=size):
                git = Git(self.fx.repo)
                process, selector = FakeProcess(), FakeSelector()
                remaining = [size]

                def read_chunk(fd: int, maximum: int) -> bytes:
                    length = min(maximum, remaining[0])
                    remaining[0] -= length
                    return b"x" * length

                with (
                    patch.object(subprocess, "Popen", return_value=process),
                    patch.object(selectors, "DefaultSelector", return_value=selector),
                    patch.object(os, "set_blocking"),
                    patch.object(os, "read", side_effect=read_chunk),
                ):
                    if size <= 2_097_152:
                        self.assertEqual(len(git.run(["rev-parse", "HEAD"])), size)
                        self.assertFalse(process.killed)
                    else:
                        with self.assertRaises(Failure) as raised:
                            git.run(["rev-parse", "HEAD"])
                        self.assertEqual(raised.exception.code, "E_ENV")
                        self.assertTrue(process.killed)

    def test_git_call_63_64_succeed_and_65_never_launches(self) -> None:
        git = Git(self.fx.repo)
        git.budget.git_calls = 62
        for expected in (63, 64):
            self.assertEqual(
                git.run(["rev-parse", "HEAD"]).decode().strip(), self.fx.candidate_sha
            )
            self.assertEqual(git.budget.git_calls, expected)
        with patch.object(subprocess, "Popen") as launch:
            with self.assertRaises(Failure) as raised:
                git.run(["rev-parse", "HEAD"])
        self.assertEqual(raised.exception.code, "E_ENV")
        launch.assert_not_called()

    def test_git_call_timeout_five_seconds_without_sleep(self) -> None:
        git = Git(self.fx.repo)
        process, selector = FakeProcess(), FakeSelector()
        # Before budget check, per-call deadline, first select, then deadline expiry.
        moments = iter((0.0, 0.0, 0.0, 5.001))
        git.budget.deadline = 30.0
        with (
            patch.object(time, "monotonic", side_effect=lambda: next(moments)),
            patch.object(subprocess, "Popen", return_value=process),
            patch.object(selectors, "DefaultSelector", return_value=selector),
            patch.object(os, "set_blocking"),
            patch.object(os, "read", return_value=b"first chunk"),
        ):
            with self.assertRaises(Failure) as raised:
                git.run(["rev-parse", "HEAD"])
        self.assertEqual(raised.exception.code, "E_ENV")
        self.assertTrue(process.killed)
        self.assertEqual(selector.timeouts, [5.0])

    def test_remaining_global_deadline_clamps_git_call_and_kills(self) -> None:
        git = Git(self.fx.repo)
        git.budget.deadline = 30.0
        process, selector = FakeProcess(), FakeSelector()
        moments = iter((29.75, 29.75, 29.75, 30.001))
        with (
            patch.object(time, "monotonic", side_effect=lambda: next(moments)),
            patch.object(subprocess, "Popen", return_value=process),
            patch.object(selectors, "DefaultSelector", return_value=selector),
            patch.object(os, "set_blocking"),
            patch.object(os, "read", return_value=b"first chunk"),
        ):
            with self.assertRaises(Failure) as raised:
                git.run(["rev-parse", "HEAD"])
        self.assertEqual(raised.exception.code, "E_ENV")
        self.assertEqual(selector.timeouts, [0.25])
        self.assertTrue(process.killed)

    def test_expired_global_budget_prevents_subprocess(self) -> None:
        budget = Budget()
        budget.deadline = 30.0
        with (
            patch.object(time, "monotonic", return_value=30.001),
            patch.object(subprocess, "Popen") as launch,
        ):
            with self.assertRaises(Failure) as raised:
                Git(self.fx.repo, budget)
        self.assertEqual(raised.exception.code, "E_ENV")
        launch.assert_not_called()

    def test_unavailable_git_returns_environment_error_without_launch(self) -> None:
        with (
            patch.object(shutil, "which", return_value=None),
            patch.object(subprocess, "Popen") as launch,
        ):
            response = self.fx.call("validate_spec", self.fx.validation())
        self.assert_code(response, "E_ENV")
        launch.assert_not_called()

    def test_shallow_history_cannot_confirm_missing_document_ancestor(self) -> None:
        clone = self.fx.base / "shallow"
        # --depth is effective for file:// transport, unlike a direct local path.
        self.fx.git(
            "clone", "--quiet", "--depth", "1", self.fx.repo.as_uri(), str(clone)
        )
        shallow = (clone / ".git" / "shallow").read_text().strip()
        self.assertEqual(shallow, self.fx.candidate_sha)
        result = validate_spec(self.fx.validation(), repo=clone)
        self.assert_code(cast(JsonObject, result), "E_ENV")
        with self.assertRaises(Failure) as raised:
            Git(clone).ancestor(
                self.fx.document_commit, self.fx.candidate_sha, strict=True
            )
        self.assertEqual(raised.exception.code, "E_ENV")
        self.assertTrue((clone / ".git" / "shallow").exists())

    def test_document_exact_one_mebibyte_boundary(self) -> None:
        for size in (1_048_575, 1_048_576, 1_048_577):
            with self.subTest(size=size):
                raw = b"x" * size
                (self.fx.repo / "spec.md").write_bytes(raw)
                self.fx.git("add", "--", "spec.md")
                sha = self.fx.commit("document byte boundary")
                request = self.fx.validation()
                request["bundle"]["document_commit"] = sha
                request["bundle"]["spec"]["document"]["sha256"] = bytes_digest(raw)
                response = self.fx.call("validate_spec", request)
                if size <= 1_048_576:
                    self.assertTrue(response["ok"], response)
                else:
                    self.assert_code(response, "E_LIMIT")

    def test_local_artifact_exact_one_mebibyte_boundary(self) -> None:
        self.fx.advance_to("checks_ready")
        root = self.fx.repo / ".git" / "process-artifacts"
        root.mkdir()
        artifact = root / "bytes.bin"
        self.fx.add_evidence("ci")
        for size in (1_048_575, 1_048_576, 1_048_577):
            with self.subTest(size=size):
                raw = b"x" * size
                artifact.write_bytes(raw)
                self.fx.evidence[0]["source"] = {
                    "kind": "local_artifact",
                    "reference": "bytes.bin",
                    "sha256": bytes_digest(raw),
                }
                response = self.fx.call("check_transition", self.fx.request("block"))
                if size <= 1_048_576:
                    self.assertTrue(response["ok"], response)
                else:
                    self.assert_code(response, "E_LIMIT")

    def test_historical_registry_511_512_and_rejects_513_before_publish(self) -> None:
        self.fx.advance_to("checks_ready")
        created = 0
        for batch in (64, 64, 64, 64, 64, 64, 64, 63, 1):
            self.fx.evidence.clear()
            for _ in range(batch):
                self.fx.add_evidence("ci", identifier=f"historical-{created}")
                created += 1
            name = "block" if self.fx.state["stage"] == "checks_ready" else "recover"
            response = self.fx.call(
                "record_evidence", self.fx.request(name, record=True)
            )
            self.assertTrue(response["ok"], response)
            self.fx.state = copy.deepcopy(response["result"]["state"])
            self.fx.head_hash = response["result"]["head_hash"]
            if created in (511, 512):
                snapshot = store.read_journal(self.fx.repo, self.fx.task_id)
                self.assertEqual(len(snapshot.registry), created)
        self.fx.evidence.clear()
        self.fx.add_evidence("ci", identifier="historical-512")
        before = self.fx.tree_bytes()
        name = "block" if self.fx.state["stage"] == "checks_ready" else "recover"
        request = self.fx.request(name, record=True)
        response = self.fx.call("record_evidence", request)
        self.assert_code(response, "E_STORAGE_LIMIT")
        self.assertEqual(self.fx.tree_bytes(), before)
        # Independent valid canonical chain construction tests the read-side cap,
        # even though a correct writer cannot publish this 513th evidence ID.
        after = copy.deepcopy(self.fx.state)
        after.update(
            stage="checks_ready", blocked_from=None, revision=after["revision"] + 1
        )
        entry = {
            "schema_version": 1,
            "task_id": self.fx.task_id,
            "revision": after["revision"],
            "previous_head_hash": self.fx.head_hash,
            "request": request,
            "before_state": self.fx.state,
            "after_state": after,
            "transition_allowed": True,
            "errors": [],
        }
        raw = canonical(entry)
        hashed = bytes_digest(raw)
        filename = f"{after['revision']:010d}-{hashed}.json"
        (self.fx.store / "entries" / filename).write_bytes(raw)
        self.fx.head.write_bytes(
            canonical(
                {
                    "schema_version": 1,
                    "task_id": self.fx.task_id,
                    "revision": after["revision"],
                    "entry_hash": hashed,
                    "entry_file": filename,
                }
            )
        )
        with self.assertRaises(Failure) as raised:
            store.read_journal(self.fx.repo, self.fx.task_id)
        self.assertEqual(raised.exception.code, "E_STORAGE_LIMIT")

    def test_physical_immutable_total_at_64mebibytes_is_not_oversize(self) -> None:
        self.fx.advance_to("spec_ready")
        entries = self.fx.store / "entries"
        for path in entries.iterdir():
            path.unlink()
        self.fx.head.unlink()
        # Sparse regular files keep this resource test small on disk. They are
        # deliberately not a valid chain: below/at the byte cap gives E_CORRUPT.
        for index in range(16):
            path = entries / f"{index + 1:010d}-{'a' * 63}{index:x}.json"
            with path.open("wb") as stream:
                stream.truncate(4_194_304 - (1 if index == 15 else 0))
        for total, expected in (
            (67_108_863, "E_CORRUPT"),
            (67_108_864, "E_CORRUPT"),
            (67_108_865, "E_STORAGE_LIMIT"),
        ):
            with self.subTest(total=total):
                last = entries / f"{16:010d}-{'a' * 63}f.json"
                if total <= 67_108_864:
                    with last.open("r+b") as stream:
                        stream.truncate(total - 15 * 4_194_304)
                else:
                    (entries / f"{17:010d}-{'b' * 64}.json").write_bytes(b"x")
                with self.assertRaises(Failure) as raised:
                    store.read_journal(self.fx.repo, self.fx.task_id)
                self.assertEqual(raised.exception.code, expected)

    def test_schema_string_collection_integer_and_evidence_boundaries(self) -> None:
        for field in ("scope", "exclusions", "risks"):
            for count in (31, 32, 33):
                request = self.fx.validation()
                request["bundle"]["spec"][field] = [f"item-{i}" for i in range(count)]
                result = self.fx.call("validate_spec", request)
                if count <= 32:
                    self.assertTrue(result["ok"], (field, count, result))
                else:
                    self.assert_code(result, "E_LIMIT")
        for length in (511, 512, 513):
            request = self.fx.validation()
            request["bundle"]["spec"]["scope"] = ["я" * length]
            result = self.fx.call("validate_spec", request)
            if length <= 512:
                self.assertTrue(result["ok"], result)
            else:
                self.assert_code(result, "E_LIMIT")
        for task in (1, 999998, 999999, 1000000):
            request = self.fx.validation()
            request["bundle"]["task_id"] = task
            result = self.fx.call("validate_spec", request)
            if task <= 999999:
                self.assertTrue(result["ok"], result)
            else:
                self.assert_code(result, "E_LIMIT")
        self.fx.advance_to("checks_ready")
        for count in (63, 64, 65):
            self.fx.evidence.clear()
            for i in range(count):
                self.fx.add_evidence("ci", identifier=f"observation-{i}")
            response = self.fx.call("check_transition", self.fx.request("block"))
            if count <= 64:
                self.assertTrue(response["ok"], response)
            else:
                self.assert_code(response, "E_LIMIT")

    def test_json_depth_and_node_boundary_classification_before_git(self) -> None:
        for depth in (15, 16, 17):
            value: Any = 0
            for _ in range(depth):
                value = [value]
            # json_tree counts container nesting including the outermost list;
            # schema-invalid boundary values must reach E_SCHEMA, not E_LIMIT.
            result = validate_spec(value, repo=self.fx.repo)
            self.assert_code(
                cast(JsonObject, result), "E_SCHEMA" if depth <= 16 else "E_LIMIT"
            )
        for nodes in (19999, 20000, 20001):
            raw: dict[str, object] = {"unused": [0] * (nodes - 2)}
            with patch.object(subprocess, "Popen") as launch:
                result = validate_spec(raw, repo=self.fx.repo)
            self.assert_code(
                cast(JsonObject, result), "E_SCHEMA" if nodes <= 20000 else "E_LIMIT"
            )
            launch.assert_not_called()

    def test_api_cli_same_context_for_transition_and_candidate(self) -> None:
        request = self.fx.request("prepare_spec")
        expected = self.fx.call("check_transition", request, provider=None)
        actual = self.fx.cli("check_transition", request)
        self.assertEqual(actual.returncode, 0)
        self.assertEqual(json.loads(actual.stdout), expected)
        self.fx.advance_to("tested")
        self.fx.add_evidence("code_review")
        self.fx.add_evidence("ci")
        candidate = {
            "schema_version": 1,
            "bundle": self.fx.bundle(code=True),
            "state": copy.deepcopy(self.fx.state),
        }
        expected = self.fx.call("verify_candidate", candidate, provider=None)
        actual = self.fx.cli("verify_candidate", candidate)
        self.assertEqual(actual.returncode, 1)
        self.assertEqual(json.loads(actual.stdout), expected)
        self.assertIn("E_UNVERIFIED", codes(expected))

    def test_128_required_ac_report_and_127_128_129_ac_limits(self) -> None:
        for count in (127, 128, 129):
            request = self.fx.validation()
            request["bundle"]["spec"]["ac"] = [
                {
                    "id": f"AC-{i:03}",
                    "statement": f"Required {i}",
                    "required": True,
                    "kind": "automated",
                }
                for i in range(count)
            ]
            response = self.fx.call("validate_spec", request)
            if count <= 128:
                self.assertTrue(response["ok"], response)
            else:
                self.assert_code(response, "E_LIMIT")
        self.fx.spec["ac"] = request["bundle"]["spec"]["ac"][:128]
        self.fx.plan["spec_hash"] = digest(self.fx.spec)
        for count in (511, 512, 513):
            self.fx.plan["cases"] = [
                {
                    "id": f"CASE-{i:03}",
                    "ac_id": f"AC-{i % 128:03}",
                    "scenario": "Required input",
                    "expected": "Explicit success",
                    "evidence": "Synthetic result",
                    "method": "automated",
                    "command_id": "process_check",
                }
                for i in range(count)
            ]
            response = self.fx.call("validate_test_plan", self.fx.validation(plan=True))
            if count <= 512:
                self.assertTrue(response["ok"], response)
            else:
                self.assert_code(response, "E_LIMIT")
        self.fx.plan["cases"] = self.fx.plan["cases"][:128]
        self.fx.advance_to("implementation")
        item = self.fx.add_evidence("test_report")
        item["ac_ids"] = [f"AC-{i:03}" for i in range(128)]
        self.fx.provider.register(item)
        self.assertTrue(
            self.fx.call("check_transition", self.fx.request("mark_tested"))["ok"]
        )
        item["ac_ids"].pop()
        self.assert_code(
            self.fx.call("check_transition", self.fx.request("mark_tested")),
            "E_EVIDENCE",
        )
        item["ac_ids"] = [f"AC-{i:03}" for i in range(129)]
        self.assert_code(
            self.fx.call("check_transition", self.fx.request("mark_tested")), "E_LIMIT"
        )

    def test_id_path_hash_and_plan_version_exact_bounds(self) -> None:
        for size in (63, 64, 65):
            request = self.fx.validation()
            request["bundle"]["spec"]["roles"]["technical_writer"] = "w" * size
            result = self.fx.call("validate_spec", request)
            if size <= 64:
                self.assertTrue(result["ok"], result)
            else:
                self.assert_code(result, "E_SCHEMA")
        for field, values in (("document_commit", ("a" * 39, "a" * 41, "A" * 40)),):
            for value in values:
                request = self.fx.validation()
                request["bundle"][field] = value
                self.assert_code(self.fx.call("validate_spec", request), "E_SCHEMA")
        for size in (63, 65):
            request = self.fx.validation()
            request["bundle"]["spec"]["document"]["sha256"] = "a" * size
            self.assert_code(self.fx.call("validate_spec", request), "E_SCHEMA")
        for version in (998, 999, 1000):
            request = self.fx.validation(plan=True)
            request["bundle"]["plan"]["version"] = version
            result = self.fx.call("validate_test_plan", request)
            if version <= 999:
                self.assertTrue(result["ok"], result)
            else:
                self.assert_code(result, "E_LIMIT")

    def test_valid_single_component_document_paths_239_and_240(self) -> None:
        for size in (239, 240):
            with self.subTest(path_length=size):
                filename = "s" * size
                (self.fx.repo / filename).write_bytes(self.fx.spec_bytes)
                self.fx.git("add", "--", filename)
                sha = self.fx.commit("path boundary")
                request = self.fx.validation()
                request["bundle"]["document_commit"] = sha
                request["bundle"]["spec"]["document"]["path"] = filename
                result = self.fx.call("validate_spec", request)
                self.assertTrue(result["ok"], result)

    def test_entry_size_below_at_above_four_mebibytes(self) -> None:
        self.fx.advance_to("spec_ready")
        entry = next((self.fx.store / "entries").glob("*.json"))
        for size in (4_194_303, 4_194_304, 4_194_305):
            with entry.open("wb") as stream:
                stream.truncate(size)
            with self.assertRaises(Failure) as raised:
                store.read_journal(self.fx.repo, self.fx.task_id)
            self.assertEqual(
                raised.exception.code,
                "E_CORRUPT" if size <= 4_194_304 else "E_STORAGE_LIMIT",
            )

    def test_inaccessible_and_non_directory_store_are_environment_errors(self) -> None:
        root = self.fx.repo / ".git" / "process-tools"
        root.mkdir()
        original_open = os.open

        def inaccessible(path: Any, flags: int, *args: Any, **kwargs: Any) -> int:
            if path == "process-tools" and kwargs.get("dir_fd") is not None:
                raise PermissionError("Synthetic denied directory")
            return original_open(path, flags, *args, **kwargs)

        with patch.object(os, "open", side_effect=inaccessible):
            with self.assertRaises(Failure) as raised:
                store.read_journal(self.fx.repo, self.fx.task_id)
        self.assertEqual(raised.exception.code, "E_ENV")
        root.rmdir()
        root.write_bytes(b"not a directory")
        with self.assertRaises(Failure) as raised:
            store.read_journal(self.fx.repo, self.fx.task_id)
        self.assertEqual(raised.exception.code, "E_ENV")

    def test_git_ancestry_exit_one_is_distinct_from_other_failure(self) -> None:
        for status in (0, 1, 2):
            git = Git(self.fx.repo)
            process, selector = FakeProcess(), FakeSelector()
            with (
                patch.object(subprocess, "Popen", return_value=process),
                patch.object(process, "wait", return_value=status),
                patch.object(selectors, "DefaultSelector", return_value=selector),
                patch.object(os, "set_blocking"),
                patch.object(os, "read", return_value=b""),
            ):
                if status < 2:
                    self.assertEqual(
                        git.run(
                            [
                                "merge-base",
                                "--is-ancestor",
                                self.fx.document_commit,
                                self.fx.candidate_sha,
                            ],
                            allow_one=True,
                        ),
                        b"" if status == 0 else b"false",
                    )
                else:
                    with self.assertRaises(Failure) as raised:
                        git.run(
                            [
                                "merge-base",
                                "--is-ancestor",
                                self.fx.document_commit,
                                self.fx.candidate_sha,
                            ],
                            allow_one=True,
                        )
                    self.assertEqual(raised.exception.code, "E_ENV")

    def test_submodule_blob_is_rejected_and_executable_blob_is_supported(self) -> None:
        self.fx.git(
            "update-index",
            "--add",
            "--cacheinfo",
            f"160000,{self.fx.document_commit},gitlink",
        )
        commit = self.fx.commit("synthetic gitlink")
        request = self.fx.validation()
        request["bundle"]["document_commit"] = commit
        request["bundle"]["spec"]["document"]["path"] = "gitlink"
        self.assert_code(self.fx.call("validate_spec", request), "E_DOCUMENT")
        self.fx.git("update-index", "--chmod=+x", "spec.md")
        commit = self.fx.commit("executable document")
        request = self.fx.validation()
        request["bundle"]["document_commit"] = commit
        self.assertTrue(self.fx.call("validate_spec", request)["ok"])

    def test_actual_lock_unlink_failure_preserves_durable_outcome(self) -> None:
        self.fx.advance_to("checks_ready")
        before_revision = self.fx.state["revision"]
        original_unlink = os.unlink

        def fail_unlock(path: Any, *args: Any, **kwargs: Any) -> None:
            if path == "lock" and kwargs.get("dir_fd") is not None:
                raise OSError("Synthetic lock unlink failure")
            original_unlink(path, *args, **kwargs)

        with patch.object(os, "unlink", side_effect=fail_unlock):
            response = self.fx.call(
                "record_evidence", self.fx.request("block", record=True)
            )
        self.assert_code(response, "E_ENV")
        result = response["result"]
        self.assertEqual(result["revision"], before_revision + 1)
        self.assertTrue(result["transition_allowed"])
        self.assertTrue(result["cleanup_required"])
        self.assertEqual(result["state"]["stage"], "blocked")
        self.assertTrue((self.fx.store / "lock").exists())
        actual = store.read_journal(self.fx.repo, self.fx.task_id)
        self.assertEqual(actual.head_hash, result["head_hash"])
        self.assertEqual(actual.state, result["state"])

    def test_physical_read_budget_counts_repeated_bytes_and_excludes_head(self) -> None:
        from tools.process import files

        directory = self.fx.base / "read-budget"
        directory.mkdir()
        (directory / "bytes").write_bytes(b"abc")
        fd = os.open(directory, os.O_RDONLY | os.O_DIRECTORY)
        budget = Budget()
        try:
            self.assertEqual(files.read_file(fd, "bytes", 4_194_304, budget), b"abc")
            self.assertEqual(budget.entry_bytes, 0)
            for count in (3, 6):
                self.assertEqual(
                    files.read_file(fd, "bytes", 4_194_304, budget, count_entry=True),
                    b"abc",
                )
                self.assertEqual(budget.entry_bytes, count)
            budget.entry_bytes = 67_108_864 - 3
            self.assertEqual(
                files.read_file(fd, "bytes", 4_194_304, budget, count_entry=True),
                b"abc",
            )
            self.assertEqual(budget.entry_bytes, 67_108_864)
            with self.assertRaises(Failure) as raised:
                files.read_file(fd, "bytes", 4_194_304, budget, count_entry=True)
            self.assertEqual(raised.exception.code, "E_STORAGE_LIMIT")
        finally:
            os.close(fd)

    def test_wrong_types_on_every_closed_form_and_nullable_field(self) -> None:
        self.fx.advance_to("accepted")
        samples = [
            ("check_transition", self.fx.request("block")),
            ("record_evidence", self.fx.request("block", record=True)),
        ]

        def replacements(
            value: Any, path: tuple[Any, ...] = ()
        ) -> list[tuple[tuple[Any, ...], Any]]:
            typ = type(value)
            wrong: Any = (
                []
                if typ is dict
                else {}
                if typ is list
                else 1
                if typ is bool
                else True
                if typ is int
                else False
                if value is None
                else None
            )
            result = [(path, wrong)]
            if typ is dict:
                for key, child in value.items():
                    result.extend(replacements(child, (*path, key)))
            elif typ is list:
                for index, child in enumerate(value):
                    result.extend(replacements(child, (*path, index)))
            return result

        checked = 0
        for operation, baseline in samples:
            for path, replacement in replacements(baseline):
                request = copy.deepcopy(baseline)
                if path:
                    parent: Any = request
                    for key in path[:-1]:
                        parent = parent[key]
                    parent[path[-1]] = replacement
                else:
                    request = replacement
                with self.subTest(operation=operation, path=path):
                    result = self.fx.call(operation, request)
                    self.assert_code(result, "E_SCHEMA")
                checked += 1
        self.assertGreater(checked, 200)

    def test_every_nonpass_report_status_blocks_tested_transition(self) -> None:
        self.fx.advance_to("implementation")
        previous = copy.deepcopy(self.fx.evidence)
        state = copy.deepcopy(self.fx.state)
        for status in ("pending", "skipped", "fail", "unknown"):
            with self.subTest(status=status):
                self.fx.evidence = copy.deepcopy(previous)
                self.fx.add_evidence(
                    "test_report", status=status, identifier=f"report-{status}"
                )
                response = self.fx.call(
                    "check_transition", self.fx.request("mark_tested")
                )
                self.assertFalse(response["ok"], response)
                self.assertIsNone(response["result"])
                self.assertEqual(
                    store.read_journal(self.fx.repo, self.fx.task_id).state, state
                )

    def test_candidate_each_subject_and_required_result_and_accepted_scope(
        self,
    ) -> None:
        self.fx.advance_to("tested")
        self.fx.add_evidence("code_review")
        self.fx.add_evidence("ci")
        baseline = self.fx.bundle(code=True)
        kinds = ("spec_review", "test_report", "code_review", "ci")
        for kind in kinds:
            for change in ("subject", "missing"):
                with self.subTest(kind=kind, change=change):
                    bundle = copy.deepcopy(baseline)
                    selected = next(
                        item for item in bundle["evidence"] if item["kind"] == kind
                    )
                    if change == "missing":
                        bundle["evidence"].remove(selected)
                    else:
                        # Give the forged subject a fresh ID so immutable ID
                        # enforcement does not mask the separate subject check.
                        selected["id"] += "-wrong-subject"
                        selected["subject_sha"] = self.fx.first_sha
                        self.fx.provider.register(selected)
                    response = self.fx.call(
                        "verify_candidate",
                        {
                            "schema_version": 1,
                            "bundle": bundle,
                            "state": copy.deepcopy(self.fx.state),
                        },
                    )
                    self.assertFalse(response["ok"], response)
                    self.assertEqual(response["result"]["verdict"], "blocked")
                    self.assertFalse(response["result"]["externally_verified"])
        # The same complete candidate is eligible in both permitted stages;
        # partial outcomes above must not have advanced or poisoned the journal.
        for stage in ("tested", "accepted"):
            if stage == "accepted":
                response = self.fx.call(
                    "record_evidence", self.fx.request("accept", record=True)
                )
                self.assertTrue(response["ok"], response)
                self.fx.state = copy.deepcopy(response["result"]["state"])
                self.fx.head_hash = response["result"]["head_hash"]
            response = self.fx.call(
                "verify_candidate",
                {
                    "schema_version": 1,
                    "bundle": self.fx.bundle(code=True),
                    "state": copy.deepcopy(self.fx.state),
                },
            )
            self.assertTrue(response["ok"], response)
            self.assertEqual(response["result"]["verdict"], "eligible")


if __name__ == "__main__":
    unittest.main(verbosity=2)
