"""Strict closed CLI adapter; privileged transitions need a trusted Python caller."""

from __future__ import annotations

import sys
from pathlib import Path
from typing import Callable

from . import (
    check_transition,
    record_evidence,
    validate_spec,
    validate_test_plan,
    verify_candidate,
)
from .common import (
    MAX_INPUT,
    OPERATIONS,
    Failure,
    canonical,
    envelope,
    exit_code,
    parse_json,
)


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    operation: str | None = args[0] if args and args[0] in OPERATIONS else None
    try:
        if operation is None or len(args) != 5:
            raise Failure("E_USAGE", "/")
        options: dict[str, str] = {}
        for index in (1, 3):
            flag, value = args[index], args[index + 1]
            if flag not in ("--input", "--repo") or flag in options or not value:
                raise Failure("E_USAGE", "/")
            options[flag] = value
        if set(options) != {"--input", "--repo"}:
            raise Failure("E_USAGE", "/")
        try:
            with Path(options["--input"]).open("rb") as stream:
                raw = stream.read(MAX_INPUT + 1)
        except OSError as exc:
            raise Failure("E_ENV") from exc
        request = parse_json(raw)
        functions: dict[str, Callable[..., dict[str, object]]] = {
            "validate_spec": validate_spec,
            "validate_test_plan": validate_test_plan,
            "check_transition": check_transition,
            "record_evidence": record_evidence,
            "verify_candidate": verify_candidate,
        }
        response = functions[operation](request, repo=Path(options["--repo"]))
    except Failure as exc:
        response = envelope(operation, exc)
    sys.stdout.buffer.write(canonical(response) + b"\n")
    return exit_code(response)


if __name__ == "__main__":
    raise SystemExit(main())
