#!/usr/bin/env python3
"""Keep bounded, synthetic test evidence available when Actions artifact storage is full."""
from pathlib import Path
import base64
import hashlib
import io
import json
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / 'android-app/app'


def main():
    files = sorted((APP / 'build/test-results/testDebugUnitTest').glob('TEST-*.xml'))
    summary = {'suites': len(files), 'tests': 0, 'failures': 0, 'errors': 0, 'skipped': 0, 'failed': []}
    for file in files:
        suite = ET.parse(file).getroot()
        for key in ['tests', 'failures', 'errors', 'skipped']:
            summary[key] += int(suite.get(key, '0'))
        for case in suite.findall('testcase'):
            for failure in list(case.findall('failure')) + list(case.findall('error')):
                summary['failed'].append({'class': case.get('classname'), 'name': case.get('name'), 'message': failure.get('message', '')[:1200]})
    selected = files + sorted((APP / 'schemas').glob('*/13.json'))
    for name in ['lint-results-debug.xml', 'lint-results-release.xml', 'dependencies/release-runtime.tsv']:
        file = APP / 'build/reports' / name
        if file.is_file():
            selected.append(file)
    for file in sorted((APP / 'build/reports/native-ui').glob('*.png')):
        if file.name.startswith(('rc21-', 'rc20-summary', 'rc19-overflow')):
            selected.append(file)
    bundle = io.BytesIO()
    with zipfile.ZipFile(bundle, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as output:
        output.writestr('checks-summary.json', json.dumps(summary, ensure_ascii=False, indent=2))
        total = 0
        for file in selected:
            size = file.stat().st_size
            if size > 2 * 1024 * 1024 or total + size > 8 * 1024 * 1024:
                continue
            output.write(file, file.relative_to(ROOT))
            total += size
    raw = bundle.getvalue()
    print('AFEI_CHECKS_SUMMARY ' + json.dumps(summary, ensure_ascii=False))
    if len(raw) > 3 * 1024 * 1024:
        raise RuntimeError('Verification capsule exceeded its bounded log budget')
    encoded = base64.b64encode(raw).decode('ascii')
    print('AFEI_CAPSULE_SHA256 ' + hashlib.sha256(raw).hexdigest())
    for offset in range(0, len(encoded), 12000):
        print('AFEI_CAPSULE_DATA ' + encoded[offset:offset + 12000])
    print('AFEI_CAPSULE_END')


if __name__ == '__main__':
    main()
