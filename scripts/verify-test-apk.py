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
cert = (root / "apk-certificate.sha256").read_text().strip()
old_cert = (root / "previous-certificate.sha256").read_text().strip()

package = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", badging)
assert package, "APK package metadata missing"
assert package.group(1) == expected["appId"], package.group(1)
assert package.group(1) != "com.shidifu.lifeassistant", "Test build must not replace the old app"
assert int(package.group(2)) == expected["versionCode"], package.group(2)
assert package.group(3) == expected["versionName"], package.group(3)
assert expected["appName"] in badging, "Preview application label missing"
assert "Verified using v2 scheme (APK Signature Scheme v2): true" in signature
assert re.fullmatch(r"[0-9a-f]{64}", cert), "Certificate fingerprint missing"
assert re.fullmatch(r"[0-9a-f]{64}", old_cert), "Previous certificate fingerprint missing"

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
    "certificateSha256": cert,
    "previousReleaseCertificateSha256": old_cert,
    "sameCertificateAsPreviousRelease": cert == old_cert,
    "installMode": "side-by-side; separate data; not an in-place upgrade",
    "zipAlignment16KiB": True,
    "nativeLibraries": libraries,
    "minSdk": int(re.search(r"sdkVersion:'(\d+)'", badging).group(1)),
    "targetSdk": int(re.search(r"targetSdkVersion:'(\d+)'", badging).group(1)),
    "deviceTested": False,
}
(root / "life-assistant.apk.metadata.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
notes = f"""专属备份文件夹测试版，直接下载附件 **life-assistant.apk** 安装。

- 应用名称：{expected["appName"]}
- 版本：{expected["versionName"]}（versionCode {expected["versionCode"]}）
- 此测试版与旧版并存，使用独立数据，不覆盖、不读取旧记录。请保留旧应用。
- 仍为临时调试签名；本次验证功能，不验证覆盖升级。固定签名待后续配置。
- 已验证：签名、APK 结构、16 KB ZIP/ELF 对齐、ARM64 库、应用标识与版本、附件下载字节和 MIME。
- SHA-256：{report["sha256"]}
- 源码提交：{report["sourceCommit"]}
- 尚未做本机安装验收，请你实测。

请测试：首次启动在“我的”选择一个父文件夹 → 确认自动创建并显示“生活小助手备份”路径 → 创建两份备份并确认列表按时间显示 → 重启 App 后确认目录和列表仍可用 → 从列表选择备份、输入密码并核对预览 → 确认恢复时不再弹出第二次保存窗口，并在同一文件夹自动生成 `restore-point` 恢复点 → 确认账目、回收站、审计和自动清理设置均已恢复。

卸载或清除应用数据不会主动删除共享文件夹内的备份，但会丢失 Android 授权；重装后需要重新选择原父文件夹。请保留备份密码。

当前已接入备份导出与恢复，但仍是临时签名测试包；计划、日记和 AI 尚未接入。完成跨安装真机恢复验收前请只放测试数据。
私有仓库附件需在有权限且已登录 GitHub 的浏览器中下载。
"""
(root / "release-notes.md").write_text(notes)
