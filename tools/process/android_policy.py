"""Static Android gates pinned to the accepted application baseline 757187e."""

from __future__ import annotations

import copy
from typing import Any

from .common import canonical

MARKERS = ("app/build.gradle.kts", "settings.gradle.kts", "gradlew")
NORMAL_JOB_IF = (
    "github.event_name != 'workflow_dispatch' || "
    "vars.TINYASR_LINUX_BOOTSTRAP_PROTOCOL_SHA256 == ''"
)
PYTHON_FILES = "PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_prepare_asr_assets.py test_prepare_llm_assets.py test_prepare_tinyasr_assets.py test_verify_tinyasr_inputs_independent.py test_prepare_tinyasr_native.py"
SOURCES = "checks,tools.process,tools.prepare_asr_assets,tools.prepare_llm_assets,tools.prepare_tinyasr_assets,tools.verify_tinyasr_inputs,tools.prepare_tinyasr_native"
RECIPES = {
    "android-check": "./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification "
    ":app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest "
    ":app:assembleRelease || { cat "
    "app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt; "
    "exit 1; }",
    "ui-check": "@status=0; ./gradlew --no-daemon :app:connectedDebugAndroidTest || status=$$?; mkdir "
    "-p app/build/ui-screenshots; adb pull /sdcard/Download/samantha-ui "
    "app/build/ui-screenshots || status=1; exit $$status",
}
JOBS = {
    "android": {
        "if": NORMAL_JOB_IF,
        "runs-on": "ubuntu-24.04",
        "steps": [
            {
                "uses": "actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683",
                "with": {
                    "persist-credentials": False,
                    "ref": "${{ github.event.pull_request.head.sha || github.sha }}",
                },
            },
            {
                "name": "Prepare admitted TinyASR native inputs",
                "env": {
                    "TINYASR_PROTOCOL_JSON": "${{ vars.TINYASR_NATIVE_STRICT_PROTOCOL_JSON }}",
                    "TINYASR_PROTOCOL_SHA256": "${{ vars.TINYASR_NATIVE_STRICT_PROTOCOL_SHA256 }}",
                },
                "run": 'set -eu\nprintf \'%s\' "$TINYASR_PROTOCOL_JSON" > "$RUNNER_TEMP/tinyasr-strict-protocol.json"\nmkdir -p "$GITHUB_WORKSPACE/.native"\npython3 -m tools.prepare_tinyasr_native acquire --repo "$GITHUB_WORKSPACE" --sdk-root "$ANDROID_HOME" --cache-dir "$RUNNER_TEMP/tinyasr-native-cache" --output-dir "$GITHUB_WORKSPACE/.native/tinyasr" --protocol "$RUNNER_TEMP/tinyasr-strict-protocol.json" --protocol-sha256 "$TINYASR_PROTOCOL_SHA256"\npython3 -m tools.prepare_tinyasr_native build --offline --repo "$GITHUB_WORKSPACE" --sdk-root "$ANDROID_HOME" --cache-dir "$RUNNER_TEMP/tinyasr-native-cache" --output-dir "$GITHUB_WORKSPACE/.native/tinyasr" --protocol "$RUNNER_TEMP/tinyasr-strict-protocol.json" --protocol-sha256 "$TINYASR_PROTOCOL_SHA256"\npython3 -m tools.verify_tinyasr_inputs native --config "$GITHUB_WORKSPACE/config/tinyasr/native-inputs.json" --root "$GITHUB_WORKSPACE/.native/tinyasr" --ndk "$ANDROID_HOME/ndk/28.2.13676358" --jni-header "$GITHUB_WORKSPACE/app/src/main/cpp/tinyasr/tinyasr.h" --receipt "$RUNNER_TEMP/tinyasr-native-verification.json"\n',
            },
            {
                "name": "Prepare pinned TinyASR build inputs",
                "run": 'set -eu\nverified_dir="$(python3 -m tools.acquire_tinyasr_build_inputs --manifest config/tinyasr/model-manifest.json --cache-root "$RUNNER_TEMP/samantha-tinyasr-inputs")"\nprintf \'ORG_GRADLE_PROJECT_tinyAsrInputDir=%s\\n\' "$verified_dir" >> "$GITHUB_ENV"\n',
            },
            {"run": "make android-check"},
            {
                "if": "always()",
                "uses": "actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02",
                "with": {
                    "if-no-files-found": "error",
                    "name": "samantha-audio-debug",
                    "path": "app/build/outputs/apk/debug/*.apk\n"
                    "core/build/reports/jacoco/\n"
                    "app/build/reports/lint-results-debug.html\n",
                },
            },
        ],
        "timeout-minutes": 25,
    },
    "ui": {
        "if": NORMAL_JOB_IF,
        "runs-on": "ubuntu-24.04",
        "steps": [
            {
                "uses": "actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683",
                "with": {
                    "persist-credentials": False,
                    "ref": "${{ github.event.pull_request.head.sha || github.sha }}",
                },
            },
            {
                "name": "Free disposable runner disk space",
                "run": "sudo rm -rf /usr/share/dotnet /usr/local/lib/android/sdk/ndk",
            },
            {
                "name": "Enable KVM",
                "run": 'echo \'KERNEL=="kvm", GROUP="kvm", MODE="0666", '
                'OPTIONS+="static_node=kvm"\' | sudo tee '
                "/etc/udev/rules.d/99-kvm4all.rules\n"
                "sudo udevadm control --reload-rules\n"
                "sudo udevadm trigger --name-match=kvm\n",
            },
            {
                "name": "Prepare admitted TinyASR native inputs",
                "env": {
                    "TINYASR_PROTOCOL_JSON": "${{ vars.TINYASR_NATIVE_STRICT_PROTOCOL_JSON }}",
                    "TINYASR_PROTOCOL_SHA256": "${{ vars.TINYASR_NATIVE_STRICT_PROTOCOL_SHA256 }}",
                },
                "run": 'set -eu\nprintf \'%s\' "$TINYASR_PROTOCOL_JSON" > "$RUNNER_TEMP/tinyasr-strict-protocol.json"\nmkdir -p "$GITHUB_WORKSPACE/.native"\npython3 -m tools.prepare_tinyasr_native acquire --repo "$GITHUB_WORKSPACE" --sdk-root "$ANDROID_HOME" --cache-dir "$RUNNER_TEMP/tinyasr-native-cache" --output-dir "$GITHUB_WORKSPACE/.native/tinyasr" --protocol "$RUNNER_TEMP/tinyasr-strict-protocol.json" --protocol-sha256 "$TINYASR_PROTOCOL_SHA256"\npython3 -m tools.prepare_tinyasr_native build --offline --repo "$GITHUB_WORKSPACE" --sdk-root "$ANDROID_HOME" --cache-dir "$RUNNER_TEMP/tinyasr-native-cache" --output-dir "$GITHUB_WORKSPACE/.native/tinyasr" --protocol "$RUNNER_TEMP/tinyasr-strict-protocol.json" --protocol-sha256 "$TINYASR_PROTOCOL_SHA256"\npython3 -m tools.verify_tinyasr_inputs native --config "$GITHUB_WORKSPACE/config/tinyasr/native-inputs.json" --root "$GITHUB_WORKSPACE/.native/tinyasr" --ndk "$ANDROID_HOME/ndk/28.2.13676358" --jni-header "$GITHUB_WORKSPACE/app/src/main/cpp/tinyasr/tinyasr.h" --receipt "$RUNNER_TEMP/tinyasr-native-verification.json"\n',
            },
            {
                "name": "Prepare pinned TinyASR build inputs",
                "run": 'set -eu\nverified_dir="$(python3 -m tools.acquire_tinyasr_build_inputs --manifest config/tinyasr/model-manifest.json --cache-root "$RUNNER_TEMP/samantha-tinyasr-inputs")"\nprintf \'ORG_GRADLE_PROJECT_tinyAsrInputDir=%s\\n\' "$verified_dir" >> "$GITHUB_ENV"\n',
            },
            {
                "name": "Build APKs before starting emulator",
                "run": "./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest",
            },
            {
                "name": "Prepare pinned Qwen only for real JNI test",
                "run": "CI=true python3 tools/prepare_llm_assets.py --qwen-output "
                ".llm-cache/qwen-ci.gguf",
            },
            {
                "uses": "reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d",
                "with": {
                    "api-level": 33,
                    "arch": "x86_64",
                    "disable-animations": True,
                    "disk-size": "4096M",
                    "emulator-boot-timeout": 300,
                    "emulator-options": "-no-window -gpu swiftshader_indirect -noaudio "
                    "-no-boot-anim -camera-back none -memory 4096",
                    "script": "adb push .llm-cache/qwen-ci.gguf "
                    "/data/local/tmp/samantha-qwen-ci.gguf\n"
                    "adb shell chmod 644 /data/local/tmp/samantha-qwen-ci.gguf\n"
                    "make ui-check\n",
                    "target": "google_apis",
                },
            },
            {
                "if": "always()",
                "uses": "actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02",
                "with": {
                    "if-no-files-found": "warn",
                    "name": "samantha-ui-results",
                    "path": "app/build/ui-screenshots/\n"
                    "app/build/reports/androidTests/\n"
                    "app/build/outputs/androidTest-results/\n",
                },
            },
        ],
        "timeout-minutes": 35,
    },
}
JOBS["tinyasr-linux-bootstrap"] = {
    "if": "github.event_name == 'workflow_dispatch' && vars.TINYASR_LINUX_BOOTSTRAP_PROTOCOL_SHA256 "
    "!= ''",
    "runs-on": "ubuntu-24.04",
    "timeout-minutes": 30,
    "steps": [
        {
            "uses": "actions/checkout@11bd71901bbe5b1630ceea73d27597364c9af683",
            "with": {
                "ref": "${{ github.event.pull_request.head.sha || github.sha }}",
                "persist-credentials": False,
            },
        },
        {
            "name": "Measure pinned Linux TinyASR archives",
            "env": {
                "TINYASR_PROTOCOL_JSON": "${{ vars.TINYASR_LINUX_BOOTSTRAP_PROTOCOL_JSON }}",
                "TINYASR_PROTOCOL_SHA256": "${{ vars.TINYASR_LINUX_BOOTSTRAP_PROTOCOL_SHA256 "
                "}}",
            },
            "run": "set -eu\n"
            "printf '%s' \"$TINYASR_PROTOCOL_JSON\" > "
            '"$RUNNER_TEMP/tinyasr-bootstrap-protocol.json"\n'
            "python3 -m tools.prepare_tinyasr_native acquire --measurement-only --repo "
            '"$GITHUB_WORKSPACE" --sdk-root "$RUNNER_TEMP/tinyasr-bootstrap-sdk" '
            '--cache-dir "$RUNNER_TEMP/tinyasr-bootstrap-cache" --output-dir '
            '"$RUNNER_TEMP/tinyasr-linux-measurement" --protocol '
            '"$RUNNER_TEMP/tinyasr-bootstrap-protocol.json" --protocol-sha256 '
            '"$TINYASR_PROTOCOL_SHA256"\n'
            "python3 -m tools.prepare_tinyasr_native build --offline --measurement-only "
            '--repo "$GITHUB_WORKSPACE" --sdk-root "$RUNNER_TEMP/tinyasr-bootstrap-sdk" '
            '--cache-dir "$RUNNER_TEMP/tinyasr-bootstrap-cache" --output-dir '
            '"$RUNNER_TEMP/tinyasr-linux-measurement" --protocol '
            '"$RUNNER_TEMP/tinyasr-bootstrap-protocol.json" --protocol-sha256 '
            '"$TINYASR_PROTOCOL_SHA256"\n',
        },
        {
            "if": "always()",
            "uses": "actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02",
            "with": {
                "name": "tinyasr-linux-bootstrap",
                "include-hidden-files": True,
                "path": "${{ runner.temp }}/tinyasr-linux-measurement/\n"
                "${{ runner.temp }}/tinyasr-bootstrap-cache/logs/\n"
                "${{ runner.temp }}/tinyasr-bootstrap-cache/acquire.json\n"
                "${{ runner.temp }}/tinyasr-bootstrap-cache/install.json\n"
                "${{ runner.temp }}/tinyasr-bootstrap-cache/failure-acquire.json\n"
                "${{ runner.temp }}/tinyasr-bootstrap-cache/failure-build.json\n",
                "if-no-files-found": "warn",
            },
        },
    ],
}


def valid_jobs(jobs: dict[str, Any]) -> bool:
    """Require exact Android/UI/bootstrap jobs; only fetch-depth zero is optional."""
    if set(jobs) != {"check", "android", "ui", "tinyasr-linux-bootstrap"}:
        return False
    for name in JOBS:
        actual = copy.deepcopy(jobs[name])
        if type(actual) is not dict:
            return False
        steps = actual.get("steps")
        if type(steps) is not list or not steps or type(steps[0]) is not dict:
            return False
        checkout = steps[0].get("with")
        if type(checkout) is not dict:
            return False
        if "fetch-depth" in checkout:
            depth = checkout.pop("fetch-depth")
            if type(depth) is not int or depth != 0:
                return False
        # JSON encoding distinguishes YAML booleans from integers.
        if canonical(actual) != canonical(JOBS[name]):
            return False
    return True
