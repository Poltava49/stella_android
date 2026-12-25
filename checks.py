import re
import sys
from pathlib import Path

import yaml

REQUIRED = {
    "README.md": ["# "],
    "AGENTS.md": ["Specification-First", "make check", "STATE.md"],
    ".github/ISSUE_TEMPLATE/task.md": ["name:", "about:", "AC-01", "AC-02"],
    ".github/pull_request_template.md": ["Closes", "SHA", "CI", "AC-01"],
    "docs/spec-template.md": ["Контракт", "AC-01", "AC-02", "откат"],
}
WORKFLOW = ".github/workflows/check.yml"


def documents(root: Path) -> set[Path]:
    return {
        path
        for pattern in ("*.md", "docs/**/*.md", ".github/**/*.md", "agents/**/*.md")
        for path in root.glob(pattern)
        if not path.is_symlink()
    }


def normalized(text: str) -> str:
    return "\n".join(line.rstrip() for line in text.splitlines()).rstrip() + "\n"


def format_docs(root: Path) -> None:
    for path in documents(root):
        text = path.read_text(encoding="utf-8")
        if normalized(text) != text:
            path.write_text(normalized(text), encoding="utf-8")


def valid_workflow(path: Path) -> bool:
    try:
        config = yaml.safe_load(path.read_text(encoding="utf-8"))
        job = config["jobs"]["check"]
        return (
            config["on"]
            == {
                "pull_request": None,
                "push": {"branches": ["main"]},
                "workflow_dispatch": None,
            }
            and config["permissions"] == {"contents": "read"}
            and job["timeout-minutes"] == 5
            and job["steps"][-1] == {"run": "make check"}
            and bool(
                re.fullmatch(r"actions/checkout@[a-f0-9]{40}", job["steps"][0]["uses"])
            )
        )
    except (OSError, yaml.YAMLError, KeyError, TypeError, IndexError):
        return False


def validate(root: Path) -> list[str]:
    errors = []
    files = documents(root)
    for name, markers in REQUIRED.items():
        path = root / name
        if path not in files or not all(
            marker in path.read_text(encoding="utf-8") for marker in markers
        ):
            errors.append(f"{name}: missing file or required section")
    for path in sorted(files):
        text = path.read_text(encoding="utf-8")
        if text != normalized(text):
            errors.append(f"{path}: run make format")
        for link in re.findall(r"\]\(([^)]+)\)", text):
            if link.startswith(("https://", "http://", "#")):
                continue
            target = (path.parent / link.split("#")[0]).resolve()
            if not target.is_relative_to(root.resolve()) or not target.is_file():
                errors.append(f"{path}: broken local link")
    if not valid_workflow(root / WORKFLOW):
        errors.append(f"{WORKFLOW}: invalid CI configuration")
    return errors


if __name__ == "__main__":
    if sys.argv[1:] == ["--format"]:
        format_docs(Path.cwd())
    else:
        failures = validate(Path.cwd())
        for failure in failures:
            print(failure, file=sys.stderr)
        sys.exit(int(bool(failures)))
