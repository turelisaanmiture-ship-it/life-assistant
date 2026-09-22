import {
  BackupEnvelopeHeaderV1Schema,
  BackupEnvelopeV1Schema,
  BackupSnapshotV1Schema,
  type BackupEnvelopeHeaderV1,
  type BackupEnvelopeV1,
  type BackupSnapshotV1
} from "@life-assistant/contracts";
import { canonicalJson, type JsonValue } from "./canonical-json.js";

const FORMAT = "life-assistant-encrypted-backup" as const;
const FORMAT_VERSION = 1 as const;
const KDF_ITERATIONS = 600_000 as const;
const SALT_BYTES = 16;
const IV_BYTES = 12;
const TAG_BITS = 128 as const;
const MIN_PASSWORD_CHARACTERS = 12;
const MAX_PASSWORD_CHARACTERS = 1_024;
const MAX_PROTECTED_PAYLOAD_BYTES = 48 * 1024 * 1024;
const MAX_BACKUP_FILE_CHARACTERS = 65 * 1024 * 1024;
const encoder = new TextEncoder();
const decoder = new TextDecoder("utf-8", { fatal: true });

export const BACKUP_FILE_EXTENSION = ".labackup";
export const BACKUP_MIME_TYPE = "application/vnd.life-assistant.backup+json";

export type BackupErrorCode =
  | "authentication_failed"
  | "invalid_format"
  | "invalid_snapshot"
  | "unsupported_version"
  | "weak_password";

export class BackupError extends Error {
  constructor(
    readonly code: BackupErrorCode,
    message: string,
    options?: ErrorOptions
  ) {
    super(message, options);
    this.name = "BackupError";
  }
}

export type BackupInspection = {
  format: typeof FORMAT;
  version: typeof FORMAT_VERSION;
  createdAt: string;
  kdf: "PBKDF2-SHA-256";
  cipher: "AES-256-GCM";
};

type ProtectedPayloadV1 = {
  snapshot: BackupSnapshotV1;
  checksum: {
    algorithm: "SHA-256";
    value: string;
  };
};

export async function encryptBackup(
  value: BackupSnapshotV1,
  password: string
): Promise<string> {
  assertCreationPassword(password);
  const snapshotResult = BackupSnapshotV1Schema.safeParse(value);
  if (!snapshotResult.success) {
    throw new BackupError("invalid_snapshot", "无法备份：数据快照不完整");
  }

  const snapshot = snapshotResult.data;
  const salt = crypto.getRandomValues(new Uint8Array(SALT_BYTES));
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const header: BackupEnvelopeHeaderV1 = {
    format: FORMAT,
    version: FORMAT_VERSION,
    createdAt: snapshot.createdAt,
    crypto: {
      kdf: {
        algorithm: "PBKDF2",
        hash: "SHA-256",
        iterations: KDF_ITERATIONS,
        salt: bytesToBase64(salt)
      },
      cipher: {
        algorithm: "AES-GCM",
        keyLength: 256,
        iv: bytesToBase64(iv),
        tagLength: TAG_BITS
      }
    }
  };
  const snapshotJson = canonicalJson(snapshot as JsonValue);
  const checksum = await crypto.subtle.digest("SHA-256", encoder.encode(snapshotJson));
  const payload: ProtectedPayloadV1 = {
    snapshot,
    checksum: {
      algorithm: "SHA-256",
      value: bytesToBase64(new Uint8Array(checksum))
    }
  };
  const payloadBytes = encoder.encode(canonicalJson(payload as JsonValue));
  if (payloadBytes.byteLength > MAX_PROTECTED_PAYLOAD_BYTES) {
    throw new BackupError("invalid_snapshot", "无法备份：数据量超过当前格式限制");
  }
  const key = await deriveKey(password, salt, KDF_ITERATIONS);
  const ciphertext = await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv,
      additionalData: encoder.encode(canonicalJson(header as JsonValue)),
      tagLength: TAG_BITS
    },
    key,
    payloadBytes
  );
  const envelope: BackupEnvelopeV1 = {
    ...header,
    payload: {
      encoding: "base64",
      ciphertext: bytesToBase64(new Uint8Array(ciphertext))
    }
  };
  return `${JSON.stringify(envelope, null, 2)}\n`;
}

export async function decryptBackup(serialized: string, password: string): Promise<BackupSnapshotV1> {
  assertRestorationPassword(password);
  const envelope = parseEnvelope(serialized);
  const { salt, iv, ciphertext } = decodeEnvelopeBinaryFields(envelope);

  const { payload: _payload, ...header } = envelope;
  let plaintext: ArrayBuffer;
  try {
    const key = await deriveKey(password, salt, envelope.crypto.kdf.iterations);
    plaintext = await crypto.subtle.decrypt(
      {
        name: "AES-GCM",
        iv,
        additionalData: encoder.encode(canonicalJson(header as JsonValue)),
        tagLength: envelope.crypto.cipher.tagLength
      },
      key,
      ciphertext
    );
  } catch (cause) {
    throw new BackupError(
      "authentication_failed",
      "备份密码错误，或文件已损坏",
      { cause }
    );
  }

  const protectedPayload = parseProtectedPayload(plaintext);
  const snapshotResult = BackupSnapshotV1Schema.safeParse(protectedPayload.snapshot);
  if (!snapshotResult.success || snapshotResult.data.createdAt !== envelope.createdAt) {
    throw new BackupError("invalid_snapshot", "备份内容无法通过数据校验");
  }
  const snapshot = snapshotResult.data;
  const actualChecksum = await crypto.subtle.digest(
    "SHA-256",
    encoder.encode(canonicalJson(snapshot as JsonValue))
  );
  const expectedChecksum = parseBase64(
    protectedPayload.checksum.value,
    32,
    "snapshot checksum",
    "invalid_snapshot"
  );
  if (!constantTimeEqual(new Uint8Array(actualChecksum), expectedChecksum)) {
    throw new BackupError("invalid_snapshot", "备份内容无法通过完整性校验");
  }
  return snapshot;
}

