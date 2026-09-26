import {
  CreateLifeNoteInputSchema,
  CreateLifeTaskInputSchema,
  CreateTransactionInputSchema,
  CreateWeightRecordInputSchema,
  UpdateLifeNoteInputSchema,
  UpdateLifeTaskInputSchema,
  UpdateWeightRecordInputSchema
} from "@life-assistant/contracts";
import { parseAmountCents, type TransactionDraft } from "../domain/ledger.js";
import type { NoteDraft } from "../domain/notes.js";
import type { TaskDraft } from "../domain/tasks.js";
import { parseWeightGrams, type WeightDraft } from "../domain/weights.js";
import { trashCutoff, type TrashRetentionDays } from "../domain/trash-retention.js";
import type {
  BackupRepositorySnapshot,
  TransactionsRepository
} from "../domain/transactions-repository.js";

export class TransactionsService {
  private writes: Promise<unknown> = Promise.resolve();

  constructor(
    private readonly repository: TransactionsRepository,
    private readonly now: () => Date = () => new Date()
  ) {}

  async list() {
    // Wait for pending writes before taking one coherent snapshot.
    await this.writes;
    return this.repository.list({ includeDeleted: true });
  }

  async listNotes() {
    await this.writes;
    return this.repository.listNotes({ includeDeleted: true });
  }

  async listTasks() {
    await this.writes;
    return this.repository.listTasks({ includeDeleted: true });
  }

  async listWeights() {
    await this.writes;
    return this.repository.listWeights({ includeDeleted: true });
  }

  readBackupSnapshot() {
    // A snapshot opens a database transaction, so keep it on the same queue as writes.
    // This waits for earlier mutations and prevents later mutations from overlapping it.
    return this.enqueue(() => this.repository.readBackupSnapshot());
  }

  restoreBackupSnapshot(snapshot: BackupRepositorySnapshot) {
    return this.enqueue(() => this.repository.restoreBackupSnapshot(snapshot));
  }

  create(draft: TransactionDraft, idempotencyKey: string) {
    const input = CreateTransactionInputSchema.safeParse({
      kind: draft.kind,
      amountCents: parseAmountCents(draft.amount),
      category: draft.category,
      note: draft.note.trim() || null,
      occurredAt: this.now().toISOString(),
      createdBy: "user",
      idempotencyKey
    });
    if (!input.success) throw new Error("请检查分类（1–40 字）和备注（最多 500 字）");
    return this.enqueue(() => this.repository.create(input.data));
  }

  createNote(draft: NoteDraft, idempotencyKey: string) {
    const input = CreateLifeNoteInputSchema.safeParse({
      ...draft,
      createdBy: "user",
      idempotencyKey
    });
    if (!input.success) throw new Error("请检查内容（1–5000 字）、标签（最多 10 个）和记录时间");
    return this.enqueue(() => this.repository.createNote(input.data));
  }

  updateNote(id: string, draft: NoteDraft) {
    const input = UpdateLifeNoteInputSchema.safeParse(draft);
    if (!input.success) throw new Error("请检查内容（1–5000 字）、标签（最多 10 个）和记录时间");
    return this.enqueue(() => this.repository.updateNote(id, input.data));
  }

  removeNote(id: string) {
    return this.enqueue(() => this.repository.softDeleteNote(id));
  }

  restoreNote(id: string) {
    return this.enqueue(() => this.repository.restoreNote(id));
  }

  hardDeleteNote(id: string) {
    return this.enqueue(() => this.repository.hardDeleteNote(id));
  }

  createTask(draft: TaskDraft, idempotencyKey: string) {
    const input = CreateLifeTaskInputSchema.safeParse({
      ...draft,
      createdBy: "user",
      idempotencyKey
    });
    if (!input.success) throw new Error("请检查标题（1–120 字）、说明（最多 2000 字）和截止时间");
    return this.enqueue(() => this.repository.createTask(input.data));
  }

  updateTask(id: string, draft: TaskDraft) {
    const input = UpdateLifeTaskInputSchema.safeParse(draft);
    if (!input.success) throw new Error("请检查标题（1–120 字）、说明（最多 2000 字）和截止时间");
    return this.enqueue(() => this.repository.updateTask(id, input.data));
  }

  completeTask(id: string) {
    return this.enqueue(() => this.repository.completeTask(id));
  }

  reopenTask(id: string) {
    return this.enqueue(() => this.repository.reopenTask(id));
  }

  removeTask(id: string) {
    return this.enqueue(() => this.repository.softDeleteTask(id));
  }

  restoreTask(id: string) {
    return this.enqueue(() => this.repository.restoreTask(id));
  }

  hardDeleteTask(id: string) {
    return this.enqueue(() => this.repository.hardDeleteTask(id));
  }

  createWeight(draft: WeightDraft, idempotencyKey: string) {
    const input = CreateWeightRecordInputSchema.safeParse({
      weightGrams: parseWeightGrams(draft.weight),
      note: draft.note,
      measuredAt: draft.measuredAt,
      createdBy: "user",
      idempotencyKey
    });
    if (!input.success) throw new Error("请检查体重（1–500 kg）、备注和测量时间");
    return this.enqueue(() => this.repository.createWeight(input.data));
  }

  updateWeight(id: string, draft: WeightDraft) {
    const input = UpdateWeightRecordInputSchema.safeParse({
      weightGrams: parseWeightGrams(draft.weight),
      note: draft.note,
      measuredAt: draft.measuredAt
    });
    if (!input.success) throw new Error("请检查体重（1–500 kg）、备注和测量时间");
    return this.enqueue(() => this.repository.updateWeight(id, input.data));
  }

  removeWeight(id: string) {
    return this.enqueue(() => this.repository.softDeleteWeight(id));
  }

  restoreWeight(id: string) {
    return this.enqueue(() => this.repository.restoreWeight(id));
  }

  hardDeleteWeight(id: string) {
    return this.enqueue(() => this.repository.hardDeleteWeight(id));
  }

  remove(id: string) {
    return this.enqueue(() => this.repository.softDelete(id));
  }

  restore(id: string) {
    return this.enqueue(() => this.repository.restore(id));
  }

  hardDelete(id: string) {
    return this.enqueue(() => this.repository.hardDelete(id));
  }

  emptyTrash() {
    return this.enqueue(() => this.repository.emptyTrash());
  }

  purgeExpired(days: TrashRetentionDays) {
    const cutoff = trashCutoff(this.now(), days);
    return cutoff ? this.enqueue(() => this.repository.purgeDeletedBefore(cutoff)) : Promise.resolve(0);
  }

  private enqueue<T>(operation: () => Promise<T>): Promise<T> {
    // Native SQLite cannot run overlapping transactions on one connection.
    const result = this.writes.then(operation);
    this.writes = result.catch(() => undefined);
    return result;
  }
}
