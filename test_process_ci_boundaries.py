"""Independent accepted #33 boundary scenarios, initially outside frozen source."""

from __future__ import annotations

import copy
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any
from unittest.mock import patch

import yaml
from test_process_ci_independent import Transport as SingleTransport

from test_process_fixtures import RepositoryFixture, bytes_digest, canonical, digest
from tools.process.integration import IntegrationError, collect_provider, fetch_ci_proof
from tools.process.project import validate_project

ROOT = Path(os.environ.get("SAMANTHA_QA_ROOT", str(Path(__file__).resolve().parent)))
SYNTHETIC_CREDENTIAL = "synthetic-only"


class MultiTransport:
    def __init__(self, subject: str) -> None:
        self.subject = subject
        self.calls: list[str] = []
        self.job_id = 1

    def get(self, path: str, *, token: str, timeout: float, max_bytes: int) -> bytes:
        self.calls.append(path)
        if not path.startswith("repos/Poltava49/stella_android/actions/runs/"):
            raise AssertionError("Unexpected API path")
        if (
            token != SYNTHETIC_CREDENTIAL
            or not 0 < timeout <= 10
            or max_bytes != 4194304
        ):
            raise AssertionError("Unexpected transport bounds")
        run_id = int(path.split("/")[5])
        if path.endswith("/jobs?per_page=100"):
            return canonical(
                {
                    "total_count": 1,
                    "jobs": [
                        {
                            "id": self.job_id,
                            "name": "check",
                            "status": "completed",
                            "conclusion": "success",
                        }
                    ],
                }
            )
        return canonical(
            {
                "id": run_id,
                "head_sha": self.subject,
                "head_repository": {"full_name": "Poltava49/stella_android"},
                "path": ".github/workflows/check.yml",
                "head_branch": "feature",
                "event": "pull_request",
                "status": "completed",
                "conclusion": "success",
            }
        )


def expected_projection(run_id: int, subject: str, job_id: int = 1) -> bytes:
    return canonical(
        {
            "schema_version": 1,
            "run_id": run_id,
            "head_sha": subject,
            "repository": "Poltava49/stella_android",
            "workflow_path": ".github/workflows/check.yml",
            "head_branch": "feature",
            "event": "pull_request",
            "status": "completed",
            "conclusion": "success",
            "jobs": [
                {
                    "id": job_id,
                    "name": "check",
                    "status": "completed",
                    "conclusion": "success",
                }
            ],
        }
    )


