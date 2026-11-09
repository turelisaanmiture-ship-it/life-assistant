#!/usr/bin/env python3
"""Fetch pinned upstream ASR binaries/model; never fetch model bytes at runtime."""
from pathlib import Path
import hashlib
import json
import tarfile
import urllib.request
import sys

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / '.android-dev/asr'
MODEL = 'sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17'
REVISION = '2365baeacb507f821a0c8120fcee3d484dba7a07'
SOURCE = 'https://huggingface.co/csukuangfj/' + MODEL + '/resolve/' + REVISION + '/'
BASELINE = 'sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23'
FILES = {
    'tokens.txt': 'f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc',
    'model.int8.onnx': 'c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51',
    'silero_vad.onnx': '9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6',
}

def checked(path, checksum):
    if not path.is_file(): return False
    with path.open('rb') as source: return hashlib.file_digest(source, 'sha256').hexdigest() == checksum

def download(url, path, checksum):
    if checked(path, checksum):
        return
    part = path.with_suffix('.partial')
    try:
        with urllib.request.urlopen(url, timeout=120) as source, part.open('wb') as target:
            while data := source.read(1024 * 1024):
                target.write(data)
        if not checked(part, checksum):
            raise ValueError('ASR checksum mismatch: ' + path.name)
        part.replace(path)
    finally:
        part.unlink(missing_ok=True)

def main():
    DEST.mkdir(parents=True, exist_ok=True)
    download('https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-2.0.1.aar',
             DEST / 'sherpa-onnx-2.0.1.aar', 'a8d09d1d32f3eb8520482c6d3d43fae674681c5b050385967c70a3c2c9bf0ee7')
    assets = DEST / 'assets/asr-zh'
    assets.mkdir(parents=True, exist_ok=True)
    for name, checksum in FILES.items():
        url = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx' if name == 'silero_vad.onnx' else SOURCE + name
        download(url, assets / name, checksum)
    # This directory is build-owned; never package the previous model or candidates.
    for path in assets.iterdir():
        if path.is_file() and path.name not in FILES: path.unlink()
    (DEST / 'verified.json').write_text(json.dumps({'engine': 'sherpa-onnx:2.0.1', 'model': 'SenseVoiceSmall', 'source': SOURCE, 'assets': FILES}, indent=2) + '\n')
    if '--host' in sys.argv:
        archive = DEST / 'host-jni.tar.bz2'
        download('https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-v2.0.1-linux-x64-jni.tar.bz2', archive, '7d5634b2031c7c47745bfb101878da91a188b43fc80c37c58b93ac2780f453d7')
        host = DEST / 'host-libs'; host.mkdir(exist_ok=True)
        with tarfile.open(archive) as source:
            for name in ('libsherpa-onnx-jni.so', 'libonnxruntime.so'):
                member = source.getmember('sherpa-onnx-v2.0.1-linux-x64-jni/lib/' + name)
                assert member.isfile()
                data = source.extractfile(member).read()
                if not checked(host / name, hashlib.sha256(data).hexdigest()): (host / name).write_bytes(data)
        download('https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/' + BASELINE + '.tar.bz2', DEST / 'model.tar.bz2', '2cbd71b640d9c37d3784f29367333a4577b0398b62e9deeed418170b081cba8b')
        with tarfile.open(DEST / 'model.tar.bz2') as source:
            for name in ('0.wav', '1.wav'):
                (DEST / name).write_bytes(source.extractfile(BASELINE + '/test_wavs/' + name).read())
    print('Pinned offline Chinese speech engine/model verified.')

if __name__ == '__main__':
    main()
