"""Semantic predicates over validated requests and adapter snapshots."""

from __future__ import annotations

import os
from copy import deepcopy
from pathlib import Path
from typing import Any, cast

from . import files
from .common import EvidenceProvider, Failure, Observation, bytes_digest, digest
from .git import Git


def hashes(bundle: dict[str, Any]) -> tuple[str, str | None]:
    return digest(bundle["spec"]), None if bundle["plan"] is None else digest(
        bundle["plan"]
    )


def validate_documents(bundle: dict[str, Any], git: Git, need_plan: bool) -> None:
    spec = bundle["spec"]
    roles = spec["roles"]
    others = [
        roles["technical_writer"],
        roles["architect"],
        *roles["developers"],
        roles["tester"],
        roles["integrator"],
    ]
    if (
        roles["reviewer"] in others
        or roles["technical_writer"] == roles["integrator"]
        or roles["tester"] in [roles["technical_writer"], *roles["developers"]]
    ):
        raise Failure("E_ROLE", "/bundle/spec/roles")
    artifact = spec["document"]
    git.document(bundle["document_commit"], artifact["path"], artifact["sha256"])
    plan = bundle["plan"]
    if need_plan and plan is None:
        raise Failure("E_BINDING", "/bundle/plan")
    if plan is not None:
        if plan["spec_hash"] != digest(spec):
            raise Failure("E_BINDING", "/bundle/plan/spec_hash")
        document = plan["document"]
        git.document(bundle["document_commit"], document["path"], document["sha256"])
        ac_ids = {ac["id"] for ac in spec["ac"]}
        covered: set[str] = set()
        for index, case in enumerate(plan["cases"]):
            if case["ac_id"] not in ac_ids or (
                (case["method"] == "manual") != (case["command_id"] == "manual")
            ):
                raise Failure("E_COVERAGE", f"/bundle/plan/cases/{index}")
            covered.add(case["ac_id"])
        if covered != ac_ids:
            raise Failure("E_COVERAGE", "/bundle/plan/cases")
    for evidence in bundle["evidence"]:
        git.commit(evidence["subject_sha"])
        if set(evidence["ac_ids"]) - {ac["id"] for ac in spec["ac"]}:
            raise Failure("E_COVERAGE", "/bundle/evidence")
        source = evidence["source"]
        if source["kind"] == "local_artifact":
            root = git.metadata_path("process-artifacts")
            path = Path(source["reference"])
            fd = files.directory(root / path.parent, budget=git.budget)
            try:
                data = files.read_file(fd, path.name, 1_048_576, git.budget)
            finally:
                os.close(fd)
            if bytes_digest(data) != source["sha256"]:
                raise Failure("E_DOCUMENT", "/bundle/evidence")


def registry_for(
    bundle: dict[str, Any], history: dict[str, tuple[str, tuple[str, ...], str]]
) -> dict[str, tuple[str, tuple[str, ...], str]]:
    result = dict(history)
    for evidence in bundle["evidence"]:
        identity = evidence["id"]
        hashed = digest(evidence)
        key = tuple(
            str(evidence[name])
            for name in ("kind", "subject_sha", "spec_hash", "plan_hash")
        )
        if identity in result and result[identity][0] != hashed:
            raise Failure("E_EVIDENCE_CONFLICT", "/bundle/evidence")
        result[identity] = (hashed, key, evidence["status"])
    if len(result) > 512:
        raise Failure("E_STORAGE_LIMIT")
    return result


def bindings(bundle: dict[str, Any], state: dict[str, Any], event: str) -> None:
    if state["task_id"] != bundle["task_id"]:
        raise Failure("E_BINDING", "/state/task_id")
    sh, ph = hashes(bundle)
    if event == "invalidate_documents":
        if (state["document_commit"], state["spec_hash"], state["plan_hash"]) == (
            bundle["document_commit"],
            sh,
            ph,
        ):
            raise Failure("E_BINDING", "/bundle")
        return
    if state["document_commit"] is not None:
        if (
            state["document_commit"] != bundle["document_commit"]
            or state["spec_hash"] != sh
        ):
            raise Failure("E_BINDING", "/bundle/spec")
    if state["plan_hash"] is not None and state["plan_hash"] != ph:
        raise Failure("E_BINDING", "/bundle/plan")
    if state["first_implementation_sha"] is not None:
        if state["first_implementation_sha"] != bundle["first_implementation_sha"]:
            raise Failure("E_STALE", "/bundle/first_implementation_sha")
        if (
            event != "update_candidate"
            and state["candidate_sha"] != bundle["candidate_sha"]
        ):
            raise Failure("E_STALE", "/bundle/candidate_sha")


