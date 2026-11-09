#!/usr/bin/env python3
"""Compare real, pinned Chinese telephone recordings with the actual native ASR engines.

Host-only dependencies: sherpa-onnx==2.0.1, soundfile==0.13.1, pyarrow==21.0.0.
Dataset audio and benchmark-only models are kept outside Android assets.
"""
from pathlib import Path
import argparse
import hashlib
import io
import json
import random
import re
import time
import unicodedata

DATA_SHA = 'cea0246e1a54afe5a3ab9d9542baa53c7cb45fc8f4e28e7872ebafefb25ba99d'
DATA_REV = '40ce77cb32a384e4d50a568e1ec39ac804019d33'
SENSE_FILES = {
    'model.int8.onnx': 'c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51',
    'tokens.txt': 'f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc',
}
OLD_FILES = {
    'tokens.txt': '8b294db9045d6e5f94647f4c1eec1af4da143a75053c399611444b378ff966ac',
    'encoder-epoch-99-avg-1.int8.onnx': '1c556ea57cec304e55ec4b72e52c1cc098bb01476ed7d90f3de939fe126487b1',
    'decoder-epoch-99-avg-1.int8.onnx': '22f123bb8cba9b38974b3df18a3f45e7081f4985ebb2e075d9f21f618c468bbf',
    'joiner-epoch-99-avg-1.int8.onnx': 'a7cf9d82757bdcf786059454495a9ca95e4bd7347f72473fc08d794475c36169',
}
EXTRA_FILES = {
    'sensevoice2025': {'model.int8.onnx': '12ca1a2ae7ecf3e0019ef2822307ee0b5cadc9196569e379b4c4026f8205276d', 'tokens.txt': SENSE_FILES['tokens.txt']},
    'paraformer': {'model.int8.onnx': 'f36a0433bcf096bd6d6f11b80a3ac8bed110bdca632fe0d731df8d1a84475945', 'tokens.txt': '59aba8873a2ed1e122c25fee421e25f283b63290efbde85c1f01a853d83cb6e6'},
}
CORPORA = {
    'minds': {'dataset': 'PolyAI/minds14', 'revision': DATA_REV, 'sha256': DATA_SHA, 'file': 'minds-zh.parquet', 'source_rate': 8000},
    'fleurs': {'dataset': 'google/fleurs', 'revision': '168de341b3db6859a9bac1c50a2ef5e3b47647e0', 'sha256': '87c0aebbe183f3a36ac87b5c3421b6ab57036824744ff695029a3f858e7622fd', 'file': 'fleurs-zh.parquet', 'source_rate': 16000},
}

def sha(path):
    with path.open('rb') as source: return hashlib.file_digest(source, 'sha256').hexdigest()

def normalized(text):
    text = re.sub(r'<\|[^|]*\|>', '', text)
    return ''.join(c for c in unicodedata.normalize('NFKC', text).lower() if c.isalnum())

def distance(reference, hypothesis):
    previous = list(range(len(hypothesis) + 1))
    for row, a in enumerate(reference, 1):
        current = [row]
        for column, b in enumerate(hypothesis, 1):
            current.append(min(previous[column] + 1, current[-1] + 1, previous[column - 1] + (a != b)))
        previous = current
    return previous[-1]

