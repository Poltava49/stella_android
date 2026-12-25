"""Independent #33 policy and trusted-evidence tests; no real network is used."""

from __future__ import annotations

import copy
import json
import os
import shutil
import tempfile
import unittest
from pathlib import Path
from typing import Any
from unittest.mock import patch

import yaml

from test_process_fixtures import RepositoryFixture, bytes_digest, canonical, digest
from tools.process.integration import IntegrationError, collect_provider, fetch_ci_proof
from tools.process.project import validate_project

ROOT = Path(__file__).resolve().parent
SUBJECT = "a" * 40
# Deliberately fake credential used only by the injected transport.
SYNTHETIC_CREDENTIAL = "SECRET_SENTINEL"


class Transport:
    def __init__(self) -> None:
        self.run: dict[str, Any] = {
            "id": 123,
            "head_sha": SUBJECT,
            "head_repository": {"full_name": "Poltava49/stella_android"},
            "path": ".github/workflows/check.yml",
            "head_branch": "feature",
            "event": "pull_request",
            "status": "completed",
            "conclusion": "success",
        }
        self.jobs: dict[str, Any] = {
            "total_count": 1,
            "jobs": [
                {
                    "id": 2,
                    "name": "check",
                    "status": "completed",
                    "conclusion": "success",
                }
            ],
        }
        self.calls: list[str] = []
        self.raw: bytes | None = None

    def get(self, path: str, *, token: str, timeout: float, max_bytes: int) -> bytes:
        if not path.startswith("repos/Poltava49/stella_android/actions/runs/"):
            raise AssertionError("Noncanonical API path")
        if not 0 < timeout <= 10 or max_bytes != 4_194_304:
            raise AssertionError("Unbounded network request")
        self.calls.append(path)
        if self.raw is not None:
            return self.raw
        return canonical(self.jobs if path.endswith("/jobs?per_page=100") else self.run)


