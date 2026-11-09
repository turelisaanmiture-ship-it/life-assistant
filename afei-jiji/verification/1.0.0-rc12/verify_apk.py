"""Verify the final rc12 payload and its original app identity after local signing."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import zipfile

def sha(data): return hashlib.sha256(data).hexdigest()

def command(args):
    p = subprocess.run([str(x) for x in args], capture_output=True, text=True)
    assert p.returncode == 0, p.stdout + p.stderr
    return p.stdout

def main():
    p = argparse.ArgumentParser()
    for n in ('signed', 'unsigned', 'project', 'output'): p.add_argument('--'+n, type=Path, required=True)
    args = p.parse_args()
    tools = args.project/'.android-dev/tools/android-sdk/build-tools/36.0.0'
    signer = command(['java', '-jar', tools/'lib/apksigner.jar', 'verify', '--verbose', '--print-certs', args.signed])
    cert = '79699828ea4e7d1fb943a0bcc4dec827bce8c2c78114b1f919494320db01721d'
    assert cert in signer and 'Verified using v2 scheme (APK Signature Scheme v2): true' in signer and 'Verified using v3 scheme (APK Signature Scheme v3): true' in signer
    identity = command([tools/'aapt2', 'dump', 'badging', args.signed])
    assert "package: name='cn.afei.jiji' versionCode='12' versionName='1.0.0-rc12'" in identity
    assert "minSdkVersion:'26'" in identity and "targetSdkVersion:'36'" in identity
    assert "application-label:'啊飞记记'" in identity and 'application-debuggable' not in identity
    assert "native-code: 'arm64-v8a'" in identity
    alignment = command([tools/'zipalign', '-c', '-P', '16', '-v', '4', args.signed])
    assert 'Verification successful' in alignment
    model_hashes = {
        'assets/asr-zh/model.int8.onnx': 'c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51',
        'assets/asr-zh/tokens.txt': 'f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc',
        'assets/asr-zh/silero_vad.onnx': '9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6',
    }
    model_assets = []; libraries = []; native_upstream = []
    with zipfile.ZipFile(args.signed) as signed, zipfile.ZipFile(args.unsigned) as unsigned:
        assert signed.testzip() is None and unsigned.testzip() is None
        assert signed.namelist() == unsigned.namelist()
        for name in signed.namelist():
            assert sha(signed.read(name)) == sha(unsigned.read(name)), name
        assert {n for n in signed.namelist() if n.startswith('assets/asr-zh/')} == set(model_hashes)
        for name, digest in model_hashes.items():
            b = signed.read(name); assert sha(b) == digest
            model_assets.append({'file': name, 'bytes': len(b), 'sha256': digest})
        forbidden = re.compile(r'(?i)(?:\.p12|\.jks|signing-password|\.wav|\.mp3|\.b64|host-libs|test_wavs)')
        assert not any(forbidden.search(n) for n in signed.namelist())
        notices = signed.read('assets/open-source-notices.txt')
        assert notices == (args.project/'android-app/app/src/main/assets/open-source-notices.txt').read_bytes()
        for name in ('speech-notices.txt', 'SenseVoice-MODEL-LICENSE.txt', 'Silero-VAD-MIT.txt'):
            assert (args.project/'android-app/licenses'/name).read_bytes() in notices
        inventory = (args.project/'android-app/licenses/release-runtime.tsv').read_text().splitlines()[1:]
        expected = {':'.join(row.split('\t')[:3]) for row in inventory if row.strip()}
        actual = {line.removeprefix('component: ') for line in notices.decode().splitlines() if line.startswith('component: ')}
        assert expected == actual and len(actual) == 118
        with args.signed.open('rb') as archive, zipfile.ZipFile(args.project/'.android-dev/asr/sherpa-onnx-2.0.1.aar') as aar:
            for item in signed.infolist():
                if not item.filename.startswith('lib/') or not item.filename.endswith('.so'): continue
                assert item.filename.startswith('lib/arm64-v8a/') and item.compress_type == zipfile.ZIP_STORED
                archive.seek(item.header_offset)
                header = archive.read(30); local_name, extra = struct.unpack_from('<HH', header, 26)
                assert (item.header_offset + 30 + local_name + extra) % 16384 == 0
                b = signed.read(item.filename)
                assert b[:6] == b'\x7fELF\x02\x01'
                phoff = struct.unpack_from('<Q', b, 32)[0]
                phsize, phcount = struct.unpack_from('<HH', b, 54)
                aligns = []
                for index in range(phcount):
                    offset = phoff + phsize * index
                    if struct.unpack_from('<I', b, offset)[0] == 1:
                        alignment = struct.unpack_from('<Q', b, offset + 48)[0]
                        assert alignment >= 16384; aligns.append(alignment)
                libraries.append({'file': item.filename, 'sha256': sha(b), 'load_alignments': aligns})
                upstream_name = 'jni/' + item.filename.removeprefix('lib/')
                if upstream_name in aar.namelist():
                    assert sha(aar.read(upstream_name)) == sha(b)
                    native_upstream.append({'file': item.filename, 'matches_original_upstream_aar_bytes': True})
        count = len(signed.namelist())
    report = {'applicationId': 'cn.afei.jiji', 'versionCode': 12, 'versionName': '1.0.0-rc12',
              'tested_source': 'd13c5c67007e9835544fb5b0c3fc90dd91b6f5c0', 'file': args.signed.name,
              'bytes': args.signed.stat().st_size, 'sha256': sha(args.signed.read_bytes()), 'certificateSha256': cert,
              'signer': signer, 'aapt_badging': identity, 'payload_members_match_unsigned': count,
              'zip_crc_valid': True, 'zip_native_16k_alignment_valid': True, 'arm64_elf': libraries,
              'model_assets': model_assets, 'native_packaging_vs_upstream': native_upstream,
              'maven_runtime_notice_components': len(actual), 'speech_notices_included': True,
              'no_private_signing_or_test_audio_files': True}
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({k: report[k] for k in ('file', 'bytes', 'sha256', 'payload_members_match_unsigned')}, ensure_ascii=False))

if __name__ == '__main__': main()
