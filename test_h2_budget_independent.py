"""Repository-root discovery entry for portable, host-only independent H2 tests."""

from typing import Any
import importlib.util
from pathlib import Path
import sys
import unittest

_SUPPORT: Any = Path(__file__).resolve().parent / "tests/quality/h2_budget_independent"


def _load(filename: str, name: str) -> Any:
    spec: Any = importlib.util.spec_from_file_location(name, _SUPPORT / filename)
    if spec is None or spec.loader is None:
        raise ImportError(filename)
    module: Any = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module.Suite


BudgetIndependentTest: Any = _load("test_budget_independent.py", "h2_independent_main")
FenceIndependentTest: Any = _load("test_three_fences.py", "h2_independent_fences")
FocusedIndependentTest: Any = _load(
    "test_focused_remaining.py", "h2_independent_focused"
)
AdditionalIndependentTest: Any = _load(
    "test_additional_cases.py", "h2_independent_additional"
)
if __name__ == "__main__":
    unittest.main()
