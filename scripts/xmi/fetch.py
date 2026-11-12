#!/usr/bin/env python3
"""Fetch (or --check) the pinned, test-only independent XMI consumer libraries."""

import argparse
import hashlib
import json
from pathlib import Path
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
CACHE = ROOT / "target" / "xmi-consumer"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="verify offline; never download")
    args = parser.parse_args()
    manifest = json.loads((Path(__file__).with_name("artifacts.json")).read_text())
    CACHE.mkdir(parents=True, exist_ok=True)
    for artifact in manifest["artifacts"]:
        path = CACHE / artifact["file"]

        def matches(data):
            return (len(data) == artifact["size"]
                    and hashlib.sha256(data).hexdigest() == artifact["sha256"])

        if path.is_file() and matches(path.read_bytes()):
            continue
        if args.check:
            raise SystemExit(f"Missing or changed {path}; run python scripts/xmi/fetch.py")
        with urllib.request.urlopen(artifact["url"], timeout=60) as response:
            data = response.read()
        if not matches(data):
            raise SystemExit(f"Checksum mismatch: {artifact['url']}")
        temporary = path.with_suffix(".tmp")
        temporary.write_bytes(data)
        temporary.replace(path)
        print(f"fetched {path.name}")
    print(f"Verified {manifest['consumer']} ({len(manifest['artifacts'])} libraries)")


if __name__ == "__main__":
    main()
