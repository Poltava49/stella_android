.PHONY: setup format check process-check
PYTHON_FILES := checks.py test_checks.py tools test_process*.py test_prepare_asr_assets.py test_prepare_asr_fixture.py test_prepare_llm_assets.py test_prepare_tinyasr_assets.py test_verify_tinyasr_inputs_independent.py test_h2_budget_author.py test_h2_budget_independent.py tests/quality/h2_budget_independent

setup:
	uv sync --locked

format: setup
	.venv/bin/ruff format $(PYTHON_FILES)
	.venv/bin/python checks.py --format

check: setup
	.venv/bin/ruff format --check $(PYTHON_FILES)
	.venv/bin/ruff check $(PYTHON_FILES)
	.venv/bin/mypy --strict $(PYTHON_FILES)
	.venv/bin/python checks.py
	$(MAKE) process-check
	.venv/bin/coverage report -m --fail-under=70
	git diff --check HEAD
	uv audit --locked

process-check:
	.venv/bin/python -m tools.process.project --repo .
	.venv/bin/coverage run --branch --source=checks,tools.process,tools.prepare_asr_assets,tools.prepare_asr_fixture,tools.prepare_llm_assets,tools.prepare_tinyasr_assets,tools.verify_tinyasr_inputs -m unittest discover -v

.PHONY: android-check
android-check:
	./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease || { cat app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt; exit 1; }

.PHONY: ui-check
ui-check:
	@status=0; ./gradlew --no-daemon :app:connectedDebugAndroidTest || status=$$?; mkdir -p app/build/ui-screenshots; adb pull /sdcard/Download/samantha-ui app/build/ui-screenshots || status=1; exit $$status
