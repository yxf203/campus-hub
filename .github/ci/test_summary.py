import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from summary import summary


class TestPublicReports(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name)

    def write(self, name, xml):
        path = self.root / name
        path.write_text(xml, encoding="utf-8")
        return path

    def run_summary(self, source):
        return subprocess.run(
            [sys.executable, "-B", str(Path(__file__).with_name("summary.py")), str(source)],
            env=dict(os.environ, RUNNER_TEMP=str(self.root),
                     GITHUB_STEP_SUMMARY=str(self.root / "job.md")),
            capture_output=True, text=True, check=False,
        )

    def test_playwright_counts_only_even_when_failed(self):
        xml = self.write("browser.xml", """<testsuites><testsuite name="private-marker">
            <properties><property name="password" value="private-marker"/></properties>
            <testcase name="private-marker"><system-out>Cookie: private-marker</system-out></testcase>
            <testcase><failure message="private-marker">X-CSRF-Token: private-marker</failure></testcase>
            <testcase><error>private-marker</error></testcase>
            <testcase><skipped/></testcase></testsuite></testsuites>""")
        result = self.run_summary(xml)
        self.assertEqual(result.returncode, 0)
        expected = "Reported tests: 4, Failures: 1, Errors: 1, Skipped: 1\n"
        self.assertEqual(result.stdout, expected)
        self.assertEqual(result.stderr, "")
        for name in ["job.md", "test-summary.txt"]:
            self.assertEqual((self.root / name).read_text(), expected)

    def test_surefire_and_failsafe_only_count_test_cases(self):
        self.write("TEST-A.xml", '<testsuite tests="900"><testcase/></testsuite>')
        self.write("TEST-B.xml", "<testsuite><testcase><failure/></testcase></testsuite>")
        self.write("failsafe-summary.xml", "private-marker")
        self.write("service.log", "private-marker")
        self.assertEqual(summary(self.root), "Reported tests: 2, Failures: 1, Errors: 0, Skipped: 0\n")

    def test_incomplete_job_is_not_reported_as_passed(self):
        self.assertIn("No completed", summary(self.root / "missing.xml"))
        self.assertIn("No completed", summary(self.root))

    def test_bad_input_does_not_publish_or_dump_data(self):
        for sample in ["<testsuite>private-marker", "<private-marker/>"]:
            result = self.run_summary(self.write("bad.xml", sample))
            self.assertNotEqual(result.returncode, 0)
            self.assertNotIn("private-marker", result.stdout + result.stderr)
            self.assertFalse((self.root / "test-summary.txt").exists())
            self.assertFalse((self.root / "job.md").exists())

    def test_pre_existing_output_is_never_reused(self):
        self.write("test-summary.txt", "private-marker")
        result = self.run_summary(self.write("browser.xml", "<testsuite/>"))
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("private-marker", result.stdout + result.stderr)
        self.assertFalse((self.root / "job.md").exists())
