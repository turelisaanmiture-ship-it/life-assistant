import { describe, expect, it } from "vitest";
import {
  BackupEnvelopeV1Schema,
  BackupSnapshotV1Schema,
  CreateTransactionInputSchema,
  TransactionListQuerySchema
} from "../src/index.js";

describe("transaction contracts", () => {
  it("normalizes nullable fields", () => {
    const value = CreateTransactionInputSchema.parse({
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00"
    });

    expect(value.note).toBeNull();
    expect(value.idempotencyKey).toBeNull();
    expect(value.createdBy).toBe("user");
  });

  it("rejects non-positive money values", () => {
    const result = CreateTransactionInputSchema.safeParse({
      kind: "expense",
      amountCents: 0,
      category: "餐饮",
      occurredAt: "2026-09-17T12:00:00+08:00"
    });

    expect(result.success).toBe(false);
  });

  it("rejects an inverted date range", () => {
    const result = TransactionListQuerySchema.safeParse({
      from: "2026-09-18T00:00:00+08:00",
      to: "2026-09-17T00:00:00+08:00"
    });

    expect(result.success).toBe(false);
  });

  it("validates the versioned backup snapshot", () => {
    const transaction = {
      id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      note: "午饭",
      occurredAt: "2026-09-22T12:00:00+08:00",
      createdBy: "user",
      idempotencyKey: "backup-test-1",
      createdAt: "2026-09-22T12:00:00+08:00",
      updatedAt: "2026-09-22T12:00:00+08:00",
      deletedAt: null
    } as const;

    expect(BackupSnapshotV1Schema.safeParse({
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
    }).success).toBe(true);
  });

  it("rejects unsafe backup crypto parameters", () => {
    const result = BackupEnvelopeV1Schema.safeParse({
      format: "life-assistant-encrypted-backup",
      version: 1,
      createdAt: "2026-09-22T13:00:00+08:00",
      crypto: {
        kdf: {
          algorithm: "PBKDF2",
          hash: "SHA-256",
          iterations: 1,
          salt: "AA=="
        },
        cipher: {
          algorithm: "AES-GCM",
          keyLength: 256,
          iv: "AA==",
          tagLength: 128
        }
      },
      payload: { encoding: "base64", ciphertext: "AA==" }
    });

    expect(result.success).toBe(false);
  });

  it("rejects orphaned backup audit records", () => {
    const orphan = {
      id: "63e4ba30-848c-48b3-9ce3-00d7f86a9ea5",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "expense",
      amountCents: 1800,
      category: "餐饮",
      note: null,
      occurredAt: "2026-09-22T12:00:00+08:00",
      createdBy: "user",
      idempotencyKey: "backup-test-2",
      createdAt: "2026-09-22T12:00:00+08:00",
      updatedAt: "2026-09-22T12:00:00+08:00",
      deletedAt: null
    };
    const result = BackupSnapshotV1Schema.safeParse({
      schemaVersion: 1,
      createdAt: "2026-09-22T13:00:00+08:00",
      app: { id: "life-assistant", version: "0.3.0" },
      databaseVersion: 1,
      data: {
        transactions: [],
        auditLogs: [{
          id: "b4783a6a-eae6-49a1-84fe-37c33b7a30bb",
          action: "create",
          targetType: "transaction",
          targetId: orphan.id,
          before: null,
          after: orphan,
          createdAt: "2026-09-22T12:00:00+08:00"
        }],
        settings: { trashRetentionDays: null }
      }
    });

    expect(result.success).toBe(false);
  });
});
