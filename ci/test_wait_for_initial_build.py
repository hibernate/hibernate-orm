import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("wait-for-initial-build.sh")
MOCK_COMMAND = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys
import time

path = Path(os.environ["CI_WAIT_TEST_STATE"])
state = json.loads(path.read_text())
if Path(sys.argv[0]).name == "sleep":
    delay = int(sys.argv[1])
    state["sleeps"].append(delay)
    path.write_text(json.dumps(state))
    if state["real_sleep"]:
        time.sleep(delay)
else:
    state["calls"].append(sys.argv[1:])
    output, status, *errors = state["responses"].pop(0)
    path.write_text(json.dumps(state))
    sys.stdout.write(output)
    if status:
        sys.stderr.write(errors[0] if errors else "gh: Server Error (HTTP 502)\\n")
    sys.exit(status)
"""


class WaitForInitialBuildTest(unittest.TestCase):
    def run_waiter(self, responses, timeout=3600, real_sleep=False):
        with tempfile.TemporaryDirectory() as directory:
            directory = Path(directory)
            state_file = directory / "state.json"
            state_file.write_text(json.dumps({
                "responses": responses,
                "calls": [],
                "sleeps": [],
                "real_sleep": real_sleep,
            }))
            for name in ("gh", "sleep"):
                command = directory / name
                command.write_text(MOCK_COMMAND)
                command.chmod(0o755)
            environment = os.environ.copy()
            environment.update({
                "PATH": str(directory) + os.pathsep + environment["PATH"],
                "CI_WAIT_TEST_STATE": str(state_file),
                "GITHUB_REPOSITORY": "hibernate/hibernate-orm",
                "GITHUB_RUN_ID": "123",
                "GITHUB_RUN_ATTEMPT": "1",
                "ARTIFACT_NAME": "test-build-cache",
                "WAIT_TIMEOUT_SECONDS": str(timeout),
            })
            result = subprocess.run(
                ["bash", str(SCRIPT)],
                env=environment,
                capture_output=True,
                text=True,
                timeout=10,
            )
            return result, json.loads(state_file.read_text())

    def assert_success(self, result):
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)

    def test_artifact_already_available(self):
        result, state = self.run_waiter([("1", 0)])
        self.assert_success(result)
        self.assertIn("test-build-cache", result.stdout)
        self.assertEqual(len(state["calls"]), 1)
        self.assertEqual(state["sleeps"], [])

    def test_artifact_lookup_retries_with_backoff(self):
        result, state = self.run_waiter([("", 1), ("", 1), ("1", 0)])
        self.assert_success(result)
        self.assertEqual(len(state["calls"]), 3)
        self.assertEqual(state["sleeps"], [5, 10])
        self.assertEqual(state["calls"][0], state["calls"][2])
        self.assertIn("retrying", result.stderr)

    def test_failed_attempt_does_not_report_artifact_available(self):
        result, state = self.run_waiter([("1", 1), ("0", 0), ("", 0), ("1", 0)])
        self.assert_success(result)
        self.assertEqual(len(state["calls"]), 4)
        self.assertEqual(state["sleeps"], [5, 30])

    def test_job_lookup_retries_and_discards_partial_output(self):
        result, state = self.run_waiter([("0", 0), ("failure", 1), ("", 0), ("1", 0)])
        self.assert_success(result)
        self.assertEqual(len(state["calls"]), 4)
        self.assertIn("--paginate", state["calls"][1])
        self.assertEqual(state["calls"][1], state["calls"][2])
        self.assertEqual(state["sleeps"], [5, 30])

    def test_artifact_recheck_retries_after_build_finishes(self):
        result, state = self.run_waiter([("0", 0), ("success", 0), ("", 1), ("1", 0)])
        self.assert_success(result)
        self.assertEqual(len(state["calls"]), 4)
        self.assertEqual(state["sleeps"], [5])

    def test_repeated_api_failure_preserves_exit_status(self):
        result, state = self.run_waiter([("", 1), ("", 1), ("", 7)])
        self.assertEqual(result.returncode, 7)
        self.assertEqual(len(state["calls"]), 3)
        self.assertEqual(state["sleeps"], [5, 10])
        self.assertNotIn("is available", result.stdout)

    def test_client_errors_are_not_retried(self):
        for status in (401, 403, 404, 429):
            with self.subTest(status=status):
                result, state = self.run_waiter([
                    ("", 1, f"gh: Request rejected (HTTP {status})\n"),
                ])
                self.assertEqual(result.returncode, 1)
                self.assertEqual(len(state["calls"]), 1)
                self.assertEqual(state["sleeps"], [])

    def test_completed_build_without_artifact_fails(self):
        result, state = self.run_waiter([("0", 0), ("failure", 0), ("0", 0)])
        self.assertEqual(result.returncode, 1)
        self.assertIn("finished (failure) without uploading", result.stdout)
        self.assertEqual(state["sleeps"], [])

    def test_expired_deadline_does_not_start_request(self):
        result, state = self.run_waiter([], timeout=0)
        self.assertEqual(result.returncode, 1)
        self.assertIn("Timed out", result.stderr)
        self.assertEqual(state["calls"], [])

    def test_retry_respects_overall_deadline(self):
        result, state = self.run_waiter([("", 1)], timeout=1, real_sleep=True)
        self.assertEqual(result.returncode, 1)
        self.assertIn("Timed out", result.stderr)
        self.assertEqual(len(state["calls"]), 1)
        self.assertLessEqual(sum(state["sleeps"]), 1)

    def test_poll_respects_overall_deadline(self):
        result, state = self.run_waiter([("0", 0), ("", 0)], timeout=1, real_sleep=True)
        self.assertEqual(result.returncode, 1)
        self.assertIn("Timed out", result.stdout + result.stderr)
        self.assertEqual(len(state["calls"]), 2)
        self.assertLessEqual(sum(state["sleeps"]), 1)


if __name__ == "__main__":
    unittest.main()
