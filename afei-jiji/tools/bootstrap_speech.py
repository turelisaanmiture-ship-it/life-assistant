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
MODEL = 'sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23'
FILES = {
    'tokens.txt': '8b294db9045d6e5f94647f4c1eec1af4da143a75053c399611444b378ff966ac',
    'encoder-epoch-99-avg-1.int8.onnx': '1c556ea57cec304e55ec4b72e52c1cc098bb01476ed7d90f3de939fe126487b1',
    'decoder-epoch-99-avg-1.int8.onnx': '22f123bb8cba9b38974b3df18a3f45e7081f4985ebb2e075d9f21f618c468bbf',
    'joiner-epoch-99-avg-1.int8.onnx': 'a7cf9d82757bdcf786059454495a9ca95e4bd7347f72473fc08d794475c36169',
}

def checked(path, checksum):
    return path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == checksum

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
    if not all(checked(assets / name, checksum) for name, checksum in FILES.items()):
        archive = DEST / 'model.tar.bz2'
        download('https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/' + MODEL + '.tar.bz2',
                 archive, '2cbd71b640d9c37d3784f29367333a4577b0398b62e9deeed418170b081cba8b')
        with tarfile.open(archive) as source:
            for name, checksum in FILES.items():
                # Select exact regular files: never extract arbitrary paths from an archive.
                member = source.getmember(MODEL + '/' + name)
                assert member.isfile()
                data = source.extractfile(member).read()
                assert hashlib.sha256(data).hexdigest() == checksum
                (assets / name).write_bytes(data)
    (DEST / 'verified.json').write_text(json.dumps({'engine': 'sherpa-onnx:2.0.1', 'model': MODEL, 'assets': FILES}, indent=2) + '\n')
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
        download('https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/' + MODEL + '.tar.bz2', DEST / 'model.tar.bz2', '2cbd71b640d9c37d3784f29367333a4577b0398b62e9deeed418170b081cba8b')
        with tarfile.open(DEST / 'model.tar.bz2') as source:
            for name in ('0.wav', '1.wav'):
                (DEST / name).write_bytes(source.extractfile(MODEL + '/test_wavs/' + name).read())
    print('Pinned offline Chinese speech engine/model verified.')

if __name__ == '__main__':
    main()
