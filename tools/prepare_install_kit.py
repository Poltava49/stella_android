"""Local-only install kit CLI. No installation, build, network or device operations."""

from __future__ import annotations

import json
import sys
from pathlib import Path

if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from collections.abc import Sequence

from tools.install_kit import kit
from tools.install_kit.common import Budget, Failure, require


def arguments(argv: Sequence[str]) -> tuple[str, dict[str, str]]:
    require(
        bool(argv) and argv[0] in ("prepare", "validate"),
        "E_SCHEMA",
        "Expected prepare or validate",
    )
    operation = argv[0]
    required = {"source-repo", "sdk-root"} | (
        {
            "current-apk",
            "rollback-apk",
            "current-commit",
            "rollback-commit",
            "kit-commit",
            "output",
        }
        if operation == "prepare"
        else {"kit"}
    )
    allowed = (
        required
        | {"prior-apk"}
        | ({"model-cache"} if operation == "prepare" else set())
    )
    require(len(argv) % 2 == 1, "E_SCHEMA", "Flags require values")
    result: dict[str, str] = {}
    for index in range(1, len(argv), 2):
        flag, value = argv[index : index + 2]
        require(
            flag.startswith("--")
            and flag[2:] in allowed
            and flag[2:] not in result
            and bool(value)
            and not value.startswith("--"),
            "E_SCHEMA",
            "Unknown, duplicate or incomplete flag",
        )
        result[flag[2:]] = value
    require(required <= result.keys(), "E_SCHEMA", "Required flags missing")
    return operation, result


def main(argv: list[str] | None = None) -> int:
    errors = []
    status = 0
    try:
        operation, args = arguments(sys.argv[1:] if argv is None else argv)
        getattr(kit, operation)(args, Budget())
    except Failure as failure:
        errors.append({"code": failure.code, "message": failure.message})
        status = {"E_SCHEMA": 2, "E_ENV": 3}.get(failure.code, 1)
    except KeyboardInterrupt:
        errors.append({"code": "E_LIMIT", "message": "Operation cancelled"})
        status = 130
    except (OSError, ValueError, UnicodeError) as failure:
        del failure
        errors.append(
            {"code": "E_ENV", "message": "Required local environment unavailable"}
        )
        status = 3
    print(json.dumps({"ok": status == 0, "errors": errors}, ensure_ascii=False))
    return status


if __name__ == "__main__":
    raise SystemExit(main())
