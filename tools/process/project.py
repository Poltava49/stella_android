"""Read-only structural project policy, separate from the five process operations."""

from __future__ import annotations

import re
import sys
from pathlib import Path
from typing import Any

import yaml

from . import android_policy
from .common import Failure, canonical, parse_json

OPS = {
    "validate_spec",
    "validate_test_plan",
    "check_transition",
    "record_evidence",
    "verify_candidate",
}
ROLES = {
    "technical-writer": OPS - {"validate_test_plan", "verify_candidate"},
    "architect": OPS - {"verify_candidate"},
    "developer": OPS - {"verify_candidate"},
    "tester": OPS,
    "reviewer": OPS,
    "integrator": OPS,
}
WORKFLOW = ".github/workflows/check.yml"
PYTHON_FILES = "PYTHON_FILES := checks.py test_checks.py tools test_process*.py"


class PolicyLoader(yaml.SafeLoader):
    """Reject duplicate keys without changing SafeLoader's global configuration."""

    def construct_mapping(
        self, node: yaml.MappingNode, deep: bool = False
    ) -> dict[Any, Any]:
        result: dict[Any, Any] = {}
        for key_node, value_node in node.value:
            loader: Any = self
            key = loader.construct_object(key_node, deep=deep)
            if key in result:
                raise ValueError("duplicate key")
            result[key] = loader.construct_object(value_node, deep=deep)
        return result


def _read(root: Path, relative: str) -> bytes:
    path = root / relative
    if not path.resolve().is_relative_to(root.resolve()):
        raise ValueError("outside root")
    for component in (path, *path.parents):
        if component.is_symlink():
            raise ValueError("symlink")
        if component == root:
            break
    if not path.is_file():
        raise ValueError("not a regular file")
    with path.open("rb") as stream:
        data = stream.read(1024 * 1024 + 1)
    if len(data) > 1024 * 1024:
        raise ValueError("file limit")
    return data


def _operations(value: Any, expected: set[str]) -> bool:
    return (
        type(value) is list
        and all(type(x) is str for x in value)
        and len(value) == len(set(value))
        and set(value) == expected
    )


def _registry(data: bytes) -> bool:
    obj = parse_json(data)
    if type(obj) is not dict or set(obj) != {"schema_version", "operations", "roles"}:
        return False
    if type(obj["schema_version"]) is not int or obj["schema_version"] != 1:
        return False
    if not _operations(obj["operations"], OPS):
        return False
    roles = obj["roles"]
    if type(roles) is not dict or set(roles) != set(ROLES):
        return False
    for role, expected in ROLES.items():
        entry = roles[role]
        if type(entry) is not dict or set(entry) != {
            "instructions",
            "tools_doc",
            "operations",
        }:
            return False
        if (
            entry["instructions"] != f"agents/{role}/INSTRUCTIONS.md"
            or entry["tools_doc"] != f"agents/{role}/TOOLS.md"
            or not _operations(entry["operations"], expected)
        ):
            return False
    return True


