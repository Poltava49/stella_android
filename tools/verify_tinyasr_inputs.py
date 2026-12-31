"""Verify local TinyASR artifacts. Never fetch, install or build native code."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import platform
import re
import tempfile
from typing import Any, cast

from tools import prepare_tinyasr_assets as assets

NATIVE_MARKER = ".samantha-tinyasr-native-v1"
NATIVE_OWNER = b"samantha-tinyasr-native-v1\n"
PROFILE = {
    "features": ["c-api"],
    "defaultFeatures": True,
    "release": True,
    "frozen": True,
    "offline": True,
    "jobs": 1,
    "lto": False,
    "rustflags": ["-C", "relocation-model=pic", "-C", "embed-bitcode=no"],
    "cpuOverrides": False,
}
ABIS = {"arm64-v8a": "aarch64-linux-android", "x86_64": "x86_64-linux-android"}
NOTICES = (
    "NOTICE.md",
    "ENGINE-Apache-2.0.txt",
    "MODEL-Apache-2.0.txt",
    "Silero-MIT.txt",
)

RUST_NOTICE_FILES = (
    (
        "rust-1.99.1/COPYRIGHT",
        1571,
        "172020dbfd5b53a226dfde77616190a48dcff519b0bc0e6deb91a8450782c4af",
    ),
    (
        "rust-1.99.1/LICENSE-MIT",
        1068,
        "b71bd43a069ca0641a9ecfe585ca7b3c53b5cc1608f8b68321168698e28b5ea1",
    ),
    (
        "rust-1.99.1/LICENSE-APACHE",
        9723,
        "62c7a1e35f56406896d7aa7ca52d0cc0d272ac022b5d2796e7d6905db8a3636a",
    ),
    (
        "rust-1.99.1/COPYRIGHT-library.html",
        1499465,
        "5647be074c8edf7339fd863055923a8fc80bc5610a8d4661ec3b767b9d392c27",
    ),
)


def need(ok: bool, message: str) -> None:
    if not ok:
        raise ValueError(message)


def digest(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def canonical(value: Any) -> bytes:
    return json.dumps(value, sort_keys=True, separators=(",", ":")).encode()


def safe(path: Path) -> Path:
    need(
        path.is_absolute() and ".." not in path.parts,
        f"Absolute local path required: {path}",
    )
    for node in (path, *path.parents):
        need(not node.is_symlink(), f"Symlink refused: {node}")
    return path


def read(path: Path, maximum: int = 1024 * 1024) -> bytes:
    safe(path)
    need(
        path.is_file() and path.stat().st_size <= maximum,
        f"Missing/oversize file: {path}",
    )
    return path.read_bytes()


def fields(value: Any, keys: set[str], label: str) -> dict[str, Any]:
    need(type(value) is dict and set(value) == keys, f"Closed schema: {label}")
    return cast(dict[str, Any], value)


def obj(path: Path) -> dict[str, Any]:
    value = json.loads(
        read(path),
        object_pairs_hook=assets._unique_object,
        parse_constant=assets._invalid_constant,
    )
    need(type(value) is dict, f"JSON object required: {path}")
    return cast(dict[str, Any], value)


def checked_file(root: Path, entry: Any) -> Path:
    e = fields(entry, {"path", "bytes", "sha256"}, "file")
    rel = e["path"]
    need(type(rel) is str and "\\" not in rel, "Invalid relative file path")
    parts = PurePosixPath(rel)
    need(
        not parts.is_absolute() and ".." not in parts.parts and str(parts) == rel,
        "Noncanonical relative file path",
    )
    need(type(e["bytes"]) is int and e["bytes"] > 0, "Invalid pinned size")
    need(
        type(e["sha256"]) is str
        and re.fullmatch("[0-9a-f]{64}", e["sha256"]) is not None,
        "Invalid pinned SHA256",
    )
    p = safe(root / rel)
    need(p.is_file() and p.stat().st_size == e["bytes"], f"Missing/size mismatch: {p}")
    h = hashlib.sha256()
    with p.open("rb") as stream:
        while block := stream.read(1024 * 1024):
            h.update(block)
    need(h.hexdigest() == e["sha256"], f"SHA256 mismatch: {p}")
    return p


def host_id() -> str:
    key = (platform.system(), platform.machine().lower())
    hosts = {
        ("Darwin", "arm64"): "aarch64-apple-darwin",
        ("Darwin", "aarch64"): "aarch64-apple-darwin",
        ("Linux", "x86_64"): "x86_64-unknown-linux-gnu",
    }
    need(key in hosts, "Unsupported TinyASR build host")
    return hosts[key]


def native_config(path: Path) -> dict[str, Any]:
    c = fields(
        obj(path),
        {
            "version",
            "engineRevision",
            "apiVersion",
            "source",
            "header",
            "cargo",
            "profile",
            "ndk",
            "hosts",
        },
        "native inputs",
    )
    need(
        type(c["version"]) is int
        and c["version"] == 1
        and type(c["apiVersion"]) is int
        and c["apiVersion"] == 10
        and c["engineRevision"] == assets.ENGINE_REVISION,
        "Native version/source/API mismatch",
    )
    need(
        canonical(c["profile"]) == canonical(PROFILE)
        and canonical(c["ndk"]) == canonical({"version": "28.2.13676358", "api": 33}),
        "Unapproved flags/NDK/API",
    )
    s = fields(
        c["source"],
        {"archiveBytes", "archiveSha256", "files", "inventorySha256"},
        "source",
    )
    need(
        type(s["archiveBytes"]) is int
        and s["archiveBytes"] == 191680
        and s["archiveSha256"]
        == "9bbfa29b139b428333898263ab2e1cc62465ea51c54a44485dc5b6e06f1986a7",
        "Source archive pin",
    )
    need(
        type(s["files"]) is list
        and len(s["files"]) == 25
        and digest(canonical(s["files"])) == s["inventorySha256"],
        "Source inventory pin",
    )
    paths = [
        fields(e, {"path", "bytes", "sha256"}, "source file")["path"]
        for e in s["files"]
    ]
    need(
        all(type(p) is str and p.startswith("source/") for p in paths)
        and len(set(paths)) == 25,
        "Unique source inventory required",
    )
    need(
        canonical(c["header"])
        == canonical(
            {
                "path": "include/tinyasr/tinyasr.h",
                "bytes": 12693,
                "sha256": "56637eb7785bbe79e38f97dc445ff47773f4f24ae1aa18bf379d1aec177962d5",
            }
        ),
        "Frozen API10 header required",
    )
    fields(c["cargo"], {"tomlSha256", "lockSha256"}, "Cargo pins")
    need(
        type(c["hosts"]) is dict
        and bool(c["hosts"])
        and set(c["hosts"]) <= {"aarch64-apple-darwin", "x86_64-unknown-linux-gnu"},
        "Host profiles",
    )
    return c


def expected_native_manifest(
    c: dict[str, Any], config_sha: str, host: str
) -> dict[str, Any]:
    need(
        host in c["hosts"],
        f"Unverified native host {host}; prepare/approve its pins externally",
    )
    row = fields(
        c["hosts"][host],
        {
            "rustVersion",
            "toolchainInventorySha256",
            "buildEvidenceSha256",
            "ndkFiles",
            "archives",
        },
        "host profile",
    )
    need(
        row["rustVersion"] == "1.99.1"
        and type(row["ndkFiles"]) is list
        and bool(row["ndkFiles"]),
        "Toolchain/NDK profile",
    )
    for key in ("toolchainInventorySha256", "buildEvidenceSha256"):
        need(
            type(row[key]) is str
            and re.fullmatch("[0-9a-f]{64}", row[key]) is not None,
            f"Missing frozen {key}",
        )
    need(
        type(row["archives"]) is dict and set(row["archives"]) == set(ABIS),
        "Exact two ABIs required",
    )
    for abi, target in ABIS.items():
        a = fields(row["archives"][abi], {"path", "target", "bytes", "sha256"}, abi)
        need(
            a["path"] == abi + "/libtinyasr.a" and a["target"] == target,
            "ABI/archive target mismatch",
        )
    return {
        "version": 1,
        "inputManifestSha256": config_sha,
        "host": host,
        "engineRevision": c["engineRevision"],
        "apiVersion": 10,
        "sourceInventorySha256": c["source"]["inventorySha256"],
        "cargo": c["cargo"],
        "profile": c["profile"],
        "ndk": c["ndk"],
        "rustVersion": row["rustVersion"],
        "toolchainInventorySha256": row["toolchainInventorySha256"],
        "buildEvidenceSha256": row["buildEvidenceSha256"],
        "ndkFiles": row["ndkFiles"],
        "archives": row["archives"],
        "header": c["header"],
    }


def write_json(path: Path, value: Any) -> None:
    safe(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = json.dumps(value, sort_keys=True, ensure_ascii=False).encode() + b"\n"
    if path.exists():
        need(path.is_file(), f"Unsafe generated file: {path}")
        if path.read_bytes() == raw:
            return
    fd, temporary = tempfile.mkstemp(prefix=".tinyasr-receipt-", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(raw)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


def verify_native(
    config: Path, root: Path, ndk: Path, jni_header: Path, receipt: Path
) -> None:
    safe(root)
    safe(ndk)
    c = native_config(config)
    host = host_id()
    expected = expected_native_manifest(c, digest(read(config)), host)
    need(
        read(root / NATIVE_MARKER) == NATIVE_OWNER,
        "Missing native producer ownership marker",
    )
    need(
        canonical(obj(root / "manifest.json")) == canonical(expected),
        "Prepared native manifest mismatch",
    )
    all_files = {"manifest.json", NATIVE_MARKER}
    for e in [*c["source"]["files"], c["header"]]:
        checked_file(root, e)
        all_files.add(e["path"])
    for a in expected["archives"].values():
        checked_file(root, {k: a[k] for k in ("path", "bytes", "sha256")})
        all_files.add(a["path"])
    directories = {
        parent.as_posix()
        for name in all_files
        for parent in PurePosixPath(name).parents
        if str(parent) != "."
    }
    actual = set()
    for p in root.rglob("*"):
        safe(p)
        need(p.is_file() or p.is_dir(), "Special native input")
        if p.is_file():
            actual.add(p.relative_to(root).as_posix())
        else:
            need(
                p.relative_to(root).as_posix() in directories,
                "Unexpected native directory",
            )
    need(actual == all_files, "Native output contains missing/extra files")
    for e in expected["ndkFiles"]:
        checked_file(ndk, e)
    need(
        re.search(
            r"(?m)^Pkg.Revision\s*=\s*28[.]2[.]13676358\s*$",
            read(ndk / "source.properties").decode(),
        )
        is not None,
        "NDK revision mismatch",
    )
    need(
        digest(read(jni_header)) == c["header"]["sha256"], "JNI bundled header differs"
    )
    sources = {e["path"]: e["sha256"] for e in c["source"]["files"]}
    need(
        sources.get("source/Cargo.toml") == c["cargo"]["tomlSha256"]
        and sources.get("source/Cargo.lock") == c["cargo"]["lockSha256"],
        "Cargo source/lock pins",
    )
    write_json(
        receipt,
        {
            "version": 1,
            "inputManifestSha256": digest(read(config)),
            "preparedManifestSha256": digest(read(root / "manifest.json")),
            "host": host,
            "fullLocalIntegrityVerified": True,
            "scope": "Pinned inputs, not link/runtime acceptance",
        },
    )


def runtime_notices(notices: Path, provenance: dict[str, Any]) -> list[dict[str, Any]]:
    """Verify the four exact official Rust1.99.1 runtime notice files only."""
    expected = [
        {"path": "licenses/tinyasr/" + path, "bytes": size, "sha256": sha}
        for path, size, sha in RUST_NOTICE_FILES
    ]
    runtime = provenance.get("rust_runtime")
    need(
        type(runtime) is dict and runtime.get("rust_version") == "1.99.1",
        "Rust runtime notice version",
    )
    runtime = cast(dict[str, Any], runtime)
    need(
        canonical(runtime.get("notice_files")) == canonical(expected),
        "Exact Rust runtime notice inventory required",
    )
    directory = safe(notices / "rust-1.99.1")
    need(
        directory.is_dir()
        and {p.name for p in directory.iterdir()}
        == {Path(path).name for path, _, _ in RUST_NOTICE_FILES},
        "Closed Rust runtime notice directory",
    )
    for path, size, sha in RUST_NOTICE_FILES:
        checked_file(notices, {"path": path, "bytes": size, "sha256": sha})
    return expected


def package_assets(
    manifest_path: Path, inputs: Path, notices: Path, output: Path, receipt: Path
) -> None:
    safe(inputs)
    safe(notices)
    safe(output)
    manifest = assets.load_manifest(manifest_path)
    for e, name in zip(manifest["files"], ("asr.gz", "vad.gz"), strict=True):
        need(e["role"] == ("ASR" if name == "asr.gz" else "VAD"), "Frozen pair order")
        checked_file(
            inputs,
            {
                "path": name,
                "bytes": e["compressedBytes"],
                "sha256": e["compressedSha256"],
            },
        )
    provenance = obj(notices / "provenance.json")
    licenses = provenance["license_texts"]
    need(
        type(licenses) is list
        and len(licenses) == 3
        and {e["path"] for e in licenses}
        == {"licenses/tinyasr/" + n for n in NOTICES[1:]},
        "Exact three license texts required",
    )
    for e in licenses:
        checked_file(
            notices,
            {"path": Path(e["path"]).name, "bytes": e["bytes"], "sha256": e["sha256"]},
        )
    runtime = runtime_notices(notices, provenance)
    output.mkdir(parents=True, exist_ok=True)
    need(
        set(p.name for p in output.iterdir())
        <= {"tinyasr", "licenses", "tinyasr-package.json"},
        "Unexpected generated asset root entries",
    )
    pair = output / "tinyasr" / "pair"
    safe(pair)
    if not pair.exists():
        pair.parent.mkdir(parents=True, exist_ok=True)
        assets.prepare_assets(manifest_path, inputs / "asr.gz", inputs / "vad.gz", pair)
    need(assets._owned_directory(pair), "Unowned/corrupt generated TinyASR pair")
    cm = (json.dumps(manifest, sort_keys=True) + "\n").encode()
    need(read(pair / "manifest.json") == cm, "Generated manifest mismatch")
    need(
        obj(pair / "ready.json") == {"version": 1, "manifestSha256": digest(cm)},
        "Ready binding mismatch",
    )
    for e in manifest["files"]:
        checked_file(
            pair, {"path": e["path"], "bytes": e["bytes"], "sha256": e["sha256"]}
        )
    destination = output / "licenses" / "tinyasr"
    safe(destination)
    destination.mkdir(parents=True, exist_ok=True)
    need(
        set(p.name for p in destination.iterdir()) <= set(NOTICES) | {"rust-1.99.1"},
        "Unexpected generated notice",
    )
    runtime_destination = safe(destination / "rust-1.99.1")
    runtime_destination.mkdir(exist_ok=True)
    need(
        {p.name for p in runtime_destination.iterdir()}
        <= {Path(path).name for path, _, _ in RUST_NOTICE_FILES},
        "Unexpected generated Rust notice",
    )
    packaged = []
    notice_limits = {
        e["path"].removeprefix("licenses/tinyasr/"): e["bytes"] for e in runtime
    }
    all_notices = (*NOTICES, *(path for path, _, _ in RUST_NOTICE_FILES))
    for name in all_notices:
        raw = read(notices / name, notice_limits.get(name, 1024 * 1024))
        path = safe(destination / name)
        need(not path.exists() or path.is_file(), "Unsafe generated notice")
        if not path.exists() or path.read_bytes() != raw:
            path.write_bytes(raw)
        packaged.append(
            {
                "path": "licenses/tinyasr/" + name,
                "bytes": len(raw),
                "sha256": digest(raw),
            }
        )
    # Closed generated-tree whitelist: removing AAPT's dot glob must not expose other files.
    allowed = {
        "tinyasr-package.json",
        *["tinyasr/pair/" + n for n in assets.PAIR_FILES],
        *["licenses/tinyasr/" + n for n in all_notices],
    }
    for path in output.rglob("*"):
        safe(path)
        need(
            (
                path.is_dir()
                and path.relative_to(output).as_posix()
                in {
                    "tinyasr",
                    "tinyasr/pair",
                    "licenses",
                    "licenses/tinyasr",
                    "licenses/tinyasr/rust-1.99.1",
                }
            )
            or (path.is_file() and path.relative_to(output).as_posix() in allowed),
            "Unexpected generated asset file",
        )
    descriptor = {
        "version": 1,
        "manifestAsset": "tinyasr/pair/manifest.json",
        "manifestSha256": digest(cm),
        "notices": packaged,
    }
    write_json(output / "tinyasr-package.json", descriptor)
    write_json(
        receipt,
        {
            "version": 1,
            "manifestSha256": digest(cm),
            "descriptorSha256": digest(read(output / "tinyasr-package.json")),
            "fullPairIntegrityVerified": True,
            "scope": "Assets only; VAD provenance/redistribution acceptance separate",
        },
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    n = sub.add_parser("native")
    for arg in ("config", "root", "ndk", "jni-header", "receipt"):
        n.add_argument("--" + arg, type=Path, required=True)
    a = sub.add_parser("assets")
    for arg in ("manifest", "inputs", "notices", "output", "receipt"):
        a.add_argument("--" + arg, type=Path, required=True)
    args = parser.parse_args()
    if args.action == "native":
        verify_native(args.config, args.root, args.ndk, args.jni_header, args.receipt)
    else:
        package_assets(
            args.manifest, args.inputs, args.notices, args.output, args.receipt
        )


if __name__ == "__main__":
    main()
