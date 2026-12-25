"""Bounded, explicit integrator receipts and read-only GitHub observations."""

from __future__ import annotations

import hashlib
import http.client
import json
import os
import re
import time
from dataclasses import dataclass
from pathlib import Path
from types import MappingProxyType
from typing import Any, Callable, Mapping, Protocol, cast

from . import files, schema
from .common import (
    Budget,
    EvidenceProvider,
    Failure,
    Observation,
    canonical,
    digest,
    parse_json,
)
from .git import Git

REPOSITORY = "Poltava49/stella_android"
PREFIX = f"https://github.com/{REPOSITORY}/actions/runs/"
MAX_HTTP = 4_194_304


class IntegrationError(Exception):
    """Stable errors deliberately exclude source data and credentials."""

    def __init__(self, code: str) -> None:
        if code not in {"I_SCHEMA", "I_LIMIT", "I_SOURCE", "I_UNVERIFIED", "I_ENV"}:
            code = "I_ENV"
        super().__init__(code)
        self.code = code
        self.message = code


class GitHubTransport(Protocol):
    def get(
        self, path: str, *, token: str, timeout: float, max_bytes: int
    ) -> bytes: ...


@dataclass(frozen=True)
class CiProof:
    reference: str
    sha256: str
    canonical_bytes: bytes


class _HTTPS:
    def get(self, path: str, *, token: str, timeout: float, max_bytes: int) -> bytes:
        if not re.fullmatch(
            r"repos/Poltava49/stella_android/actions/runs/[1-9][0-9]{0,19}(?:/jobs\?per_page=100)?",
            path,
        ):
            raise IntegrationError("I_SOURCE")
        deadline = time.monotonic() + timeout
        connection = http.client.HTTPSConnection("api.github.com", timeout=timeout)
        try:
            connection.request(
                "GET",
                "/" + path,
                headers={
                    "Authorization": "Bearer " + token,
                    "Accept": "application/vnd.github+json",
                    "X-GitHub-Api-Version": "2022-11-28",
                    "User-Agent": "samantha-process-verifier",
                },
            )
            response = connection.getresponse()
            if response.status != 200:
                raise IntegrationError("I_ENV")
            chunks: list[bytes] = []
            size = 0
            while True:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise IntegrationError("I_ENV")
                if connection.sock is not None:
                    connection.sock.settimeout(remaining)
                data = response.read1(min(65536, max_bytes + 1 - size))
                if not data:
                    break
                size += len(data)
                if size > max_bytes:
                    raise IntegrationError("I_LIMIT")
                chunks.append(data)
            if time.monotonic() > deadline:
                raise IntegrationError("I_ENV")
            return b"".join(chunks)
        except (OSError, http.client.HTTPException, ValueError):
            raise IntegrationError("I_ENV") from None
        finally:
            connection.close()


class _Budget:
    def __init__(self, clock: Callable[[], float]) -> None:
        self.clock = clock
        self.deadline = clock() + 30.0
        self.calls = 0

    def remaining(self) -> float:
        remaining = self.deadline - self.clock()
        if remaining <= 0:
            raise IntegrationError("I_ENV")
        return min(10.0, remaining)

    def get(self, transport: GitHubTransport, path: str, token: str) -> dict[str, Any]:
        if self.calls >= 16:
            raise IntegrationError("I_LIMIT")
        self.calls += 1
        try:
            raw = transport.get(
                path, token=token, timeout=self.remaining(), max_bytes=MAX_HTTP
            )
        except IntegrationError:
            raise
        except Exception:
            raise IntegrationError("I_ENV") from None
        self.remaining()
        if type(raw) is not bytes:
            raise IntegrationError("I_SOURCE")
        if len(raw) > MAX_HTTP:
            raise IntegrationError("I_LIMIT")

        def pairs(items: list[tuple[str, Any]]) -> dict[str, Any]:
            result: dict[str, Any] = {}
            for key, value in items:
                if key in result:
                    raise IntegrationError("I_SOURCE")
                result[key] = value
            return result

        def forbidden(_: str) -> Any:
            raise IntegrationError("I_SOURCE")

        try:
            obj = json.loads(
                raw.decode("utf-8"), object_pairs_hook=pairs, parse_constant=forbidden
            )
        except (ValueError, UnicodeError, RecursionError):
            raise IntegrationError("I_SOURCE") from None
        if type(obj) is not dict:
            raise IntegrationError("I_SOURCE")
        return obj


class _SharedBudget(Budget):
    """Bridge existing Git/files helpers to the collector's single deadline."""

    def __init__(self, shared: _Budget) -> None:
        self.shared = shared
        self.git_calls = 0
        self.entry_bytes = 0
        self.check()

    def check(self) -> None:
        # Git uses a real-monotonic absolute timeout as well as check(). Refresh
        # that bound from the remaining shared budget, never from a fresh 30s.
        self.deadline = time.monotonic() + self.shared.remaining()


