#!/usr/bin/env python3
"""Build packaged notices from the release runtime inventory and official POMs."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import csv
from functools import lru_cache
import json
from pathlib import Path
import shutil
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / 'artifacts/license-poms'


@lru_cache(maxsize=None)
def metadata(group, artifact, version, depth=0):
    if depth > 8 or any(not value or '/' in value or '..' in value for value in (group, artifact, version)):
        raise ValueError('Invalid POM coordinates')
    relative = group.replace('.', '/') + '/' + artifact + '/' + version + '/' + artifact + '-' + version + '.pom'
    repositories = ['https://dl.google.com/dl/android/maven2/'] if group.startswith('androidx.') else ['https://repo.maven.apache.org/maven2/']
    local = CACHE / relative
    source = repositories[0] + relative
    if not local.exists():
        with urllib.request.urlopen(source, timeout=45) as response:
            content = response.read()
        local.parent.mkdir(parents=True, exist_ok=True)
        local.write_bytes(content)
    pom = ET.fromstring(local.read_bytes())
    for node in pom.iter():
        node.tag = node.tag.rsplit('}', 1)[-1]
    licenses = [{'name': node.findtext('name', '').strip(), 'url': node.findtext('url', '').strip()} for node in pom.findall('licenses/license')]
    if not licenses:
        parent = pom.find('parent')
        if parent is not None:
            licenses = metadata(parent.findtext('groupId'), parent.findtext('artifactId'), parent.findtext('version'), depth + 1)['licenses']
    if not licenses:
        raise ValueError('No declared license: ' + source)
    return {'pom': source, 'name': pom.findtext('name', artifact), 'licenses': licenses,
            'developers': [node.findtext('name', '') for node in pom.findall('developers/developer')]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('inventory', type=Path)
    args = parser.parse_args()
    rows = list(csv.DictReader(args.inventory.open(), delimiter='\t'))
    def inspect(row):
        return dict(row, **metadata(row['group'], row['artifact'], row['version']))
    with ThreadPoolExecutor(max_workers=8) as executor:
        components = sorted(executor.map(inspect, rows), key=lambda row: (row['group'], row['artifact'], row['version']))
    licenses_dir = ROOT / 'android-app/licenses'
    licenses_dir.mkdir(exist_ok=True)
    (licenses_dir / 'runtime-dependencies.json').write_text(json.dumps(components, ensure_ascii=False, indent=2) + '\n')
    if args.inventory.resolve() != (licenses_dir / 'release-runtime.tsv').resolve():
        shutil.copyfile(args.inventory, licenses_dir / 'release-runtime.tsv')
    unsupported = [row for row in components if any('apache.org/licenses/LICENSE-2.0' not in license['url'] and not ('apache' in license['name'].lower() and '2.0' in license['name']) and license['name'] != 'BSD-3-Clause' for license in row['licenses'])]
    if unsupported:
        raise SystemExit('Additional full license text required: ' + json.dumps([(r['group'] + ':' + r['artifact'], r['licenses']) for r in unsupported], ensure_ascii=False))
    lines = ['啊飞记记 · 开源许可', '', '下列组件来自本版Release实际解析的运行依赖，不包含开发测试工具。', '工程骨架参考 Android Architecture Templates，固定提交 5467a8dcca30a81b4e31fda5863dd6c65836de0d，Apache-2.0。', '各组件的原作者保留其版权；本应用未复制调研中其他成品APP的业务代码。', '']
    for row in components:
        lines += ['component: ' + ':'.join(row[key] for key in ('group', 'artifact', 'version')),
                  row['name'], 'POM: ' + row['pom']]
        lines += [license['name'] + ' — ' + license['url'] for license in row['licenses']]
        lines += ['']
    lines += ['SQLite bundled native engine: SQLite is in the public domain.', 'https://www.sqlite.org/copyright.html', '', 'AndroidX DataStore shaded Protocol Buffers: BSD-3-Clause', 'Full license copied unchanged from the published 1.3.0 JAR META-INF/androidx/datastore/datastore-preferences-external-protobuf/LICENSE.txt', (licenses_dir / 'datastore-protobuf-BSD-3-Clause.txt').read_text(), '', 'Apache License 2.0 — full license text', (licenses_dir / 'architecture-templates-APACHE-2.0.txt').read_text()]
    target = ROOT / 'android-app/app/src/main/assets/open-source-notices.txt'
    target.parent.mkdir(exist_ok=True)
    target.write_text('\n'.join(lines) + '\n' + (licenses_dir / 'speech-notices.txt').read_text() + '\n' + (licenses_dir / 'ui-notices.txt').read_text())
    print(json.dumps({'components': len(components), 'asset': str(target)}))


if __name__ == '__main__':
    main()
