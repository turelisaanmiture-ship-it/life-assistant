# 阶段 2.1：加密备份协议核心

本阶段先冻结可测试、可迁移的备份文件协议，不直接读取或替换数据库。SQLite / IndexedDB 一致性快照、Android 文件选择器和恢复事务在阶段 2.2–2.3 接入。

## 目标

- 同一份领域快照可在 Android WebView 和现代浏览器中加密、解密。
- 密码错误、密文或可见头部被修改时，在读取任何生活数据前失败。
- 恶意文件不能自行指定极高 KDF 工作因子。
- 格式版本、数据库版本和 App 版本独立记录，为后续迁移留出边界。
- 不自研密码学原语，不新增密码学运行时依赖。

## v1 文件

建议扩展名：`.labackup`  
建议 MIME：`application/vnd.life-assistant.backup+json`

外层是可预检但经过认证的 JSON：

```json
{
  "format": "life-assistant-encrypted-backup",
  "version": 1,
  "createdAt": "2026-09-22T13:00:00+08:00",
  "crypto": {
    "kdf": {
      "algorithm": "PBKDF2",
      "hash": "SHA-256",
      "iterations": 600000,
      "salt": "base64"
    },
    "cipher": {
      "algorithm": "AES-GCM",
      "keyLength": 256,
      "iv": "base64",
      "tagLength": 128
    }
  },
  "payload": {
    "encoding": "base64",
    "ciphertext": "base64"
  }
}
```

`format`、`version`、`createdAt` 和完整 `crypto` 对象以规范 JSON 编码后作为 AES-GCM additional authenticated data。攻击者修改这些字段不能得到可解密载荷。

加密载荷包含：

- `snapshot`：Schema v1、App 版本、数据库版本、账目、审计记录和回收站保留设置。
- `checksum`：规范化快照 JSON 的 SHA-256；用于解密后的协议级完整性复核。

## 密码学参数

| 项目 | v1 固定值 | 原因 |
| --- | --- | --- |
| KDF | PBKDF2-HMAC-SHA-256 | Android WebView / 浏览器原生 Web Crypto 可用，无额外 WASM 供应链 |
| 迭代次数 | 600,000 | 固定并在解析阶段校验，避免文件控制工作因子 |
| Salt | 随机 16 字节 | 每次导出重新生成 |
| 加密 | AES-256-GCM | 同时提供机密性和认证 |
| IV | 随机 12 字节 | 每次导出重新生成 |
| 认证标签 | 128 位 | Web Crypto 显式固定 |
| 新建密码 | 12–1,024 个 Unicode 字符 | 拒绝明显弱密码并限制异常输入 |

v1 加密载荷上限为 48 MiB，序列化文件上限约 65 MiB。当前格式不含附件；限制在 JSON 解析和密码派生前执行，避免异常大文件造成不必要的内存和 CPU 消耗。未来需要附件时应采用新容器版本或分块方案。

Argon2id 是后续可评估的升级方向；若引入原生或 WASM 实现，必须使用新的格式版本，不静默改变 v1 参数。

## 错误模型

| 代码 | 含义 |
| --- | --- |
| `invalid_format` | 不是本产品文件、字段/二进制编码或固定参数无效 |
| `unsupported_version` | 文件属于未来或未知格式版本 |
| `authentication_failed` | 密码错误，或头部/密文被修改；界面不进一步区分 |
| `invalid_snapshot` | 解密后领域 Schema、时间绑定或 SHA-256 校验失败 |
| `weak_password` | 新建备份的密码不满足 v1 规则 |

## 已覆盖测试

- 中文等 Unicode 数据完整往返。
- 明文敏感内容不出现在外层文件。
- 同一快照重复导出得到不同文件。
- 错误密码、密文篡改、可见元数据篡改均失败。
- 未知版本、低迭代次数、非法 Base64 和短密码在导入或导出边界被拒绝。
- 快照与审计合约拒绝结构缺失和不安全参数。

## 下一步

阶段 2.2 增加只读一致性快照端口，并用 Android Storage Access Framework 的系统文件界面保存备份。创建完成后只返回文件名、时间、大小和校验结果，不记录密码。阶段 2.3 再实现恢复预览、安全副本和失败回滚。
