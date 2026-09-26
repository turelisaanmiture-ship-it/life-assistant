import { describe, expect, it, vi } from "vitest";
import { TransactionsService } from "./transactions-service.js";
import type { TransactionsRepository } from "../domain/transactions-repository.js";
import type { LifeNote, LifeTask, Transaction, WeightRecord } from "@life-assistant/contracts";

const draft = { kind: "expense" as const, amount: "0.29", category: " 餐饮 ", note: " 午饭 " };
function repository() {
  return {
    list: vi.fn(async () => []),
    summary: vi.fn(),
    create: vi.fn(async (input) => input as Transaction),
    softDelete: vi.fn(),
    restore: vi.fn(),
    hardDelete: vi.fn(async () => undefined),
    emptyTrash: vi.fn(async () => 0),
    purgeDeletedBefore: vi.fn(async () => 0),
    listNotes: vi.fn(async () => []),
    createNote: vi.fn(async (input) => input as LifeNote),
    updateNote: vi.fn(async (_id, input) => input as LifeNote),
    softDeleteNote: vi.fn(),
    restoreNote: vi.fn(),
    hardDeleteNote: vi.fn(async () => undefined),
    listTasks: vi.fn(async () => []),
    createTask: vi.fn(async (input) => input as LifeTask),
    updateTask: vi.fn(async (_id, input) => input as LifeTask),
    completeTask: vi.fn(),
    reopenTask: vi.fn(),
    softDeleteTask: vi.fn(),
    restoreTask: vi.fn(),
    hardDeleteTask: vi.fn(async () => undefined),
    listWeights: vi.fn(async () => []),
    createWeight: vi.fn(async (input) => input as WeightRecord),
    updateWeight: vi.fn(async (_id, input) => input as WeightRecord),
    softDeleteWeight: vi.fn(),
    restoreWeight: vi.fn(),
    hardDeleteWeight: vi.fn(async () => undefined),
    readBackupSnapshot: vi.fn(async () => ({
      databaseVersion: 1 as const,
      transactions: [],
      auditLogs: []
    })),
    restoreBackupSnapshot: vi.fn(async () => undefined)
  } satisfies TransactionsRepository;
}

