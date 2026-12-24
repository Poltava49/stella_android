.PHONY: setup format check
setup:
	uv sync --locked

format: setup
	.venv/bin/ruff format checks.py test_checks.py
	.venv/bin/python checks.py --format

check: setup
	.venv/bin/ruff format --check checks.py test_checks.py
	.venv/bin/ruff check checks.py test_checks.py
	.venv/bin/mypy --strict checks.py test_checks.py
	.venv/bin/python checks.py
	.venv/bin/coverage run --branch --source=checks -m unittest -v test_checks
	.venv/bin/coverage report -m --fail-under=70
	git diff --check HEAD
	uv audit --locked

.PHONY: android-check
android-check:
	./gradlew --no-daemon :core:test :core:jacocoTestCoverageVerification :app:lintDebug :app:assembleDebug || { cat app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt; exit 1; }

.PHONY: ui-check
ui-check:
	./gradlew --no-daemon :app:connectedDebugAndroidTest
