import { z } from "zod";

export const TransactionKindSchema = z.enum(["expense", "income"]);
export type TransactionKind = z.infer<typeof TransactionKindSchema>;

export const TransactionSchema = z.object({
  id: z.uuid(),
  userId: z.uuid(),
  kind: TransactionKindSchema,
  amountCents: z.number().int().positive().max(999_999_999_99),
  category: z.string().trim().min(1).max(40),
  note: z.string().trim().max(500).nullable(),
  occurredAt: z.iso.datetime({ offset: true }),
  createdBy: z.enum(["user", "agent"]),
  idempotencyKey: z.string().trim().min(8).max(100).nullable(),
  createdAt: z.iso.datetime({ offset: true }),
  updatedAt: z.iso.datetime({ offset: true }),
  deletedAt: z.iso.datetime({ offset: true }).nullable()
});
export type Transaction = z.infer<typeof TransactionSchema>;

export const CreateTransactionInputSchema = z.object({
  kind: TransactionKindSchema,
  amountCents: z.number().int().positive().max(999_999_999_99),
  category: z.string().trim().min(1).max(40),
  note: z.string().trim().max(500).nullish().transform((value) => value ?? null),
  occurredAt: z.iso.datetime({ offset: true }),
  createdBy: z.enum(["user", "agent"]).default("user"),
  idempotencyKey: z.string().trim().min(8).max(100).nullish().transform((value) => value ?? null)
});
export type CreateTransactionInput = z.input<typeof CreateTransactionInputSchema>;
export type ParsedCreateTransactionInput = z.output<typeof CreateTransactionInputSchema>;

export const UpdateTransactionInputSchema = z.object({
  kind: TransactionKindSchema.optional(),
  amountCents: z.number().int().positive().max(999_999_999_99).optional(),
  category: z.string().trim().min(1).max(40).optional(),
  note: z.string().trim().max(500).nullable().optional(),
  occurredAt: z.iso.datetime({ offset: true }).optional()
}).refine((value) => Object.keys(value).length > 0, "至少需要修改一个字段");
export type UpdateTransactionInput = z.infer<typeof UpdateTransactionInputSchema>;

export const TransactionListQuerySchema = z.object({
  from: z.iso.datetime({ offset: true }).optional(),
  to: z.iso.datetime({ offset: true }).optional(),
  includeDeleted: z.coerce.boolean().default(false)
}).refine((value) => !value.from || !value.to || value.from <= value.to, "开始时间不能晚于结束时间");
export type TransactionListQuery = z.output<typeof TransactionListQuerySchema>;

export const TransactionSummarySchema = z.object({
  incomeCents: z.number().int().nonnegative(),
  expenseCents: z.number().int().nonnegative(),
  balanceCents: z.number().int()
});
export type TransactionSummary = z.infer<typeof TransactionSummarySchema>;

export interface ApiErrorBody {
  code: string;
  message: string;
  details?: unknown;
  traceId?: string;
}
