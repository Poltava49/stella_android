"""Independent physical entry-read budget regression; only temporary data."""

from __future__ import annotations
import os
import unittest
from unittest.mock import patch

from test_process_fixtures import RepositoryFixture
from tools.process import store
from tools.process.common import Failure
from tools.process.git import Git

LIMIT = 67_108_864  # Accepted contract, independent of production constant.


class PhysicalReadBudgetRegression(unittest.TestCase):
    def test_growth_between_stat_and_read_cannot_hide_actual_entry_bytes(self) -> None:
        fx = RepositoryFixture(self)
        fx.advance_to("spec_ready")
        entry_path = next((fx.store / "entries").glob("*.json"))
        original = entry_path.read_bytes()
        original_head = fx.head.read_bytes()
        self.assertGreater(len(original), 1)
        git = Git(fx.repo)
        # Prior physical entry reads leave exactly len(entry)-1 bytes in this
        # operation's budget. HEAD bytes are deliberately not counted.
        git.budget.entry_bytes = LIMIT - (len(original) - 1)
        real_regular = store._regular
        stat_calls = 0
        race_observed = False

        def entry_grows_after_stat(fd: int, name: str, maximum: int) -> os.stat_result:
            nonlocal stat_calls, race_observed
            if name == entry_path.name:
                stat_calls += 1
                if stat_calls == 2:
                    # Actual filesystem growth, not a fabricated stat_result:
                    # _scan receives the old size; the following open/read sees
                    # the complete original, canonical, correctly hashed entry.
                    entry_path.write_bytes(original[:-1])
                    try:
                        old_stat = real_regular(fd, name, maximum)
                    finally:
                        entry_path.write_bytes(original)
                    race_observed = True
                    return old_stat
            return real_regular(fd, name, maximum)

        try:
            with patch.object(store, "_regular", side_effect=entry_grows_after_stat):
                with self.assertRaises(Failure) as raised:
                    store.snapshot(git, fx.task_id)
            self.assertEqual(raised.exception.code, "E_STORAGE_LIMIT")
        finally:
            self.assertTrue(race_observed, "The intended stat/read race must execute")
            self.assertEqual(entry_path.read_bytes(), original)
            self.assertEqual(fx.head.read_bytes(), original_head)


if __name__ == "__main__":
    unittest.main(verbosity=2)
