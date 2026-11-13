#!/usr/bin/env python3
"""Collect rc20 source, upgrade, regression, and runtime evidence."""
from pathlib import Path
import argparse
import hashlib
import json
import shutil


def collect(args):
    out = args.output
    def save(name, value):
        (out / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n')
    summary = json.loads((out / 'checks-summary.json').read_text())
    assert summary['tests'] == 404 and not any(summary[k] for k in ('failures', 'errors', 'skipped'))
    cases = json.loads((out / 'test-cases.json').read_text())
    baseline = json.loads(args.baseline.read_text())
    key = lambda case: (case['className'], case['name'])
    old_keys, new_keys = {key(case) for case in baseline}, {key(case) for case in cases}
    added = [case for case in cases if key(case) not in old_keys]
    removed = [case for case in baseline if key(case) not in new_keys]
    assert len(added) == 2 and not removed
    save('new-regression-tests.json', dict(added=added, removed=removed))
    inventory = args.reports / 'build/reports/dependencies/release-runtime.tsv'
    assert inventory.read_bytes() == (args.project / 'android-app/licenses/release-runtime.tsv').read_bytes()
    schemas = []
    for version in range(1, 13):
        name = str(version) + '.json'
        matches = list(args.reports.rglob('cn.afei.jiji.data.local.AppDatabase/' + name))
        assert len(matches) == 1, (name, matches)
        actual = matches[0].read_bytes()
        assert actual == (args.project / 'android-app/app/schemas/cn.afei.jiji.data.local.AppDatabase' / name).read_bytes(), name
        schemas.append(dict(version=version, sha256=hashlib.sha256(actual).hexdigest(), matchesSource=True))
    save('schema-checks.json', schemas)
    stress = json.loads((args.reports / 'build/reports/stress/long-term.json').read_text())
    assert stress['synthetic'] and stress['ledger_rows'] == 100000 and stress['user_messages'] == 100001
    assert all(stress[k] for k in ('exact_ledger_totals', 'duplicate_submission_saved_once', 'stale_index_removed_after_restore'))
    save('long-term-stress.json', stress)
    lines = args.log.read_text().splitlines()
    unexpected = [line for line in lines if 'Exception in thread' in line or 'AssertionError' in line]
    assert not unexpected, unexpected
    save('build-log-checks.json', dict(uncaughtErrorMarkers=unexpected, successfulBuildMarkers=sum('BUILD SUCCESSFUL' in line for line in lines), jobLogSha256=hashlib.sha256(args.log.read_bytes()).hexdigest()))
    screenshots = out / 'screenshots'
    screenshots.mkdir(exist_ok=True)
    for name in ['rc20-date-inline-393.png', 'rc20-summary-with-quota-393.png', 'rc20-summary-empty-393.png', 'rc20-navigation-start-64ms.png', 'rc20-navigation-transfer-128ms.png', 'rc20-navigation-complete-288ms.png', 'rc20-navigation-settled-608ms.png', 'rc20-ledger-quota-compact.png']:
        shutil.copyfile(args.reports / 'build/reports/native-ui' / name, screenshots / name)
    print(json.dumps(dict(tests=summary['tests'], added=len(added), removed=len(removed), schemas=len(schemas), screenshotsCopied=8)))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ['reports', 'project', 'baseline', 'output', 'log']:
        parser.add_argument('--' + name, required=True, type=Path)
    collect(parser.parse_args())