describe("TransactionsService", () => {
  it("validates and normalizes manual commands at the application boundary", async () => {
    const store = repository();
    const service = new TransactionsService(store, () => new Date("2026-09-22T12:00:00Z"));
    await service.create(draft, "test-command-key");
    expect(store.create).toHaveBeenCalledWith({
      kind: "expense", amountCents: 29, category: "餐饮", note: "午饭",
      occurredAt: "2026-09-22T12:00:00.000Z", createdBy: "user", idempotencyKey: "test-command-key"
    });
    expect(() => service.create({ ...draft, amount: "1.001" }, "test-command-key")).toThrow();
    expect(() => service.create({ ...draft, category: " " }, "test-command-key")).toThrow();
    expect(store.create).toHaveBeenCalledTimes(1);
  });

  it("serializes writes and allows the next command after a failed one", async () => {
    const store = repository();
    let release!: () => void;
    const pending = new Promise<void>((resolve) => { release = resolve; });
    store.softDelete.mockImplementation(async () => { await pending; throw new Error("write failed"); });
    store.restore.mockResolvedValue({ id: "restored" });
    const service = new TransactionsService(store);
    const first = service.remove("first").catch((error: Error) => error.message);
    const second = service.restore("second");
    await Promise.resolve();
    expect(store.restore).not.toHaveBeenCalled();
    release();
    expect(await first).toBe("write failed");
    await second;
    expect(store.restore).toHaveBeenCalledWith("second");
  });

  it("waits for queued writes and lists deleted records in the same snapshot", async () => {
    const store = repository();
    const service = new TransactionsService(store);
    const write = service.create(draft, "test-command-key");
    const read = service.list();
    await write;
    await read;
    expect(store.list).toHaveBeenCalledWith({ includeDeleted: true });
    expect(store.summary).not.toHaveBeenCalled();
  });

  it("serializes a backup snapshot between earlier and later writes", async () => {
    const store = repository();
    let releaseWrite!: () => void;
    const writePending = new Promise<void>((resolve) => { releaseWrite = resolve; });
    store.create.mockImplementation(async (input) => {
      await writePending;
      return input as Transaction;
    });
    let snapshotStarted!: () => void;
    const started = new Promise<void>((resolve) => { snapshotStarted = resolve; });
    let releaseSnapshot!: () => void;
    const snapshotPending = new Promise<void>((resolve) => { releaseSnapshot = resolve; });
    store.readBackupSnapshot.mockImplementation(async () => {
      snapshotStarted();
      await snapshotPending;
      return { databaseVersion: 1, transactions: [], auditLogs: [] };
    });
    const service = new TransactionsService(store);
    const write = service.create(draft, "backup-queue-key");
    const snapshot = service.readBackupSnapshot();
    await Promise.resolve();
    expect(store.readBackupSnapshot).not.toHaveBeenCalled();
    releaseWrite();
    await write;
    await started;
    const laterWrite = service.restore("after-backup");
    await Promise.resolve();
    expect(store.restore).not.toHaveBeenCalled();
    releaseSnapshot();
    await snapshot;
    await laterWrite;
    expect(store.readBackupSnapshot).toHaveBeenCalledOnce();
    expect(store.restore).toHaveBeenCalledWith("after-backup");
  });

  it("uses one serialized boundary for irreversible deletion and timed cleanup", async () => {
    const store = repository();
    store.emptyTrash.mockResolvedValue(3);
    store.purgeDeletedBefore.mockResolvedValue(2);
    const service = new TransactionsService(store, () => new Date("2026-09-22T12:00:00.000Z"));
    await service.hardDelete("deleted-row");
    expect(store.hardDelete).toHaveBeenCalledWith("deleted-row");
    await expect(service.emptyTrash()).resolves.toBe(3);
    await expect(service.purgeExpired(30)).resolves.toBe(2);
    expect(store.purgeDeletedBefore).toHaveBeenCalledWith("2026-08-23T12:00:00.000Z");
    await expect(service.purgeExpired(null)).resolves.toBe(0);
    expect(store.purgeDeletedBefore).toHaveBeenCalledTimes(1);
  });

  it("validates note commands and keeps them on the same write queue", async () => {
    const store = repository();
    const service = new TransactionsService(store);
    const draft = {
      kind: "diary" as const,
      content: " 今天完成了阶段三 ",
      tags: ["开发"],
      occurredAt: "2026-09-23T12:00:00.000Z"
    };
    await service.createNote(draft, "note-command-key");
    expect(store.createNote).toHaveBeenCalledWith({
      ...draft,
      content: "今天完成了阶段三",
      createdBy: "user",
      idempotencyKey: "note-command-key"
    });
    await service.updateNote("note-id", { ...draft, content: "修改后的内容" });
    expect(store.updateNote).toHaveBeenCalledWith("note-id", { ...draft, content: "修改后的内容" });
    expect(() => service.createNote({ ...draft, content: " " }, "note-command-key")).toThrow();
  });

  it("validates task commands and serializes complete and reopen operations", async () => {
    const store = repository();
    const service = new TransactionsService(store);
    const draft = {
      kind: "goal" as const,
      title: " 完成半程马拉松 ",
      details: "每周训练",
      priority: "high" as const,
      dueAt: null
    };
    await service.createTask(draft, "task-command-key");
    expect(store.createTask).toHaveBeenCalledWith({
      ...draft,
      title: "完成半程马拉松",
      createdBy: "user",
      idempotencyKey: "task-command-key"
    });
    await service.completeTask("task-id");
    await service.reopenTask("task-id");
    expect(store.completeTask).toHaveBeenCalledWith("task-id");
    expect(store.reopenTask).toHaveBeenCalledWith("task-id");
    expect(() => service.createTask({ ...draft, title: " " }, "task-command-key")).toThrow();
  });

  it("stores weight as exact grams and validates its range", async () => {
    const store = repository();
    const service = new TransactionsService(store);
    const draft = {
      weight: "68.125",
      note: "晨起空腹",
      measuredAt: "2026-09-24T06:30:00.000Z"
    };
    await service.createWeight(draft, "weight-command-key");
    expect(store.createWeight).toHaveBeenCalledWith({
      weightGrams: 68_125,
      note: "晨起空腹",
      measuredAt: draft.measuredAt,
      createdBy: "user",
      idempotencyKey: "weight-command-key"
    });
    await service.updateWeight("weight-id", { ...draft, weight: "67.8" });
    expect(store.updateWeight).toHaveBeenCalledWith("weight-id", {
      weightGrams: 67_800,
      note: "晨起空腹",
      measuredAt: draft.measuredAt
    });
    expect(() => service.createWeight({ ...draft, weight: "500.001" }, "invalid-key")).toThrow();
  });
});
