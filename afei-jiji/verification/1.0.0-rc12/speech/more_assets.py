from pathlib import Path
import concurrent.futures,json,urllib.request
from download_assets import download,ROOT

def model(name):
    meta=json.loads((ROOT/(name+'.json')).read_text());folder='paraformer' if name=='paraformer2023' else 'sensevoice2025'
    for f in meta['files']:
        if f['path'] not in ('model.int8.onnx','tokens.txt'):continue
        download('https://huggingface.co/'+meta['repo']+'/resolve/'+meta['sha']+'/'+f['path'],'models/'+folder+'/'+f['path'],f.get('lfs',{}).get('oid'))

def fleurs():
    meta=json.loads((ROOT/'fleurs-source.json').read_text());f=meta['file']
    download('https://huggingface.co/datasets/google/fleurs/resolve/'+meta['revision']+'/'+f['path'],'fleurs-zh.parquet',f['lfs']['oid'])

with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
    jobs=[pool.submit(model,'paraformer2023'),pool.submit(model,'sensevoice2025'),pool.submit(fleurs)]
    for job in jobs:job.result()
