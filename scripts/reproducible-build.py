#!/usr/bin/env python3
"""Compare two clean package builds with the pinned toolchain."""
import hashlib
import os
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
wrapper = str(root / ('mvnw.cmd' if os.name == 'nt' else 'mvnw'))
jar = root / 'architect-cli/target/architect.jar'
digests = []
for _ in range(2):
    subprocess.run([wrapper, '-B', 'clean', 'package', '-DskipTests'], cwd=root, check=True)
    digests.append(hashlib.sha256(jar.read_bytes()).hexdigest())
subprocess.run([wrapper, '-B', 'package', '-DskipTests'], cwd=root, check=True)
digests.append(hashlib.sha256(jar.read_bytes()).hexdigest())
if len(set(digests)) != 1:
    raise SystemExit(f'Non-reproducible artifact: {digests}')
(jar.parent / 'architect.jar.sha256').write_text(f'{digests[0]}  architect.jar\n')
print('Two clean builds and an incremental build are byte-identical:', digests[0])
