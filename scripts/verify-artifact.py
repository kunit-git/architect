#!/usr/bin/env python3
"""JDK-only runtime smoke in a separate, read-only artifact directory.

The JAR runs with an empty home directory, no Maven cache, no CLASSPATH and every HTTP(S) request
sent to an unreachable proxy, so a hidden download or development-tool dependency fails the run.
Besides --help/--version it creates, validates and checks a model in a path with spaces and
Unicode, and validates, checks and exports the shipped sample project (also as XMI, imported into
the new model).
"""
import hashlib
import json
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
    root = Path(__file__).resolve().parents[1]
    libraries = 'third-party/sysml-model-libraries/'
    for notice in ('LICENSE', libraries + 'COPYING', libraries + 'COPYING.LESSER', libraries + 'README.md'):
        assert archive.read('META-INF/architect/' + notice) == (root / notice).read_bytes(), notice
    manifest = json.loads((root / 'docs/standards/artifacts.json').read_text(encoding='utf-8'))
    for item in manifest['artifacts']:
        if item['path'].endswith('.kpar'):
            source = archive.read('META-INF/architect/' + libraries + item['path'])
            assert hashlib.sha256(source).hexdigest() == item['sha256'], item['path']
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
    env.pop('JAVA_TOOL_OPTIONS', None)
    home = work / 'empty home'
    home.mkdir()
    env['HOME'] = str(home)
    env['USERPROFILE'] = str(home)
    env['MAVEN_USER_HOME'] = str(work / 'empty-maven-cache')
    offline = ['-Djava.awt.headless=true', f'-Duser.home={home}',
               '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9']

    def architect(*args):
        result = subprocess.run(['java', *offline, '-jar', str(copy), *args], cwd=work,
                                env=env, text=True, capture_output=True, timeout=60)
        assert result.returncode == 0, (args, result.stdout, result.stderr)
        return result.stdout.strip()

    try:
        for option in ('--help', '--version'):
            print(architect(option))
        model = work / ('pilot model' if os.name == 'nt' else 'pilot model ✓')
        architect('init', str(model), '--name', 'Pilot')
        architect('validate', str(model))
        architect('check', str(model))
        sample = Path(__file__).resolve().parent.parent / 'samples' / 'shop'
        if sample.is_dir():
            shop = work / 'shop sample'
            shutil.copytree(sample, shop)
            architect('validate', str(shop))
            architect('check', str(shop))
            svg = work / 'structure.svg'
            architect('export', str(shop), '--diagram', 'Shop internal structure', '--output', str(svg))
            assert '«delegate»' in svg.read_text(encoding='utf-8')
            xmi = work / 'shop.xmi'
            architect('export-xmi', str(shop), '--output', str(xmi))
            assert 'xmlns:uml="http://www.omg.org/spec/UML/20161101"' in xmi.read_text(encoding='utf-8')
            assert 'Dry run' in architect('import-xmi', str(model), str(xmi), '--dry-run')
            assert 'Created ' in architect('import-xmi', str(model), str(xmi))
            architect('validate', str(model))
            assert 'Created 0, updated 0' in architect('import-xmi', str(model), str(xmi))
        assert list(readonly.iterdir()) == [copy]
        assert copy.read_bytes() == jar.read_bytes()
    finally:
        readonly.chmod(0o755)
        copy.chmod(0o644)
checksum = hashlib.sha256(jar.read_bytes()).hexdigest()
jar.with_suffix('.jar.sha256').write_text(f'{checksum}  architect.jar\n')
print('Packaged runtime smoke passed:', checksum)
