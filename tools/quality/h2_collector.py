"""Full H2 collector candidate. No grant supplied; no import-time subprocess.
Uses unchanged Q7 v1.1 closed artifact validators and accepted h2_control primitives.
PREPARING is exposed for separate ROOT approval; this module NEVER writes approval.
"""

from __future__ import annotations
from typing import Any
import base64
import importlib.util
import json
from pathlib import Path
import re
import time
import zipfile
from tools.quality import h2_control as control, h2_budget

REPO = Path(__file__).resolve().parents[2]
APPROVAL_REPO = REPO
BUDGET_SOURCE_SHA256 = (
    "bd998bd0522ba9594547246c36f1181129f3f58eabc2f00a49cd846390e731d9"
)
PACKET_FIELDS = {
    "schema_version",
    "actor",
    "authorized",
    "purpose",
    "candidate_sha",
    "glue_sha256",
    "control_sha256",
    "validator_sha256",
    "inner_grant_path",
    "inner_grant_sha256",
    "manifest_path",
    "manifest_sha256",
    "preflight_dir",
    "prompt_proof_path",
    "prompt_proof_sha256",
    "prompt_helper_files",
    "publisher_sha256",
    "approval_source_sha256",
    "source_repository",
    "approval_repository",
}
need = control._need
sha = control.sha
save = control._save
write = control._write
obj = control._json


def load_packet(path: Path, trusted_sha256: str) -> dict[str, Any]:
    global REPO, APPROVAL_REPO
    raw = Path(path).read_bytes()
    need(control._hash(trusted_sha256) and sha(raw) == trusted_sha256, "PACKET_HASH")
    need(
        sha(Path(h2_budget.__file__).read_bytes()) == BUDGET_SOURCE_SHA256,
        "BUDGET_SOURCE_PIN",
    )
    p = obj(raw)
    need(set(p) == PACKET_FIELDS, "PACKET_SCHEMA")
    need(
        type(p["schema_version"]) is int
        and p["schema_version"] == 1
        and (p["actor"] == "root")
        and (p["authorized"] is True)
        and (p["purpose"] == "H2_FULL_COLLECTOR_ONE_INVOCATION"),
        "PACKET_AUTH",
    )
    for field in ("source_repository", "approval_repository"):
        q = Path(p[field])
        need(q.is_absolute() and q.resolve() == q and q.is_dir(), "REPOSITORY_PATH")
    REPO = Path(p["source_repository"])
    APPROVAL_REPO = Path(p["approval_repository"])
    need(
        p["candidate_sha"] == control.CANDIDATE
        and p["glue_sha256"] == sha(Path(__file__).read_bytes())
        and (p["control_sha256"] == sha(Path(control.__file__).read_bytes())),
        "SOURCE_TOOL_PINS",
    )
    need(
        p["validator_sha256"]
        == sha((REPO / "tools/quality/q7_artifacts.py").read_bytes()),
        "VALIDATOR_PIN",
    )
    need(
        p["manifest_sha256"] == sha(Path(p["manifest_path"]).read_bytes()),
        "MANIFEST_PIN",
    )
    need(
        p["prompt_proof_sha256"] == sha(Path(p["prompt_proof_path"]).read_bytes()),
        "PROMPT_PROOF_PIN",
    )
    need(
        p["publisher_sha256"]
        == sha(Path(__file__).with_name("h2_publish.py").read_bytes()),
        "PUBLISHER_TOOL_PIN",
    )
    need(
        p["approval_source_sha256"]
        == sha((APPROVAL_REPO / "tools/quality/q7_approval.py").read_bytes()),
        "APPROVAL_SOURCE_PIN",
    )
    return p


