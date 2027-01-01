import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path('scripts/ci-gradle.sh').resolve()
RATE = 'Could not resolve a:b:1\nReceived status code 429 from server: Too Many Requests'


class RetryTests(unittest.TestCase):
    def run_fixture(self, first, second_status=0):
        with tempfile.TemporaryDirectory() as d:
            folder = pathlib.Path(d)
            (folder / 'gradlew').write_text('#!/bin/sh\n' +
                'n=0; [ ! -f count ] || n=$(cat count); n=$((n+1)); echo "$n" > count\n' +
                'if [ "$n" = 1 ]; then printf "%s\\n" "$FIRST"; exit 17; fi\n' +
                'if [ "$SECOND_STATUS" != 0 ]; then printf "%s\\n" "$FIRST"; fi\n' +
                'exit "$SECOND_STATUS"\n')
            (folder / 'sleep').write_text('#!/bin/sh\nexit 0\n')
            for name in ('gradlew', 'sleep'): (folder/name).chmod(0o700)
            result = subprocess.run([str(SCRIPT)], cwd=d, capture_output=True, text=True,
                env={**os.environ, 'PATH': d + ':' + os.environ['PATH'],
                     'RUNNER_TEMP': d, 'FIRST': first, 'SECOND_STATUS': str(second_status)})
            return result.returncode, int((folder/'count').read_text())
    def test_only_rate_limit_retries(self): self.assertEqual(self.run_fixture(RATE), (0, 2))
    def test_exhausted_rate_limit_fails(self): self.assertEqual(self.run_fixture(RATE, 17), (17, 3))
    def test_assertion_failure_not_retried(self): self.assertEqual(self.run_fixture(RATE+'\n> Task :app:testDebugUnitTest FAILED'), (17, 1))
    def test_other_network_or_build_failure_not_retried(self): self.assertEqual(self.run_fixture('Could not resolve a:b:1\nConnection refused'), (17, 1))
    def test_429_without_resolution_failure_not_retried(self): self.assertEqual(self.run_fixture('Received status code 429 from server: Too Many Requests'), (17, 1))


if __name__ == '__main__': unittest.main()
