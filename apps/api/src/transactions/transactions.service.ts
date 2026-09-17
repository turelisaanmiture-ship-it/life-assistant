import { BadRequestException, Inject, Injectable, NotFoundException } from "@nestjs/common";
import {
  CreateTransactionInputSchema,
  TransactionListQuerySchema,
  UpdateTransactionInputSchema,
  type Transaction,
  type TransactionSummary
} from "@life-assistant/contracts";
import { AuditService } from "../audit/audit.service.js";
import { TRANSACTIONS_REPOSITORY, type TransactionsRepository } from "./transactions.repository.js";

@Injectable()
export class TransactionsService {
  constructor(
    @Inject(TRANSACTIONS_REPOSITORY) private readonly repository: TransactionsRepository,
    private readonly audit: AuditService
  ) {}

  async create(userId: string, body: unknown): Promise<Transaction> {
    const input = this.parse(CreateTransactionInputSchema.safeParse(body));
    if (input.idempotencyKey) {
      const existing = await this.repository.findByIdempotencyKey(userId, input.idempotencyKey);
      if (existing) return existing;
    }
    const created = await this.repository.create(userId, input);
    this.audit.record({ userId, action: "create", targetType: "transaction", targetId: created.id, before: null, after: created });
    return created;
  }

  async list(userId: string, query: unknown): Promise<Transaction[]> {
    return this.repository.list(userId, this.parse(TransactionListQuerySchema.safeParse(query)));
  }

  async summary(userId: string, query: unknown): Promise<TransactionSummary> {
    const rows = await this.list(userId, query);
    const incomeCents = rows.filter((row) => row.kind === "income").reduce((sum, row) => sum + row.amountCents, 0);
    const expenseCents = rows.filter((row) => row.kind === "expense").reduce((sum, row) => sum + row.amountCents, 0);
    return { incomeCents, expenseCents, balanceCents: incomeCents - expenseCents };
  }

  async update(userId: string, id: string, body: unknown): Promise<Transaction> {
    const before = await this.requireTransaction(userId, id);
    const input = this.parse(UpdateTransactionInputSchema.safeParse(body));
    const after = await this.repository.update(userId, id, input);
    if (!after) throw new NotFoundException("账目不存在或已删除");
    this.audit.record({ userId, action: "update", targetType: "transaction", targetId: id, before, after });
    return after;
  }

  async softDelete(userId: string, id: string): Promise<Transaction> {
    const before = await this.requireTransaction(userId, id);
    const after = await this.repository.softDelete(userId, id);
    if (!after) throw new NotFoundException("账目不存在或已删除");
    this.audit.record({ userId, action: "soft_delete", targetType: "transaction", targetId: id, before, after });
    return after;
  }

  async restore(userId: string, id: string): Promise<Transaction> {
    const before = await this.repository.findById(userId, id);
    if (!before?.deletedAt) throw new NotFoundException("回收站中没有这条账目");
    const after = await this.repository.restore(userId, id);
    if (!after) throw new NotFoundException("账目无法恢复");
    this.audit.record({ userId, action: "restore", targetType: "transaction", targetId: id, before, after });
    return after;
  }

  private async requireTransaction(userId: string, id: string): Promise<Transaction> {
    const row = await this.repository.findById(userId, id);
    if (!row || row.deletedAt) throw new NotFoundException("账目不存在或已删除");
    return row;
  }

  private parse<T>(result: { success: true; data: T } | { success: false; error: { flatten(): unknown } }): T {
    if (!result.success) throw new BadRequestException({ code: "VALIDATION_ERROR", details: result.error.flatten() });
    return result.data;
  }
}