class AdapterBoundaries(unittest.TestCase):
    def setUp(self) -> None:
        self.fx = RepositoryFixture(self)
        self.item = self.fx.add_evidence("spec_review")
        self.receipt = {
            name: copy.deepcopy(self.item[name])
            for name in (
                "kind",
                "actor",
                "subject_sha",
                "spec_hash",
                "plan_hash",
                "status",
                "ac_ids",
            )
        }
        self.receipt.update(schema_version=1, decision="Accepted synthetic decision")
        self.folder = self.fx.repo / ".git/process-artifacts"
        self.folder.mkdir()
        self.path = self.folder / "review.json"
        self.set_receipt(canonical(self.receipt))

    def set_receipt(self, raw: bytes) -> dict[str, str]:
        self.path.write_bytes(raw)
        self.item["source"] = {
            "kind": "local_artifact",
            "reference": "review.json",
            "sha256": bytes_digest(raw),
        }
        return {digest(self.item): bytes_digest(raw)}

    def collect(self, pins: Any = None, **kwargs: Any) -> Any:
        return collect_provider(
            self.fx.bundle(code=True),
            repo=self.fx.repo,
            review_receipts={} if pins is None else pins,
            **kwargs,
        )

    def error(self, code: str | None, fn: Any, *args: Any, **kwargs: Any) -> None:
        with self.assertRaises(IntegrationError) as caught:
            fn(*args, **kwargs)
        if code:
            self.assertEqual(caught.exception.code, code)
        self.assertNotIn("DO_NOT_DISCLOSE", str(caught.exception))

    def ci(self, count: int) -> MultiTransport:
        self.fx.evidence.clear()
        transport = MultiTransport(self.fx.candidate_sha)
        for run in range(1, count + 1):
            item = self.fx.add_evidence("ci")
            item["source"] = {
                "kind": "external",
                "reference": f"https://github.com/Poltava49/stella_android/actions/runs/{run}",
                "sha256": bytes_digest(expected_projection(run, self.fx.candidate_sha)),
            }
        return transport

    def test_collector_rechecks_exact_ci_digest_and_changed_job(self) -> None:
        transport = self.ci(1)
        item = self.fx.evidence[0]
        provider = self.collect(github_token=SYNTHETIC_CREDENTIAL, fetch=transport)
        self.assertEqual(provider.lookup(digest(item)).verdict, "verified")
        self.assertEqual(provider.lookup(digest(item)).origin, "github_api")
        self.assertEqual(len(transport.calls), 2)
        transport.job_id = 2
        self.error(
            "I_SOURCE", self.collect, github_token=SYNTHETIC_CREDENTIAL, fetch=transport
        )
        item["source"]["sha256"] = "f" * 64
        transport.job_id = 1
        self.error(
            "I_SOURCE", self.collect, github_token=SYNTHETIC_CREDENTIAL, fetch=transport
        )

    def test_http_request_budget_exactly_sixteen_and_no_seventeenth_call(self) -> None:
        transport = self.ci(8)
        self.collect(github_token=SYNTHETIC_CREDENTIAL, fetch=transport)
        self.assertEqual(len(transport.calls), 16)
        transport = self.ci(9)
        self.error(
            "I_LIMIT", self.collect, github_token=SYNTHETIC_CREDENTIAL, fetch=transport
        )
        self.assertEqual(len(transport.calls), 16)

    def test_nonpass_evidence_never_calls_transport(self) -> None:
        transport = self.ci(1)
        self.fx.evidence[0]["status"] = "fail"
        with patch.object(
            transport, "get", side_effect=AssertionError("unexpected network")
        ):
            provider = self.collect(fetch=transport)
        self.assertNotEqual(
            provider.lookup(digest(self.fx.evidence[0])).verdict, "verified"
        )

    def test_receipt_size_and_decision_boundaries(self) -> None:
        for length in (1, 8191, 8192):
            with self.subTest(length=length):
                self.receipt["decision"] = "x" * length
                pins = self.set_receipt(canonical(self.receipt))
                self.assertEqual(
                    self.collect(pins).lookup(digest(self.item)).verdict, "verified"
                )
        for text in ("", "x" * 8193):
            self.receipt["decision"] = text
            self.error(
                "I_SOURCE", self.collect, self.set_receipt(canonical(self.receipt))
            )
        self.receipt["decision"] = "ok"
        raw = canonical(self.receipt)
        for size in (1048575, 1048576):
            pins = self.set_receipt(raw + b" " * (size - len(raw)))
            self.assertEqual(
                self.collect(pins).lookup(digest(self.item)).verdict, "verified"
            )
        self.error(
            "I_LIMIT", self.collect, self.set_receipt(raw + b" " * (1048577 - len(raw)))
        )

    def test_receipt_strict_json_and_each_binding(self) -> None:
        raw = canonical(self.receipt)
        invalid = [
            b'{"schema_version":1,' + raw[1:],
            raw.replace(b'"schema_version":1', b'"schema_version":1.0'),
            raw.replace(b'"decision":"Accepted synthetic decision"', b'"decision":NaN'),
            b"\xff",
            b"{}{}",
        ]
        for data in invalid:
            with self.subTest(raw=data[:80]):
                self.error("I_SOURCE", self.collect, self.set_receipt(data))
        for name in tuple(self.receipt):
            with self.subTest(missing=name):
                changed = copy.deepcopy(self.receipt)
                del changed[name]
                self.error(
                    "I_SOURCE", self.collect, self.set_receipt(canonical(changed))
                )
        for name, value in (
            ("kind", "code_review"),
            ("actor", "someone"),
            ("subject_sha", "f" * 40),
            ("spec_hash", "f" * 64),
            ("plan_hash", "e" * 64),
            ("status", "fail"),
            ("ac_ids", ["AC-99"]),
            ("schema_version", True),
        ):
            with self.subTest(mismatch=name):
                changed = {**self.receipt, name: value}
                self.error(
                    "I_SOURCE", self.collect, self.set_receipt(canonical(changed))
                )

    def test_pin_map_and_bundle_closed_types_and_limits(self) -> None:
        pin_cases: list[Any] = [
            [],
            {"bad": "f" * 64},
            {"f" * 64: False},
            {f"{i:064x}": "e" * 64 for i in range(65)},
        ]
        for pins in pin_cases:
            self.error("I_SCHEMA", self.collect, pins)
        for edit in ("unknown", "type"):
            bundle = self.fx.bundle(code=True)
            if edit == "unknown":
                bundle["verified"] = True
            else:
                bundle["evidence"] = False
            self.error(
                "I_SCHEMA",
                collect_provider,
                bundle,
                repo=self.fx.repo,
                review_receipts={},
            )

    def test_ci_reference_host_query_fragment_and_shell_never_execute(self) -> None:
        transport = self.ci(1)
        original = self.fx.evidence[0]["source"]["reference"]
        for value in (
            original.replace("github.com", "other.example"),
            original + "?x=1",
            original + "#x",
            original.rsplit("/", 1)[0] + "/0",
            original.replace("Poltava49", "other"),
            original.rsplit("/", 1)[0] + "/$(touch SHOULD_NOT_EXIST)",
        ):
            self.fx.evidence[0]["source"]["reference"] = value
            self.error(
                None, self.collect, github_token=SYNTHETIC_CREDENTIAL, fetch=transport
            )
        self.assertEqual(transport.calls, [])
        self.assertFalse((self.fx.repo / "SHOULD_NOT_EXIST").exists())

    def test_http_error_codes_do_not_redirect_or_disclose_credentials(self) -> None:
        for status in (301, 302, 307, 308, 403, 404, 429, 500, 503):
            with (
                self.subTest(status=status),
                patch("tools.process.integration.http.client.HTTPSConnection") as conn,
            ):
                conn.return_value.getresponse.return_value.status = status
                self.error(
                    "I_ENV",
                    fetch_ci_proof,
                    1,
                    subject_sha=self.fx.candidate_sha,
                    kind="ci",
                    github_token=SYNTHETIC_CREDENTIAL,
                )
                self.assertEqual(conn.call_count, 1)
                self.assertEqual(conn.call_args.args[0], "api.github.com")
                conn.return_value.getresponse.return_value.read.assert_not_called()
                conn.return_value.close.assert_called_once()

    def test_proof_all_statuses_fields_jobs_and_hundred_boundary(self) -> None:
        transport = SingleTransport()

        def proof() -> Any:
            return fetch_ci_proof(
                123,
                subject_sha="a" * 40,
                kind="ci",
                github_token=SYNTHETIC_CREDENTIAL,
                fetch=transport,
            )

        original = copy.deepcopy(transport.run)
        for field in tuple(original):
            with self.subTest(missing=field):
                transport.run = copy.deepcopy(original)
                del transport.run[field]
                self.error("I_SOURCE", proof)
        for field, values in (
            ("status", ["queued", "cancelled", "failure", "skipped", "unknown", False]),
            ("conclusion", ["cancelled", "failure", "skipped", "unknown", None]),
            ("id", [124, True, "123"]),
            ("head_branch", ["", False]),
            ("event", ["", False]),
        ):
            for value in values:
                transport.run = {**original, field: value}
                self.error("I_SOURCE", proof)
        transport.run = original
        job = {"id": 1, "name": "check", "status": "completed", "conclusion": "success"}
        hundred = [job] + [
            {**job, "id": i, "name": f"other-{i}"} for i in range(2, 101)
        ]
        transport.jobs = {"total_count": 100, "jobs": hundred[::-1]}
        parsed = json.loads(proof().canonical_bytes)
        self.assertEqual(len(parsed["jobs"]), 100)
        self.assertEqual([x["id"] for x in parsed["jobs"]], list(range(1, 101)))
        for jobs in (
            [job, {**job, "id": 2}],
            [{**job, "name": "other"}],
            [job, job],
            [{**job, "status": "queued"}],
            [{**job, "conclusion": "failure"}],
            [{**job, "id": True}],
        ):
            transport.jobs = {"total_count": len(jobs), "jobs": jobs}
            self.error("I_SOURCE", proof)

    def test_subject_kind_and_http_exact_size(self) -> None:
        transport = MultiTransport(self.fx.candidate_sha)
        for field, value in (
            ("subject_sha", "F" * 40),
            ("subject_sha", False),
            ("kind", "external"),
            ("kind", True),
        ):
            kwargs: dict[str, Any] = {
                "subject_sha": self.fx.candidate_sha,
                "kind": "ci",
                "github_token": SYNTHETIC_CREDENTIAL,
                "fetch": transport,
            }
            kwargs[field] = value
            self.error("I_SCHEMA", fetch_ci_proof, 1, **kwargs)
        original_get = transport.get

        def padded(path: str, **kwargs: Any) -> bytes:
            raw = original_get(path, **kwargs)
            if "/jobs?" not in path:
                return raw + b" " * (4194304 - len(raw))
            return raw

        with patch.object(transport, "get", side_effect=padded):
            proof = fetch_ci_proof(
                1,
                subject_sha=self.fx.candidate_sha,
                kind="ci",
                github_token=SYNTHETIC_CREDENTIAL,
                fetch=transport,
            )
        self.assertEqual(
            proof.canonical_bytes, expected_projection(1, self.fx.candidate_sha)
        )

    def test_receipt_parent_symlink_missing_and_untrusted_paths(self) -> None:
        pins = self.set_receipt(canonical(self.receipt))
        self.path.unlink()
        self.error("I_ENV", self.collect, pins)
        self.set_receipt(canonical(self.receipt))
        nested = self.folder / "nested"
        nested.symlink_to(self.folder, target_is_directory=True)
        self.item["source"]["reference"] = "nested/review.json"
        self.error(
            "I_SOURCE", self.collect, {digest(self.item): self.item["source"]["sha256"]}
        )
        for reference in ("../outside.json", str(self.path), "nested/../review.json"):
            self.item["source"]["reference"] = reference
            self.error(
                None, self.collect, {digest(self.item): self.item["source"]["sha256"]}
            )

    def test_transport_timeout_and_private_payload(self) -> None:
        transport = MultiTransport(self.fx.candidate_sha)
        for exc in (TimeoutError("DO_NOT_DISCLOSE"), OSError("DO_NOT_DISCLOSE")):
            with patch.object(transport, "get", side_effect=exc):
                self.error(
                    "I_ENV",
                    fetch_ci_proof,
                    1,
                    subject_sha=self.fx.candidate_sha,
                    kind="ci",
                    github_token=SYNTHETIC_CREDENTIAL,
                    fetch=transport,
                )
        self.receipt["decision"] = {"DO_NOT_DISCLOSE": True}
        self.error("I_SOURCE", self.collect, self.set_receipt(canonical(self.receipt)))

    def test_collected_observations_are_immutable_and_lookup_never_performs_io(
        self,
    ) -> None:
        transport = self.ci(1)
        hashed = digest(self.fx.evidence[0])
        provider = self.collect(github_token=SYNTHETIC_CREDENTIAL, fetch=transport)
        with patch.object(
            transport, "get", side_effect=AssertionError("unexpected network")
        ):
            first = provider.lookup(hashed)
            self.assertEqual(provider.lookup(hashed), first)
            self.assertEqual(first.verdict, "verified")
            self.assertNotEqual(provider.lookup("f" * 64).verdict, "verified")
        for field in ("verdict", "origin", "evidence_hash"):
            with self.assertRaises((AttributeError, TypeError)):
                setattr(first, field, "forged")
        self.assertEqual(provider.lookup(hashed).verdict, "verified")