def implementation(bundle: dict[str, Any], git: Git) -> None:
    first, candidate = bundle["first_implementation_sha"], bundle["candidate_sha"]
    if first is None or candidate is None:
        raise Failure("E_BINDING", "/bundle/candidate_sha")
    if not git.ancestor(
        bundle["document_commit"], first, strict=True
    ) or not git.ancestor(first, candidate):
        raise Failure("E_ANCESTRY", "/bundle/first_implementation_sha")
    git.clean_candidate(candidate)


def evidence_pass(
    bundle: dict[str, Any],
    kind: str,
    subject: str,
    registry: dict[str, tuple[str, tuple[str, ...], str]],
    provider: EvidenceProvider | None,
    verify: bool = True,
) -> dict[str, Any]:
    sh, ph = hashes(bundle)
    key = (kind, subject, sh, str(ph))
    facts = [fact for fact in registry.values() if fact[1] == key]
    if len(facts) > 1 or any(fact[2] != "pass" for fact in facts):
        raise Failure("E_EVIDENCE_CONFLICT", "/bundle/evidence")
    selected = [
        item
        for item in bundle["evidence"]
        if (item["kind"], item["subject_sha"], item["spec_hash"], item["plan_hash"])
        == key
        and item["status"] == "pass"
    ]
    if len(selected) != 1:
        raise Failure("E_EVIDENCE", "/bundle/evidence")
    item = selected[0]
    roles = bundle["spec"]["roles"]
    role = {
        "spec_review": "reviewer",
        "code_review": "reviewer",
        "test_report": "tester",
        "ci": "integrator",
        "merge_report": "integrator",
        "main_ci": "integrator",
    }[kind]
    if item["actor"] != roles[role]:
        raise Failure("E_ROLE", "/bundle/evidence")
    if kind == "test_report":
        required = {ac["id"] for ac in bundle["spec"]["ac"] if ac["required"]}
        if not required <= set(item["ac_ids"]):
            raise Failure("E_EVIDENCE", "/bundle/evidence")
    if verify:
        if provider is None:
            raise Failure("E_UNVERIFIED", "/bundle/evidence")
        hashed = digest(item)
        try:
            observation = provider.lookup(hashed)
        except Exception as exc:
            raise Failure("E_ENV") from exc
        if not isinstance(observation, Observation):
            raise Failure("E_UNVERIFIED", "/bundle/evidence")
        origin = "github_api" if kind in ("ci", "main_ci") else "integrator_record"
        if (
            observation.evidence_hash != hashed
            or observation.verdict != "verified"
            or observation.origin != origin
        ):
            raise Failure("E_UNVERIFIED", "/bundle/evidence")
    return cast(dict[str, Any], item)


def requirements(
    bundle: dict[str, Any],
    stage: str,
    git: Git,
    registry: dict[str, tuple[str, tuple[str, ...], str]],
    provider: EvidenceProvider | None,
    verify: bool = True,
) -> None:
    if stage == "spec_draft":
        return
    validate_documents(bundle, git, stage != "spec_ready")
    if stage in ("authorized", "implementation", "tested", "accepted", "integrated"):
        evidence_pass(
            bundle, "spec_review", bundle["document_commit"], registry, provider, verify
        )
    if stage in ("implementation", "tested", "accepted", "integrated"):
        implementation(bundle, git)
    if stage in ("tested", "accepted", "integrated"):
        evidence_pass(
            bundle, "test_report", bundle["candidate_sha"], registry, provider, verify
        )
    if stage in ("accepted", "integrated"):
        evidence_pass(
            bundle, "code_review", bundle["candidate_sha"], registry, provider, verify
        )
        evidence_pass(bundle, "ci", bundle["candidate_sha"], registry, provider, verify)
    if stage == "integrated":
        merges = [
            item
            for item in bundle["evidence"]
            if item["kind"] == "merge_report" and item["status"] == "pass"
        ]
        if len(merges) != 1:
            raise Failure("E_EVIDENCE", "/bundle/evidence")
        merge = merges[0]["subject_sha"]
        evidence_pass(bundle, "merge_report", merge, registry, provider, verify)
        evidence_pass(bundle, "main_ci", merge, registry, provider, verify)
        if not git.ancestor(bundle["candidate_sha"], merge):
            raise Failure("E_ANCESTRY", "/bundle/evidence")