class Collector:
    """Construct only from externally verified load_packet result. Fake runner for tests."""

    def __init__(
        self,
        packet: dict[str, Any],
        work: Path,
        *,
        runner: Any = None,
        launcher: Any = None,
        resume: Any = False,
    ) -> None:
        self.packet = packet
        need(
            sha(Path(h2_budget.__file__).read_bytes()) == BUDGET_SOURCE_SHA256,
            "BUDGET_SOURCE_PIN",
        )
        self.work = Path(work)
        self.runner = runner
        self.launcher = launcher
        need(
            str(self.work) == packet["preflight_dir"]
            and self.work.is_absolute()
            and (self.work.resolve() == self.work),
            "PREFLIGHT_DIR",
        )
        self.resumed = resume
        if resume:
            need(
                self.work.is_dir() and (not self.work.is_symlink()),
                "EXISTING_APPROVAL_WORK",
            )
        else:
            self.work.mkdir()
        self.start = time.monotonic()
        self.clock_seen = self.start
        self.deadline = self.start + 1200
        self.g, self.m, _, _ = control._validated(
            Path(packet["inner_grant_path"]),
            Path(packet["manifest_path"]),
            packet["inner_grant_sha256"],
        )
        self.deadline = self.start + self.g["outer_max_seconds"]
        self.journal = Path(self.g["journal_path"])
        self.remote = "no_backup/q7-runs/" + self.g["run_id"]
        need(self.work.name == self.g["run_id"], "OWNED_RUN_DIR")
        self.saved = {}
        self.latest = None
        self.ready = False
        path = REPO / "tools/quality/q7_artifacts.py"
        need(packet["validator_sha256"] == sha(path.read_bytes()), "VALIDATOR_PIN")
        spec = importlib.util.spec_from_file_location("h2_pinned_q7_artifacts", path)
        if spec is None or spec.loader is None:
            raise control.CollectionFailure(
                {"state": "REFUSED", "reason": "VALIDATOR_LOADER"}
            )
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        self.validate_run = mod.validate_run
        self.validate_checkpoints = mod.validate_checkpoints
        if resume:
            original = obj((self.work / "collector.intent.json").read_bytes())
            need(
                original["packet"] == packet and original["run_id"] == self.g["run_id"],
                "ORIGINAL_COLLECTOR_BINDING",
            )
            self.start = original["start_monotonic"]
            self.deadline = original["deadline_monotonic"]
            need(
                self.start <= time.monotonic() < self.deadline,
                "ORIGINAL_APPROVAL_ENVELOPE",
            )
        else:
            save(
                self.work / "collector.intent.json",
                {
                    "packet": packet,
                    "run_id": self.g["run_id"],
                    "start_monotonic": self.start,
                    "deadline_monotonic": self.deadline,
                    "generation_budget_granted_by_collector": False,
                },
            )
        self.phase = "publisher" if resume else "preflight"
        self.budget = h2_budget.Budget(
            self.work / "commands",
            {
                "run_id": self.g["run_id"],
                "packet_sha256": sha(json.dumps(packet, sort_keys=True).encode()),
                "intent_sha256": sha(
                    (self.work / "collector.intent.json").read_bytes()
                ),
            },
        )
        if resume:
            for path in sorted(self.work.glob("checkpoint-[0-9][0-9][0-9].json")):
                self.saved[path.name] = path.read_bytes()
            if self.saved:
                need(
                    sorted(self.saved)
                    == [f"checkpoint-{i:03}.json" for i in range(len(self.saved))],
                    "CACHED_GAP",
                )
                self.latest = self.validate_checkpoints(
                    [self.saved[n] for n in sorted(self.saved)]
                )
            self.ready = (self.work / "preapproval-run.json").exists()

    def call(self, argv: Any, allowed: Any = (0,), phase: Any = None) -> Any:
        now = time.monotonic()
        need(now >= self.clock_seen, "CLOCK_ROLLBACK")
        self.clock_seen = now
        left = self.deadline - now
        need(left > 0, "HOST_ENVELOPE")
        try:
            receipt = control.command(
                argv,
                self.work / "commands",
                timeout_s=min(20, left),
                runner=self.runner,
                budget=self.budget,
                phase=phase or self.phase,
            )
        except control.CollectionFailure as error:
            receipt = error.receipt
            if not (
                receipt.get("state") == "FAILED"
                and receipt.get("returncode") in allowed
                and (not Path(receipt["stderr_path"]).read_bytes())
            ):
                raise
        need(receipt["returncode"] in allowed, "COMMAND_RC")
        return (Path(receipt["stdout_path"]).read_bytes(), receipt["returncode"])

    def adb(self, *args: Any, allowed: Any = (0,), phase: Any = None) -> Any:
        return self.call(
            [self.g["adb_path"], "-s", self.g["serial"], *args], allowed, phase
        )

    def read(self, name: Any, phase: Any = None) -> Any:
        return self.adb(
            "exec-out",
            "run-as",
            control.PACKAGE,
            "cat",
            self.remote + "/" + name,
            phase=phase,
        )[0]

    def exists(self, name: Any) -> Any:
        return (
            self.adb(
                "shell",
                "-T",
                "run-as",
                control.PACKAGE,
                "test",
                "-e",
                self.remote + "/" + name,
                allowed=(0, 1),
            )[1]
            == 0
        )

    def prompt_proof(self) -> Any:
        p = self.packet
        raw = Path(p["prompt_proof_path"]).read_bytes()
        need(sha(raw) == p["prompt_proof_sha256"], "PROMPT_PROOF_HASH")
        proof = obj(raw)
        need(
            proof["source_revision"] == control.CANDIDATE
            and proof["fixture_manifest_sha256"]
            == control.UNCHANGED["fixture_manifest_sha256"]
            and (proof["prompts"] == self.m["pins"]["prompts"]),
            "ACTUAL_HOST_PROMPTS",
        )
        need(
            type(proof["production_class_sha256"]) is dict
            and bool(proof["production_class_sha256"]),
            "COMPILED_CLASS_PROOF",
        )
        classes = REPO / "core/build/classes/kotlin/main"
        for rel, digest in proof["production_class_sha256"].items():
            path = classes / rel
            need(
                path.resolve().is_relative_to(classes.resolve())
                and sha(path.read_bytes()) == digest,
                "COMPILED_CLASS_HASH",
            )
        need(
            type(p["prompt_helper_files"]) is dict and bool(p["prompt_helper_files"]),
            "PROMPT_HELPER_PROOF",
        )
        for name, digest in p["prompt_helper_files"].items():
            need(sha(Path(name).read_bytes()) == digest, "HELPER_HASH")
        record = proof["composition_command_receipt"]
        receipt = obj(Path(record["path"]).read_bytes())
        need(
            sha(Path(record["path"]).read_bytes()) == record["sha256"]
            and receipt["state"] == "COMPLETED"
            and (receipt["returncode"] == 0)
            and receipt["argv"]
            and (Path(receipt["argv"][0]).name == "java"),
            "COMPOSITION_COMMAND_PROOF",
        )
        need(not Path(receipt["stderr_path"]).read_bytes(), "COMPOSITION_DIAGNOSTICS")
        rows = Path(receipt["stdout_path"]).read_bytes().decode("ascii").splitlines()
        need(len(rows) == 7, "COMPOSITION_ROWS")
        observed = []
        for row in rows:
            fields = row.split("\t")
            need(len(fields) == 5, "COMPOSITION_ROW")
            ident, question_hash, wrapped_hash, question_b64, wrapped_b64 = fields
            need(
                sha(base64.b64decode(question_b64, validate=True)) == question_hash
                and sha(base64.b64decode(wrapped_b64, validate=True)) == wrapped_hash,
                "COMPOSITION_BYTES",
            )
            observed.append(
                {
                    "id": ident,
                    "canonical_question_sha256": question_hash,
                    "wrapped_prompt_sha256": wrapped_hash,
                }
            )
        need(observed == self.m["pins"]["prompts"], "LIVE_HOST_COMPOSITION")
        return proof

    def model_and_process(self, label: Any) -> Any:
        model = control.MODEL_DIR + "/qwen3.gguf"
        size = self.adb(
            "shell", "-T", "run-as", control.PACKAGE, "stat", "-c", "%s", model
        )[0]
        digest = self.adb("shell", "-T", "run-as", control.PACKAGE, "sha256sum", model)[
            0
        ]
        need(
            int(size.strip()) == self.m["pins"]["model_bytes"]
            and digest.decode("ascii").split()[0] == self.m["pins"]["model_sha256"],
            "INSTALLED_MODEL",
        )
        processes = self.adb("shell", "-T", "ps", "-A", "-o", "PID,UID,NAME")[0]
        result = {
            "model_bytes": int(size.strip()),
            "model_sha256": digest.decode("ascii").split()[0],
            "target_processes": [
                line
                for line in processes.decode("utf-8").splitlines()
                if control.PACKAGE in line
            ],
            "scope": "PROCESS_OBSERVATION_AND_MODEL_HASH_NOT_PHYSICAL_RELEASE_PROOF",
        }
        save(self.work / (label + "-model-process.json"), result)
        return result

    def verify_live_pins(self, label: Any, *, require_idle: Any) -> Any:
        need(
            self.call(["git", "-C", str(REPO), "rev-parse", "HEAD"])[0].decode().strip()
            == control.CANDIDATE,
            "LIVE_HEAD",
        )
        need(
            not self.call(["git", "-C", str(REPO), "status", "--porcelain"])[0],
            "DIRTY_SOURCE",
        )
        build = obj(Path(self.m["artifacts"]["build_manifest"]["path"]).read_bytes())
        need(build["source_revision"] == control.CANDIDATE, "BUILD_SOURCE")
        need(
            self.call(["git", "-C", str(REPO), "ls-tree", "-r", "HEAD"])[0]
            .decode()
            .splitlines()
            == build["git_tree"],
            "BUILD_TREE",
        )
        for kind in ("app", "test"):
            entry = self.m["artifacts"][kind + "_apk"]
            package = control.PACKAGE + (".test" if kind == "test" else "")
            installed = (
                self.adb("shell", "-T", "pm", "path", package)[0]
                .decode("ascii")
                .strip()
            )
            need(
                re.fullmatch("package:/data/app/[A-Za-z0-9_~./+=-]+[.]apk", installed)
                is not None,
                "INSTALLED_APK_PATH",
            )
            actual = (
                self.adb("shell", "-T", "sha256sum", installed[8:])[0]
                .decode("ascii")
                .split()[0]
            )
            need(
                actual == entry["sha256"] == build["apks"][kind]["sha256"],
                "INSTALLED_APK_HASH",
            )
        with zipfile.ZipFile(self.m["artifacts"]["app_apk"]["path"]) as archive:
            need(
                sha(archive.read("lib/arm64-v8a/libsamantha_llm.so"))
                == self.m["pins"]["native_library_sha256"],
                "INSTALLED_NATIVE_BY_APK_IDENTITY",
            )
        for prop, key in (
            ("ro.build.fingerprint", "device_fingerprint"),
            ("ro.build.version.sdk", "device_api"),
            ("ro.product.cpu.abi", "device_abi"),
        ):
            actual = self.adb("shell", "-T", "getprop", prop)[0].decode("ascii").strip()
            need(actual == str(self.m["pins"][key]), "ACTUAL_DEVICE_" + key)
        mem = (
            self.adb("shell", "-T", "cat", "/proc/meminfo")[0]
            .decode("ascii")
            .splitlines()[0]
            .split()
        )
        need(
            len(mem) == 3
            and mem[0] == "MemTotal:"
            and (mem[2] == "kB")
            and (int(mem[1]) * 1024 == self.m["pins"]["device_ram_bytes"]),
            "ACTUAL_DEVICE_RAM",
        )
        model_process = self.model_and_process(label)
        if require_idle:
            need(not model_process["target_processes"], "LIVE_APP_PROCESS")
        self.prompt_proof()
        result = {
            "state": "ACTUAL_PREFLIGHT_PASS",
            "candidate_sha": control.CANDIDATE,
            "manifest_sha256": self.packet["manifest_sha256"],
            "pins": self.m["pins"],
            "native_proof": "Installed app APK hash equals exact host APK; its embedded arm64 native bytes hashed locally",
            "generation_calls": 0,
        }
        save(self.work / (label + ".pins.result.json"), result)
        return result

    def preflight(self) -> Any:
        result = self.verify_live_pins("preflight", require_idle=True)
        absent = self.adb(
            "shell",
            "-T",
            "run-as",
            control.PACKAGE,
            "test",
            "-e",
            self.remote,
            allowed=(0, 1),
        )[1]
        need(absent == 1, "REMOTE_RUN_COLLISION")
        save(self.work / "preflight.result.json", result)
        return result

    def observe_live_identity(self) -> Any:
        """Two granted observations, distinct from publisher46; never cached as fresh."""
        raw = self.adb(
            "shell", "-T", "ps", "-A", "-o", "PID,UID,NAME", phase="identity"
        )[0]
        rows = [
            line.split()
            for line in raw.decode("ascii").splitlines()
            if line.split() and line.split()[-1] == control.PACKAGE
        ]
        need(len(rows) == 1 and len(rows[0]) == 3, "LIVE_IDENTITY_PROCESS")
        pid, uid, name = rows[0]
        need(pid.isdigit() and uid.isdigit() and (int(pid) > 0), "LIVE_IDENTITY_FIELDS")
        rawstat = self.adb(
            "exec-out",
            "run-as",
            control.PACKAGE,
            "cat",
            "/proc/" + pid + "/stat",
            phase="identity",
        )[0]
        text = rawstat.decode("ascii")
        match = re.fullmatch(r"([0-9]+) \((.*)\) (.+)\n?", text)
        if match is None:
            raise control.CollectionFailure(
                {"state": "REFUSED", "reason": "LIVE_IDENTITY_STAT"}
            )
        need(match[1] == pid, "LIVE_IDENTITY_STAT")
        fields = match[3].split()
        need(
            len(fields) >= 20 and fields[19].isdigit() and (int(fields[19]) > 0),
            "LIVE_IDENTITY_STARTTIME",
        )
        result = {
            "pid": int(pid),
            "uid": int(uid),
            "name": name,
            "starttime_ticks": int(fields[19]),
            "run_id": self.g["run_id"],
            "observed_monotonic": time.monotonic(),
        }
        save(self.work / "live-android-identity.json", result)
        return result

    def collect_committed(self, handle: Any, *, final: Any = False) -> Any:
        published = self.read("run.json")
        latest = self.validate_run(published)
        need(latest["run_id"] == self.g["run_id"], "RUN_ID_MISMATCH")
        names = (
            self.adb("shell", "-T", "run-as", control.PACKAGE, "ls", "-1", self.remote)[
                0
            ]
            .decode("ascii")
            .splitlines()
        )
        names = sorted(
            (n for n in names if re.fullmatch("checkpoint-[0-9]{3}[.]json", n))
        )
        need(0 < len(names) <= 18, "CHECKPOINT_COUNT")
        need(
            names == [f"checkpoint-{i:03}.json" for i in range(len(names))],
            "CHECKPOINT_GAP",
        )
        cached = sorted((n for n in self.saved if n.startswith("checkpoint-")))
        need(len(names) >= len(cached), "COMMITTED_CHECKPOINT_DELETED")
        observed = []
        if final:
            need(handle["process"].poll() is not None, "TERMINAL_REQUIRES_HOST_EXIT")
            need(latest["state"] in ("COMPLETED", "STOPPED"), "NONTERMINAL_HOST_EXIT")
            for name in names:
                raw = self.read(name)
                if name in self.saved:
                    need(self.saved[name] == raw, "COMMITTED_CHECKPOINT_CHANGED")
                observed.append((name, raw))
        else:
            matches = [i for i, n in enumerate(cached) if self.saved[n] == published]
            if matches:
                need(matches[-1] == len(cached) - 1, "PUBLISHED_CHECKPOINT_ROLLBACK")
                observed = [(n, self.saved[n]) for n in cached]
            else:
                observed = [(n, self.saved[n]) for n in cached]
                for name in names[len(cached) :]:
                    raw = self.read(name, phase="checkpoint")
                    observed.append((name, raw))
                    if raw == published:
                        break
        need(
            bool(observed) and observed[-1][1] == published,
            "PUBLISHED_CHECKPOINT_MISSING",
        )
        need(
            [n for n, _ in observed]
            == [f"checkpoint-{i:03}.json" for i in range(len(observed))],
            "CHECKPOINT_GAP",
        )
        retained_pins: dict[str, Any] = {}
        for name, raw in observed:
            committed = self.validate_run(raw)
            pins = committed["pins"]
            expected = self.m["pins"]
            need(
                all(
                    (
                        value is None or value == expected[key]
                        for key, value in pins.items()
                        if key != "prompts"
                    )
                )
                and all(
                    (
                        value is None or value == expected["prompts"][index][key]
                        for index, prompt in enumerate(pins["prompts"])
                        for key, value in prompt.items()
                    )
                ),
                "COMMITTED_MANIFEST_PINS",
            )
            flattened = {key: value for key, value in pins.items() if key != "prompts"}
            flattened.update(
                {
                    f"prompt:{index}:{key}": value
                    for index, prompt in enumerate(pins["prompts"])
                    for key, value in prompt.items()
                }
            )
            need(
                all(
                    key not in retained_pins or value == retained_pins[key]
                    for key, value in flattened.items()
                ),
                "COMMITTED_PIN_REGRESSION",
            )
            retained_pins.update(
                {key: value for key, value in flattened.items() if value is not None}
            )
            if name in self.saved:
                need(self.saved[name] == raw, "COMMITTED_CHECKPOINT_CHANGED")
            else:
                write(self.work / name, raw)
                self.saved[name] = raw
        last = self.validate_checkpoints([raw for _, raw in observed])
        need(last == latest, "RUN_HISTORY_MISMATCH")
        self.latest = latest
        version = self.work / ("run-" + sha(published) + ".json")
        if not version.exists():
            write(version, published)
        if (
            not self.ready
            and latest["state"] == "PREPARING"
            and (latest["pins"]["app_apk_sha256"] is not None)
        ):
            need(latest["pins"] == self.m["pins"], "LIVE_PREPARING_PINS")
            need(
                all((r["attempt"] == 0 for r in latest["results"])),
                "PREPARING_ATTEMPTS",
            )
            write(self.work / "preapproval-run.json", published)
            write(
                self.work / "preapproval-sha256.txt",
                (sha(published) + "\n").encode("ascii"),
            )
            self.ready = True
        if final:
            need(handle["process"].poll() is not None, "TERMINAL_REQUIRES_HOST_EXIT")
            collection = self.read("collection.json")
            report = obj(collection)
            need(
                set(report)
                == {
                    "run_id",
                    "run_json_sha256",
                    "outer_elapsed_ms",
                    "state",
                    "frozen_binaries",
                    "errors",
                    "checkpoint_count",
                },
                "COLLECTION_SCHEMA",
            )
            need(
                report["run_id"] == self.g["run_id"]
                and report["run_json_sha256"] == sha(published)
                and (report["checkpoint_count"] == len(observed))
                and (report["frozen_binaries"] == latest["pins"])
                and (report["state"] == latest["state"]),
                "COLLECTION_HISTORY_PINS",
            )
            need(
                type(report["outer_elapsed_ms"]) is int
                and 0 <= report["outer_elapsed_ms"] <= 1200000
                and (type(report["errors"]) is list),
                "COLLECTION_TYPES",
            )
            write(self.work / "run.json", published)
            write(self.work / "collection.json", collection)
            self.saved["run.json"] = published
            self.saved["collection.json"] = collection
        return published

    def run(self) -> Any:
        """One preflight+dispatch+finite observation. No automatic approval or retry."""
        need(not self.resumed, "APPROVAL_RESUME_CANNOT_DISPATCH")
        handle = None
        error_type = None
        wait_result = None
        terminal_collected = False
        try:
            self.preflight()
            now = time.monotonic()
            need(
                self.start <= now < self.deadline and now >= self.clock_seen,
                "HOST_ENVELOPE",
            )
            handle = control.launch_once(
                Path(self.packet["inner_grant_path"]),
                Path(self.packet["manifest_path"]),
                self.journal,
                trusted_grant_sha256=self.packet["inner_grant_sha256"],
                launcher=self.launcher,
                budget=self.budget,
                original_deadline=self.deadline,
            )
            handle["deadline_monotonic"] = min(
                handle["deadline_monotonic"], self.deadline
            )
            self.phase = "poll"
            schedule = h2_budget.Schedule(handle["started_monotonic"], self.deadline)
            while handle["process"].poll() is None and time.monotonic() < self.deadline:
                at = schedule.next(time.monotonic())
                if at is None:
                    while (
                        handle["process"].poll() is None
                        and time.monotonic() < self.deadline
                    ):
                        time.sleep(min(30, self.deadline - time.monotonic()))
                    break
                while time.monotonic() < at and handle["process"].poll() is None:
                    time.sleep(min(30, at - time.monotonic()))
                if handle["process"].poll() is not None:
                    break
                if self.exists("run.json"):
                    self.collect_committed(handle)
            if (
                handle["process"].poll() is not None
                and time.monotonic() < self.deadline
            ):
                self.phase = "final"
                self.collect_committed(handle, final=True)
                terminal_collected = True
                self.model_and_process("postrun")
        except BaseException as error:
            error_type = type(error).__name__
            save(
                self.work / "collector-failure.json",
                {
                    "error_type": error_type,
                    "at_monotonic": time.monotonic(),
                    "state": "INCOMPLETE_NO_RETRY",
                },
            )
        finally:
            if handle is not None:
                try:
                    wait_result = control.finish_invocation(
                        handle, self.journal, timeout_s=1200
                    )
                except control.CollectionFailure as error:
                    wait_result = error.receipt
            result = {
                "run_id": self.g["run_id"],
                "candidate_sha": control.CANDIDATE,
                "elapsed_seconds": time.monotonic() - self.start,
                "collector_error": error_type,
                "process_returncode": handle["process"].poll()
                if handle is not None
                else None,
                "host_timeout": time.monotonic() >= self.deadline,
                "preapproval_exposed": self.ready,
                "terminal_collected": terminal_collected,
                "wait_result": wait_result,
                "checkpoint_count": sum(
                    (n.startswith("checkpoint-") for n in self.saved)
                ),
                "files": {name: sha(raw) for name, raw in self.saved.items()},
                "quality": "HUMAN_NOT_ASSESSED",
                "ownership": "NO_KILL_NO_RETRY_NO_PHYSICAL_RELEASE_CLAIM",
            }
            save(self.work / "host-collection.json", result)
        return result
