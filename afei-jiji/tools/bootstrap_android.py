#!/usr/bin/env python3
"""Prepare the project's pinned Linux Android tools; do not change global tools."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import hashlib
import copy
import io
import json
import shutil
import tarfile
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
DEV = ROOT / '.android-dev'
DOWNLOADS = DEV / 'downloads'
TOOLS = DEV / 'tools'
JDK_URL = 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13%2B9/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13_9.tar.gz'
JDK_SHA256 = 'd7f5d5cf865a2902b70ff549b97586a7d3f234e016f041ab447ea740c7d66d1c'
GRADLE_URL = 'https://downloads.gradle.org/distributions/gradle-9.6.0-bin.zip'
GOOGLE = 'https://dl.google.com/android/repository/'

def download(url, destination, checksum=None, algorithm='sha256'):
    if destination.exists() and (not checksum or hashlib.new(algorithm, destination.read_bytes()).hexdigest() == checksum):
        return destination
    partial = destination.with_suffix(destination.suffix + '.partial')
    digest = hashlib.new(algorithm)
    with urllib.request.urlopen(url, timeout=90) as response, partial.open('wb') as output:
        while chunk := response.read(1024 * 1024):
            digest.update(chunk)
            output.write(chunk)
    if checksum and digest.hexdigest() != checksum:
        partial.unlink()
        raise RuntimeError('Download checksum failed: ' + destination.name)
    partial.replace(destination)
    print('Downloaded ' + destination.name, flush=True)
    return destination

def install_jdk():
    target = TOOLS / 'jdk-21'
    if (target / 'bin/javac').exists():
        return target
    archive = download(JDK_URL, DOWNLOADS / 'jdk-21.0.13.tar.gz', JDK_SHA256)
    staging = TOOLS / 'jdk-unpack'
    staging.mkdir(exist_ok=True)
    with tarfile.open(archive) as bundle:
        bundle.extractall(staging, filter='data')
    candidates = list(staging.glob('*/bin/javac'))
    assert len(candidates) == 1
    candidates[0].parents[1].rename(target)
    staging.rmdir()
    return target

def install_gradle():
    target = TOOLS / 'gradle-9.6.0'
    if not target.exists():
        checksum = urllib.request.urlopen(GRADLE_URL + '.sha256', timeout=30).read().decode().strip().split()[0]
        archive = download(GRADLE_URL, DOWNLOADS / 'gradle-9.6.0-bin.zip', checksum)
        with zipfile.ZipFile(archive) as bundle:
            bundle.extractall(TOOLS)
        (target / 'bin/gradle').chmod(0o755)
    return target

def install_sdk_packages():
    # The current sdkmanager delegates to Android CLI. Install the same official
    # checksummed archives directly so bootstrap also works behind HTTP proxies.
    sdk = TOOLS / 'android-sdk'
    metadata = urllib.request.urlopen(GOOGLE + 'repository2-4.xml', timeout=30).read()
    repository = ET.fromstring(metadata)
    namespaces = dict(pair for _, pair in ET.iterparse(io.BytesIO(metadata), events=['start-ns']))
    # Compilation/signing do not need adb. Keep device installation tools separate
    # from this build bootstrap: the rolling platform-tools archive can disappear.
    requested = ['platforms;android-37.0', 'build-tools;36.0.0']
    for name in requested:
        destination = sdk / name.replace(';', '/')
        package = next(p for p in repository.findall('remotePackage') if p.attrib['path'] == name)
        if not (destination / 'source.properties').exists():
            archive = next(a for a in package.findall('archives/archive') if a.findtext('host-os') in (None, 'linux'))
            filename = archive.findtext('complete/url')
            downloaded = download(GOOGLE + filename, DOWNLOADS / filename, archive.findtext('complete/checksum'), 'sha1')
            staging = TOOLS / ('unpack-' + name.replace(';', '-'))
            with zipfile.ZipFile(downloaded) as bundle:
                bundle.extractall(staging)
                for entry in bundle.infolist():
                    mode = entry.external_attr >> 16
                    p = staging / entry.filename
                    if p.is_file() and mode:
                        p.chmod(mode & 0o777)
            candidates = list(staging.glob('*/source.properties'))
            assert len(candidates) == 1, 'Unexpected SDK archive layout: ' + name
            destination.parent.mkdir(parents=True, exist_ok=True)
            candidates[0].parent.rename(destination)
            shutil.rmtree(staging)
        # API 37 uses a decimal API identifier. The legacy source.properties-only
        # loader cannot identify it; preserve the vendor's current package schema.
        declarations = ' '.join('xmlns:' + key + '="' + value + '"' for key, value in namespaces.items() if key != 'xsi')
        elements = [ET.tostring(child, encoding='unicode') for child in package if child.tag in ['type-details', 'revision', 'display-name', 'uses-license']]
        license_ref = package.find('uses-license')
        license_node = next((node for node in repository.findall('license') if license_ref is not None and node.attrib['id'] == license_ref.attrib['ref']), None)
        license_xml = ET.tostring(license_node, encoding='unicode') if license_node is not None else ''
        (destination / 'package.xml').write_text('<?xml version="1.0" encoding="utf-8"?>\n<common:repository ' + declarations + '>' + license_xml + '<localPackage path="' + name + '" obsolete="false">' + ''.join(elements) + '</localPackage></common:repository>')
        print('Installed ' + name, flush=True)
    licenses = sdk / 'licenses'
    licenses.mkdir(exist_ok=True)
    for license in repository.findall('license'):
        (licenses / license.attrib['id']).write_text(hashlib.sha1((license.text or '').strip().encode()).hexdigest() + '\n')
    return sdk

def main():
    DOWNLOADS.mkdir(parents=True, exist_ok=True)
    TOOLS.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(max_workers=3) as executor:
        futures = [executor.submit(f) for f in [install_jdk, install_gradle, install_sdk_packages]]
        jdk, gradle, sdk = [f.result() for f in futures]
    gradle_cache = DEV / 'gradle'
    gradle_cache.mkdir(exist_ok=True)
    properties = []
    properties += ['systemProp.org.gradle.internal.http.connectionTimeout=120000', 'systemProp.org.gradle.internal.http.socketTimeout=120000']
    trust_store = Path('/etc/ssl/certs/java/cacerts')
    if trust_store.exists():
        properties += ['systemProp.javax.net.ssl.trustStore=' + str(trust_store)]
    (gradle_cache / 'gradle.properties').write_text('\n'.join(properties) + '\n')
    app = ROOT / 'android-app'
    (app / 'local.properties').write_text('sdk.dir=' + str(sdk) + '\n')
    (DEV / 'environment.json').write_text(json.dumps({'javaHome': str(jdk), 'gradleHome': str(gradle), 'sdkRoot': str(sdk)}, indent=2))
    print('Android toolchain prepared.', flush=True)

if __name__ == '__main__':
    main()
