"""ROOT-controlled Q7 approval publication. Never starts an invocation or model.

The caller is the trusted ROOT integrator, not an authenticated sandbox. Only this
publisher is approved while it holds the persistent intents. Legacy publishers
are excluded by the exact same host filenames before any remote mutation.
"""

from __future__ import annotations

import hashlib
import json
import re
import shlex
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Protocol

from tools.quality.q7_artifacts import (
    pairs,
    validate_checkpoints,
    validate_run,
)

PACKAGE = "com.samantha.assistant"
SERIAL = "emulator-5580"
MECHANISM = "root-serialized-pending-rename-v2"
LEGACY_INTENTS = (
    "root-approval-intent.json",
    "root-approval-completion-intent.json",
)
WRITE = 'set -e; umask 077; set -C; cat > "$1"'
REGULAR = 'test -f "$1" && test ! -L "$1"'
MOVE = (
    'set -e; test "$(cat "$1")" = "$2"; '
    'test ! -e "$3"; test ! -L "$3"; '
    'test -f "$4"; test ! -L "$4"; '
    'test "$(wc -c < "$4")" -eq 65; '
    'mv -nT "$4" "$3"; test ! -e "$4"; test ! -L "$4"; cat "$3"'
)


def require(condition: bool, code: str) -> None:
    if not condition:
        raise ValueError(code)