class ProjectAcceptedCases(unittest.TestCase):
    def setUp(self) -> None:
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        for name in ("agents", "docs", ".github"):
            shutil.copytree(ROOT / name, self.root / name)
        for name in ("AGENTS.md", "README.md", "Makefile"):
            shutil.copyfile(ROOT / name, self.root / name)
        if (ROOT / "gradlew").is_file():
            for marker in ("app/build.gradle.kts", "settings.gradle.kts", "gradlew"):
                target = self.root / marker
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / marker, target)

    def test_tools_document_operation_mismatch_is_rejected(self) -> None:
        self.assertEqual(validate_project(self.root), [])
        path = self.root / "agents/tester/TOOLS.md"
        text = path.read_text()
        self.assertIn("record_evidence", text)
        path.write_text(text.replace("record_evidence", "run_shell"))
        self.assertTrue(validate_project(self.root))

    def test_real_make_process_failure_propagates(self) -> None:
        # Execute only a synthetic temporary recipe, never commands from JSON data.
        (self.root / "Makefile").write_text(
            ".PHONY: check process-check\ncheck:\n\t$(MAKE) process-check\nprocess-check:\n\tfalse\n"
        )
        make = shutil.which("make")
        if make is None:
            self.fail("Required Make executable unavailable")
        # Fixed argv executes only this test's literal temporary recipe.
        result = subprocess.run(  # noqa: S603
            [make, "-C", str(self.root), "check"],
            capture_output=True,
            timeout=5,
            check=False,
        )
        self.assertNotEqual(result.returncode, 0)

    def test_all_twelve_role_files_are_required(self) -> None:
        for role in (
            "technical-writer",
            "architect",
            "developer",
            "tester",
            "reviewer",
            "integrator",
        ):
            for name in ("INSTRUCTIONS.md", "TOOLS.md"):
                path = self.root / "agents" / role / name
                original = path.read_bytes()
                path.unlink()
                self.assertTrue(validate_project(self.root), str(path))
                path.write_bytes(original)

    def test_registry_types_duplicates_symlink_and_size(self) -> None:
        path = self.root / "agents/tools.json"
        original = path.read_bytes()
        obj = json.loads(original)
        for value in (True, 1.0, 2):
            path.write_bytes(canonical({**obj, "schema_version": value}))
            self.assertTrue(validate_project(self.root))
        for raw in (
            original.replace(b'"schema_version": 1', b'"schema_version": NaN'),
            original + b" " * 1048576,
        ):
            path.write_bytes(raw)
            self.assertTrue(validate_project(self.root))
        changed = copy.deepcopy(obj)
        changed["operations"].append(changed["operations"][0])
        path.write_bytes(canonical(changed))
        self.assertTrue(validate_project(self.root))
        changed = copy.deepcopy(obj)
        changed["roles"]["tester"]["operations"] = ["validate_spec"]
        path.write_bytes(canonical(changed))
        self.assertTrue(validate_project(self.root))
        variants = []
        changed = copy.deepcopy(obj)
        changed["roles"]["extra"] = copy.deepcopy(changed["roles"]["tester"])
        variants.append(changed)
        for field in ("instructions", "tools_doc", "operations"):
            changed = copy.deepcopy(obj)
            del changed["roles"]["tester"][field]
            variants.append(changed)
        changed = copy.deepcopy(obj)
        changed["roles"]["tester"]["extra"] = True
        variants.append(changed)
        changed = copy.deepcopy(obj)
        changed["roles"]["tester"]["operations"].append("validate_spec")
        variants.append(changed)
        for changed in variants:
            path.write_bytes(canonical(changed))
            self.assertTrue(validate_project(self.root))
        path.unlink()
        outside = self.root / "registry.json"
        outside.write_bytes(original)
        path.symlink_to(outside)
        self.assertTrue(validate_project(self.root))

    def test_all_workflow_policy_negative_fields(self) -> None:
        path = self.root / ".github/workflows/check.yml"
        initial = yaml.safe_load(path.read_text())
        variants: list[tuple[str, Any]] = []
        for field in ("if", "continue-on-error", "needs", "defaults", "shell"):
            obj = copy.deepcopy(initial)
            obj["jobs"]["check"][field] = "invalid"
            variants.append((field, obj))
        for field, value in (("runs-on", "ubuntu-latest"), ("timeout-minutes", 6)):
            obj = copy.deepcopy(initial)
            obj["jobs"]["check"][field] = value
            variants.append((field, obj))
        for field, value in (("fetch-depth", False), ("persist-credentials", True)):
            obj = copy.deepcopy(initial)
            obj["jobs"]["check"]["steps"][0]["with"][field] = value
            variants.append((field, obj))
        for run in ("# make check", "make check\ntrue", "make check; true"):
            obj = copy.deepcopy(initial)
            obj["jobs"]["check"]["steps"][-1]["run"] = run
            variants.append((run, obj))
        obj = copy.deepcopy(initial)
        obj["jobs"]["check"]["steps"][1]["run"] = "pipx install uv==0.11.12"
        variants.append(("uvpin", obj))
        obj = copy.deepcopy(initial)
        obj["jobs"]["check"]["steps"].reverse()
        variants.append(("steporder", obj))
        obj = copy.deepcopy(initial)
        obj["unknown"] = True
        variants.append(("unknownroot", obj))
        obj = copy.deepcopy(initial)
        trigger = "on" if "on" in obj else True
        obj[trigger] = {"push": {"branches": ["other"]}}
        variants.append(("triggers", obj))
        for name, obj in variants:
            with self.subTest(name=name):
                path.write_text(yaml.safe_dump(obj))
                self.assertTrue(validate_project(self.root), name)
        path.write_text("name: [malformed")
        self.assertTrue(validate_project(self.root))

    def test_dynamic_make_directives_fail_closed(self) -> None:
        path = self.root / "Makefile"
        original = path.read_text()
        for extra in ("ifeq (a,a)\nendif", "$(eval check:)", "define X\ntrue\nendef"):
            path.write_text(original + "\n" + extra + "\n")
            self.assertTrue(validate_project(self.root), extra)

    def test_valid_registry_exact_one_mib_and_invalid_cli_canonical_exit_one(
        self,
    ) -> None:
        path = self.root / "agents/tools.json"
        original = path.read_bytes()
        for size in (1048575, 1048576):
            path.write_bytes(original + b" " * (size - len(original)))
            self.assertEqual(validate_project(self.root), [])
        path.write_bytes(original + b" " * (1048577 - len(original)))
        before = {
            str(p.relative_to(self.root)): p.read_bytes()
            for p in self.root.rglob("*")
            if p.is_file()
        }
        # Fixed module/argv; the only path is a temporary directory owned by this test.
        result = subprocess.run(  # noqa: S603
            [sys.executable, "-m", "tools.process.project", "--repo", str(self.root)],
            cwd=ROOT,
            capture_output=True,
            timeout=5,
            check=False,
        )
        self.assertEqual(result.returncode, 1)
        response = json.loads(result.stdout)
        self.assertFalse(response["ok"])
        self.assertTrue(response["errors"])
        self.assertEqual(response["errors"], sorted(set(response["errors"])))
        self.assertEqual(result.stdout, canonical(response) + b"\n")
        self.assertEqual(
            {
                str(p.relative_to(self.root)): p.read_bytes()
                for p in self.root.rglob("*")
                if p.is_file()
            },
            before,
        )

    def test_remaining_workflow_depth_credentials_extra_jobs_and_step_count(
        self,
    ) -> None:
        path = self.root / ".github/workflows/check.yml"
        initial = yaml.safe_load(path.read_text())
        variants: list[tuple[str, Any]] = []
        obj = copy.deepcopy(initial)
        del obj["jobs"]["check"]["steps"][0]["with"]["fetch-depth"]
        variants.append(("missingdepth", obj))
        obj = copy.deepcopy(initial)
        obj["jobs"]["check"]["steps"].append({"run": "true"})
        variants.append(("extrastep", obj))
        obj = copy.deepcopy(initial)
        obj["jobs"]["check"]["steps"].pop(1)
        variants.append(("missingstep", obj))
        obj = copy.deepcopy(initial)
        obj["jobs"]["android"] = {
            "runs-on": "ubuntu-24.04",
            "permissions": {"contents": "write"},
            "steps": [{"uses": "owner/action@" + "a" * 40}],
        }
        variants.append(("extrajobwrite", obj))
        for name, obj in variants:
            with self.subTest(name=name):
                path.write_text(yaml.safe_dump(obj))
                self.assertTrue(validate_project(self.root), name)


if __name__ == "__main__":
    unittest.main()