class IndependentProofTests(unittest.TestCase):
    def setUp(self) -> None:
        self.fetch = Transport()

    def error(self, code: str, function: Any, *args: Any, **kwargs: Any) -> None:
        with self.assertRaises(IntegrationError) as caught:
            function(*args, **kwargs)
        self.assertEqual(caught.exception.code, code)
        self.assertNotIn("SECRET_SENTINEL", str(caught.exception))

    def proof(self, *, kind: str = "ci") -> Any:
        return fetch_ci_proof(
            123,
            subject_sha=SUBJECT,
            kind=kind,
            github_token=SYNTHETIC_CREDENTIAL,
            fetch=self.fetch,
            clock=lambda: 0.0,
        )

    def test_exact_projection_digest_and_extra_external_fields(self) -> None:
        expected = {
            "schema_version": 1,
            "run_id": 123,
            "head_sha": SUBJECT,
            "repository": "Poltava49/stella_android",
            "workflow_path": ".github/workflows/check.yml",
            "head_branch": "feature",
            "event": "pull_request",
            "status": "completed",
            "conclusion": "success",
            "jobs": self.fetch.jobs["jobs"],
        }
        proof = self.proof()
        self.assertEqual(proof.canonical_bytes, canonical(expected))
        self.assertEqual(proof.sha256, bytes_digest(canonical(expected)))
        self.assertEqual(
            proof.reference,
            "https://github.com/Poltava49/stella_android/actions/runs/123",
        )
        self.fetch.run["irrelevant_extension"] = "ignored external field"
        self.assertEqual(self.proof(), proof)
        with self.assertRaises((AttributeError, TypeError)):
            proof.sha256 = "f" * 64

    def test_wrong_subject_repository_path_and_status_never_verify(self) -> None:
        for field, value in (
            ("head_sha", "b" * 40),
            ("path", "other.yml"),
            ("status", "in_progress"),
            ("conclusion", "failure"),
            ("head_repository", {"full_name": "other/repo"}),
        ):
            with self.subTest(field=field):
                saved = copy.deepcopy(self.fetch.run)
                self.fetch.run[field] = value
                self.error("I_SOURCE", self.proof)
                self.fetch.run = saved

    def test_jobs_limit_coverage_and_no_hidden_pagination(self) -> None:
        for jobs in (
            {"total_count": 101, "jobs": []},
            {"total_count": 2, "jobs": self.fetch.jobs["jobs"]},
            {"total_count": 0, "jobs": []},
            {
                "total_count": 1,
                "jobs": [
                    {
                        "id": 2,
                        "name": "check",
                        "status": "completed",
                        "conclusion": "skipped",
                    }
                ],
            },
        ):
            with self.subTest(jobs=jobs):
                self.fetch.jobs = jobs
                with self.assertRaises(IntegrationError):
                    self.proof()
        self.assertTrue(all("page=2" not in call for call in self.fetch.calls))

    def test_main_ci_needs_main_push(self) -> None:
        self.error("I_SOURCE", self.proof, kind="main_ci")
        self.fetch.run.update(head_branch="main", event="push")
        self.assertEqual(
            json.loads(self.proof(kind="main_ci").canonical_bytes)["event"], "push"
        )

    def test_strict_ids_types_and_http_size(self) -> None:
        for value in (True, 0, -1, 10**20):
            with self.subTest(value=value):
                self.error(
                    "I_SCHEMA",
                    fetch_ci_proof,
                    value,
                    subject_sha=SUBJECT,
                    kind="ci",
                    github_token=SYNTHETIC_CREDENTIAL,
                    fetch=self.fetch,
                )
        self.fetch.raw = b"x" * 4_194_305
        self.error("I_LIMIT", self.proof)

    def test_duplicate_keys_malformed_response_and_transport_failure(self) -> None:
        for raw in (b'{"id":1,"id":2}', b'{"id":NaN}', b"\xff", b"{"):
            self.fetch.raw = raw
            self.error("I_SOURCE", self.proof)
        with patch.object(self.fetch, "get", side_effect=OSError("SECRET_SENTINEL")):
            self.error("I_ENV", self.proof)

    def test_deadline_is_injected_and_no_retry_occurs(self) -> None:
        times = iter((0.0, 31.0))
        self.error(
            "I_ENV",
            fetch_ci_proof,
            123,
            subject_sha=SUBJECT,
            kind="ci",
            github_token=SYNTHETIC_CREDENTIAL,
            fetch=self.fetch,
            clock=lambda: next(times),
        )
        self.assertEqual(self.fetch.calls, [])

    def test_default_https_never_follows_redirect_or_exposes_token(self) -> None:
        with patch(
            "tools.process.integration.http.client.HTTPSConnection"
        ) as connection:
            connection.return_value.getresponse.return_value.status = 302
            self.error(
                "I_ENV",
                fetch_ci_proof,
                123,
                subject_sha=SUBJECT,
                kind="ci",
                github_token=SYNTHETIC_CREDENTIAL,
            )
            self.assertEqual(connection.call_count, 1)
            self.assertEqual(connection.call_args.args[0], "api.github.com")
            connection.return_value.close.assert_called_once()