def sha(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def file_hash(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while block := stream.read(1024 * 1024):
            digest.update(block)
    return digest.hexdigest()


def exclusive(path: Path, raw: bytes) -> None:
    with path.open("xb") as stream:
        stream.write(raw)
        stream.flush()


def encoded(value: object) -> bytes:
    return (json.dumps(value, sort_keys=True) + "\n").encode("utf-8")


def object_json(raw: bytes) -> dict[str, Any]:
    value = json.loads(raw.decode("utf-8", errors="strict"), object_pairs_hook=pairs)
    require(type(value) is dict, "OBJECT_REQUIRED")
    return dict(value)


class CommandFailure(RuntimeError):
    """The journal retains the exact failure; timeout outcome is UNKNOWN."""

    def __init__(self, *, unknown: bool, returncode: int | None = None):
        super().__init__("COMMAND_UNKNOWN" if unknown else "COMMAND_FAILED")
        self.unknown = unknown
        self.returncode = returncode


class Remote(Protocol):
    def run(self, args: list[str], data: bytes | None = None) -> bytes: ...


class AdbRemote:
    """Shell-v2 status, fixed owned serial/package, proper remote argv quoting."""

    def __init__(self, binary: Path, journal: Path, serial: str = SERIAL):
        require(binary.is_absolute() and serial == SERIAL, "OWNED_ADB_REQUIRED")
        self.binary = str(binary)
        self.journal = journal
        exclusive(journal, b"")

    def run(self, args: list[str], data: bytes | None = None) -> bytes:
        command = [
            self.binary,
            "-s",
            SERIAL,
            "shell",
            "-T",
            shlex.join(["run-as", PACKAGE, *args]),
        ]
        record: dict[str, object] = {"argv": command}
        try:
            # Fixed executable/argv; args are quoted into a single remote command.
            result = subprocess.run(  # noqa: S603
                command, input=data, capture_output=True, timeout=20
            )
            record.update(
                returncode=result.returncode,
                stdout=result.stdout.decode("utf-8", errors="replace"),
                stderr=result.stderr.decode("utf-8", errors="replace"),
                outcome="EXITED",
            )
        except subprocess.TimeoutExpired as error:
            record.update(
                returncode=None,
                outcome="UNKNOWN",
                stdout=(error.stdout or b"").decode("utf-8", errors="replace"),
                stderr=(error.stderr or b"").decode("utf-8", errors="replace"),
            )
            with self.journal.open("ab") as stream:
                stream.write(encoded(record))
            raise CommandFailure(unknown=True) from error
        with self.journal.open("ab") as stream:
            stream.write(encoded(record))
        if result.returncode or result.stderr:
            raise CommandFailure(unknown=False, returncode=result.returncode)
        return result.stdout


@dataclass(frozen=True)
class Grant:
    operation: str
    operation_id: str
    owner_token: str
    serial: str = SERIAL
    actor: str = "root"
    max_operations: int = 1

    def validate(self, operation: str) -> None:
        require(self.actor == "root" and self.operation == operation, "ROOT_GRANT")
        require(self.serial == SERIAL, "OWNED_SERIAL")
        require(
            type(self.max_operations) is int and self.max_operations == 1,
            "ONE_OPERATION",
        )
        require(
            re.fullmatch("[0-9a-f]{32}", self.operation_id) is not None, "OPERATION_ID"
        )
        require(
            re.fullmatch("[0-9a-f]{64}", self.owner_token) is not None, "OWNER_TOKEN"
        )


class ExpectedPins(Protocol):
    """Trusted ROOT supplier re-verifies source/APKs and frozen evidence each call."""

    def expected_pins(self) -> dict[str, Any]: ...


def shell(
    remote: Remote, script: str, tag: str, *args: str, data: bytes | None = None
) -> bytes:
    return remote.run(["sh", "-c", script, tag, *args], data)


def regular_read(remote: Remote, path: str) -> bytes:
    shell(remote, REGULAR, "q7-regular", path)
    return remote.run(["cat", path])


def write_pending(remote: Remote, path: str, raw: bytes) -> None:
    shell(remote, WRITE, "q7-write", path, data=raw)
    require(regular_read(remote, path) == raw, "PENDING_WRITE_MISMATCH")


def _move_pending(
    remote: Remote, root: str, token: str, digest: bytes, pending: str, target: str
) -> bytes:
    require(len(digest) == 65 and digest[-1:] == b"\n", "DIGEST_BYTES")
    require(
        regular_read(remote, root + "/owner.token") == (token + "\n").encode(),
        "OWNER_MISMATCH",
    )
    require(regular_read(remote, pending) == digest, "PENDING_MISMATCH")
    before = remote.run(["stat", "-c", "%d:%i", pending])
    actual = shell(
        remote, MOVE, "q7-publish", root + "/owner.token", token, target, pending
    )
    require(actual == digest, "PUBLISHED_BYTES_MISMATCH")
    require(
        remote.run(["stat", "-c", "%d:%i", target]) == before,
        "PUBLISHED_INODE_MISMATCH",
    )
    return before


def publish(
    remote: Remote,
    out: Path,
    inputs: ExpectedPins,
    grant: Grant,
    capability: Path,
    capability_sha256: str,
) -> dict[str, object]:
    """One initial publication; any failure leaves intents/pending and never retries."""
    grant.validate("publish")
    require(
        out.name == grant.operation_id and out.is_dir() and not out.is_symlink(),
        "OWNED_RUN_DIR",
    )
    raw = (out / "preapproval-run.json").read_bytes()
    run = validate_run(raw)
    require(
        run["run_id"] == grant.operation_id and run["state"] == "PREPARING",
        "PREPARING_REQUIRED",
    )
    require(
        all(
            row["phase"] == "NOT_RUN" and row["attempt"] == 0 for row in run["results"]
        ),
        "ZERO_ATTEMPTS",
    )
    expected = inputs.expected_pins()
    require(run["pins"] == expected, "ACTUAL_PIN_MISMATCH")
    nonnull = dict(run)
    nonnull["state"] = "RUNNING"
    validate_run(encoded(nonnull))
    checkpoints = sorted(out.glob("checkpoint-*.json"))
    require(
        [path.name for path in checkpoints]
        == [f"checkpoint-{index:03d}.json" for index in range(len(checkpoints))],
        "CHECKPOINT_GAP",
    )
    history = [path.read_bytes() for path in checkpoints]
    require(bool(history) and history[-1] == raw, "COMMITTED_PREPARING")
    validate_checkpoints(history)
    cap_raw = capability.read_bytes()
    require(sha(cap_raw) == capability_sha256, "CAPABILITY_HASH")
    cap = object_json(cap_raw)
    require(
        cap["status"] == "CAPABILITY_CONFIRMED"
        and cap["serial"] == SERIAL
        and cap["mechanism"] == MECHANISM,
        "CAPABILITY_REQUIRED",
    )
    require(cap["source_sha256"] == file_hash(Path(__file__)), "CAPABILITY_SOURCE")
    require(
        cap["negative_cases"] == ["destination", "symlink", "owner", "digest"],
        "CAPABILITY_NEGATIVES",
    )
    receipt: dict[str, object] = {
        "run_id": grant.operation_id,
        "actor": "root",
        "mechanism": MECHANISM,
        "preparing_sha256": sha(raw),
        "capability_sha256": capability_sha256,
        "source_sha256": file_hash(Path(__file__)),
        "state": "INTENT",
    }
    # All legacy initial and completion entry points use these exclusive guards.
    # No device mutation occurs until both are reserved; a race fails closed.
    for name in (*LEGACY_INTENTS, "root-approval-initial-v2-intent.json"):
        exclusive(out / name, encoded(receipt))
    root = "no_backup/q7-runs/" + grant.operation_id
    require(regular_read(remote, root + "/run.json") == raw, "REMOTE_RUN_CHANGED")
    shell(
        remote,
        'test ! -e "$1" && test ! -L "$1" && test ! -e "$2" && test ! -L "$2"',
        "q7-before-start",
        root + "/approval.txt",
        root + "/START",
    )
    write_pending(remote, root + "/owner.token", (grant.owner_token + "\n").encode())
    digest = (sha(raw) + "\n").encode("ascii")
    pending = root + "/root-approval.pending"
    write_pending(remote, pending, digest)
    # Re-check all frozen metadata immediately before the atomic publication.
    require(inputs.expected_pins() == expected, "PIN_EVIDENCE_CHANGED")
    require(regular_read(remote, root + "/run.json") == raw, "REMOTE_RUN_CHANGED")
    inode = _move_pending(
        remote, root, grant.owner_token, digest, pending, root + "/approval.txt"
    )
    receipt.update(state="PUBLISHED", inode=inode.decode().strip())
    exclusive(out / "root-approval-confirmed.json", encoded(receipt))
    return receipt


def probe(remote: Remote, out: Path, grant: Grant) -> dict[str, object]:
    """Explicitly granted control-only capability proof. Never touches run paths."""
    grant.validate("probe")
    out.mkdir()
    exclusive(
        out / "probe-intent.json",
        encoded({"operation_id": grant.operation_id, "actor": "root"}),
    )
    root = "no_backup/q7-control-probes/" + grant.operation_id
    parent = "no_backup/q7-control-probes"
    digest = ("a" * 64 + "\n").encode("ascii")
    pending, target, owner = (
        root + "/pending.control",
        root + "/published.control",
        root + "/owner.token",
    )
    known = [pending, target, owner, root + "/sentinel.control"]
    primary: BaseException | None = None
    cleanup_errors: list[str] = []
    negatives: list[str] = []
    owned = False
    collision = False
    try:
        shell(
            remote,
            'set -e; test ! -L "$1"; if test ! -d "$1"; then mkdir "$1"; fi; '
            'if test -e "$2" || test -L "$2"; then exit 73; fi; '
            'umask 077; mkdir "$2"; set -C; printf "%s\\n" "$3" > "$2/owner.token"',
            "q7-probe-create",
            parent,
            root,
            grant.owner_token,
        )
        owned = True
        write_pending(remote, pending, digest)
        _move_pending(remote, root, grant.owner_token, digest, pending, target)
        require(regular_read(remote, target) == digest, "PROBE_PUBLISHED_BYTES")
        remote.run(["rm", target])  # Only this probe's known, confirmed file.
        write_pending(remote, pending, digest)
        write_pending(remote, target, b"owned-existing\n")
        try:
            _move_pending(remote, root, grant.owner_token, digest, pending, target)
        except CommandFailure as error:
            require(not error.unknown and error.returncode == 1, "PROBE_UNKNOWN")
        else:
            raise ValueError("DESTINATION_NOT_REFUSED")
        require(
            regular_read(remote, target) == b"owned-existing\n"
            and regular_read(remote, pending) == digest,
            "DESTINATION_MODIFIED",
        )
        negatives.append("destination")
        remote.run(["rm", target])
        write_pending(remote, root + "/sentinel.control", b"owned-sentinel\n")
        # Symlink is an owned negative fixture, never the publication mechanism.
        remote.run(["ln", "-s", "sentinel.control", target])
        try:
            _move_pending(remote, root, grant.owner_token, digest, pending, target)
        except CommandFailure as error:
            require(not error.unknown and error.returncode == 1, "PROBE_UNKNOWN")
        else:
            raise ValueError("SYMLINK_NOT_REFUSED")
        require(
            regular_read(remote, root + "/sentinel.control") == b"owned-sentinel\n",
            "SYMLINK_TARGET_MODIFIED",
        )
        require(regular_read(remote, pending) == digest, "SYMLINK_PENDING_MODIFIED")
        require(
            remote.run(["readlink", target]).strip() == b"sentinel.control",
            "SYMLINK_MODIFIED",
        )
        negatives.append("symlink")
        remote.run(["rm", target])
        wrong_owner = "0" * 64 if grant.owner_token != "0" * 64 else "1" * 64
        for label, token, proposed in [
            ("owner", wrong_owner, digest),
            ("digest", grant.owner_token, b"b" * 64 + b"\n"),
        ]:
            try:
                _move_pending(remote, root, token, proposed, pending, target)
            except ValueError as error:
                require(
                    str(error)
                    == ("OWNER_MISMATCH" if label == "owner" else "PENDING_MISMATCH"),
                    "WRONG_REFUSAL",
                )
            else:
                raise ValueError("NEGATIVE_NOT_REFUSED")
            require(
                regular_read(remote, pending) == digest, "NEGATIVE_PENDING_MODIFIED"
            )
            negatives.append(label)
    except BaseException as error:
        primary = error
        collision = isinstance(error, CommandFailure) and error.returncode == 73
    finally:
        if not owned and not collision:
            try:
                shell(
                    remote,
                    'test -d "$1" && test ! -L "$1" && test -f "$2" && '
                    'test ! -L "$2" && test "$(cat "$2")" = "$3"',
                    "q7-probe-owned",
                    root,
                    owner,
                    grant.owner_token,
                )
                owned = True
            except BaseException:
                cleanup_errors.append("OWNERSHIP_UNCONFIRMED")
        if owned:
            for path in known:
                try:
                    remote.run(["rm", "-f", path])
                except BaseException as error:
                    cleanup_errors.append(type(error).__name__)
            try:
                remote.run(["rmdir", root])
            except BaseException as error:
                cleanup_errors.append(type(error).__name__)
        receipt: dict[str, object] = {
            "serial": SERIAL,
            "operation_id": grant.operation_id,
            "mechanism": MECHANISM,
            "source_sha256": file_hash(Path(__file__)),
            "negative_cases": negatives,
            "primary_error": None if primary is None else type(primary).__name__,
            "primary_returncode": primary.returncode
            if isinstance(primary, CommandFailure)
            else None,
            "primary_unknown": primary.unknown
            if isinstance(primary, CommandFailure)
            else None,
            "ownership": "OWNED"
            if owned
            else "FOREIGN"
            if collision
            else "UNCONFIRMED",
            "cleanup_errors": cleanup_errors,
            "status": "CAPABILITY_CONFIRMED"
            if primary is None and not cleanup_errors
            else "FAILED",
        }
        try:
            exclusive(out / "capability.json", encoded(receipt))
        except OSError as error:
            if primary is None:
                primary = error
            else:
                cleanup_errors.append("RECEIPT_" + type(error).__name__)
    if primary is not None:
        raise primary
    require(not cleanup_errors, "CLEANUP_UNKNOWN")
    return receipt
