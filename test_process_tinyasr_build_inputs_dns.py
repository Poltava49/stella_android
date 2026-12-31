"""One literal BA12 held DNS timeout and late-return boundary, without network."""

from __future__ import annotations

from collections.abc import Callable
import queue
import socket
import threading
import unittest
from unittest import mock

from tools import acquire_tinyasr_build_inputs as helper


class TinyAsrBuildInputsDnsTest(unittest.TestCase):
    def test_BA12_slow_dns_wait_times_out_and_late_answer_never_connects(self) -> None:
        entered = threading.Event()
        release = threading.Event()
        resolver_threads: list[threading.Thread] = []
        actual_thread = threading.Thread
        now = [0.0]
        clock_reads: list[float] = []

        def clock() -> float:
            clock_reads.append(now[0])
            return now[0]

        def new_resolver(
            *, target: Callable[[], None], daemon: bool
        ) -> threading.Thread:
            # Keep the actual algorithm/thread; record the owned waiter even if OS scheduling is late.
            worker = actual_thread(target=target, daemon=daemon)
            resolver_threads.append(worker)
            return worker

        def held_resolver(*args: object, **kwargs: object) -> list[object]:
            entered.set()
            if not release.wait(2.0):
                raise OSError("Owned DNS fixture release deadline expired")
            return [(socket.AF_INET, socket.SOCK_STREAM, 6, "", ("127.0.0.1", 443))]

        budget = helper.Budget(clock)
        # Preserve the original GET deadline120; only50ms remain before DNS starts.
        now[0] = 119.95
        with (
            mock.patch.object(threading, "Thread", side_effect=new_resolver),
            mock.patch.object(socket, "getaddrinfo", side_effect=held_resolver) as dns,
            mock.patch.object(
                socket, "socket", side_effect=AssertionError("No late connect")
            ) as connect,
        ):
            try:
                with self.assertRaises(queue.Empty):
                    helper.HttpsTransport().open(
                        "https://huggingface.co/TelegramMessenger/TinyASR/resolve/"
                        "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/en-ru-uk.tzf.gz",
                        120.0,
                        budget,
                    )
                self.assertTrue(entered.is_set())
                self.assertEqual(1, len(resolver_threads))
                self.assertTrue(resolver_threads[0].daemon)
                self.assertTrue(resolver_threads[0].is_alive())
                self.assertEqual([0.0, 119.95], clock_reads)
                self.assertEqual(119.95, budget.last)
                connect.assert_not_called()
            finally:
                # Release only this fake OS resolver; never abandon a test-owned waiter.
                now[0] = 120.0
                release.set()
                for worker in resolver_threads:
                    worker.join(timeout=2.0)
            self.assertEqual(1, len(resolver_threads))
            self.assertFalse(resolver_threads[0].is_alive())
            dns.assert_called_once_with("huggingface.co", 443, type=socket.SOCK_STREAM)
            connect.assert_not_called()
            self.assertEqual([0.0, 119.95], clock_reads)


if __name__ == "__main__":
    unittest.main()
