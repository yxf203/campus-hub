import tempfile
from pathlib import Path
import unittest

from prepare_ci_apt import configure, OFFICIAL_MIRROR, TIMEOUTS


class PrepareCiAptTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        (self.root / "sources.list.d").mkdir()

    def test_github_mirror_file_is_replaced_without_changing_signatures(self):
        mirrors = self.root / "apt-mirrors.txt"
        mirrors.write_text(
            "http://azure.archive.ubuntu.com/ubuntu priority:1\n"
            "https://archive.ubuntu.com/ubuntu priority:2\n",
            encoding="utf-8",
        )
        source = self.root / "sources.list.d/ubuntu.sources"
        original = (
            "Types: deb\nURIs: mirror+file:/etc/apt/apt-mirrors.txt\n"
            "Suites: noble noble-updates noble-backports noble-security\n"
            "Components: main universe restricted multiverse\n"
            "Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg\n"
        )
        source.write_text(original, encoding="utf-8")
        configure(self.root)
        self.assertEqual(mirrors.read_text(encoding="utf-8"), OFFICIAL_MIRROR + "\n")
        self.assertEqual(source.read_text(encoding="utf-8"), original)

    def test_direct_legacy_and_deb822_sources_keep_third_party_repositories(self):
        legacy = self.root / "sources.list"
        legacy.write_text(
            "deb http://azure.archive.ubuntu.com/ubuntu/ noble main\n",
            encoding="utf-8",
        )
        modern = self.root / "sources.list.d/ubuntu.sources"
        modern.write_text(
            "URIs: https://azure.archive.ubuntu.com/ubuntu\nSuites: noble\n",
            encoding="utf-8",
        )
        vendor = self.root / "sources.list.d/microsoft.list"
        original = "deb [signed-by=/usr/share/keyrings/microsoft.gpg] https://packages.microsoft.com/ubuntu/24.04/prod noble main\n"
        vendor.write_text(original, encoding="utf-8")
        configure(self.root)
        self.assertEqual(legacy.read_text(encoding="utf-8"), "deb " + OFFICIAL_MIRROR + "/ noble main\n")
        self.assertEqual(modern.read_text(encoding="utf-8"), "URIs: " + OFFICIAL_MIRROR + "\nSuites: noble\n")
        self.assertEqual(vendor.read_text(encoding="utf-8"), original)

    def test_timeout_configuration_is_bounded_and_reruns_are_idempotent(self):
        configure(self.root)
        config = self.root / "apt.conf.d/80m3-ci-network-timeouts"
        self.assertEqual(config.read_text(encoding="utf-8"), TIMEOUTS)
        self.assertEqual(configure(self.root), [])
        self.assertNotIn("AllowUnauthenticated", TIMEOUTS)
        self.assertNotIn("Verify-Peer", TIMEOUTS)


if __name__ == "__main__":
    unittest.main()
