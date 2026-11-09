"""Re-score archived hypotheses without changing any recognition result.

Host requirements: cn2an==0.5.23 opencc-python-reimplemented==0.1.7.
This is evidence tooling, not an app-side word replacement or LLM correction.
"""
from pathlib import Path
import importlib.metadata
import json
import re
import unicodedata
import cn2an
from opencc import OpenCC

ROOT = Path(__file__).parent
CC = OpenCC('t2s')

def raw(text):
    text = re.sub(r'<\|[^|]*\|>', '', text)
    return ''.join(c for c in unicodedata.normalize('NFKC', text).lower() if c.isalnum())

def canonical(text, fields=False):
    text = CC.convert(unicodedata.normalize('NFKC', text))
    text = re.sub(r'<\|[^|]*\|>|\s+', '', text)
    if fields:
        # These idioms contain no amount. All other numbers keep their order.
        text = text.replace('一下', '').replace('一共', '')
    text = cn2an.transform(text, 'cn2an')
    if fields:
        text = re.sub(r'(\d+)块(\d)(?!\d)', r'\1.\2元', text)
        return ''.join(c for c in text.lower() if c.isalnum() or c == '.')
    return raw(text)

def distance(a, b):
    previous = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        current = [i]
        for j, y in enumerate(b, 1):
            current.append(min(previous[j]+1, current[-1]+1, previous[j-1]+(x != y)))
        previous = current
    return previous[-1]

def corpus_score(path):
    data = json.loads(path.read_text())
    result = {'file': str(path.relative_to(ROOT)), 'samples': len(data['cases'])}
    for rule in ('raw', 'canonical', 'han_and_digits_only'):
        errors = total = 0
        for case in data['cases']:
            ref, hyp = (raw(case[k]) if rule == 'raw' else canonical(case[k]) for k in ('reference', 'hypothesis'))
            if rule == 'han_and_digits_only':
                # A separate restricted measure; does not evaluate mixed English speech.
                ref, hyp = (''.join(c for c in s if '\u4e00' <= c <= '\u9fff' or c.isdigit()) for s in (ref, hyp))
            errors += distance(ref, hyp); total += len(ref)
        result[rule] = {'errors': errors, 'reference_characters': total, 'cer': errors / total}
    # Ensure the untouched primary measurement is reproducible.
    assert result['raw']['errors'] == data['summary']['errors']
    assert result['raw']['reference_characters'] == data['summary']['reference_characters']
    return result

def field_score(path):
    data = json.loads(path.read_text())
    words_ok = words_total = numbers_ok = numbers_total = extras = complete = 0
    failures = []
    for case in data['cases']:
        ref, hyp = (canonical(case[k], fields=True) for k in ('text', 'hypothesis'))
        keys = [canonical(w, fields=True) in hyp for w in case['words']]
        ref_num, hyp_num = (re.findall(r'\d+(?:\.\d+)?', s) for s in (ref, hyp))
        words_ok += sum(keys); words_total += len(keys)
        numbers_total += len(ref_num)
        numbers_ok += sum(i < len(hyp_num) and n == hyp_num[i] for i, n in enumerate(ref_num))
        extras += max(0, len(hyp_num) - len(ref_num))
        passed = all(keys) and ref_num == hyp_num
        complete += passed
        if not passed:
            failures.append({k: case[k] for k in ('case', 'voice', 'text', 'hypothesis')})
    return {'file': str(path.relative_to(ROOT)), 'kind': 'synthetic', 'not_microphone_acceptance': True,
            'keyword_fields': {'correct': words_ok, 'total': words_total},
            'numeric_fields': {'correct': numbers_ok, 'total': numbers_total, 'extra_numbers': extras},
            'complete_utterances': {'correct': complete, 'total': len(data['cases'])}, 'failures': failures}

if __name__ == '__main__':
    report = {'libraries': {n: importlib.metadata.version(n) for n in ('cn2an', 'opencc-python-reimplemented')},
              'rules': 'Primary raw CER retained. Canonical uses NFKC, t2s and numeric-format equivalence. Han/digit-only omits Latin content and is supplementary. Synthetic fields omit 一下/一共 as idioms and equate 两块五 with 2.5块; order, decimal, time, amount and negation keywords remain significant.',
              'corpora': [corpus_score(p) for folder in ('results', 'results-more', 'results-fleurs') for p in sorted((ROOT/folder).glob('*.json')) if p.name != 'summary.json'],
              'synthetic': [field_score(p) for p in sorted((ROOT/'synthetic').glob('*-results.json'))]}
    (ROOT/'rescored.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps(report, ensure_ascii=False, indent=2))
