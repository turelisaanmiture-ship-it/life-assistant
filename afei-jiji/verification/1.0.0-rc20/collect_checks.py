#!/usr/bin/env python3
"""Collect actual Gradle evidence; reject failures and incomplete release evidence."""
from pathlib import Path
import argparse, hashlib, json, xml.etree.ElementTree as ET


def collect(root: Path, output: Path):
    output.mkdir(parents=True, exist_ok=True)
    def save(name, value):
        (output / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n')
    cases, totals = [], dict(tests=0, failures=0, errors=0, skipped=0)
    xml_files = sorted(root.glob('test-results/testDebugUnitTest/TEST-*.xml'))
    assert xml_files, 'No JUnit reports'
    for path in xml_files:
        suite = ET.parse(path).getroot()
        for key in totals:
            totals[key] += int(suite.attrib.get(key, 0))
        for case in suite.findall('testcase'):
            errors = case.findall('failure') + case.findall('error')
            cases.append(dict(className=case.attrib.get('classname', suite.attrib.get('name')), name=case.attrib['name'],
                seconds=float(case.attrib.get('time', 0)), status='failed' if errors else 'skipped' if case.find('skipped') is not None else 'passed',
                messages=[item.attrib.get('message', '')[:1200] for item in errors]))
    save('test-cases.json', cases)
    save('checks-summary.json', dict(**totals, suites=len(xml_files), caseCount=len(cases)))
    assert not any(totals[k] for k in ('failures', 'errors', 'skipped')), totals
    assert totals['tests'] == len(cases), 'JUnit suite/case counts disagree'
    lint = []
    for variant in ['debug', 'release']:
        matches = list(root.glob('reports/lint-results-' + variant + '.xml'))
        assert len(matches) == 1, 'Missing lint report: ' + variant
        issues = [dict(id=item.attrib['id'], severity=item.attrib['severity'], message=item.attrib.get('message', ''))
            for item in ET.parse(matches[0]).getroot().findall('issue')]
        lint.append(dict(variant=variant, errors=sum(i['severity'] in ('Error', 'Fatal') for i in issues),
            warnings=sum(i['severity'] == 'Warning' for i in issues), issues=issues))
    save('lint-summary.json', lint)
    assert not any(v['errors'] for v in lint), lint
    images = []
    for path in sorted(root.glob('reports/native-ui/*.png')):
        images.append(dict(file=path.name, bytes=path.stat().st_size, sha256=hashlib.sha256(path.read_bytes()).hexdigest()))
    save('native-ui-images.json', images)
    required = {'59-quota-category-limits.png', '60-quota-stable-receipt.png', '61-quota-historical-values.png', 'rc19-date-432-font2.png', 'rc19-choice-432-font2.png', 'rc19-editor-short-font1_5.png', 'rc19-navigation-393.png', 'rc19-navigation-432-font2.png', 'rc19-long-content-320-font2.png', 'rc19-chat-short-320-font2.png', 'rc20-date-inline-393.png', 'rc20-summary-with-quota-393.png', 'rc20-summary-empty-393.png', 'rc20-navigation-start-64ms.png', 'rc20-navigation-transfer-128ms.png', 'rc20-navigation-complete-288ms.png', 'rc20-navigation-settled-608ms.png', 'rc20-ledger-quota-compact.png'}
    assert required <= {i['file'] for i in images}, 'Missing new UI evidence'
    inventory = root / 'reports/dependencies/release-runtime.tsv'
    assert inventory.is_file()
    rows = inventory.read_text().splitlines()
    assert rows[0] == 'group\tartifact\tversion\tfile\tsha256'
    save('dependency-summary.json', dict(components=len(rows)-1, sha256=hashlib.sha256(inventory.read_bytes()).hexdigest()))
    (output / 'release-runtime.tsv').write_bytes(inventory.read_bytes())
    summary = dict(**totals, nativeImages=len(images), dependencies=len(rows)-1,
        lint=[dict(variant=v['variant'], errors=v['errors'], warnings=v['warnings']) for v in lint])
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    collect(args.root, args.output)

