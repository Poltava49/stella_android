"""Independent, synthetic fixtures derived from the accepted process contract."""

from __future__ import annotations

import copy
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any, cast

from tools import process as api
from tools.process import Observation

JsonObject = dict[str, Any]

STAGES = (
    "spec_draft",
    "spec_ready",
    "checks_ready",
    "authorized",
    "implementation",
    "tested",
    "accepted",
    "integrated",
)
EVENTS = (
    "prepare_spec",
    "prepare_checks",
    "authorize",
    "start",
    "mark_tested",
    "accept",
    "integrate",
    "block",
    "recover",
    "invalidate_documents",
    "update_candidate",
)
MAIN_EVENTS = {
    "spec_ready": "prepare_spec",
    "checks_ready": "prepare_checks",
    "authorized": "authorize",
    "implementation": "start",
    "tested": "mark_tested",
    "accepted": "accept",
    "integrated": "integrate",
}
ACTORS = {
    "prepare_spec": "writer",
    "prepare_checks": "tester",
    "authorize": "reviewer",
    "start": "developer",
    "mark_tested": "tester",
    "accept": "reviewer",
    "integrate": "integrator",
    "block": "integrator",
    "recover": "integrator",
    "invalidate_documents": "writer",
    "update_candidate": "developer",
}
_git_executable = shutil.which("git")
if _git_executable is None:
    raise RuntimeError("The independent Git tests require an installed git executable")
GIT_EXECUTABLE: str = _git_executable
PACKAGE_ROOT = Path(__file__).resolve().parent


def canonical(value: object) -> bytes:
    """Test oracle: the JSON encoding is specified, not imported from production."""
    return json.dumps(
        value,
        sort_keys=True,
        ensure_ascii=False,
        allow_nan=False,
        separators=(",", ":"),
    ).encode("utf-8")


def digest(value: object) -> str:
    return hashlib.sha256(canonical(value)).hexdigest()


