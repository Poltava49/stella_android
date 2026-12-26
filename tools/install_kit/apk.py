"""Pinned SDK metadata and manifest grammar; no device access."""

from __future__ import annotations

import os
import re
import stat
import unicodedata
import zipfile
import zlib
from pathlib import Path
from typing import Any

from .common import Budget, Failure, digest, read, require, safe_path

ANDROID = "http://schemas.android.com/apk/res/android"
LOCAL = r"[A-Za-z_][A-Za-z0-9_.-]*"


def validate_xml(text: str) -> None:
    require(
        all(
            character == "\n" or unicodedata.category(character) != "Cc"
            for character in text
        ),
        message="Manifest control character rejected",
    )
    prefixes: dict[str, str] = {}
    stack: list[tuple[int, str]] = []
    root = 0
    application = 0

    def qname(name: str) -> tuple[str | None, str]:
        require(re.fullmatch(LOCAL + "(?::" + LOCAL + ")?", name) is not None)
        parts = name.split(":")
        if len(parts) == 1:
            return None, name
        require(parts[0] in prefixes)
        return prefixes[parts[0]], parts[1]

    for line in text.split("\n"):
        if not line.strip():
            continue
        require(not any(ord(char) < 32 for char in line))
        indent = len(line) - len(line.lstrip(" "))
        token = line[indent:]
        if token.startswith("N: "):
            match = re.fullmatch(
                r"N: (" + LOCAL + r")=([^\s]+?)(?: \(line=[0-9]+\))?", token
            )
            require(match is not None)
            if match is None:
                raise Failure("E_INTEGRITY", "Invalid namespace")
            prefix, uri = match.groups()
            require(prefix not in prefixes)
            prefixes[prefix] = uri
        elif token.startswith("E: "):
            match = re.fullmatch(r"E: ([^ ]+)(?: \(line=[0-9]+\))?", token)
            require(match is not None)
            if match is None:
                raise Failure("E_INTEGRITY", "Invalid element")
            name = match[1]
            _, local = qname(name)
            require(local != "instrumentation")
            if stack and indent <= stack[-1][0]:
                require(indent in {entry[0] for entry in stack})
                while stack and indent <= stack[-1][0]:
                    stack.pop()
            if not stack:
                root += 1
                require(root == 1 and name == "manifest")
            if local == "application":
                require(
                    name == "application"
                    and len(stack) == 1
                    and stack[0][1] == "manifest"
                )
                application += 1
            stack.append((indent, name))
        elif token.startswith("A: "):
            match = re.fullmatch(r"A: (.+?)(?:\(0x[0-9a-fA-F]+\))?=(.+)", token)
            require(match is not None and bool(stack) and indent > stack[-1][0])
            if match is None:
                raise Failure("E_INTEGRITY", "Invalid attribute")
            name = match[1]
            if name.startswith(ANDROID + ":"):
                local = name[len(ANDROID) + 1 :]
                require(re.fullmatch(LOCAL, local) is not None)
                uri = ANDROID
            else:
                uri, local = qname(name)
            require(
                not (
                    local == "testOnly"
                    and (uri == ANDROID or name.startswith("android:"))
                )
            )
        else:
            raise Failure("E_INTEGRITY", "Unknown manifest token")
    require(root == 1 and application == 1)


def environment(sdk: Path, budget: Budget) -> tuple[Path, dict[str, str]]:
    home = os.environ.get("JAVA_HOME")
    require(bool(home), "E_ENV", "JAVA_HOME is required")
    java = Path(home or "") / "bin/java"
    safe_path(java.resolve())
    env = dict(os.environ)
    raw = budget.run([str(java), "-version"], env=env)
    require(
        re.search(rb'version "17(?:[.\-+"]|$)', raw) is not None,
        "E_ENV",
        "JDK17 is required",
    )
    tools = sdk.absolute() / "build-tools/35.0.0"
    safe_path(tools / "apksigner")
    safe_path(tools / "aapt2")
    properties = read(tools / "source.properties", budget).decode()
    require(
        re.findall(r"(?m)^Pkg.Revision\s*=\s*(\S+)\s*$", properties) == ["35.0.0"],
        "E_ENV",
        "SDK35 is required",
    )
    return tools, env


