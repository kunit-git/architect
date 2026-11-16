#!/usr/bin/env python3
"""Fetch the SysML v2 Pilot Implementation, the development-only oracle (ADR 0018 §8, phase 8).

    python3 -I scripts/pilot.py fetch [--dir target/pilot]

Downloads the pinned release archive into a new folder, checks its size and SHA-256 and that of
the kernel JAR inside it, and extracts only that JAR and the standard library folder
(``sysml.library``), refusing any entry whose path would leave the folder. The library is passed
to the Pilot as an absolute path ending in a slash: a relative one fails on the spaces in its
folder names. A folder that already
holds the verified JAR is left as it is. Nothing here is shipped: the oracle runs in its own JVM,
from ``PilotOracleTest``, and is never on Architect's class path.
"""

import argparse
import hashlib
import io
import pathlib
import sys
import urllib.request
import zipfile

RELEASE = "2026-04"
URL = (
    "https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation/releases/download/"
    f"{RELEASE}/jupyter-sysml-kernel-0.59.0.zip"
)
ZIP_SIZE = 123_399_583
ZIP_SHA256 = "1ef7e89abebbc008c5c2707f8b2f34630b3ab971de7b38f6d0240da6f461a828"
JAR = "sysml/jupyter-sysml-kernel-0.59.0-all.jar"
JAR_SIZE = 130_217_151
JAR_SHA256 = "7d6f1f2d555ddde2538a2b4f726709ba261567aa6c7eb172ad7db762d01efbaf"
LIBRARY = "sysml/sysml.library/"
MAX_LIBRARY_ENTRY = 16 << 20


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def verified_jar(folder):
    jar = folder / "jupyter-sysml-kernel-0.59.0-all.jar"
    return jar.exists() and jar.stat().st_size == JAR_SIZE and sha256(jar.read_bytes()) == JAR_SHA256


def fetch(folder):
    folder = folder.resolve()
    if verified_jar(folder) and (folder / "sysml.library").is_dir():
        print(f"ok {folder} (already fetched)")
        return 0
    folder.mkdir(parents=True, exist_ok=True)
    print(f"downloading {URL}")
    request = urllib.request.Request(URL, headers={"User-Agent": "architect-oracle-fetch"})
    with urllib.request.urlopen(request, timeout=600) as response:
        data = response.read(ZIP_SIZE + 1)
    if len(data) != ZIP_SIZE or sha256(data) != ZIP_SHA256:
        print(f"MISMATCH archive: {len(data)} bytes, sha256 {sha256(data)}", file=sys.stderr)
        return 1
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        jar = archive.read(JAR)
        if len(jar) != JAR_SIZE or sha256(jar) != JAR_SHA256:
            print(f"MISMATCH {JAR}: {len(jar)} bytes, sha256 {sha256(jar)}", file=sys.stderr)
            return 1
        for info in archive.infolist():
            if not info.filename.startswith(LIBRARY) or info.is_dir():
                continue
            relative = pathlib.PurePosixPath(info.filename[len("sysml/"):])
            if relative.is_absolute() or ".." in relative.parts:
                print(f"REFUSED {info.filename}: leaves the folder", file=sys.stderr)
                return 1
            if info.file_size > MAX_LIBRARY_ENTRY:
                print(f"REFUSED {info.filename}: {info.file_size} bytes", file=sys.stderr)
                return 1
            target = folder.joinpath(*relative.parts)
            if folder not in target.resolve().parents:
                print(f"REFUSED {info.filename}: leaves the folder", file=sys.stderr)
                return 1
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(info))
        (folder / "jupyter-sysml-kernel-0.59.0-all.jar").write_bytes(jar)
        (folder / "LICENSE").write_bytes(archive.read("LICENSE"))
    print(f"ok {folder}")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=["fetch"])
    parser.add_argument("--dir", default="target/pilot", type=pathlib.Path)
    args = parser.parse_args()
    return fetch(args.dir)


if __name__ == "__main__":
    sys.exit(main())
