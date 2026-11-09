from pathlib import Path
import concurrent.futures, hashlib, json, tarfile, urllib.request, time

ROOT = Path(__file__).parent
SV = 'https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/'

def download(url, relative, checksum=None):
    path = ROOT / relative; path.parent.mkdir(parents=True, exist_ok=True)
    def digest(p):
        with p.open('rb') as f: return hashlib.file_digest(f, 'sha256').hexdigest()
    if path.is_file() and (checksum is None or digest(path) == checksum): return path
    for attempt in range(3):
        try:
            print('Downloading', relative, flush=True)
            with urllib.request.urlopen(url, timeout=60) as source, path.with_suffix('.partial').open('wb') as target:
                while chunk := source.read(1024 * 1024): target.write(chunk)
            partial = path.with_suffix('.partial')
            actual = digest(partial)
            if checksum: assert actual == checksum, (relative, actual)
            partial.replace(path)
            print(json.dumps({'file': relative, 'bytes': path.stat().st_size, 'sha256': actual}), flush=True)
            return path
        except Exception as e:
            print('Attempt', attempt + 1, relative, type(e).__name__, str(e)[:120], flush=True)
            if attempt == 2: raise
            time.sleep(2)

def old_model():
    archive = download('https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23.tar.bz2', 'zipformer.tar.bz2', '2cbd71b640d9c37d3784f29367333a4577b0398b62e9deeed418170b081cba8b')
    folder = ROOT / 'models/zipformer'; folder.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive) as source:
        for n in ('tokens.txt', 'encoder-epoch-99-avg-1.int8.onnx', 'decoder-epoch-99-avg-1.int8.onnx', 'joiner-epoch-99-avg-1.int8.onnx'):
            member = source.getmember('sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/' + n)
            assert member.isfile(); (folder/n).write_bytes(source.extractfile(member).read())

def dataset():
    meta=json.loads((ROOT/'minds-source.json').read_text())
    file=meta['file']
    download('https://huggingface.co/datasets/PolyAI/minds14/resolve/'+meta['revision']+'/'+file['path'], 'minds-zh.parquet', file['lfs']['oid'])

if __name__ == '__main__':
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        jobs=[pool.submit(download,SV+'model.int8.onnx','models/sensevoice/model.int8.onnx','c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51'),pool.submit(download,SV+'tokens.txt','models/sensevoice/tokens.txt','f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc'),pool.submit(download,SV+'test_wavs/zh.wav','sensevoice-zh.wav'),pool.submit(old_model),pool.submit(dataset)]
        for job in jobs:job.result()
