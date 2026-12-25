"""Version-one executable process tools; no network or dynamic plugins."""

from __future__ import annotations

from pathlib import Path
from typing import Any

from . import engine, schema, store
from .common import EvidenceProvider, Failure, Observation, envelope
from .git import Git

__all__ = [
    "EvidenceProvider",
    "Observation",
    "validate_spec",
    "validate_test_plan",
    "check_transition",
    "record_evidence",
    "verify_candidate",
]


def _call(
    operation: str,
    request: dict[str, object],
    repo: Path,
    provider: EvidenceProvider | None,
) -> dict[str, object]:
    bound: dict[str, Any] | None = None
    formal_ready = False
    try:
        bound = schema.validate(request, operation)
        bundle = bound["bundle"]
        git = Git(repo)
        if operation in ("validate_spec", "validate_test_plan"):
            engine.validate_documents(bundle, git, operation == "validate_test_plan")
            spec_hash, plan_hash = engine.hashes(bundle)
            result: dict[str, object] = {
                "task_id": bundle["task_id"],
                "spec_hash": spec_hash,
            }
            if operation == "validate_spec":
                result["document_sha256"] = bundle["spec"]["document"]["sha256"]
            else:
                result.update(
                    plan_hash=plan_hash,
                    ac_count=len(bundle["spec"]["ac"]),
                    case_count=len(bundle["plan"]["cases"]),
                )
            return envelope(operation, result=result)
        if operation == "record_evidence":
            return store.record(bound, git, provider)
        snapshot = store.snapshot(git, bundle["task_id"])
        if snapshot.lock_present:
            raise Failure("E_CONFLICT")
        if bound["state"] != snapshot.state:
            raise Failure("E_STALE", "/state")
        if operation == "check_transition":
            next_state = engine.transition(bound, snapshot, git, provider)
            return envelope(
                operation,
                result={
                    "from_stage": snapshot.state["stage"],
                    "to_stage": next_state["stage"],
                    "next_state": next_state,
                },
            )
        engine.validate_documents(bundle, git, True)
        registry = engine.registry_for(bundle, snapshot.registry)
        engine.bindings(bundle, snapshot.state, "verify_candidate")
        if snapshot.state["stage"] not in ("tested", "accepted"):
            raise Failure("E_TRANSITION", "/state/stage")
        engine.requirements(bundle, "accepted", git, registry, None, verify=False)
        formal_ready = True
        engine.requirements(bundle, "accepted", git, registry, provider)
        spec_hash, plan_hash = engine.hashes(bundle)
        return envelope(
            operation,
            result={
                "candidate_sha": bundle["candidate_sha"],
                "spec_hash": spec_hash,
                "plan_hash": plan_hash,
                "formal_ready": True,
                "externally_verified": True,
                "verdict": "eligible",
            },
        )
    except (Failure, OSError) as exc:
        failure = exc if isinstance(exc, Failure) else Failure("E_ENV")
        negative: dict[str, object] | None = None
        if operation == "verify_candidate" and bound is not None:
            bundle = bound["bundle"]
            spec_hash, plan_hash = engine.hashes(bundle)
            negative = {
                "candidate_sha": bundle["candidate_sha"],
                "spec_hash": spec_hash,
                "plan_hash": plan_hash,
                "formal_ready": formal_ready,
                "externally_verified": False,
                "verdict": "blocked",
            }
        return envelope(operation, failure, negative)


def validate_spec(
    request: dict[str, object], *, repo: Path, provider: EvidenceProvider | None = None
) -> dict[str, object]:
    return _call("validate_spec", request, repo, provider)


def validate_test_plan(
    request: dict[str, object], *, repo: Path, provider: EvidenceProvider | None = None
) -> dict[str, object]:
    return _call("validate_test_plan", request, repo, provider)


def check_transition(
    request: dict[str, object], *, repo: Path, provider: EvidenceProvider | None = None
) -> dict[str, object]:
    return _call("check_transition", request, repo, provider)


def record_evidence(
    request: dict[str, object], *, repo: Path, provider: EvidenceProvider | None = None
) -> dict[str, object]:
    return _call("record_evidence", request, repo, provider)


def verify_candidate(
    request: dict[str, object], *, repo: Path, provider: EvidenceProvider | None = None
) -> dict[str, object]:
    return _call("verify_candidate", request, repo, provider)
