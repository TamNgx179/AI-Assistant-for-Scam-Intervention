"""Builds models/blocklist.npy from the Phishing.Database active-domain feed (MIT licence).

    python scripts/update_blocklist.py [--source URL_OR_FILE]

Run it on a schedule (daily is enough) and restart or reload the service; it is never called on a
request path. The feed is global, not Vietnam-specific: it catches known bad hosts, not new ones.
"""
from __future__ import annotations

import argparse
import sys
import urllib.request
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ai_service.urls import digest  # noqa: E402

DEFAULT = "https://raw.githubusercontent.com/mitchellkrogza/Phishing.Database/master/phishing-domains-ACTIVE.txt"
OUT = Path(__file__).resolve().parents[1] / "models" / "blocklist.npy"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", default=DEFAULT)
    source = parser.parse_args().source
    if Path(source).exists():
        text = Path(source).read_text(encoding="utf-8", errors="ignore")
    else:
        with urllib.request.urlopen(source, timeout=60) as response:
            text = response.read().decode("utf-8", errors="ignore")
    hosts = {line.strip().lower() for line in text.splitlines() if line.strip() and not line.startswith("#") and "." in line}
    hashes = np.unique(np.array([digest(h) for h in hosts], dtype=np.uint64))
    OUT.parent.mkdir(exist_ok=True)
    np.save(OUT, hashes)
    print(f"{len(hosts)} hosts -> {OUT} ({OUT.stat().st_size / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()