def certificate(path: Path, tools: Path, env: dict[str, str], budget: Budget) -> str:
    safe_path(path)
    signer = safe_path(tools / "apksigner")
    try:
        output = budget.run(
            [str(signer), "verify", "--print-certs", str(path)],
            env=env,
        ).decode()
    except Failure as failure:
        if failure.code == "E_ENV":
            raise Failure(
                "E_INTEGRITY", "APK signature verification failed"
            ) from failure
        raise
    except UnicodeError as failure:
        raise Failure("E_INTEGRITY", "APK signature metadata invalid") from failure
    certs = re.findall(
        r"(?m)^Signer #([0-9]+) certificate SHA-256 digest: ([0-9a-f]{64})$", output
    )
    require(
        len(certs) == 1 and certs[0][0] == "1",
        message="APK signature verification failed",
    )
    return str(certs[0][1])


def metadata(args: list[str], env: dict[str, str], budget: Budget) -> str:
    try:
        return budget.run(args, env=env).decode("utf-8")
    except Failure as failure:
        if failure.code == "E_ENV":
            raise Failure(
                "E_INTEGRITY", "APK metadata verification failed"
            ) from failure
        raise
    except UnicodeError as failure:
        raise Failure("E_INTEGRITY", "APK metadata invalid") from failure


def inspect(
    path: Path, tools: Path, env: dict[str, str], budget: Budget
) -> dict[str, Any]:
    size, hashed = digest(path, budget)
    cert = certificate(path, tools, env, budget)
    data = metadata([str(tools / "aapt2"), "dump", "badging", str(path)], env, budget)
    package = re.findall(
        r"(?m)^package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'",
        data,
    )
    minimum = re.findall(r"(?m)^minSdkVersion:'([0-9]+)'$", data)
    native = re.findall(r"(?m)^native-code: (.+)$", data)
    require(len(package) == len(minimum) == len(native) == 1)
    require(package[0][1].isascii() and package[0][1].isdecimal())
    abis = re.findall(r"'([^']+)'", native[0])
    require(" ".join("'" + a + "'" for a in abis) == native[0])
    xml = metadata(
        [
            str(tools / "aapt2"),
            "dump",
            "xmltree",
            str(path),
            "--file",
            "AndroidManifest.xml",
        ],
        env,
        budget,
    )
    validate_xml(xml)
    try:
        with zipfile.ZipFile(path) as archive:
            entries = archive.infolist()
            require(len(entries) <= 50000, "E_LIMIT", "APK inventory exceeded")
            require(len({x.filename for x in entries}) == len(entries))
            for entry in entries:
                budget.tick()
                name = entry.filename.lower()
                require(
                    not name.startswith("/")
                    and "\\" not in name
                    and not set(name.split("/")) & {".", ".."}
                )
                require(not stat.S_ISLNK(entry.external_attr >> 16))
                if not entry.is_dir():
                    require(
                        entry.compress_type
                        in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED)
                    )
                    with archive.open(entry) as stream:
                        header = stream.read(4)
                    require(header != b"GGUF", message="Embedded model rejected")
                    budget.tick()
                require(
                    not name.endswith((".gguf", ".jks", ".keystore"))
                    and "androidtest" not in name
                    and "asr-fixture" not in name
                    and "stories260k" not in name
                )
    except (
        zipfile.BadZipFile,
        RuntimeError,
        NotImplementedError,
        zlib.error,
        EOFError,
        UnicodeError,
    ) as failure:
        raise Failure("E_INTEGRITY", "APK archive invalid") from failure
    return {
        "bytes": size,
        "sha256": hashed,
        "certificate_sha256": cert,
        "application_id": package[0][0],
        "version_code": int(package[0][1]),
        "version_name": package[0][2],
        "min_sdk": int(minimum[0]),
        "abis": abis,
    }