def _positive(value: object, maximum: int | None = None) -> bool:
    return type(value) is int and value > 0 and (maximum is None or value <= maximum)


def _proof(
    run_id: int,
    subject_sha: str,
    kind: str,
    token: str,
    transport: GitHubTransport,
    budget: _Budget,
) -> CiProof:
    if (
        not _positive(run_id, 10**20 - 1)
        or type(subject_sha) is not str
        or not re.fullmatch("[0-9a-f]{40}", subject_sha)
        or kind not in ("ci", "main_ci")
    ):
        raise IntegrationError("I_SCHEMA")
    if (
        type(token) is not str
        or not token
        or any(ord(char) < 33 or ord(char) > 126 for char in token)
    ):
        raise IntegrationError("I_UNVERIFIED")
    path = f"repos/{REPOSITORY}/actions/runs/{run_id}"
    run = budget.get(transport, path, token)
    head_repo = run.get("head_repository")
    if (
        run.get("id") != run_id
        or type(run.get("id")) is not int
        or run.get("head_sha") != subject_sha
        or type(head_repo) is not dict
        or head_repo.get("full_name") != REPOSITORY
        or run.get("path") != ".github/workflows/check.yml"
        or run.get("status") != "completed"
        or run.get("conclusion") != "success"
        or type(run.get("head_branch")) is not str
        or not run["head_branch"]
        or type(run.get("event")) is not str
        or not run["event"]
    ):
        raise IntegrationError("I_SOURCE")
    if kind == "main_ci" and (run["head_branch"] != "main" or run["event"] != "push"):
        raise IntegrationError("I_SOURCE")
    response = budget.get(transport, path + "/jobs?per_page=100", token)
    jobs = response.get("jobs")
    count = response.get("total_count")
    if (
        type(count) is not int
        or not 1 <= count <= 100
        or type(jobs) is not list
        or len(jobs) != count
    ):
        raise IntegrationError("I_SOURCE")
    projected = []
    ids: set[int] = set()
    for job in jobs:
        if (
            type(job) is not dict
            or not _positive(job.get("id"))
            or job["id"] in ids
            or type(job.get("name")) is not str
            or not job["name"]
            or job.get("status") != "completed"
            or job.get("conclusion") != "success"
        ):
            raise IntegrationError("I_SOURCE")
        ids.add(job["id"])
        projected.append(
            {key: job[key] for key in ("id", "name", "status", "conclusion")}
        )
    if sum(job["name"] == "check" for job in projected) != 1:
        raise IntegrationError("I_SOURCE")
    projection = {
        "schema_version": 1,
        "run_id": run_id,
        "head_sha": subject_sha,
        "repository": REPOSITORY,
        "workflow_path": run["path"],
        "head_branch": run["head_branch"],
        "event": run["event"],
        "status": run["status"],
        "conclusion": run["conclusion"],
        "jobs": sorted(projected, key=lambda job: job["id"]),
    }
    try:
        for value in (run["head_branch"], run["event"]):
            schema.string(value, "/response")
        for job in projected:
            schema.string(job["name"], "/jobs/name")
        raw = canonical(projection)
    except (Failure, UnicodeError, ValueError):
        raise IntegrationError("I_SOURCE") from None
    budget.remaining()
    return CiProof(PREFIX + str(run_id), hashlib.sha256(raw).hexdigest(), raw)


def fetch_ci_proof(
    run_id: int,
    *,
    subject_sha: str,
    kind: str,
    github_token: str,
    fetch: GitHubTransport | None = None,
    clock: Callable[[], float] = time.monotonic,
) -> CiProof:
    """Obtain a digest of validated CI facts, without retaining credentials."""
    return _proof(
        run_id, subject_sha, kind, github_token, fetch or _HTTPS(), _Budget(clock)
    )


class _CachedProvider:
    def __init__(self, observations: dict[str, Observation]) -> None:
        self._observations = MappingProxyType(dict(observations))

    def lookup(self, evidence_hash: str) -> Observation:
        return self._observations.get(
            evidence_hash, Observation(evidence_hash, "unverified", "local_bytes")
        )