def bytes_digest(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def clean_git_environment() -> dict[str, str]:
    env = {
        key: value for key, value in os.environ.items() if not key.startswith("GIT_")
    }
    env.update(
        {
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_TERMINAL_PROMPT": "0",
            "LC_ALL": "C",
        }
    )
    return env


class FakeProvider:
    """Explicit fake trusted dependency; never selected by JSON or CLI."""

    def __init__(self) -> None:
        self.observations: dict[str, Observation] = {}
        self.calls: list[str] = []

    def register(
        self,
        evidence: JsonObject,
        *,
        verdict: str = "verified",
        origin: str | None = None,
    ) -> None:
        evidence_hash = digest(evidence)
        selected = origin or (
            "github_api"
            if evidence["kind"] in ("ci", "main_ci")
            else "integrator_record"
        )
        self.observations[evidence_hash] = Observation(evidence_hash, verdict, selected)

    def lookup(self, evidence_hash: str) -> Observation:
        self.calls.append(evidence_hash)
        return self.observations.get(
            evidence_hash, Observation(evidence_hash, "unverified", "local_bytes")
        )


class RepositoryFixture:
    """One disposable actual Git DAG and process journal, with no external network."""

    def __init__(self, case: unittest.TestCase) -> None:
        self.case = case
        self.base = Path(case.enterContext(tempfile.TemporaryDirectory()))
        self.repo = self.base / "repo"
        self.repo.mkdir()
        self.git("init", "-q")
        self.git("config", "user.name", "Process Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "commit.gpgsign", "false")
        self.spec_bytes = b"# Synthetic contract\nNo private data.\n"
        self.plan_bytes = b"# Synthetic independent test plan\nExpected results.\n"
        (self.repo / "spec.md").write_bytes(self.spec_bytes)
        (self.repo / "plan.md").write_bytes(self.plan_bytes)
        self.git("add", "--", "spec.md", "plan.md")
        self.document_commit = self.commit("documents")
        self.first_sha = self.commit("implementation")
        self.candidate_sha = self.commit("candidate")
        self.merge_sha = self.commit("synthetic integration descendant")
        self.git("checkout", "-q", "--detach", self.candidate_sha)
        self.task_id = 32
        self.spec: JsonObject = {
            "version": 1,
            "document": {"path": "spec.md", "sha256": bytes_digest(self.spec_bytes)},
            "goal": "A predictable local development process",
            "scope": ["Pure formal checks"],
            "exclusions": ["No authentication server"],
            "risks": ["Self-reported identity is not authentication"],
            "rollback": "Preserve journal and use a new reviewed commit",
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
                    "statement": "Expected result is explicit",
                    "required": True,
                    "kind": "automated",
                }
            ],
        }
        self.plan: JsonObject = {
            "version": 1,
            "document": {"path": "plan.md", "sha256": bytes_digest(self.plan_bytes)},
            "spec_hash": digest(self.spec),
            "cases": [
                {
                    "id": "CASE-001",
                    "ac_id": "AC-01",
                    "scenario": "Valid request",
                    "expected": "Explicit success",
                    "evidence": "Synthetic local report",
                    "method": "automated",
                    "command_id": "process_check",
                }
            ],
        }
        self.state = self.initial_state()
        self.head_hash: str | None = None
        self.evidence: list[JsonObject] = []
        self.provider = FakeProvider()

    def git(self, *args: str) -> str:
        # Only test-owned arguments in a disposable repository; no shell is used.
        result = subprocess.run(  # noqa: S603
            [GIT_EXECUTABLE, "-C", str(self.repo), *args],
            check=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            env=clean_git_environment(),
            timeout=10,
        )
        return result.stdout.decode("utf-8").strip()

    def commit(self, message: str) -> str:
        self.git("commit", "-q", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")

    def initial_state(self) -> JsonObject:
        return {
            "revision": 0,
            "stage": "spec_draft",
            "blocked_from": None,
            "task_id": self.task_id,
            "document_commit": None,
            "spec_hash": None,
            "plan_hash": None,
            "first_implementation_sha": None,
            "candidate_sha": None,
        }

    @property
    def store(self) -> Path:
        return self.repo / ".git" / "process-tools" / str(self.task_id)

    @property
    def head(self) -> Path:
        return self.store / "HEAD.json"

    def bundle(self, *, plan: bool = True, code: bool = False) -> JsonObject:
        return {
            "task_id": self.task_id,
            "document_commit": self.document_commit,
            "spec": copy.deepcopy(self.spec),
            "plan": copy.deepcopy(self.plan) if plan else None,
            "first_implementation_sha": self.first_sha if code else None,
            "candidate_sha": self.candidate_sha if code else None,
            "evidence": copy.deepcopy(self.evidence),
        }

    def validation(self, *, plan: bool = False) -> JsonObject:
        return {"schema_version": 1, "bundle": self.bundle(plan=plan)}

    def event(self, name: str, *, actor: str | None = None) -> JsonObject:
        return {
            "name": name,
            "actor": actor or ACTORS[name],
            "reason": "Explicit synthetic reason"
            if name in ("block", "recover", "invalidate_documents", "update_candidate")
            else None,
        }

    def current_bundle(self, name: str) -> JsonObject:
        stage = str(self.state["stage"])
        restored = str(self.state["blocked_from"]) if stage == "blocked" else stage
        with_plan = (
            restored not in ("spec_draft", "spec_ready") or name == "prepare_checks"
        )
        with_code = (
            restored in ("implementation", "tested", "accepted", "integrated")
            or name == "start"
        )
        return self.bundle(plan=with_plan, code=with_code)

    def request(self, name: str, *, record: bool = False) -> JsonObject:
        result: JsonObject = {
            "schema_version": 1,
            "bundle": self.current_bundle(name),
            "event": self.event(name),
        }
        if record:
            result.update(
                expected_revision=self.state["revision"],
                expected_head_hash=self.head_hash,
            )
        else:
            result["state"] = copy.deepcopy(self.state)
        return result

    def call(
        self, operation: str, request: JsonObject, *, provider: object = ...
    ) -> JsonObject:
        selected = self.provider if provider is ... else provider
        function = getattr(api, operation)
        return cast(JsonObject, function(request, repo=self.repo, provider=selected))

    def add_evidence(
        self,
        kind: str,
        *,
        status: str = "pass",
        identifier: str | None = None,
        subject: str | None = None,
    ) -> JsonObject:
        actor = {
            "spec_review": "reviewer",
            "test_report": "tester",
            "code_review": "reviewer",
            "ci": "integrator",
            "merge_report": "integrator",
            "main_ci": "integrator",
        }[kind]
        if subject is None:
            subject = (
                self.document_commit
                if kind == "spec_review"
                else (
                    self.merge_sha
                    if kind in ("merge_report", "main_ci")
                    else self.candidate_sha
                )
            )
        item: JsonObject = {
            "id": identifier or f"{kind}-{len(self.evidence)}",
            "kind": kind,
            "actor": actor,
            "subject_sha": subject,
            "spec_hash": digest(self.spec),
            "plan_hash": digest(self.plan),
            "status": status,
            "ac_ids": ["AC-01"] if kind == "test_report" else [],
            "source": {
                "kind": "external",
                "reference": ("https://github.com/Poltava49/stella_android/issues/32"),
                "sha256": bytes_digest(
                    f"synthetic-{kind}-{len(self.evidence)}".encode()
                ),
            },
        }
        self.evidence.append(item)
        self.provider.register(item)
        return item

    def advance_one(self, target: str) -> None:
        name = MAIN_EVENTS[target]
        if name == "authorize":
            self.add_evidence("spec_review")
        elif name == "mark_tested":
            self.add_evidence("test_report")
        elif name == "accept":
            self.add_evidence("code_review")
            self.add_evidence("ci")
        elif name == "integrate":
            self.add_evidence("merge_report")
            self.add_evidence("main_ci")
        before_revision = int(self.state["revision"])
        request = self.request(name, record=True)
        result = self.call("record_evidence", request)
        self.case.assertTrue(result["ok"], (name, result))
        output = cast(JsonObject, result["result"])
        self.case.assertEqual(output["revision"], before_revision + 1)
        self.case.assertTrue(output["transition_allowed"])
        self.case.assertEqual(output["state"]["stage"], target)
        self.case.assertFalse(output["cleanup_required"])
        self.state = copy.deepcopy(output["state"])
        self.head_hash = str(output["head_hash"])

    def advance_to(self, target: str) -> None:
        while self.state["stage"] != target:
            index = STAGES.index(str(self.state["stage"]))
            self.advance_one(STAGES[index + 1])

    def cli(
        self,
        operation: str,
        request: JsonObject | bytes,
        *,
        extra: tuple[str, ...] = (),
    ) -> subprocess.CompletedProcess[bytes]:
        path = self.base / "request.json"
        path.write_bytes(request if isinstance(request, bytes) else canonical(request))
        env = clean_git_environment()
        env["PYTHONPATH"] = str(PACKAGE_ROOT)
        # Fixed Python entry point, package path, and test-owned arguments; no shell.
        return subprocess.run(  # noqa: S603
            [
                sys.executable,
                "-m",
                "tools.process",
                operation,
                "--input",
                str(path),
                "--repo",
                str(self.repo),
                *extra,
            ],
            cwd=self.base,
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=40,
            check=False,
        )

    def tree_bytes(self) -> dict[str, bytes]:
        if not self.store.exists():
            return {}
        return {
            str(p.relative_to(self.store)): p.read_bytes()
            for p in self.store.rglob("*")
            if p.is_file() and not p.is_symlink()
        }
