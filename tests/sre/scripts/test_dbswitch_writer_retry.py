"""Retry-with-client-request-id mode of the DB-SWITCH writer (offline, no network)."""

from datetime import datetime, timezone
import importlib.util
from pathlib import Path
import sys
import unittest

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

_spec = importlib.util.spec_from_file_location("write_db_switchover_retry", SCRIPT_DIR / "write-db-switchover.py")
writer = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(writer)

INTENDED = datetime(2026, 9, 28, 12, 0, tzinfo=timezone.utc)


class FakeClock:
    def __init__(self):
        self.now = 0.0
        self.sleeps = []

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.sleeps.append(seconds)
        self.now += seconds


def attempt_row(classification, send_ts, latency_ms=100.0, client_request_id=""):
    return {
        "actual_send_ts": send_ts,
        "scheduling_delay_ms": 1.0,
        "latency_ms": latency_ms,
        "error_classification": classification,
        "http_status": 201 if classification == "HTTP_2XX" else 0,
        "client_request_id": client_request_id,
        "attempts": 1,
        "first_error": "",
    }


def scripted_writer(classifications, budget, clock):
    chat_writer = writer.ChatWriter.__new__(writer.ChatWriter)
    chat_writer.retry_budget_seconds = budget
    calls = []

    def request(sequence, intended_send, client_request_id=None):
        calls.append(client_request_id)
        index = len(calls) - 1
        clock.now += 0.1  # each attempt takes 100 ms
        return attempt_row(classifications[index], f"send-{index}", client_request_id=client_request_id)

    chat_writer.request = request
    return chat_writer, calls


class RetryWithClientRequestIdTests(unittest.TestCase):
    def test_retries_timeout_with_the_same_id_until_success(self):
        clock = FakeClock()
        chat_writer, calls = scripted_writer(["TIMEOUT", "HTTP_5XX", "HTTP_2XX"], 60, clock)

        row = chat_writer.request_with_retry(1, INTENDED, sleep=clock.sleep, clock=clock)

        self.assertEqual("HTTP_2XX", row["error_classification"])
        self.assertEqual(3, row["attempts"])
        self.assertEqual("TIMEOUT", row["first_error"])
        self.assertEqual(1, len(set(calls)))
        self.assertTrue(calls[0])
        self.assertEqual(calls[0], row["client_request_id"])
        self.assertEqual("send-0", row["actual_send_ts"])  # measured from the original send
        self.assertEqual([1, 2], clock.sleeps)

    def test_does_not_retry_success_or_non_retryable_failures(self):
        for classification in ("HTTP_2XX", "OTHER_4XX", "AUTH_INVALID"):
            with self.subTest(classification=classification):
                clock = FakeClock()
                chat_writer, calls = scripted_writer([classification], 60, clock)

                row = chat_writer.request_with_retry(1, INTENDED, sleep=clock.sleep, clock=clock)

                self.assertEqual(1, row["attempts"])
                self.assertEqual("", row["first_error"])
                self.assertEqual(1, len(calls))

    def test_stops_when_the_next_backoff_exceeds_the_budget(self):
        clock = FakeClock()
        chat_writer, calls = scripted_writer(["TIMEOUT"] * 10, 5, clock)

        row = chat_writer.request_with_retry(1, INTENDED, sleep=clock.sleep, clock=clock)

        self.assertEqual("TIMEOUT", row["error_classification"])
        self.assertEqual([1, 2], clock.sleeps)  # 1 + 2 fit in 5 s; the next 4 s would not
        self.assertEqual(3, row["attempts"])

    def test_latency_covers_every_attempt(self):
        clock = FakeClock()
        chat_writer, _ = scripted_writer(["TIMEOUT", "HTTP_2XX"], 60, clock)

        row = chat_writer.request_with_retry(1, INTENDED, sleep=clock.sleep, clock=clock)

        # first attempt 100 ms + 1 s backoff + second attempt 100 ms
        self.assertAlmostEqual(1200.0, row["latency_ms"], places=3)


if __name__ == "__main__":
    unittest.main()