def _receipt(
    evidence: dict[str, Any], expected: str, git: Git, budget: _Budget
) -> None:
    source = evidence["source"]
    root = git.metadata_path("process-artifacts")
    path = Path(source["reference"])
    fd = files.directory(root / path.parent, budget=git.budget)
    try:
        budget.remaining()
        raw = files.read_file(fd, path.name, 1_048_576, git.budget)
        budget.remaining()
    finally:
        os.close(fd)
    actual = hashlib.sha256(raw).hexdigest()
    if actual != expected or actual != source["sha256"]:
        raise IntegrationError("I_SOURCE")
    try:
        receipt = parse_json(raw)
        fields = {
            "schema_version",
            "kind",
            "actor",
            "subject_sha",
            "spec_hash",
            "plan_hash",
            "status",
            "ac_ids",
            "decision",
        }
        if (
            type(receipt) is not dict
            or set(receipt) != fields
            or type(receipt["schema_version"]) is not int
            or receipt["schema_version"] != 1
        ):
            raise IntegrationError("I_SOURCE")
        schema.string(receipt["decision"], "/decision", "text")
        for field in fields - {"schema_version", "decision"}:
            if receipt[field] != evidence[field]:
                raise IntegrationError("I_SOURCE")
    except Failure:
        raise IntegrationError("I_SOURCE") from None


def collect_provider(
    bundle: dict[str, object],
    *,
    repo: Path,
    review_receipts: Mapping[str, str],
    github_token: str | None = None,
    fetch: GitHubTransport | None = None,
    clock: Callable[[], float] = time.monotonic,
) -> EvidenceProvider:
    """Collect explicit trusted observations before any transition is evaluated."""
    budget = _Budget(clock)
    try:
        from .common import json_tree

        json_tree(bundle)
        schema.check(bundle, schema.BUNDLE, "/bundle")
        # Reuse source/path and cross-field checks without introducing state claims.
        from . import schema as request_schema

        request_schema.validate(
            {
                "schema_version": 1,
                "bundle": bundle,
                "event": {
                    "name": "prepare_spec",
                    "actor": cast(dict[str, Any], bundle["spec"])["roles"][
                        "technical_writer"
                    ],
                    "reason": None,
                },
                "expected_revision": 0,
                "expected_head_hash": None,
            },
            "record_evidence",
        )
    except Failure as exc:
        raise IntegrationError(
            "I_LIMIT" if exc.code == "E_LIMIT" else "I_SCHEMA"
        ) from None
    except (TypeError, KeyError):
        raise IntegrationError("I_SCHEMA") from None
    if not isinstance(review_receipts, Mapping) or len(review_receipts) > 64:
        raise IntegrationError("I_SCHEMA")
    evidence_items = cast(list[dict[str, Any]], bundle["evidence"])
    hashes = {digest(item) for item in evidence_items}
    for key, value in review_receipts.items():
        if (
            type(key) is not str
            or type(value) is not str
            or not re.fullmatch("[0-9a-f]{64}", key)
            or not re.fullmatch("[0-9a-f]{64}", value)
            or key not in hashes
        ):
            raise IntegrationError("I_SCHEMA")
    observations = {}
    proofs: dict[tuple[int, str, str], CiProof] = {}
    try:
        git: Git | None = None
        for evidence in evidence_items:
            budget.remaining()
            key = digest(evidence)
            observation = Observation(key, "unverified", "local_bytes")
            if evidence["status"] == "pass":
                source = evidence["source"]
                if evidence["kind"] in ("ci", "main_ci"):
                    if source["kind"] != "external" or not source[
                        "reference"
                    ].startswith(PREFIX):
                        raise IntegrationError("I_SOURCE")
                    run_text = source["reference"][len(PREFIX) :]
                    if not re.fullmatch("[1-9][0-9]{0,19}", run_text):
                        raise IntegrationError("I_SOURCE")
                    if not github_token:
                        raise IntegrationError("I_UNVERIFIED")
                    proof_key = (
                        int(run_text),
                        evidence["subject_sha"],
                        evidence["kind"],
                    )
                    if proof_key not in proofs:
                        proofs[proof_key] = _proof(
                            *proof_key, github_token, fetch or _HTTPS(), budget
                        )
                    if proofs[proof_key].sha256 != source["sha256"]:
                        raise IntegrationError("I_SOURCE")
                    observation = Observation(key, "verified", "github_api")
                elif key in review_receipts:
                    if source["kind"] != "local_artifact" or evidence["kind"] not in (
                        "spec_review",
                        "test_report",
                        "code_review",
                        "merge_report",
                    ):
                        raise IntegrationError("I_SOURCE")
                    if git is None:
                        git = Git(repo, _SharedBudget(budget))
                    _receipt(evidence, review_receipts[key], git, budget)
                    observation = Observation(key, "verified", "integrator_record")
            observations[key] = observation
        budget.remaining()
    except IntegrationError:
        raise
    except Failure as exc:
        raise IntegrationError(
            {"E_PATH": "I_SOURCE", "E_LIMIT": "I_LIMIT"}.get(exc.code, "I_ENV")
        ) from None
    except OSError:
        raise IntegrationError("I_ENV") from None
    return _CachedProvider(observations)
