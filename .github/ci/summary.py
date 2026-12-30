"""Publish aggregate test counts, never arbitrary XML content or a diagnostics directory."""
import os
from pathlib import Path
import sys
from xml.etree import ElementTree


def summary(source):
    files = sorted(source.glob("TEST-*.xml")) if source.is_dir() else [source]
    counts = dict(tests=0, failures=0, errors=0, skipped=0)
    for path in files:
        if not path.exists():
            continue
        # No names, messages, properties, stdout or attachment paths are copied.
        root = ElementTree.parse(path).getroot()
        if root.tag not in {"testsuites", "testsuite"}:
            raise ValueError("Unexpected test report format")
        for case in root.iter("testcase"):
            counts["tests"] += 1
            for tag, key in (("failure", "failures"), ("error", "errors"), ("skipped", "skipped")):
                if case.find(tag) is not None:
                    counts[key] += 1
                    break
    if not counts["tests"]:
        return "No completed test cases were reported. Check the job status.\n"
    return ("Reported tests: {tests}, Failures: {failures}, Errors: {errors}, "
            "Skipped: {skipped}\n").format(**counts)


def publish(source):
    result = summary(source)
    target = Path(os.environ["RUNNER_TEMP"]) / "test-summary.txt"
    with target.open("x", encoding="utf-8") as out:
        out.write(result)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
        out.write(result)
    print(result, end="")


if __name__ == "__main__":
    try:
        publish(Path(sys.argv[1]))
    except (OSError, ElementTree.ParseError, LookupError, ValueError):
        sys.exit("Cannot create a safe test summary. Raw diagnostics were not published.")
