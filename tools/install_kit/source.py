"""Local-only Git provenance with fixed queries and bounded raw objects."""

from __future__ import annotations

import hashlib
import os
import re
from pathlib import Path

from . import pins
from .common import Budget, Failure, MIB, require, safe_path
from .schema import sha


def collect(
    repo: Path, current: str, rollback: str, kit: str, budget: Budget
) -> tuple[dict[str, bytes], str]:
    for value in (current, rollback, kit):
        sha(value, 40)
    require(current == pins.T, "E_SOURCE", "Current source mismatch")
    safe_path(repo, directory=True)
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(
        GIT_NO_LAZY_FETCH="1",
        GIT_NO_REPLACE_OBJECTS="1",
        GIT_CONFIG_NOSYSTEM="1",
        GIT_CONFIG_GLOBAL=os.devnull,
        GIT_TERMINAL_PROMPT="0",
    )

    def git(*args: str, stdin: bytes = b"") -> bytes:
        try:
            return budget.run(
                [
                    "git",
                    "--no-replace-objects",
                    "-c",
                    "core.fsmonitor=false",
                    "-c",
                    "protocol.allow=never",
                    "-c",
                    "color.ui=false",
                    "-c",
                    "core.hooksPath=" + os.devnull,
                    "-c",
                    "diff.external=",
                    "-C",
                    str(repo),
                    *args,
                ],
                env=env,
                stdin=stdin,
            )
        except Failure as failure:
            if failure.code == "E_ENV":
                raise Failure("E_SOURCE", "Git provenance query failed") from failure
            raise

    for before, after in (
        (pins.BASE, current),
        (pins.ROLLBACK_BASE, rollback),
        (pins.D40, kit),
    ):
        git("merge-base", "--is-ancestor", before, after)
    changed = (
        git(
            "diff",
            "--no-ext-diff",
            "--no-textconv",
            "--name-only",
            pins.BASE,
            current,
            "--",
            *pins.GUARD,
        )
        .decode()
        .splitlines()
    )
    require(set(changed) == set(pins.TESTS), "E_SOURCE", "Protected source changed")
    patch = git(
        "diff", "--no-ext-diff", "--no-textconv", pins.ROLLBACK_BASE, rollback, "--"
    )
    paths = re.findall(rb"(?m)^diff --git a/(.+) b/(.+)$", patch)
    require(
        paths == [(b"app/build.gradle.kts", b"app/build.gradle.kts")],
        "E_SOURCE",
        "Rollback source changed",
    )
    removed = b"\n".join(
        x[1:]
        for x in patch.splitlines()
        if x.startswith(b"-") and not x.startswith(b"---")
    )
    added = b"\n".join(
        x[1:]
        for x in patch.splitlines()
        if x.startswith(b"+") and not x.startswith(b"+++")
    )
    require(
        removed.count(b"versionCode = 4") == 1
        and removed.count(b'versionName = "0.4.0"') == 1
        and not any(
            token in patch
            for token in (
                b"old mode ",
                b"new mode ",
                b"rename from ",
                b"GIT binary patch",
            )
        ),
        "E_SOURCE",
        "Rollback requires both version fields only",
    )
    require(
        bool(removed)
        and added
        == removed.replace(b"versionCode = 4", b"versionCode = 6").replace(
            b'versionName = "0.4.0"', b'versionName = "0.4.0-rollback.6"'
        )
        and added != removed,
        "E_SOURCE",
        "Rollback version patch invalid",
    )
    queries = [(current, path) for path in pins.LICENSES] + [
        (kit, "docs/install-kit.md"),
        (current, "gradle/wrapper/gradle-wrapper.properties"),
        (pins.ROLLBACK_BASE, "app/build.gradle.kts"),
        (rollback, "app/build.gradle.kts"),
    ]
    parents = {
        (commit, str(parent))
        for commit, path in queries
        for parent in Path(path).parents
        if str(parent) != "."
    }
    parents |= {(commit, "") for commit, _ in queries}
    all_queries = sorted(parents) + queries
    raw = git(
        "cat-file",
        "--batch",
        stdin=b"".join(
            (commit + ":" + path + "\n").encode() for commit, path in all_queries
        ),
    )
    objects: dict[tuple[str, str], tuple[str, bytes]] = {}
    offset = 0
    for query in all_queries:
        end = raw.find(b"\n", offset)
        header = raw[offset:end].split()
        require(
            end >= 0 and len(header) == 3 and header[1] in (b"tree", b"blob"),
            "E_SOURCE",
            "Git object unavailable",
        )
        size = int(header[2])
        require(size <= MIB, "E_LIMIT", "Git blob exceeds limit")
        data = raw[end + 1 : end + 1 + size]
        require(
            len(data) == size and raw[end + 1 + size : end + 2 + size] == b"\n",
            "E_SOURCE",
            "Git object incomplete",
        )
        objects[query] = (header[1].decode(), data)
        offset = end + 2 + size
    require(offset == len(raw), "E_SOURCE", "Unexpected Git output")
    for commit, path in queries:
        components = Path(path).parts
        for i, component in enumerate(components):
            parent = "/".join(components[:i])
            kind, tree = objects[(commit, parent)]
            require(kind == "tree", "E_SOURCE", "Non-directory Git parent")
            entries: dict[bytes, bytes] = {}
            pos = 0
            while pos < len(tree):
                stop = tree.index(b"\0", pos)
                mode, name = tree[pos:stop].split(b" ", 1)
                entries[name] = mode
                pos = stop + 21
            require(
                entries.get(component.encode())
                in (
                    (b"100644", b"100755") if i == len(components) - 1 else (b"40000",)
                ),
                "E_SOURCE",
                "Git path mode invalid",
            )
        require(objects[(commit, path)][0] == "blob", "E_SOURCE", "Git blob required")
    original = objects[(pins.ROLLBACK_BASE, "app/build.gradle.kts")][1]
    candidate = objects[(rollback, "app/build.gradle.kts")][1]
    require(
        original.count(b"versionCode = 4") == 1
        and original.count(b'versionName = "0.4.0"') == 1,
        "E_SOURCE",
        "Rollback base version invalid",
    )
    require(
        candidate
        == original.replace(b"versionCode = 4", b"versionCode = 6").replace(
            b'versionName = "0.4.0"', b'versionName = "0.4.0-rollback.6"'
        ),
        "E_SOURCE",
        "Rollback build blob differs",
    )
    wrapper = objects[(current, "gradle/wrapper/gradle-wrapper.properties")][1].decode()
    require(
        "distributionSha256Sum=" + pins.WRAPPER_HASH in wrapper,
        "E_SOURCE",
        "Wrapper pin mismatch",
    )
    payload = {path: objects[(current, path)][1] for path in pins.LICENSES}
    payload["INSTALL.md"] = objects[(kit, "docs/install-kit.md")][1]
    return payload, hashlib.sha256(patch).hexdigest()
