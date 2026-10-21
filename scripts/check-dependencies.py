#!/usr/bin/env python3
"""Fail on runtime dependency drift or missing committed notices."""
import hashlib
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
expected = json.loads((root / 'docs/runtime-dependencies.json').read_text(encoding='utf-8'))
folder = root / 'architect-cli/target/dependency'
actual = {p.name: p for p in folder.glob('*.jar') if not p.name.startswith('architect-')}
assert actual, 'First run Maven dependency:copy-dependencies -DincludeScope=runtime'
assert set(actual) == {item['notice'].removesuffix('.txt') + '.jar' for item in expected}, 'Runtime dependency list changed'
for item in expected:
    artifact = actual[item['notice'].removesuffix('.txt') + '.jar']
    assert hashlib.sha256(artifact.read_bytes()).hexdigest() == item['sha256'], f'Artifact changed: {artifact.name}'
    notice = root / 'architect-cli/src/main/resources/META-INF/architect/licenses' / item['notice']
    assert item['coordinate'] in notice.read_text(encoding='utf-8'), f'Missing notice: {artifact.name}'
print(f'{len(expected)} runtime dependencies match reviewed hashes and notices')