def _workflow(data: bytes, *, android: bool = False) -> bool:
    obj = yaml.load(data, Loader=PolicyLoader)  # noqa: S506 - SafeLoader subclass only.
    if type(obj) is not dict or set(obj) != {"name", "on", "permissions", "jobs"}:
        return False
    if obj["on"] != {
        "pull_request": None,
        "push": {"branches": ["main"]},
        "workflow_dispatch": None,
    }:
        return False
    if obj["permissions"] != {"contents": "read"}:
        return False
    jobs = obj["jobs"]
    if type(jobs) is not dict or "check" not in jobs:
        return False
    job = jobs["check"]
    job_keys = {"runs-on", "timeout-minutes", "steps"}
    if android:
        job_keys.add("if")
    if type(job) is not dict or set(job) != job_keys:
        return False
    if android and job["if"] != android_policy.NORMAL_JOB_IF:
        return False
    if (
        job["runs-on"] != "ubuntu-24.04"
        or type(job["timeout-minutes"]) is not int
        or job["timeout-minutes"] != 5
    ):
        return False
    expected = [
        {
            "uses": "actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683",
            "with": {
                "ref": "${{ github.event.pull_request.head.sha || github.sha }}",
                "persist-credentials": False,
                "fetch-depth": 0,
            },
        },
        {"run": "pipx install uv==0.11.13"},
        {"run": "make check"},
    ]
    if job["steps"] != expected:
        return False
    checkout = job["steps"][0]["with"]
    if (
        type(checkout["fetch-depth"]) is not int
        or type(checkout["persist-credentials"]) is not bool
    ):
        return False
    if android:
        return android_policy.valid_jobs(jobs)
    for name, extra in jobs.items():
        if name == "check":
            continue
        if type(extra) is not dict:
            return False
        if "permissions" in extra and extra["permissions"] not in (
            {},
            {"contents": "read"},
        ):
            return False
        steps = extra.get("steps", [])
        if type(steps) is not list:
            return False
        for step in steps:
            if type(step) is not dict:
                return False
            if "uses" in step and (
                type(step["uses"]) is not str
                or re.fullmatch(r"[^\s@]+@[a-f0-9]{40}", step["uses"]) is None
            ):
                return False
        if "uses" in extra and (
            type(extra["uses"]) is not str
            or re.fullmatch(r"[^\s@]+@[a-f0-9]{40}", extra["uses"]) is None
        ):
            return False
    return True


def _make(data: bytes, *, android: bool = False) -> bool:
    targets: dict[str, list[str]] = {}
    current: list[str] = []
    dependencies: dict[str, list[str]] = {}
    python_scope = False
    phony: set[str] = set()
    for line in data.decode("utf-8").splitlines():
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if "\\" in line or any(ord(char) < 32 and char != "\t" for char in line):
            return False
        if line.startswith("\t"):
            if not current:
                return False
            for target in current:
                targets[target].append(line[1:])
            continue
        if line == (android_policy.PYTHON_FILES if android else PYTHON_FILES):
            if python_scope:
                return False
            python_scope = True
            current = []
            continue
        if re.fullmatch(r"\.PHONY:\s*[a-zA-Z0-9_ .-]+", line):
            names = line.split(":", 1)[1].split()
            if any(name.startswith(".") for name in names):
                return False
            phony.update(names)
            current = []
            continue
        match = re.fullmatch(
            r"([a-zA-Z0-9_.-]+(?: +[a-zA-Z0-9_.-]+)*):(?: *[a-zA-Z0-9_. -]+)?", line
        )
        if match is None:
            return False
        prerequisites = line.split(":", 1)[1].split()
        if any(name.startswith(".") for name in prerequisites):
            return False
        current = match[1].split()
        for target in current:
            if target.startswith(".") or target in targets:
                return False
            targets[target] = []
            dependencies[target] = prerequisites
    check = targets.get("check", [])
    process = targets.get("process-check", [])
    required_phony = {"setup", "check", "process-check"}
    if android:
        required_phony |= {"android-check", "ui-check"}
    if not required_phony <= phony:
        return False
    if not python_scope or targets.get("setup") != ["uv sync --locked"]:
        return False
    if check.count("$(MAKE) process-check") != 1:
        return False
    required = [
        ".venv/bin/ruff format --check $(PYTHON_FILES)",
        ".venv/bin/ruff check $(PYTHON_FILES)",
        ".venv/bin/mypy --strict $(PYTHON_FILES)",
        ".venv/bin/python checks.py",
        "$(MAKE) process-check",
        ".venv/bin/coverage report -m --fail-under=70",
        "git diff --check HEAD",
        "uv audit --locked",
    ]
    if len(check) != len(required):
        return False
    threshold = re.fullmatch(
        r".venv/bin/coverage report -m --fail-under=([0-9]{2,3})", check[5]
    )
    if threshold is None or not 70 <= int(threshold[1]) <= 100:
        return False
    required[5] = check[5]
    if check != required:
        return False
    if android:
        if set(targets) != {
            "setup",
            "format",
            "check",
            "process-check",
            "android-check",
            "ui-check",
        }:
            return False
        for name, recipe in android_policy.RECIPES.items():
            if targets[name] != [recipe] or dependencies[name]:
                return False
        if (
            dependencies["setup"]
            or dependencies["format"] != ["setup"]
            or dependencies["check"] != ["setup"]
        ):
            return False
        if dependencies["process-check"] not in ([], ["setup"]):
            return False
        if targets["format"] != [
            ".venv/bin/ruff format $(PYTHON_FILES)",
            ".venv/bin/python checks.py --format",
        ]:
            return False
    sources = android_policy.SOURCES if android else "checks,tools.process"
    return process == [
        ".venv/bin/python -m tools.process.project --repo .",
        f".venv/bin/coverage run --branch --source={sources} -m unittest discover -v",
    ]


