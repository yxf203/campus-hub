"""Prepare only the disposable Ubuntu CI runner's browser dependency downloads.

GitHub's Ubuntu image can use mirror+file:/etc/apt/apt-mirrors.txt.
Changing only ubuntu.sources would leave its Azure mirror selection untouched.
Package signatures, trust configuration and third-party repositories stay intact.
"""

import os
from pathlib import Path
import platform
import re


OFFICIAL_MIRROR = "https://archive.ubuntu.com/ubuntu"
AZURE_MIRROR = re.compile(
    r"https?://azure\.archive\.ubuntu\.com/ubuntu(?=[/\s]|$)"
)
TIMEOUTS = '''// M3 disposable CI runner: bound stalled network/lock operations.
Acquire::Retries "2";
Acquire::http::Timeout "30";
Acquire::https::Timeout "30";
DPkg::Lock::Timeout "60";
'''


def configure(apt_root: Path) -> list[str]:
    """Return changed paths. Accept an explicit root so tests use temporary files."""
    changed = []
    mirror_list = apt_root / "apt-mirrors.txt"
    if mirror_list.is_file() and AZURE_MIRROR.search(
        mirror_list.read_text(encoding="utf-8")
    ):
        # Select the official HTTPS mirror directly, rather than keeping an
        # unreachable priority-1 mirror ahead of the existing official fallback.
        mirror_list.write_text(OFFICIAL_MIRROR + "\n", encoding="utf-8")
        changed.append(str(mirror_list))

    sources = [apt_root / "sources.list"]
    sources_dir = apt_root / "sources.list.d"
    if sources_dir.is_dir():
        sources += sorted(sources_dir.glob("*.list"))
        sources += sorted(sources_dir.glob("*.sources"))
    for source in sources:
        if not source.is_file():
            continue
        original = source.read_text(encoding="utf-8")
        updated = AZURE_MIRROR.sub(OFFICIAL_MIRROR, original)
        if updated != original:
            source.write_text(updated, encoding="utf-8")
            changed.append(str(source))

    config_dir = apt_root / "apt.conf.d"
    config_dir.mkdir(parents=True, exist_ok=True)
    config = config_dir / "80m3-ci-network-timeouts"
    if not config.is_file() or config.read_text(encoding="utf-8") != TIMEOUTS:
        config.write_text(TIMEOUTS, encoding="utf-8")
        changed.append(str(config))
    return changed


def main() -> None:
    if platform.system() != "Linux" or os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("This helper is limited to a disposable GitHub Actions Linux runner.")
    for path in configure(Path("/etc/apt")):
        print("Configured:", path)


if __name__ == "__main__":
    main()
