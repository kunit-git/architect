#!/usr/bin/env python3
"""JDK-only runtime smoke in a separate, read-only artifact directory."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

jar = Path(sys.argv[1] if len(sys.argv) > 1 else 'architect-cli/target/architect.jar').resolve()
with zipfile.ZipFile(jar) as archive:
    names = archive.namelist()
    assert 'META-INF/architect/licenses/INDEX.txt' in names
    assert not any(n.startswith('org/junit/') or n.endswith(('.dll', '.dylib', '.so')) for n in names)
with tempfile.TemporaryDirectory(prefix='architect-smoke-') as directory:
    work = Path(directory)
    readonly = work / ('read only' if os.name == 'nt' else 'read only 日本語')
    readonly.mkdir()
    copy = readonly / 'architect.jar'
    shutil.copyfile(jar, copy)
    copy.chmod(0o444)
    readonly.chmod(0o555)
    env = os.environ.copy()
    env.pop('CLASSPATH', None)
    env['MAVEN_USER_HOME'] = str(work / 'empty-maven-cache')
    try:
        for option in ('--help', '--version'):
            result = subprocess.run(['java', '-Djava.awt.headless=true', '-jar', str(copy), option], cwd=work,
                                    env=env, text=True, capture_output=True, timeout=20, check=True)
            print(result.stdout.strip())
        assert list(readonly.iterdir()) == [copy]
        assert copy.read_bytes() == jar.read_bytes()
    finally:
        readonly.chmod(0o755)
        copy.chmod(0o644)
checksum = hashlib.sha256(jar.read_bytes()).hexdigest()
jar.with_suffix('.jar.sha256').write_text(f'{checksum}  architect.jar\n')
print('Packaged runtime smoke passed:', checksum)
