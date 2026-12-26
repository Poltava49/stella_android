"""Accepted artifact and source pins; no downloads."""

T = "0aedae66fe1d7550e5e7ea0ea14d672d3a052284"
BASE = "757187eac6b4dda2e450b1627c80d19e5ded8ef9"
ROLLBACK_BASE = "e92350dd06a1a0c5fd72697b58f7135bb523f4e1"
D40 = "88f9baefa8a3416e6e5ff01ef2bbb1878a637adf"
APP = "com.samantha.assistant"
URL = "https://github.com/Poltava49/stella_android/actions/runs/51802572541"
CURRENT = "samantha-0.5.0.apk"
ROLLBACK = "samantha-0.4.0-rollback.6.apk"
MODEL = {
    "file": "Qwen3-1.7B-Q4_K_M.gguf",
    "url": "https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/daeb8e2d528a760970442092f6bf1e55c3b659eb/Qwen3-1.7B-Q4_K_M.gguf",
    "revision": "daeb8e2d528a760970442092f6bf1e55c3b659eb",
    "bytes": 1282439264,
    "sha256": "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5",
    "included_in_kit": False,
}
BUILD = {
    "jdk": "17",
    "sdk": "36",
    "build_tools": "35.0.0",
    "ndk": "28.2.13676358",
    "cmake": "3.31.6",
    "gradle_wrapper": "https://services.gradle.org/distributions/gradle-8.14.9-bin.zip",
}
LICENSES = (
    "licenses/ASR-NOTICES.md",
    "licenses/OpenBLAS-v0.3.20-LICENSE.txt",
    "licenses/JNA-5.18.1-LICENSE.txt",
    "licenses/Apache-2.0.txt",
    "licenses/llm/NOTICE.md",
    "licenses/llm/fixture_license.txt",
    "licenses/llm/llama_license.txt",
    "licenses/llm/qwen_license.txt",
)
TESTS = tuple(
    "app/src/androidTest/java/com/samantha/assistant/" + name + ".kt"
    for name in (
        "VoiceQuestionRuntimeTest",
        "VoiceRuntimeDiagnostics",
        "VoiceRuntimeDiagnosticsIndependentTest",
        "VoiceRuntimeDiagnosticsTest",
    )
)
GUARD = (
    "app",
    "core",
    "gradle",
    "gradlew",
    "gradlew.bat",
    "gradle.properties",
    "settings.gradle.kts",
    "build.gradle.kts",
)
PAYLOAD = {CURRENT, ROLLBACK, "manifest.json", "INSTALL.md", *LICENSES}
WRAPPER_HASH = "a74b0d619ee5e00f660528209c00d653b176ff2bdd98f449573c5817c74cb8ff"