export function inspectBackup(serialized: string): BackupInspection {
  const envelope = parseEnvelope(serialized);
  decodeEnvelopeBinaryFields(envelope);
  return {
    format: envelope.format,
    version: envelope.version,
    createdAt: envelope.createdAt,
    kdf: "PBKDF2-SHA-256",
    cipher: "AES-256-GCM"
  };
}

function decodeEnvelopeBinaryFields(envelope: BackupEnvelopeV1) {
  const salt = parseBase64(envelope.crypto.kdf.salt, SALT_BYTES, "KDF salt");
  const iv = parseBase64(envelope.crypto.cipher.iv, IV_BYTES, "AES-GCM IV");
  const ciphertext = parseBase64(envelope.payload.ciphertext, undefined, "ciphertext");
  if (ciphertext.byteLength <= TAG_BITS / 8) {
    throw new BackupError("invalid_format", "备份文件格式无效");
  }
  return { salt, iv, ciphertext };
}

async function deriveKey(
  password: string,
  salt: Uint8Array<ArrayBuffer>,
  iterations: number
): Promise<CryptoKey> {
  const material = await crypto.subtle.importKey(
    "raw",
    encoder.encode(password),
    "PBKDF2",
    false,
    ["deriveKey"]
  );
  return crypto.subtle.deriveKey(
    { name: "PBKDF2", hash: "SHA-256", salt, iterations },
    material,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"]
  );
}

function parseEnvelope(serialized: string): BackupEnvelopeV1 {
  if (serialized.length > MAX_BACKUP_FILE_CHARACTERS) {
    throw new BackupError("invalid_format", "备份文件超过当前版本支持的大小");
  }
  let value: unknown;
  try {
    value = JSON.parse(serialized);
  } catch (cause) {
    throw new BackupError("invalid_format", "备份文件不是有效的 JSON", { cause });
  }
  if (typeof value !== "object" || value === null) {
    throw new BackupError("invalid_format", "备份文件格式无效");
  }
  const candidate = value as { format?: unknown; version?: unknown };
  if (candidate.format !== FORMAT) {
    throw new BackupError("invalid_format", "这不是生活小助手备份文件");
  }
  if (candidate.version !== FORMAT_VERSION) {
    throw new BackupError("unsupported_version", "当前版本暂不支持这个备份格式版本");
  }
  const result = BackupEnvelopeV1Schema.safeParse(value);
  if (!result.success) {
    throw new BackupError("invalid_format", "备份文件参数无效");
  }
  return result.data;
}

function parseProtectedPayload(plaintext: ArrayBuffer): ProtectedPayloadV1 {
  let value: unknown;
  try {
    value = JSON.parse(decoder.decode(plaintext));
  } catch (cause) {
    throw new BackupError("invalid_snapshot", "备份内容无法读取", { cause });
  }
  if (typeof value !== "object" || value === null) {
    throw new BackupError("invalid_snapshot", "备份内容格式无效");
  }
  const candidate = value as {
    snapshot?: unknown;
    checksum?: { algorithm?: unknown; value?: unknown };
  };
  if (
    candidate.checksum?.algorithm !== "SHA-256" ||
    typeof candidate.checksum.value !== "string" ||
    !("snapshot" in candidate) ||
    Object.keys(candidate).some((key) => key !== "snapshot" && key !== "checksum") ||
    Object.keys(candidate.checksum).some((key) => key !== "algorithm" && key !== "value")
  ) {
    throw new BackupError("invalid_snapshot", "备份内容格式无效");
  }
  return candidate as ProtectedPayloadV1;
}

function assertCreationPassword(password: string): void {
  const length = Array.from(password).length;
  if (length < MIN_PASSWORD_CHARACTERS || length > MAX_PASSWORD_CHARACTERS) {
    throw new BackupError(
      "weak_password",
      `备份密码需为 ${MIN_PASSWORD_CHARACTERS}–${MAX_PASSWORD_CHARACTERS} 个字符`
    );
  }
}

function assertRestorationPassword(password: string): void {
  const length = Array.from(password).length;
  if (length === 0 || length > MAX_PASSWORD_CHARACTERS) {
    throw new BackupError("authentication_failed", "备份密码错误，或文件已损坏");
  }
}

function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  const chunkSize = 0x8000;
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize));
  }
  return btoa(binary);
}

function parseBase64(
  value: string,
  expectedBytes: number | undefined,
  label: string,
  errorCode: BackupErrorCode = "invalid_format"
): Uint8Array<ArrayBuffer> {
  let bytes: Uint8Array<ArrayBuffer>;
  try {
    const binary = atob(value);
    bytes = new Uint8Array(binary.length);
    for (let index = 0; index < binary.length; index += 1) {
      bytes[index] = binary.charCodeAt(index);
    }
  } catch (cause) {
    throw new BackupError(errorCode, `备份文件的 ${label} 无效`, { cause });
  }
  if (
    bytesToBase64(bytes) !== value ||
    (expectedBytes !== undefined && bytes.byteLength !== expectedBytes)
  ) {
    throw new BackupError(errorCode, `备份文件的 ${label} 无效`);
  }
  return bytes;
}

function constantTimeEqual(left: Uint8Array, right: Uint8Array): boolean {
  if (left.byteLength !== right.byteLength) return false;
  let difference = 0;
  for (let index = 0; index < left.byteLength; index += 1) {
    difference |= left[index]! ^ right[index]!;
  }
  return difference === 0;
}