class IndependentReceiptTests(unittest.TestCase):
    def setUp(self) -> None:
        self.fx = RepositoryFixture(self)
        self.item = self.fx.add_evidence("spec_review")
        self.root = self.fx.repo / ".git" / "process-artifacts"
        self.root.mkdir()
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
        self.receipt.update(schema_version=1, decision="Independent synthetic decision")
        self.path = self.root / "review.json"
        self.path.write_bytes(canonical(self.receipt))
        self.item["source"] = {
            "kind": "local_artifact",
            "reference": "review.json",
            "sha256": bytes_digest(self.path.read_bytes()),
        }

    def provider(self, pins: dict[str, str] | None = None) -> Any:
        return collect_provider(
            self.fx.bundle(code=True),
            repo=self.fx.repo,
            review_receipts={} if pins is None else pins,
        )

    def pins(self) -> dict[str, str]:
        return {digest(self.item): bytes_digest(self.path.read_bytes())}

    def test_explicit_pin_is_required_and_lookup_is_cached(self) -> None:
        hashed = digest(self.item)
        self.assertEqual(self.provider().lookup(hashed).verdict, "unverified")
        provider = self.provider(self.pins())
        self.path.unlink()
        observation = provider.lookup(hashed)
        self.assertEqual(
            (observation.verdict, observation.origin), ("verified", "integrator_record")
        )
        self.assertNotEqual(provider.lookup("f" * 64).verdict, "verified")

    def test_changed_bytes_pin_subject_and_unknown_fields_refuse(self) -> None:
        pins = self.pins()
        self.path.write_bytes(self.path.read_bytes() + b" ")
        with self.assertRaises(IntegrationError):
            self.provider(pins)
        for field, value in (
            ("subject_sha", "f" * 40),
            ("verified", True),
            ("actor", "forged"),
        ):
            changed = copy.deepcopy(self.receipt)
            changed[field] = value
            self.path.write_bytes(canonical(changed))
            self.item["source"]["sha256"] = bytes_digest(self.path.read_bytes())
            with self.assertRaises(IntegrationError):
                self.provider(self.pins())

    def test_unknown_pin_is_not_trusted_context_for_other_evidence(self) -> None:
        with self.assertRaises(IntegrationError) as caught:
            self.provider({"f" * 64: "e" * 64})
        self.assertEqual(caught.exception.code, "I_SCHEMA")

    def test_receipt_shell_text_is_data_and_symlink_escape_is_refused(self) -> None:
        self.receipt["decision"] = "$(touch SHOULD_NOT_EXIST)"
        self.path.write_bytes(canonical(self.receipt))
        self.item["source"]["sha256"] = bytes_digest(self.path.read_bytes())
        self.assertEqual(
            self.provider(self.pins()).lookup(digest(self.item)).verdict, "verified"
        )
        self.assertFalse((self.fx.repo / "SHOULD_NOT_EXIST").exists())
        outside = self.fx.base / "outside.json"
        shutil.copyfile(self.path, outside)
        self.path.unlink()
        self.path.symlink_to(outside)
        with self.assertRaises(IntegrationError):
            self.provider(self.pins())

    def test_receipt_reads_stop_at_shared_injected_deadline(self) -> None:
        from tools.process import files

        elapsed = [0.0]
        reads: list[int] = []
        real_read_file = files.read_file
        real_read = os.read

        def timed_read(fd: int, maximum: int) -> bytes:
            reads.append(fd)
            result = real_read(fd, maximum)
            # The first chunk consumes the remaining overall operation budget.
            elapsed[0] = 31.0
            return result

        def timed_file(*args: Any, **kwargs: Any) -> bytes:
            with patch.object(os, "read", side_effect=timed_read):
                return real_read_file(*args, **kwargs)

        with patch.object(files, "read_file", side_effect=timed_file):
            with self.assertRaises(IntegrationError) as caught:
                collect_provider(
                    self.fx.bundle(code=True),
                    repo=self.fx.repo,
                    review_receipts=self.pins(),
                    clock=lambda: elapsed[0],
                )
        self.assertEqual(caught.exception.code, "I_ENV")
        # Checking only after reading the entire file exceeds the shared deadline.
        self.assertEqual(len(reads), 1)

    def test_pass_ci_without_token_is_not_success(self) -> None:
        self.fx.evidence.clear()
        item = self.fx.add_evidence("ci")
        item["source"]["reference"] = (
            "https://github.com/Poltava49/stella_android/actions/runs/123"
        )
        with self.assertRaises(IntegrationError) as caught:
            self.provider()
        self.assertEqual(caught.exception.code, "I_UNVERIFIED")


