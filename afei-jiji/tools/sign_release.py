#!/usr/bin/env python3
"""Sign a CI-built release locally; private keys never enter GitHub or the APK."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import ssl
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def run(arguments):
    result = subprocess.run(arguments, capture_output=True, text=True)
    if result.returncode != 0:
        raise RuntimeError('Signing tool failed (' + str(result.returncode) + '): ' + result.stderr.strip())
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--apksigner', required=True, type=Path)
    parser.add_argument('--keystore', required=True, type=Path)
    parser.add_argument('--password-file', required=True, type=Path)
    parser.add_argument('--certificate', type=Path, default=ROOT / 'android-app/signing-certificate.pem')
    parser.add_argument('--create-key', action='store_true', help='Only for the first delivery; refuses to replace an existing identity')
    args = parser.parse_args()
    if not args.input.is_file() or not args.apksigner.is_file():
        parser.error('Release APK and apksigner.jar are required')
    if args.input.resolve() == args.output.resolve():
        parser.error('Do not overwrite the unsigned input')
    alias = 'afei-jiji'
    if args.create_key:
        if args.keystore.exists() or args.password_file.exists() or args.certificate.exists():
            parser.error('A signing identity already exists; restore its private backup instead of generating another')
        args.keystore.parent.mkdir(parents=True, exist_ok=True)
        args.password_file.parent.mkdir(parents=True, exist_ok=True)
        descriptor = os.open(args.password_file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, 'w') as output:
            output.write(secrets.token_urlsafe(48) + '\n')
        run(['keytool', '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', str(args.keystore), '-storepass:file', str(args.password_file), '-keypass:file', str(args.password_file), '-alias', alias, '-keyalg', 'RSA', '-keysize', '3072', '-validity', '36500', '-dname', 'CN=afei-jiji'])
        args.keystore.chmod(0o600)
    if not args.keystore.is_file() or not args.password_file.is_file():
        parser.error('Restore the original signing backup first')
    with tempfile.TemporaryDirectory(prefix='afei-sign-') as temporary:
        certificate = Path(temporary) / 'certificate.der'
        run(['keytool', '-exportcert', '-keystore', str(args.keystore), '-storepass:file', str(args.password_file), '-alias', alias, '-file', str(certificate)])
        der = certificate.read_bytes()
    if args.create_key:
        args.certificate.parent.mkdir(parents=True, exist_ok=True)
        args.certificate.write_text(ssl.DER_cert_to_PEM_cert(der))
    if not args.certificate.is_file() or ssl.PEM_cert_to_DER_cert(args.certificate.read_text()) != der:
        parser.error('The private key does not match this app signing identity')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    # PKCS12 reuses the store password for this key. Supplying the same file
    # twice makes apksigner consume two lines from its cached password reader.
    run(['java', '-jar', str(args.apksigner), 'sign', '--ks', str(args.keystore), '--ks-key-alias', alias, '--ks-pass', 'file:' + str(args.password_file), '--v1-signing-enabled', 'false', '--v4-signing-enabled', 'false', '--out', str(args.output), str(args.input)])
    verification = run(['java', '-jar', str(args.apksigner), 'verify', '--verbose', '--print-certs', str(args.output)])
    certificate_sha = hashlib.sha256(der).hexdigest()
    if certificate_sha not in verification.lower():
        raise RuntimeError('Signed APK certificate differs from the archived identity')
    with args.output.open('rb') as apk:
        apk_sha = hashlib.file_digest(apk, 'sha256').hexdigest()
    metadata = {'applicationId': 'cn.afei.jiji', 'file': args.output.name, 'bytes': args.output.stat().st_size, 'sha256': apk_sha, 'certificateSha256': certificate_sha, 'verification': verification.strip()}
    args.output.with_suffix('.verification.json').write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({key: value for key, value in metadata.items() if key != 'verification'}, ensure_ascii=False))


if __name__ == '__main__':
    main()

