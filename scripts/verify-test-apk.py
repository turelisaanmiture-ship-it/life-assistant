"""Validate the exact internal test APK before making its release downloadable."""
import hashlib
import json
import os
import pathlib
import re
import struct
import zipfile

root = pathlib.Path(".")
expected = json.loads((root / "apps/client/android-preview.json").read_text())
apk = root / "life-assistant.apk"
badging = (root / "apk-badging.txt").read_text()
signature = (root / "apk-signature.txt").read_text()
old_signature = (root / "previous-signature.txt").read_text()

package = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", badging)
assert package, "APK package metadata missing"
assert package.group(1) == expected["appId"], package.group(1)
assert package.group(1) != "com.shidifu.lifeassistant", "Test build must not replace the old app"
assert int(package.group(2)) == expected["versionCode"], package.group(2)
assert package.group(3) == expected["versionName"], package.group(3)
assert expected["appName"] in badging, "Preview application label missing"
assert "Verified using v2 scheme (APK Signature Scheme v2): true" in signature
cert_pattern = r"Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]+)"
cert = re.search(cert_pattern, signature)
old_cert = re.search(cert_pattern, old_signature)
assert cert and old_cert, "Certificate fingerprint missing"

libraries = []
with zipfile.ZipFile(apk) as archive:
    assert archive.testzip() is None, "Corrupt ZIP entry"
    names = archive.namelist()
    assert "AndroidManifest.xml" in names and "classes.dex" in names
    assert "assets/public/index.html" in names
    assert any(n.startswith("lib/arm64-v8a/") and n.endswith(".so") for n in names)
    # ZIP alignment is checked by zipalign. Check ELF LOAD segment alignment as well.
    for name in names:
        if not re.match(r"lib/(arm64-v8a|x86_64)/[^/]+\.so$", name):
            continue
        data = archive.read(name)
        assert data[:4] == b"\x7fELF" and data[4] == 2 and data[5] == 1, name
        phoff = struct.unpack_from("<Q", data, 32)[0]
        phsize, count = struct.unpack_from("<HH", data, 54)
        assert phsize >= 56 and phoff + phsize * count <= len(data), name
        alignments = []
        for index in range(count):
            offset = phoff + index * phsize
            if struct.unpack_from("<I", data, offset)[0] == 1:
                alignment = struct.unpack_from("<Q", data, offset + 48)[0]
                assert alignment >= 16384, f"{name}: ELF alignment {alignment}, expected >= 16384"
                alignments.append(alignment)
        assert alignments, name
        libraries.append({"path": name, "loadSegmentAlignments": alignments})

report = {
    "appId": expected["appId"],
    "appName": expected["appName"],
    "versionCode": expected["versionCode"],
    "versionName": expected["versionName"],
    "sourceCommit": os.environ.get("GITHUB_SHA", "local"),
    "sizeBytes": apk.stat().st_size,
    "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
    "signatureVerified": True,
    "certificateSha256": cert.group(1),
    "previousReleaseCertificateSha256": old_cert.group(1),
    "sameCertificateAsPreviousRelease": cert.group(1) == old_cert.group(1),
    "installMode": "side-by-side; separate data; not an in-place upgrade",
    "zipAlignment16KiB": True,
    "nativeLibraries": libraries,
    "minSdk": int(re.search(r"sdkVersion:'(\d+)'", badging).group(1)),
    "targetSdk": int(re.search(r"targetSdkVersion:'(\d+)'", badging).group(1)),
    "deviceTested": False,
}
(root / "life-assistant.apk.metadata.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
notes = f"""阶段 1 独立测试版，直接下载附件 **life-assistant.apk** 安装。

- 应用名称：{expected["appName"]}
- 版本：{expected["versionName"]}（versionCode {expected["versionCode"]}）
- 此测试版与旧版并存，使用独立数据，不覆盖、不读取旧记录。请保留旧应用。
- 仍为临时调试签名；本次验证功能，不验证覆盖升级。固定签名待后续配置。
- 已验证：签名、APK 结构、16 KB ZIP/ELF 对齐、ARM64 库、应用标识与版本、附件下载字节和 MIME。
- SHA-256：{report["sha256"]}
- 源码提交：{report["sourceCommit"]}
- 尚未做本机安装验收，请你实测。

请测试：飞行模式记账 → 划掉应用后重开 → 删除 → 重启后进入回收站恢复 → 四标签与系统返回键。

当前不含计划、日记、备份和 AI。请只放测试数据，卸载或清除数据会丢失记录。
私有仓库附件需在有权限且已登录 GitHub 的浏览器中下载。
"""
(root / "release-notes.md").write_text(notes)
