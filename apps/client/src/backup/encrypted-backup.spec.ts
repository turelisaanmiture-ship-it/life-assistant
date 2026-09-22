import type { BackupSnapshotV1 } from "@life-assistant/contracts";
import { describe, expect, it } from "vitest";
import {
  BackupError,
  decryptBackup,
  encryptBackup,
  inspectBackup
} from "./encrypted-backup.js";

const PASSWORD = "正确马电池订书钉-2026";

function snapshot(): BackupSnapshotV1 {
  const transaction = {
    id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
    userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
    kind: "expense" as const,
    amountCents: 1800,
    category: "餐饮",
    note: "午饭",
    occurredAt: "2026-09-22T12:00:00+08:00",
    createdBy: "user" as const,
    idempotencyKey: "backup-test-1",
    createdAt: "2026-09-22T12:00:00+08:00",
    updatedAt: "2026-09-22T12:00:00+08:00",
    deletedAt: null
  };
  return {
    schemaVersion: 1,
    createdAt: "2026-09-22T13:00:00+08:00",
    app: { id: "life-assistant", version: "0.3.0" },
    databaseVersion: 1,
    data: {
      transactions: [transaction],
      auditLogs: [{
        id: "b4783a6a-eae6-49a1-84fe-37c33b7a30bb",
        action: "create",
        targetType: "transaction",
        targetId: transaction.id,
        before: null,
        after: transaction,
        createdAt: "2026-09-22T12:00:00+08:00"
      }],
      settings: { trashRetentionDays: 30 }
    }
  };
}

function expectBackupError(code: BackupError["code"]) {
  return (error: unknown) => error instanceof BackupError && error.code === code;
}

describe("encrypted backup", () => {
  it("round-trips a complete Unicode snapshot", async () => {
    const encrypted = await encryptBackup(snapshot(), PASSWORD);

    expect(encrypted).not.toContain("午饭");
    expect(inspectBackup(encrypted)).toEqual({
      format: "life-assistant-encrypted-backup",
      version: 1,
      createdAt: "2026-09-22T13:00:00+08:00",
      kdf: "PBKDF2-SHA-256",
      cipher: "AES-256-GCM"
    });
    await expect(decryptBackup(encrypted, PASSWORD)).resolves.toEqual(snapshot());
  });

  it("uses a fresh salt and IV for every export", async () => {
    const first = await encryptBackup(snapshot(), PASSWORD);
    const second = await encryptBackup(snapshot(), PASSWORD);

    expect(first).not.toBe(second);
  });

  it("does not reveal whether the password or encrypted bytes were wrong", async () => {
    const encrypted = await encryptBackup(snapshot(), PASSWORD);
    await expect(decryptBackup(encrypted, "错误密码也必须足够长-2026")).rejects.toSatisfy(
      expectBackupError("authentication_failed")
    );

    const envelope = JSON.parse(encrypted) as {
      payload: { ciphertext: string };
    };
    const first = envelope.payload.ciphertext[0];
    envelope.payload.ciphertext = `${first === "A" ? "B" : "A"}${envelope.payload.ciphertext.slice(1)}`;
    await expect(decryptBackup(JSON.stringify(envelope), PASSWORD)).rejects.toSatisfy(
      expectBackupError("authentication_failed")
    );
  });

  it("authenticates visible header metadata", async () => {
    const envelope = JSON.parse(await encryptBackup(snapshot(), PASSWORD)) as {
      createdAt: string;
    };
    envelope.createdAt = "2026-09-23T13:00:00+08:00";

    await expect(decryptBackup(JSON.stringify(envelope), PASSWORD)).rejects.toSatisfy(
      expectBackupError("authentication_failed")
    );
  });

  it("rejects unsupported versions and unsafe parameters before key derivation", async () => {
    const envelope = JSON.parse(await encryptBackup(snapshot(), PASSWORD)) as {
      version: number;
      crypto: { kdf: { iterations: number } };
    };
    envelope.version = 2;
    await expect(decryptBackup(JSON.stringify(envelope), PASSWORD)).rejects.toSatisfy(
      expectBackupError("unsupported_version")
    );

    envelope.version = 1;
    envelope.crypto.kdf.iterations = 1;
    await expect(decryptBackup(JSON.stringify(envelope), PASSWORD)).rejects.toSatisfy(
      expectBackupError("invalid_format")
    );
  });

  it("requires a strong export password and canonical binary fields", async () => {
    await expect(encryptBackup(snapshot(), "too-short")).rejects.toSatisfy(
      expectBackupError("weak_password")
    );

    const envelope = JSON.parse(await encryptBackup(snapshot(), PASSWORD)) as {
      crypto: { cipher: { iv: string } };
    };
    envelope.crypto.cipher.iv = "not base64";
    await expect(decryptBackup(JSON.stringify(envelope), PASSWORD)).rejects.toSatisfy(
      expectBackupError("invalid_format")
    );
  });
});
