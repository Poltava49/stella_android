.PHONY: setup format check
setup:
	uv sync --locked

format: setup
	.venv/bin/ruff format checks.py test_checks.py tools/prepare_asr_assets.py test_prepare_asr_assets.py tools/prepare_llm_assets.py test_prepare_llm_assets.py
	.venv/bin/python checks.py --format

check: setup
	.venv/bin/ruff format --check checks.py test_checks.py tools/prepare_asr_assets.py test_prepare_asr_assets.py tools/prepare_llm_assets.py test_prepare_llm_assets.py
	.venv/bin/ruff check checks.py test_checks.py tools/prepare_asr_assets.py test_prepare_asr_assets.py tools/prepare_llm_assets.py test_prepare_llm_assets.py
	.venv/bin/mypy --strict checks.py test_checks.py tools/prepare_asr_assets.py test_prepare_asr_assets.py tools/prepare_llm_assets.py test_prepare_llm_assets.py
	.venv/bin/python checks.py
	.venv/bin/coverage run --branch --source=checks,tools.prepare_asr_assets,tools.prepare_llm_assets -m unittest -v test_checks test_prepare_asr_assets test_prepare_llm_assets
	.venv/bin/coverage report -m --fail-under=70
	git diff --check HEAD
	uv audit --locked

.PHONY: android-check
android-check:
	./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease || { cat app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt; exit 1; }

.PHONY: ui-check
ui-check:
	@status=0; ./gradlew --no-daemon :app:connectedDebugAndroidTest || status=$$?; mkdir -p app/build/ui-screenshots; adb pull /sdcard/Download/samantha-ui app/build/ui-screenshots || status=1; exit $$status
