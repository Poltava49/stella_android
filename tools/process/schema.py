"""Closed version-one request schemas. No coercion or execution of data."""

from __future__ import annotations

import re
from typing import Any, cast

from .common import Failure, digest, json_tree

STAGES = (
    "spec_draft",
    "spec_ready",
    "checks_ready",
    "authorized",
    "implementation",
    "tested",
    "accepted",
    "integrated",
    "blocked",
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
KINDS = ("spec_review", "test_report", "code_review", "ci", "merge_report", "main_ci")
STATUSES = ("pass", "fail", "pending", "unknown", "skipped")


def string(value: Any, path: str, kind: str = "str") -> None:
    if type(value) is not str:
        raise Failure("E_SCHEMA", path)
    maximum = 8192 if kind == "text" else 512
    if not 1 <= len(value) <= maximum:
        raise Failure("E_LIMIT", path)
    for char in value:
        number = ord(char)
        if (
            (number < 32 and not (kind == "text" and char == "\n"))
            or number == 127
            or 0xD800 <= number <= 0xDFFF
        ):
            raise Failure("E_SCHEMA", path)
    patterns = {
        "id": r"[a-z][a-z0-9_-]{0,63}",
        "sha": r"[a-f0-9]{40}",
        "hash": r"[a-f0-9]{64}",
        "ac": r"AC-[0-9]{2,3}",
        "case": r"CASE-[0-9]{3}",
    }
    if kind in patterns and re.fullmatch(patterns[kind], value) is None:
        raise Failure("E_SCHEMA", path)
    if kind == "path":
        if (
            len(value) > 240
            or re.fullmatch(r"[A-Za-z0-9_./-]+", value) is None
            or any(part in ("", ".", "..", ".git") for part in value.split("/"))
        ):
            raise Failure("E_PATH", path)


def integer(value: Any, path: str, minimum: int, maximum: int) -> None:
    if type(value) is not int:
        raise Failure("E_SCHEMA", path)
    if not minimum <= value <= maximum:
        raise Failure("E_LIMIT", path)


def obj(value: Any, path: str, fields: dict[str, Any]) -> None:
    if type(value) is not dict:
        raise Failure("E_SCHEMA", path)
    if set(value) != set(fields):
        mismatch = sorted(set(value) ^ set(fields))
        raise Failure("E_SCHEMA", path + "/" + mismatch[0])
    for key, descriptor in fields.items():
        check(value[key], descriptor, path + "/" + key)


def check(value: Any, descriptor: Any, path: str) -> None:
    if type(descriptor) is dict:
        obj(value, path, descriptor)
    elif type(descriptor) is str:
        if descriptor == "bool":
            if type(value) is not bool:
                raise Failure("E_SCHEMA", path)
        else:
            string(value, path, descriptor)
    elif descriptor[0] == "nullable":
        if value is not None:
            check(value, descriptor[1], path)
    elif descriptor[0] == "int":
        integer(value, path, descriptor[1], descriptor[2])
    elif descriptor[0] == "enum":
        if type(value) is not str or value not in descriptor[1]:
            raise Failure("E_SCHEMA", path)
    elif descriptor[0] == "array":
        if type(value) is not list:
            raise Failure("E_SCHEMA", path)
        if not descriptor[2] <= len(value) <= descriptor[3]:
            raise Failure("E_LIMIT", path)
        seen: set[str] = set()
        for index, item in enumerate(value):
            check(item, descriptor[1], path + "/" + str(index))
            identity = (
                str(item["id"]) if type(item) is dict and "id" in item else digest(item)
            )
            if identity in seen:
                raise Failure("E_SCHEMA", path + "/" + str(index))
            seen.add(identity)


ARTIFACT = {"path": "path", "sha256": "hash"}
ROLES = {
    "technical_writer": "id",
    "architect": "id",
    "developers": ("array", "id", 1, 8),
    "tester": "id",
    "reviewer": "id",
    "integrator": "id",
}
AC = {
    "id": "ac",
    "statement": "text",
    "required": "bool",
    "kind": ("enum", ("automated", "manual")),
}
SPEC = {
    "version": ("int", 1, 999),
    "document": ARTIFACT,
    "goal": "text",
    "scope": ("array", "str", 1, 32),
    "exclusions": ("array", "str", 1, 32),
    "risks": ("array", "str", 1, 32),
    "rollback": "text",
    "roles": ROLES,
    "ac": ("array", AC, 1, 128),
}
CASE = {
    "id": "case",
    "ac_id": "ac",
    "scenario": "text",
    "expected": "text",
    "evidence": "text",
    "method": ("enum", ("automated", "manual")),
    "command_id": (
        "enum",
        ("make_check", "process_check", "android_check", "ui_check", "manual"),
    ),
}
PLAN = {
    "version": ("int", 1, 999),
    "document": ARTIFACT,
    "spec_hash": "hash",
    "cases": ("array", CASE, 1, 512),
}
SOURCE = {
    "kind": ("enum", ("local_artifact", "external")),
    "reference": "str",
    "sha256": "hash",
}
EVIDENCE = {
    "id": "id",
    "kind": ("enum", KINDS),
    "actor": "id",
    "subject_sha": "sha",
    "spec_hash": "hash",
    "plan_hash": "hash",
    "status": ("enum", STATUSES),
    "ac_ids": ("array", "ac", 0, 128),
    "source": SOURCE,
}
BUNDLE = {
    "task_id": ("int", 1, 999999),
    "document_commit": "sha",
    "spec": SPEC,
    "plan": ("nullable", PLAN),
    "first_implementation_sha": ("nullable", "sha"),
    "candidate_sha": ("nullable", "sha"),
    "evidence": ("array", EVIDENCE, 0, 64),
}
STATE = {
    "revision": ("int", 0, 256),
    "stage": ("enum", STAGES),
    "blocked_from": ("nullable", ("enum", STAGES[:-2])),
    "task_id": ("int", 1, 999999),
    "document_commit": ("nullable", "sha"),
    "spec_hash": ("nullable", "hash"),
    "plan_hash": ("nullable", "hash"),
    "first_implementation_sha": ("nullable", "sha"),
    "candidate_sha": ("nullable", "sha"),
}
EVENT = {"name": ("enum", EVENTS), "actor": "id", "reason": ("nullable", "str")}


def state_shape(state: dict[str, Any], path: str) -> None:
    stage = state["blocked_from"] if state["stage"] == "blocked" else state["stage"]
    if (state["stage"] == "blocked") != (state["blocked_from"] is not None):
        raise Failure("E_SCHEMA", path + "/blocked_from")
    bound = stage != "spec_draft" and state["revision"] > 0
    plan = stage in (
        "checks_ready",
        "authorized",
        "implementation",
        "tested",
        "accepted",
        "integrated",
    )
    impl = stage in ("implementation", "tested", "accepted", "integrated")
    for key, required in (
        ("document_commit", bound),
        ("spec_hash", bound),
        ("plan_hash", plan),
        ("first_implementation_sha", impl),
        ("candidate_sha", impl),
    ):
        if required == (state[key] is None):
            raise Failure("E_SCHEMA", path + "/" + key)
    if state["revision"] == 0 and state["stage"] != "spec_draft":
        raise Failure("E_SCHEMA", path + "/stage")


def validate(request: object, operation: str) -> dict[str, Any]:
    json_tree(request)
    fields: dict[str, Any] = {"schema_version": ("int", 1, 1), "bundle": BUNDLE}
    if operation in ("check_transition", "verify_candidate"):
        fields["state"] = STATE
    if operation in ("check_transition", "record_evidence"):
        fields["event"] = EVENT
    if operation == "record_evidence":
        fields.update(
            expected_revision=("int", 0, 256), expected_head_hash=("nullable", "hash")
        )
    obj(request, "", fields)
    request = cast(dict[str, Any], request)
    bundle = request["bundle"]
    if (bundle["first_implementation_sha"] is None) != (
        bundle["candidate_sha"] is None
    ):
        raise Failure("E_SCHEMA", "/bundle/candidate_sha")
    for index, evidence in enumerate(bundle["evidence"]):
        source = evidence["source"]
        path = f"/bundle/evidence/{index}/source/reference"
        if source["kind"] == "local_artifact":
            string(source["reference"], path, "path")
        elif not source["reference"].startswith(
            "https://github.com/Poltava49/stella_android/"
        ):
            raise Failure("E_SCHEMA", path)
    if operation in ("validate_spec", "validate_test_plan"):
        if bundle["first_implementation_sha"] is not None or bundle["evidence"]:
            raise Failure("E_SCHEMA", "/bundle")
        if (operation == "validate_spec") != (bundle["plan"] is None):
            raise Failure("E_SCHEMA", "/bundle/plan")
    if "state" in request:
        state_shape(request["state"], "/state")
    if "event" in request:
        event = request["event"]
        reason = event["name"] in (
            "block",
            "recover",
            "invalidate_documents",
            "update_candidate",
        )
        if reason == (event["reason"] is None):
            raise Failure("E_SCHEMA", "/event/reason")
    if operation == "record_evidence" and (request["expected_revision"] == 0) != (
        request["expected_head_hash"] is None
    ):
        raise Failure("E_SCHEMA", "/expected_head_hash")
    return request


def initial(task_id: int) -> dict[str, Any]:
    return {
        "revision": 0,
        "stage": "spec_draft",
        "blocked_from": None,
        "task_id": task_id,
        "document_commit": None,
        "spec_hash": None,
        "plan_hash": None,
        "first_implementation_sha": None,
        "candidate_sha": None,
    }
