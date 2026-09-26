import "fake-indexeddb/auto";
import { describe, expect, it } from "vitest";
import { IndexedDbTransactionsStore } from "./indexeddb-transactions-store.js";

describe("IndexedDbTransactionsStore", () => {
  it("persists, deduplicates, summarizes, deletes and restores locally", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();

    const input = {
      kind: "expense" as const,
      amountCents: 1800,
      category: "餐饮",
      note: "离线测试",
      occurredAt: "2026-09-21T12:00:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "indexeddb-test-key"
    };
    const created = await store.create(input);
    const duplicate = await store.create(input);

    expect(duplicate.id).toBe(created.id);
    expect(await store.summary({
      from: "2026-09-21T00:00:00.000Z",
      to: "2026-09-22T00:00:00.000Z",
      includeDeleted: false
    })).toEqual({ incomeCents: 0, expenseCents: 1800, balanceCents: -1800 });

    await store.softDelete(created.id);
    expect(await store.list()).toHaveLength(0);

    await store.restore(created.id);
    const reopened = new IndexedDbTransactionsStore();
    await reopened.initialize();
    expect(await reopened.list()).toHaveLength(1);
  });

  it("permanently deletes only trash and removes matching audit snapshots", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const input = {
      kind: "expense" as const,
      amountCents: 2900,
      category: "测试",
      note: "彻底删除",
      occurredAt: "2026-09-22T12:00:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "indexeddb-hard-delete-key"
    };
    const created = await store.create(input);
    await expect(store.hardDelete(created.id)).rejects.toThrow("只能彻底删除回收站中的记录");
    await store.softDelete(created.id);
    await store.hardDelete(created.id);
    expect((await store.list({ includeDeleted: true })).some((row) => row.id === created.id)).toBe(false);

    const audits = await new Promise<Array<{ targetId?: string }>>((resolve, reject) => {
      const request = indexedDB.open("life-assistant");
      request.onerror = () => reject(request.error);
      request.onsuccess = () => {
        const database = request.result;
        const rows = database.transaction("audit_logs").objectStore("audit_logs").getAll();
        rows.onerror = () => reject(rows.error);
        rows.onsuccess = () => { resolve(rows.result); database.close(); };
      };
    });
    expect(audits.some((row) => row.targetId === created.id)).toBe(false);
  });

  it("purges expired trash and can empty all remaining trash", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const create = (key: string) => store.create({
      kind: "income",
      amountCents: 100,
      category: "测试",
      note: key,
      occurredAt: "2026-09-22T12:00:00.000Z",
      createdBy: "user",
      idempotencyKey: key
    });
    const expired = await create("indexeddb-expired-key");
    await store.softDelete(expired.id);
    expect(await store.purgeDeletedBefore("1970-01-01T00:00:00.000Z")).toBe(0);
    expect(await store.purgeDeletedBefore("9999-01-01T00:00:00.000Z")).toBe(1);

    const remaining = await create("indexeddb-empty-trash-key");
    await store.softDelete(remaining.id);
    expect(await store.emptyTrash()).toBe(1);
    expect((await store.list({ includeDeleted: true })).some((row) => row.id === remaining.id)).toBe(false);
  });

  it("creates, updates, deduplicates, deletes and restores notes with audit history", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const input = {
      kind: "diary" as const,
      content: "阶段三的第一条随手记",
      tags: ["开发", "测试"],
      occurredAt: "2026-09-23T12:00:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "indexeddb-note-key"
    };
    const created = await store.createNote(input);
    expect((await store.createNote(input)).id).toBe(created.id);
    const updated = await store.updateNote(created.id, {
      kind: "work",
      content: "随手记已经支持编辑",
      tags: ["开发"],
      occurredAt: input.occurredAt
    });
    expect(updated).toMatchObject({ kind: "work", content: "随手记已经支持编辑", tags: ["开发"] });
    await store.softDeleteNote(created.id);
    expect(await store.listNotes()).toHaveLength(0);
    expect(await store.listNotes({ includeDeleted: true })).toEqual([
      expect.objectContaining({ id: created.id, deletedAt: expect.any(String) })
    ]);
    await store.restoreNote(created.id);
    expect(await store.listNotes()).toEqual([expect.objectContaining({ id: created.id })]);
    const snapshot = await store.readBackupSnapshot();
    expect(snapshot.databaseVersion).toBe(4);
    if (snapshot.databaseVersion !== 4) throw new Error("expected database version 4");
    expect(snapshot.notes).toContainEqual(expect.objectContaining({ id: created.id }));
    expect(snapshot.auditLogs).toContainEqual(expect.objectContaining({
      action: "update",
      targetType: "note",
      targetId: created.id
    }));
  });

  it("reads records and audit history from one readonly backup transaction", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const created = await store.create({
      kind: "expense",
      amountCents: 880,
      category: "备份",
      note: "一致性快照",
      occurredAt: "2026-09-22T12:00:00.000Z",
      createdBy: "user",
      idempotencyKey: "indexeddb-backup-snapshot"
    });

    const snapshot = await store.readBackupSnapshot();

    expect(snapshot.databaseVersion).toBe(4);
    expect(snapshot.transactions).toContainEqual(created);
    expect(snapshot.auditLogs).toContainEqual(expect.objectContaining({
      action: "create",
      targetType: "transaction",
      targetId: created.id,
      before: null,
      after: created
    }));
  });

  it("atomically replaces records and audit history from a backup snapshot", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const old = await store.create({
      kind: "expense", amountCents: 100, category: "旧数据", note: null,
      occurredAt: "2026-09-20T12:00:00.000Z", createdBy: "user",
      idempotencyKey: "before-restore"
    });
    const restored = {
      id: "139f8538-9b01-4c09-98c2-75801be94cc0",
      userId: old.userId,
      kind: "income" as const,
      amountCents: 8800,
      category: "恢复数据",
      note: "来自备份",
      occurredAt: "2026-09-23T08:00:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "restored-record",
      createdAt: "2026-09-23T08:00:00.000Z",
      updatedAt: "2026-09-23T08:00:00.000Z",
      deletedAt: null
    };
    const audit = {
      id: "2f22f441-8cf7-490a-b6f0-b2af76050a13",
      action: "create" as const,
      targetType: "transaction" as const,
      targetId: restored.id,
      before: null,
      after: restored,
      createdAt: restored.createdAt
    };

    await store.restoreBackupSnapshot({ databaseVersion: 1, transactions: [restored], auditLogs: [audit] });

    expect(await store.readBackupSnapshot()).toEqual({
      databaseVersion: 4,
      transactions: [restored],
      notes: [],
      tasks: [],
      weights: [],
      auditLogs: [audit]
    });
  });

  it("restores version-2 notes and their audit records", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const restoredNote = {
      id: "29522c3f-84b8-4334-8c02-5a455d64a68c",
      userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
      kind: "memo" as const,
      content: "来自 v2 备份的随手记",
      tags: ["恢复"],
      occurredAt: "2026-09-23T08:30:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "restored-note-record",
      createdAt: "2026-09-23T08:30:00.000Z",
      updatedAt: "2026-09-23T08:30:00.000Z",
      deletedAt: null
    };
    const audit = {
      id: "1c78c76e-8ca2-4fcf-badc-67ba776a6605",
      action: "create" as const,
      targetType: "note" as const,
      targetId: restoredNote.id,
      before: null,
      after: restoredNote,
      createdAt: restoredNote.createdAt
    };
    await store.restoreBackupSnapshot({
      databaseVersion: 2,
      transactions: [],
      notes: [restoredNote],
      auditLogs: [audit]
    });
    expect(await store.listNotes()).toEqual([restoredNote]);
    expect(await store.readBackupSnapshot()).toEqual({
      databaseVersion: 4,
      transactions: [],
      notes: [restoredNote],
      tasks: [],
      weights: [],
      auditLogs: [audit]
    });
  });

  it("creates, edits, completes, reopens and restores tasks with audit history", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const input = {
      kind: "task" as const,
      title: "预约年度体检",
      details: "带上既往检查结果",
      priority: "high" as const,
      dueAt: "2026-10-01T08:00:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "indexeddb-task-key"
    };
    const created = await store.createTask(input);
    expect((await store.createTask(input)).id).toBe(created.id);
    expect(await store.updateTask(created.id, { title: "预约全身体检", kind: "goal" }))
      .toMatchObject({ title: "预约全身体检", kind: "goal" });
    expect(await store.completeTask(created.id)).toMatchObject({ completedAt: expect.any(String) });
    expect(await store.reopenTask(created.id)).toMatchObject({ completedAt: null });
    await store.softDeleteTask(created.id);
    expect(await store.listTasks()).toHaveLength(0);
    await store.restoreTask(created.id);
    expect(await store.listTasks()).toContainEqual(expect.objectContaining({ id: created.id }));
    const snapshot = await store.readBackupSnapshot();
    if (snapshot.databaseVersion !== 4) throw new Error("expected database version 4");
    expect(snapshot.tasks).toContainEqual(expect.objectContaining({ id: created.id }));
    expect(snapshot.auditLogs).toContainEqual(expect.objectContaining({ targetType: "task", targetId: created.id }));
  });

  it("creates, edits, deduplicates, deletes and restores weight records with audit history", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const input = {
      weightGrams: 68_500,
      note: "晨起空腹",
      measuredAt: "2026-09-24T06:30:00.000Z",
      createdBy: "user" as const,
      idempotencyKey: "indexeddb-weight-key"
    };
    const created = await store.createWeight(input);
    expect((await store.createWeight(input)).id).toBe(created.id);
    expect(await store.updateWeight(created.id, { weightGrams: 68_200, note: "复测" }))
      .toMatchObject({ weightGrams: 68_200, note: "复测" });
    await store.softDeleteWeight(created.id);
    expect(await store.listWeights()).toHaveLength(0);
    expect(await store.listWeights({ includeDeleted: true })).toContainEqual(
      expect.objectContaining({ id: created.id, deletedAt: expect.any(String) })
    );
    await store.restoreWeight(created.id);
    expect(await store.listWeights()).toContainEqual(expect.objectContaining({ id: created.id }));
    const snapshot = await store.readBackupSnapshot();
    if (snapshot.databaseVersion !== 4) throw new Error("expected database version 4");
    expect(snapshot.weights).toContainEqual(expect.objectContaining({ id: created.id, weightGrams: 68_200 }));
    expect(snapshot.auditLogs).toContainEqual(expect.objectContaining({
      action: "update",
      targetType: "weight",
      targetId: created.id
    }));
  });

  it("keeps the current database when a restore insert violates a constraint", async () => {
    const store = new IndexedDbTransactionsStore();
    await store.initialize();
    const current = await store.create({
      kind: "expense", amountCents: 100, category: "保留数据", note: null,
      occurredAt: "2026-09-20T12:00:00.000Z", createdBy: "user",
      idempotencyKey: "current-before-failed-restore"
    });
    const duplicate = { ...current, id: "36ff82a5-2e6e-4a07-bfca-9968b27be083" };
    const before = await store.readBackupSnapshot();

    await expect(store.restoreBackupSnapshot({
      databaseVersion: 1,
      transactions: [current, duplicate],
      auditLogs: []
    })).rejects.toThrow();

    expect(await store.readBackupSnapshot()).toEqual(before);
  });
});
