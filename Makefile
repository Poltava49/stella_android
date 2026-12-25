.PHONY: setup format check process-check
PYTHON_FILES := checks.py test_checks.py tools test_process*.py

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
	.venv/bin/coverage run --branch --source=checks,tools.process -m unittest discover -v