def validate_project(root: Path) -> list[str]:
    """Return sorted, stable diagnostics without executing project content."""
    errors: set[str] = set()
    root = root.absolute()
    android = any(
        (root / marker).exists() or (root / marker).is_symlink()
        for marker in android_policy.MARKERS
    )
    try:
        make_data = _read(root, "Makefile").decode("utf-8")
        android |= any(
            re.search(r"\b(?:android-check|ui-check)\b", line) is not None
            for line in make_data.splitlines()
            if line and not line.startswith("\t") and not line.lstrip().startswith("#")
        )
        if android:
            for marker in android_policy.MARKERS:
                _read(root, marker)
    except (OSError, ValueError, UnicodeError):
        errors.add("Makefile: invalid policy")
    for relative, validator in (
        ("agents/tools.json", _registry),
        ("Makefile", lambda data: _make(data, android=android)),
        (WORKFLOW, lambda data: _workflow(data, android=android)),
    ):
        try:
            valid = validator(_read(root, relative))
        except (
            OSError,
            ValueError,
            TypeError,
            KeyError,
            UnicodeError,
            yaml.YAMLError,
            Failure,
            RecursionError,
        ):
            valid = False
        if not valid:
            errors.add(f"{relative}: invalid policy")
    required = {
        f"agents/{role}/{name}.md"
        for role in ROLES
        for name in ("INSTRUCTIONS", "TOOLS")
    }
    found = {str(path.relative_to(root)) for path in (root / "agents").rglob("*.md")}
    for relative in required | found:
        try:
            text = _read(root, relative).decode("utf-8")
            normalized = (
                "\n".join(line.rstrip() for line in text.splitlines()).rstrip() + "\n"
            )
            if text != normalized:
                errors.add(f"{relative}: noncanonical Markdown")
            role = Path(relative).parent.name
            if relative == f"agents/{role}/TOOLS.md" and role in ROLES:
                prefix = "Операции роли по [реестру](../tools.json): "
                declarations = [
                    line for line in text.splitlines() if line.startswith(prefix)
                ]
                manifest = declarations[0] if len(declarations) == 1 else ""
                if (
                    re.fullmatch(
                        re.escape(prefix) + r"`[a-z_]+`(?:, `[a-z_]+`)*\.", manifest
                    )
                    is None
                ):
                    errors.add(f"{relative}: invalid operation manifest")
                elif not _operations(re.findall(r"`([a-z_]+)`", manifest), ROLES[role]):
                    errors.add(f"{relative}: invalid operation manifest")
            for link in re.findall(r"\]\(([^)]+)\)", text):
                if link.startswith(("https://", "http://", "#")):
                    continue
                target = root / relative
                target = target.parent / link.split("#")[0]
                local = target.relative_to(root)
                _read(root, str(local))
        except (OSError, ValueError, UnicodeError):
            errors.add(f"{relative}: missing file or broken local link")
    return sorted(errors)


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if len(args) != 2 or args[0] != "--repo" or not args[1] or args[1].startswith("--"):
        print(
            canonical({"ok": False, "errors": ["usage: expected --repo REPO"]}).decode()
        )
        return 2
    errors = validate_project(Path(args[1]))
    print(canonical({"ok": not errors, "errors": errors}).decode())
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