class IndependentProjectPolicyTests(unittest.TestCase):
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

    def test_valid_project_is_nonmutating(self) -> None:
        before = {
            str(p.relative_to(self.root)): p.read_bytes()
            for p in self.root.rglob("*")
            if p.is_file()
        }
        self.assertEqual(validate_project(self.root), [])
        self.assertEqual(
            {
                str(p.relative_to(self.root)): p.read_bytes()
                for p in self.root.rglob("*")
                if p.is_file()
            },
            before,
        )

    def test_registry_unknown_role_operation_path_and_fields(self) -> None:
        path = self.root / "agents/tools.json"
        initial = json.loads(path.read_bytes())
        for change in ("role", "operation", "path", "extra"):
            registry = copy.deepcopy(initial)
            if change == "role":
                del registry["roles"]["tester"]
            elif change == "operation":
                registry["operations"].append("execute")
            elif change == "path":
                registry["roles"]["tester"]["instructions"] = "AGENTS.md"
            else:
                registry["verified"] = True
            path.write_bytes(canonical(registry))
            self.assertTrue(validate_project(self.root), change)

    def test_actual_make_recipe_cannot_be_replaced_by_comment_or_other_target(
        self,
    ) -> None:
        path = self.root / "Makefile"
        initial = path.read_text()
        self.assertIn("\t$(MAKE) process-check", initial)
        for replacement in ("\t# $(MAKE) process-check", "\ttrue", ""):
            path.write_text(initial.replace("\t$(MAKE) process-check", replacement))
            self.assertTrue(validate_project(self.root))
        path.write_text(initial + "\ninclude evil.mk\n")
        self.assertTrue(validate_project(self.root))

    def test_required_make_targets_remain_phony_with_existing_files(self) -> None:
        path = self.root / "Makefile"
        initial = path.read_text()
        for missing in ("setup", "check", "process-check"):
            with self.subTest(missing=missing):
                first, rest = initial.split("\n", 1)
                path.write_text(first.replace(" " + missing, "") + "\n" + rest)
                for name, mtime in (("setup", 1), ("check", 2), ("process-check", 3)):
                    target = self.root / name
                    target.touch()
                    os.utime(target, (mtime, mtime))
                self.assertTrue(validate_project(self.root), missing)

    def test_special_make_targets_cannot_ignore_failures_or_change_shell_scope(
        self,
    ) -> None:
        path = self.root / "Makefile"
        initial = path.read_text()
        variants = {
            "IGNORE target": initial + "\n.IGNORE:\n",
            "ONESHELL target": initial + "\n.ONESHELL:\n",
            "IGNORE phony prerequisite": initial.replace(
                ".PHONY: setup format check process-check",
                ".PHONY: setup format check process-check .IGNORE",
            ),
            "IGNORE setup prerequisite": initial.replace(
                "setup:\n", "setup: .IGNORE\n"
            ),
        }
        for name, makefile in variants.items():
            with self.subTest(variant=name):
                path.write_text(makefile)
                self.assertTrue(validate_project(self.root), name)

    def test_workflow_bypass_variants_are_rejected(self) -> None:
        path = self.root / ".github/workflows/check.yml"
        initial = yaml.safe_load(path.read_text())
        for variant in (
            "true",
            "if",
            "continue",
            "head",
            "depth",
            "write",
            "pin",
            "timeout",
        ):
            workflow = copy.deepcopy(initial)
            job = workflow["jobs"]["check"]
            if variant == "true":
                job["steps"][-1]["run"] = "true"
            elif variant == "if":
                job["if"] = "false"
            elif variant == "continue":
                job["steps"][-1]["continue-on-error"] = True
            elif variant == "head":
                job["steps"][0]["with"]["ref"] = "main"
            elif variant == "depth":
                job["steps"][0]["with"]["fetch-depth"] = 1
            elif variant == "write":
                workflow["permissions"]["contents"] = "write"
            elif variant == "pin":
                job["steps"][0]["uses"] = "actions/checkout@main"
            else:
                del job["timeout-minutes"]
            path.write_text(yaml.safe_dump(workflow))
            self.assertTrue(validate_project(self.root), variant)
        path.write_text("name: A\nname: B\n")
        self.assertTrue(validate_project(self.root))

    def test_role_markdown_broken_links_and_spaces_are_checked(self) -> None:
        path = self.root / "agents/tester/INSTRUCTIONS.md"
        with path.open("a") as stream:
            stream.write("\n[Broken](missing.md)  \n")
        self.assertTrue(validate_project(self.root))


if __name__ == "__main__":
    unittest.main()
