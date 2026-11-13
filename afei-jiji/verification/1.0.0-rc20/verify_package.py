#!/usr/bin/env python3
"""Check the signed release against its exact CI payload and pinned public metadata."""
from pathlib import Path
import argparse, ast, hashlib, json, os, re, struct, subprocess, zipfile


def run(args, tools):
    env = dict(os.environ, LD_LIBRARY_PATH=str(tools / 'lib64'))
    return subprocess.check_output(args, env=env, text=True, stderr=subprocess.STDOUT)


def verify(args):
    signing = json.loads(args.signing.read_text())
    expected_certificate = '79699828ea4e7d1fb943a0bcc4dec827bce8c2c78114b1f919494320db01721d'
    assert signing['certificateSha256'] == expected_certificate
    for version in [2, 3]:
        assert re.search(r'Verified using v' + str(version) + r' scheme[^\n]*: true', signing['verification'])
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert signing['sha256'] == digest
    badging = run([str(args.tools / 'aapt2'), 'dump', 'badging', str(args.apk)], args.tools)
    assert "package: name='cn.afei.jiji' versionCode='20' versionName='1.0.0-rc20'" in badging
    assert "minSdkVersion:'26'" in badging and "targetSdkVersion:'36'" in badging
    assert "compileSdkVersion='37'" in badging
    assert 'application-debuggable' not in badging
    assert re.search(r"^native-code: 'arm64-v8a'\s*$", badging, re.MULTILINE)
    run([str(args.tools / 'zipalign'), '-c', '-P', '16', '4', str(args.apk)], args.tools)
    pinned_models = None
    for node in ast.parse(args.speech.read_text()).body:
        if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == 'FILES' for t in node.targets):
            pinned_models = ast.literal_eval(node.value)
    assert pinned_models
    native, models, compared = [], [], []
    with zipfile.ZipFile(args.apk) as signed, zipfile.ZipFile(args.unsigned) as unsigned, args.apk.open('rb') as raw:
        assert signed.testzip() is None and unsigned.testzip() is None
        assert set(signed.namelist()) == set(unsigned.namelist()), 'Signing changed ZIP members'
        for item in signed.infolist():
            data = signed.read(item.filename)
            member_hash = hashlib.sha256(data).hexdigest()
            assert member_hash == hashlib.sha256(unsigned.read(item.filename)).hexdigest(), item.filename
            compared.append(dict(file=item.filename, bytes=len(data), sha256=member_hash))
            assert not item.filename.endswith(('.p12', '.keystore', '.wav', '.wav.b64'))
            assert 'signing-password' not in item.filename
            if item.filename.startswith('lib/') and item.filename.endswith('.so'):
                assert item.filename.startswith('lib/arm64-v8a/') and item.compress_type == zipfile.ZIP_STORED
                raw.seek(item.header_offset + 26)
                name_size, extra_size = struct.unpack('<HH', raw.read(4))
                data_offset = item.header_offset + 30 + name_size + extra_size
                assert data_offset % 16384 == 0
                assert data[:6] == b'\x7fELF\x02\x01' and struct.unpack_from('<H', data, 18)[0] == 183
                phoff = struct.unpack_from('<Q', data, 32)[0]
                phsize, phcount = struct.unpack_from('<HH', data, 54)
                segments = []
                for index in range(phcount):
                    kind, flags, offset, virtual, physical, file_size, memory_size, alignment = struct.unpack_from('<IIQQQQQQ', data, phoff + index * phsize)
                    if kind == 1:
                        assert alignment >= 16384 and (virtual - offset) % 16384 == 0
                        segments.append(alignment)
                assert segments
                native.append(dict(file=item.filename, zipDataOffset=data_offset, loadAlignments=segments, sha256=member_hash))
        for name, expected in pinned_models.items():
            data = signed.read('assets/asr-zh/' + name)
            actual = hashlib.sha256(data).hexdigest()
            assert actual == expected
            models.append(dict(file=name, bytes=len(data), sha256=actual))
        notices = signed.read('assets/open-source-notices.txt')
        notice_git_sha = hashlib.sha1(b'blob ' + str(len(notices)).encode() + b'\0' + notices).hexdigest()
        assert notice_git_sha == args.notices_sha
        components = [line for line in notices.decode().splitlines() if line.startswith('component: ')]
        assert len(set(components)) == 118
    assert native
    result = dict(applicationId='cn.afei.jiji', versionCode=20, versionName='1.0.0-rc20', minSdk=26, targetSdk=36, compileSdk=37, debuggable=False,
        bytes=args.apk.stat().st_size, sha256=digest, certificateSha256=expected_certificate,
        signatureSchemes=[2, 3], zipCrcValid=True, alignmentBytes=16384, abi='arm64-v8a',
        exactCiPayloadMembers=len(compared), nativeLibraries=native, pinnedModels=models,
        licenseComponents=118, sourceCommit=args.source, ciRun=args.ci)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    args.output.with_name('apk-members.json').write_text(json.dumps(compared, ensure_ascii=False, indent=2) + '\n')
    args.output.with_name('aapt2-badging.txt').write_text(badging)
    print(json.dumps({k: result[k] for k in ['applicationId','versionName','bytes','sha256','exactCiPayloadMembers','licenseComponents']}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ['apk','unsigned','signing','tools','speech','output']:
        parser.add_argument('--' + name, required=True, type=Path)
    for name in ['notices-sha','source','ci']:
        parser.add_argument('--' + name, required=True)
    verify(parser.parse_args())

