"""Summarize original CI reports after downloading and verifying their artifact."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import shutil
import struct
import xml.etree.ElementTree as ET

def main():
    p=argparse.ArgumentParser()
    for n in ('reports','project'): p.add_argument('--'+n,type=Path,required=True)
    args=p.parse_args();out=args.project/'verification/1.0.0-rc12';out.mkdir(parents=True,exist_ok=True)
    suites=[];totals=Counter()
    for path in sorted(args.reports.glob('build/test-results/testDebugUnitTest/TEST-*.xml')):
        root=ET.parse(path).getroot()
        counts={k:int(root.attrib.get(k,0)) for k in ('tests','failures','errors','skipped')};totals.update(counts)
        cases=[{'name':c.attrib['name'],'seconds':float(c.attrib.get('time',0))} for c in root.findall('testcase')]
        suites.append({'suite':root.attrib['name'],'seconds':float(root.attrib.get('time',0)),**counts,'cases':cases,'output':root.findtext('system-out','')})
    assert totals['tests']>=273 and totals['failures']==totals['errors']==totals['skipped']==0,totals
    native=next(s for s in suites if s['suite'].endswith('OfflineSpeechNativeTest'))
    controller=next(s for s in suites if s['suite'].endswith('VoiceInputControllerTest'))
    assert native['tests']==3 and controller['tests']>=11
    lint={}
    for variant in ('debug','release'):
        path=args.reports/f'build/reports/lint-results-{variant}.xml';issues=ET.parse(path).getroot().findall('issue')
        counts=Counter(i.attrib['severity'] for i in issues)
        assert counts['Error']==counts['Fatal']==0
        lint[variant]={'counts':dict(counts),'issues':[dict(i.attrib,locations=[l.attrib for l in i.findall('location')]) for i in issues]}
    actual=(args.reports/'build/reports/dependencies/release-runtime.tsv').read_bytes()
    assert actual==(args.project/'android-app/licenses/release-runtime.tsv').read_bytes()
    assert len(actual.decode().splitlines())-1==118
    ui=[]
    for path in sorted((args.reports/'build/reports/native-ui').glob('*.png')):
        b=path.read_bytes();w,h=struct.unpack('>II',b[16:24]);ui.append({'file':path.name,'width':w,'height':h,'sha256':hashlib.sha256(b).hexdigest()})
    assert len(ui)>=48
    for n in ('39-voice-recording.png','40-voice-cancel.png','42-inline-composer.png','43-photo-panel.png','44-voice-left.png','45-voice-right.png','46-voice-return.png','47-voice-sent.png','48-transcribing-edit.png'):
        assert any(x['file']==n for x in ui),n
    schema=[]
    for local in sorted((args.project/'android-app/app/schemas').glob('**/*.json')):
        relative=local.relative_to(args.project/'android-app/app')
        remote=args.reports/relative
        assert local.read_bytes()==remote.read_bytes(),str(relative)
        schema.append({'file':str(relative),'sha256':hashlib.sha256(local.read_bytes()).hexdigest()})
    data={'tested_source':'d13c5c67007e9835544fb5b0c3fc90dd91b6f5c0','run':42644532056,
          'tests':dict(totals),'lint':lint,'suites':suites,'native_ui_screenshots':ui,'schemas':schema,
          'maven_runtime_components':118,'maven_runtime_inventory_matches':True,
          'device_acceptance':'pending; UI doubles and Linux JNI are distinct from a physical microphone and real configured LLM service'}
    (out/'automated-checks.json').write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n')
    shutil.copyfile(args.reports/'build/reports/stress/long-term.json',out/'long-term-stress.json')
    print(json.dumps({'tests':dict(totals),'lint':{v:d['counts'] for v,d in lint.items()},'screenshots':len(ui),'native_output':native['output']},ensure_ascii=False,indent=2))

if __name__=='__main__':main()