def transition(
    request: dict[str, Any], snapshot: Any, git: Git, provider: EvidenceProvider | None
) -> dict[str, Any]:
    bundle, state, event = request["bundle"], snapshot.state, request["event"]
    name, stage = event["name"], state["stage"]
    roles = bundle["spec"]["roles"]
    target: str | None = None
    actors: list[str] = []
    ordinary = {
        ("spec_draft", "prepare_spec"): (
            "spec_ready",
            [roles["technical_writer"], roles["architect"]],
        ),
        ("spec_ready", "prepare_checks"): ("checks_ready", [roles["tester"]]),
        ("checks_ready", "authorize"): ("authorized", [roles["reviewer"]]),
        ("authorized", "start"): ("implementation", roles["developers"]),
        ("implementation", "mark_tested"): ("tested", [roles["tester"]]),
        ("tested", "accept"): ("accepted", [roles["reviewer"]]),
        ("accepted", "integrate"): ("integrated", [roles["integrator"]]),
    }
    if (stage, name) in ordinary:
        target, actors = ordinary[(stage, name)]
    elif name == "block" and stage not in ("blocked", "integrated"):
        target, actors = "blocked", [roles["integrator"]]
    elif name == "recover" and stage == "blocked":
        target, actors = state["blocked_from"], [roles["integrator"]]
    elif (
        name == "invalidate_documents"
        and stage
        in (
            "spec_ready",
            "checks_ready",
            "authorized",
            "implementation",
            "tested",
            "accepted",
            "blocked",
        )
        and not (stage == "blocked" and state["blocked_from"] == "spec_draft")
    ):
        target, actors = "spec_draft", [roles["technical_writer"], roles["architect"]]
    elif name == "update_candidate" and (
        stage in ("implementation", "tested", "accepted")
        or stage == "blocked"
        and state["blocked_from"] in ("implementation", "tested", "accepted")
    ):
        target, actors = "implementation", roles["developers"]
    if target is None:
        raise Failure("E_TRANSITION", "/event/name")
    if name in ("prepare_spec", "prepare_checks"):
        if bundle["first_implementation_sha"] is not None or bundle["evidence"]:
            raise Failure("E_SCHEMA", "/bundle")
        if (name == "prepare_spec") != (bundle["plan"] is None):
            raise Failure("E_SCHEMA", "/bundle/plan")
    validate_documents(bundle, git, state["plan_hash"] is not None)
    registry = registry_for(bundle, snapshot.registry)
    bindings(bundle, state, name)
    if event["actor"] not in actors:
        raise Failure("E_ROLE", "/event/actor")
    next_state = cast(dict[str, Any], deepcopy(state))
    if name == "block":
        next_state.update(stage="blocked", blocked_from=stage)
        return next_state
    if name == "invalidate_documents":
        from .schema import initial

        return initial(bundle["task_id"]) | {"revision": state["revision"]}
    if name == "update_candidate" and bundle["candidate_sha"] == state["candidate_sha"]:
        raise Failure("E_STALE", "/bundle/candidate_sha")
    requirements(bundle, target, git, registry, provider)
    if target == "spec_draft":
        from .schema import initial

        return initial(bundle["task_id"]) | {"revision": state["revision"]}
    sh, ph = hashes(bundle)
    next_state.update(
        stage=target,
        blocked_from=None,
        document_commit=bundle["document_commit"],
        spec_hash=sh,
    )
    if target != "spec_ready":
        next_state["plan_hash"] = ph
    if target in ("implementation", "tested", "accepted", "integrated"):
        next_state.update(
            first_implementation_sha=bundle["first_implementation_sha"],
            candidate_sha=bundle["candidate_sha"],
        )
    return next_state