def evaluate(cache, output, count, dataset, models):
    import importlib.metadata
    import numpy as np
    import pyarrow.parquet as pq
    import sherpa_onnx
    import soundfile as sf
    assert importlib.metadata.version('sherpa-onnx') == '2.0.1'
    corpus = CORPORA[dataset]
    assert sha(cache / corpus['file']) == corpus['sha256']
    checks = {'sensevoice': SENSE_FILES, 'zipformer': OLD_FILES, **EXTRA_FILES}
    for folder in models:
        files = checks[folder]
        for name, checksum in files.items(): assert sha(cache / 'models' / folder / name) == checksum, name
    table = pq.read_table(cache / corpus['file'])
    indices = list(range(table.num_rows)); random.Random(20261109).shuffle(indices)
    indices = indices[:count + 30]
    source = table.take(indices).to_pylist(); del table
    cases = []
    for index, row in zip(indices, source):
        samples, rate = sf.read(io.BytesIO(row['audio']['bytes']), dtype='float32')
        if samples.ndim > 1: samples = samples.mean(axis=1)
        if not .4 <= len(samples) / rate <= 60: continue
        if rate != 16000:
            samples = np.interp(np.arange(round(len(samples) * 16000 / rate)) * rate / 16000, np.arange(len(samples)), samples).astype('float32')
        cases.append({'index': index, 'path': row['path'], 'reference': row['transcription'], 'samples': samples,
                      'audio_sha256': hashlib.sha256(row['audio']['bytes']).hexdigest(), 'original_sample_rate': rate})
        if len(cases) == count: break
    assert len(cases) == count
    output.mkdir(parents=True, exist_ok=True)
    reports = {}
    for name in models:
        root = cache / 'models' / name
        started = time.monotonic()
        if name.startswith('sensevoice'):
            model = sherpa_onnx.OfflineRecognizer.from_sense_voice(model=str(root/'model.int8.onnx'), tokens=str(root/'tokens.txt'), num_threads=2, language='zh', use_itn=True, provider='cpu')
        elif name == 'paraformer':
            model = sherpa_onnx.OfflineRecognizer.from_paraformer(paraformer=str(root/'model.int8.onnx'), tokens=str(root/'tokens.txt'), num_threads=2, provider='cpu')
        else:
            model = sherpa_onnx.OnlineRecognizer.from_transducer(tokens=str(root/'tokens.txt'), encoder=str(root/'encoder-epoch-99-avg-1.int8.onnx'), decoder=str(root/'decoder-epoch-99-avg-1.int8.onnx'), joiner=str(root/'joiner-epoch-99-avg-1.int8.onnx'), num_threads=2, enable_endpoint_detection=False, provider='cpu')
        load_seconds = time.monotonic() - started
        results = []
        for number, case in enumerate(cases, 1):
            stream = model.create_stream(); samples = case['samples']; began = time.monotonic()
            if name != 'zipformer':
                stream.accept_waveform(16000, samples); model.decode_stream(stream)
                text = stream.result.text
            else:
                for offset in range(0, len(samples), 1600):
                    stream.accept_waveform(16000, samples[offset:offset+1600])
                    while model.is_ready(stream): model.decode_stream(stream)
                stream.accept_waveform(16000, np.zeros(12800, dtype='float32')); stream.input_finished()
                while model.is_ready(stream): model.decode_stream(stream)
                text = model.get_result(stream)
            result = {k: v for k, v in case.items() if k != 'samples'}
            result.update(hypothesis=text, seconds=len(samples)/16000, inference_seconds=time.monotonic()-began,
                          edit_distance=distance(normalized(case['reference']), normalized(text)), reference_characters=len(normalized(case['reference'])))
            results.append(result)
            if number % 20 == 0: print(name, number, '/', len(cases), flush=True)
        errors = sum(r['edit_distance'] for r in results); characters = sum(r['reference_characters'] for r in results)
        timing = sorted(r['inference_seconds'] for r in results)
        summary = {'samples': len(results), 'errors': errors, 'reference_characters': characters, 'cer': errors/characters,
                   'exact_sentences': sum(r['edit_distance'] == 0 for r in results), 'load_seconds': load_seconds,
                   'total_inference_seconds': sum(timing), 'inference_p95_seconds': timing[max(0, int(len(timing)*.95)-1)]}
        reports[name] = summary
        (output/(name+'.json')).write_text(json.dumps({'summary': summary, 'cases': results}, ensure_ascii=False, indent=2)+'\n')
        print(json.dumps({name: summary}, ensure_ascii=False), flush=True)
        del stream, model
    report = {'dataset': corpus['dataset'], 'revision': corpus['revision'], 'parquet_sha256': corpus['sha256'], 'license': 'CC-BY-4.0',
              'source': 'https://huggingface.co/datasets/'+corpus['dataset'], 'seed': 20261109,
              'engine': 'sherpa-onnx:2.0.1', 'threads': 2, 'provider': 'cpu', 'reports': reports,
              'relative_cer_reduction': {name: 1-result['cer']/reports['zipformer']['cer'] for name, result in reports.items() if name != 'zipformer'} if 'zipformer' in reports else {},
              'normalization': 'NFKC, lowercase, punctuation/whitespace removed; no semantic or numeric correction',
              'limits': ['Public speech at '+str(corpus['source_rate'])+' Hz; all models receive the same 16 kHz samples. Not microphone acceptance.',
                         'Dataset does not identify speakers per file; no verified per-speaker accuracy claim.',
                         'CER is measured against supplied labels; amounts/meal names and actual user audio need separate evaluation.',
                         'Desktop inference includes complete-file compute, not phone release-to-result latency.']}
    (output/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n')

if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--cache',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--count',type=int,default=120)
    parser.add_argument('--dataset',choices=CORPORA,default='minds')
    parser.add_argument('--models',default='zipformer,sensevoice')
    args=parser.parse_args();evaluate(args.cache,args.output,args.count,args.dataset,args.models.split(','))
