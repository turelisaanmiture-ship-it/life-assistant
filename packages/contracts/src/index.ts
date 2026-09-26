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

export const NoteKindSchema = z.enum(["life", "diary", "work", "memo"]);
export type NoteKind = z.infer<typeof NoteKindSchema>;

export const NoteTagSchema = z.string().trim().min(1).max(20);
export const NoteTagsSchema = z.array(NoteTagSchema).max(10).superRefine((tags, context) => {
  const normalized = new Set<string>();
  tags.forEach((tag, index) => {
    const key = tag.toLocaleLowerCase();
    if (normalized.has(key)) {
      context.addIssue({ code: "custom", path: [index], message: "标签不能重复" });
    }
    normalized.add(key);
  });
});

export const LifeNoteSchema = z.strictObject({
  id: z.uuid(),
  userId: z.uuid(),
  kind: NoteKindSchema,
  content: z.string().trim().min(1).max(5_000),
  tags: NoteTagsSchema,
  occurredAt: z.iso.datetime({ offset: true }),
  createdBy: z.enum(["user", "agent"]),
  idempotencyKey: z.string().trim().min(8).max(100).nullable(),
  createdAt: z.iso.datetime({ offset: true }),
  updatedAt: z.iso.datetime({ offset: true }),
  deletedAt: z.iso.datetime({ offset: true }).nullable()
});
export type LifeNote = z.infer<typeof LifeNoteSchema>;

export const CreateLifeNoteInputSchema = z.strictObject({
  kind: NoteKindSchema,
  content: z.string().trim().min(1).max(5_000),
  tags: NoteTagsSchema.default([]),
  occurredAt: z.iso.datetime({ offset: true }),
  createdBy: z.enum(["user", "agent"]).default("user"),
  idempotencyKey: z.string().trim().min(8).max(100).nullish().transform((value) => value ?? null)
});
export type CreateLifeNoteInput = z.input<typeof CreateLifeNoteInputSchema>;

export const UpdateLifeNoteInputSchema = z.strictObject({
  kind: NoteKindSchema.optional(),
  content: z.string().trim().min(1).max(5_000).optional(),
  tags: NoteTagsSchema.optional(),
  occurredAt: z.iso.datetime({ offset: true }).optional()
}).refine((value) => Object.keys(value).length > 0, "至少需要修改一个字段");
export type UpdateLifeNoteInput = z.infer<typeof UpdateLifeNoteInputSchema>;

export const LifeNoteListQuerySchema = z.strictObject({
  includeDeleted: z.coerce.boolean().default(false)
});
export type LifeNoteListQuery = z.output<typeof LifeNoteListQuerySchema>;

export const LifeTaskKindSchema = z.enum(["task", "goal"]);
export type LifeTaskKind = z.infer<typeof LifeTaskKindSchema>;

export const LifeTaskPrioritySchema = z.enum(["low", "medium", "high"]);
export type LifeTaskPriority = z.infer<typeof LifeTaskPrioritySchema>;

export const LifeTaskSchema = z.strictObject({
  id: z.uuid(),
  userId: z.uuid(),
  kind: LifeTaskKindSchema,
  title: z.string().trim().min(1).max(120),
  details: z.string().trim().max(2_000).nullable(),
  priority: LifeTaskPrioritySchema,
  dueAt: z.iso.datetime({ offset: true }).nullable(),
  completedAt: z.iso.datetime({ offset: true }).nullable(),
  createdBy: z.enum(["user", "agent"]),
  idempotencyKey: z.string().trim().min(8).max(100).nullable(),
  createdAt: z.iso.datetime({ offset: true }),
  updatedAt: z.iso.datetime({ offset: true }),
  deletedAt: z.iso.datetime({ offset: true }).nullable()
});
export type LifeTask = z.infer<typeof LifeTaskSchema>;

export const CreateLifeTaskInputSchema = z.strictObject({
  kind: LifeTaskKindSchema,
  title: z.string().trim().min(1).max(120),
  details: z.string().trim().max(2_000).nullish().transform((value) => value || null),
  priority: LifeTaskPrioritySchema.default("medium"),
  dueAt: z.iso.datetime({ offset: true }).nullish().transform((value) => value ?? null),
  createdBy: z.enum(["user", "agent"]).default("user"),
  idempotencyKey: z.string().trim().min(8).max(100).nullish().transform((value) => value ?? null)
});
export type CreateLifeTaskInput = z.input<typeof CreateLifeTaskInputSchema>;

export const UpdateLifeTaskInputSchema = z.strictObject({
  kind: LifeTaskKindSchema.optional(),
  title: z.string().trim().min(1).max(120).optional(),
  details: z.string().trim().max(2_000).nullable().optional(),
  priority: LifeTaskPrioritySchema.optional(),
  dueAt: z.iso.datetime({ offset: true }).nullable().optional()
}).refine((value) => Object.keys(value).length > 0, "至少需要修改一个字段");
export type UpdateLifeTaskInput = z.infer<typeof UpdateLifeTaskInputSchema>;

export const LifeTaskListQuerySchema = z.strictObject({
  includeDeleted: z.coerce.boolean().default(false)
});
export type LifeTaskListQuery = z.output<typeof LifeTaskListQuerySchema>;

export const WeightRecordSchema = z.strictObject({
  id: z.uuid(),
  userId: z.uuid(),
  weightGrams: z.number().int().min(1_000).max(500_000),
  note: z.string().trim().max(500).nullable(),
  measuredAt: z.iso.datetime({ offset: true }),
  createdBy: z.enum(["user", "agent"]),
  idempotencyKey: z.string().trim().min(8).max(100).nullable(),
  createdAt: z.iso.datetime({ offset: true }),
  updatedAt: z.iso.datetime({ offset: true }),
  deletedAt: z.iso.datetime({ offset: true }).nullable()
});
export type WeightRecord = z.infer<typeof WeightRecordSchema>;

export const CreateWeightRecordInputSchema = z.strictObject({
  weightGrams: z.number().int().min(1_000).max(500_000),
  note: z.string().trim().max(500).nullish().transform((value) => value || null),
  measuredAt: z.iso.datetime({ offset: true }),
  createdBy: z.enum(["user", "agent"]).default("user"),
  idempotencyKey: z.string().trim().min(8).max(100).nullish().transform((value) => value ?? null)
});
export type CreateWeightRecordInput = z.input<typeof CreateWeightRecordInputSchema>;

export const UpdateWeightRecordInputSchema = z.strictObject({
  weightGrams: z.number().int().min(1_000).max(500_000).optional(),
  note: z.string().trim().max(500).nullable().optional(),
  measuredAt: z.iso.datetime({ offset: true }).optional()
}).refine((value) => Object.keys(value).length > 0, "至少需要修改一个字段");
export type UpdateWeightRecordInput = z.infer<typeof UpdateWeightRecordInputSchema>;

export const WeightRecordListQuerySchema = z.strictObject({
  includeDeleted: z.coerce.boolean().default(false)
});
export type WeightRecordListQuery = z.output<typeof WeightRecordListQuerySchema>;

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

export const BackupAuditLogSchema = z.strictObject({
  id: z.uuid(),
  action: z.enum(["create", "update", "soft_delete", "restore"]),
  targetType: z.enum(["transaction", "note", "task", "weight"]),
  targetId: z.uuid(),
  before: z.union([TransactionSchema, LifeNoteSchema, LifeTaskSchema, WeightRecordSchema]).nullable(),
  after: z.union([TransactionSchema, LifeNoteSchema, LifeTaskSchema, WeightRecordSchema]).nullable(),
  createdAt: z.iso.datetime({ offset: true })
}).superRefine((value, context) => {
  if (value.before === null && value.after === null) {
    context.addIssue({
      code: "custom",
      message: "审计记录必须包含操作前或操作后的快照"
    });
  }
  if (value.before !== null && value.before.id !== value.targetId) {
    context.addIssue({ code: "custom", message: "操作前快照与审计目标不一致" });
  }
  if (value.after !== null && value.after.id !== value.targetId) {
    context.addIssue({ code: "custom", message: "操作后快照与审计目标不一致" });
  }
  for (const snapshot of [value.before, value.after]) {
    if (snapshot === null) continue;
    const actualType = "amountCents" in snapshot
      ? "transaction"
      : "content" in snapshot ? "note" : "title" in snapshot ? "task" : "weight";
    if (actualType !== value.targetType) {
      context.addIssue({ code: "custom", message: "审计快照类型与目标类型不一致" });
    }
  }
  if (value.action === "create" && (value.before !== null || value.after === null)) {
    context.addIssue({ code: "custom", message: "创建审计的快照状态无效" });
  }
  if (value.action !== "create" && (value.before === null || value.after === null)) {
    context.addIssue({ code: "custom", message: "变更审计必须包含操作前后快照" });
  }
});
export type BackupAuditLog = z.infer<typeof BackupAuditLogSchema>;

export const TrashRetentionDaysSchema = z.union([
  z.literal(7),
  z.literal(30),
  z.literal(90),
  z.null()
]);
export type TrashRetentionDays = z.infer<typeof TrashRetentionDaysSchema>;

export const BackupSnapshotV1Schema = z.strictObject({
  schemaVersion: z.literal(1),
  createdAt: z.iso.datetime({ offset: true }),
  app: z.strictObject({
    id: z.literal("life-assistant"),
    version: z.string().trim().min(1).max(50)
  }),
  databaseVersion: z.literal(1),
  data: z.strictObject({
    transactions: z.array(TransactionSchema),
    auditLogs: z.array(BackupAuditLogSchema),
    settings: z.strictObject({
      trashRetentionDays: TrashRetentionDaysSchema
    })
  })
}).superRefine((value, context) => {
  const transactionIds = new Set<string>();
  value.data.transactions.forEach((transaction, index) => {
    if (transactionIds.has(transaction.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "transactions", index, "id"],
        message: "备份中存在重复账目"
      });
    }
    transactionIds.add(transaction.id);
  });

  const auditIds = new Set<string>();
  value.data.auditLogs.forEach((audit, index) => {
    if (auditIds.has(audit.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "id"],
        message: "备份中存在重复审计记录"
      });
    }
    auditIds.add(audit.id);
    if (audit.targetType !== "transaction" || !transactionIds.has(audit.targetId)) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "targetId"],
        message: "审计记录指向不存在的账目"
      });
    }
  });
});
export type BackupSnapshotV1 = z.infer<typeof BackupSnapshotV1Schema>;

export const BackupSnapshotV2Schema = z.strictObject({
  schemaVersion: z.literal(2),
  createdAt: z.iso.datetime({ offset: true }),
  app: z.strictObject({
    id: z.literal("life-assistant"),
    version: z.string().trim().min(1).max(50)
  }),
  databaseVersion: z.literal(2),
  data: z.strictObject({
    transactions: z.array(TransactionSchema),
    notes: z.array(LifeNoteSchema),
    auditLogs: z.array(BackupAuditLogSchema),
    settings: z.strictObject({
      trashRetentionDays: TrashRetentionDaysSchema
    })
  })
}).superRefine((value, context) => {
  const targets = new Map<string, "transaction" | "note">();
  value.data.transactions.forEach((transaction, index) => {
    if (targets.has(transaction.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "transactions", index, "id"],
        message: "备份中存在重复记录标识"
      });
    }
    targets.set(transaction.id, "transaction");
  });
  value.data.notes.forEach((note, index) => {
    if (targets.has(note.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "notes", index, "id"],
        message: "备份中存在重复记录标识"
      });
    }
    targets.set(note.id, "note");
  });

  const auditIds = new Set<string>();
  value.data.auditLogs.forEach((audit, index) => {
    if (auditIds.has(audit.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "id"],
        message: "备份中存在重复审计记录"
      });
    }
    auditIds.add(audit.id);
    if (targets.get(audit.targetId) !== audit.targetType) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "targetId"],
        message: "审计记录指向不存在或类型不符的记录"
      });
    }
  });
});
export type BackupSnapshotV2 = z.infer<typeof BackupSnapshotV2Schema>;

export const BackupSnapshotV3Schema = z.strictObject({
  schemaVersion: z.literal(3),
  createdAt: z.iso.datetime({ offset: true }),
  app: z.strictObject({
    id: z.literal("life-assistant"),
    version: z.string().trim().min(1).max(50)
  }),
  databaseVersion: z.literal(3),
  data: z.strictObject({
    transactions: z.array(TransactionSchema),
    notes: z.array(LifeNoteSchema),
    tasks: z.array(LifeTaskSchema),
    auditLogs: z.array(BackupAuditLogSchema),
    settings: z.strictObject({
      trashRetentionDays: TrashRetentionDaysSchema
    })
  })
}).superRefine((value, context) => {
  const targets = new Map<string, "transaction" | "note" | "task">();
  const addTargets = (
    rows: Array<{ id: string }>,
    type: "transaction" | "note" | "task",
    path: "transactions" | "notes" | "tasks"
  ) => rows.forEach((row, index) => {
    if (targets.has(row.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", path, index, "id"],
        message: "备份中存在重复记录标识"
      });
    }
    targets.set(row.id, type);
  });
  addTargets(value.data.transactions, "transaction", "transactions");
  addTargets(value.data.notes, "note", "notes");
  addTargets(value.data.tasks, "task", "tasks");

  const auditIds = new Set<string>();
  value.data.auditLogs.forEach((audit, index) => {
    if (auditIds.has(audit.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "id"],
        message: "备份中存在重复审计记录"
      });
    }
    auditIds.add(audit.id);
    if (targets.get(audit.targetId) !== audit.targetType) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "targetId"],
        message: "审计记录指向不存在或类型不符的记录"
      });
    }
  });
});
export type BackupSnapshotV3 = z.infer<typeof BackupSnapshotV3Schema>;

export const BackupSnapshotV4Schema = z.strictObject({
  schemaVersion: z.literal(4),
  createdAt: z.iso.datetime({ offset: true }),
  app: z.strictObject({
    id: z.literal("life-assistant"),
    version: z.string().trim().min(1).max(50)
  }),
  databaseVersion: z.literal(4),
  data: z.strictObject({
    transactions: z.array(TransactionSchema),
    notes: z.array(LifeNoteSchema),
    tasks: z.array(LifeTaskSchema),
    weights: z.array(WeightRecordSchema),
    auditLogs: z.array(BackupAuditLogSchema),
    settings: z.strictObject({
      trashRetentionDays: TrashRetentionDaysSchema
    })
  })
}).superRefine((value, context) => {
  const targets = new Map<string, "transaction" | "note" | "task" | "weight">();
  const addTargets = (
    rows: Array<{ id: string }>,
    type: "transaction" | "note" | "task" | "weight",
    path: "transactions" | "notes" | "tasks" | "weights"
  ) => rows.forEach((row, index) => {
    if (targets.has(row.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", path, index, "id"],
        message: "备份中存在重复记录标识"
      });
    }
    targets.set(row.id, type);
  });
  addTargets(value.data.transactions, "transaction", "transactions");
  addTargets(value.data.notes, "note", "notes");
  addTargets(value.data.tasks, "task", "tasks");
  addTargets(value.data.weights, "weight", "weights");

  const auditIds = new Set<string>();
  value.data.auditLogs.forEach((audit, index) => {
    if (auditIds.has(audit.id)) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "id"],
        message: "备份中存在重复审计记录"
      });
    }
    auditIds.add(audit.id);
    if (targets.get(audit.targetId) !== audit.targetType) {
      context.addIssue({
        code: "custom",
        path: ["data", "auditLogs", index, "targetId"],
        message: "审计记录指向不存在或类型不符的记录"
      });
    }
  });
});
export type BackupSnapshotV4 = z.infer<typeof BackupSnapshotV4Schema>;

export const BackupSnapshotSchema = z.union([
  BackupSnapshotV1Schema,
  BackupSnapshotV2Schema,
  BackupSnapshotV3Schema,
  BackupSnapshotV4Schema
]);
export type BackupSnapshot = z.infer<typeof BackupSnapshotSchema>;

export const BackupEnvelopeHeaderV1Schema = z.strictObject({
  format: z.literal("life-assistant-encrypted-backup"),
  version: z.literal(1),
  createdAt: z.iso.datetime({ offset: true }),
  crypto: z.strictObject({
    kdf: z.strictObject({
      algorithm: z.literal("PBKDF2"),
      hash: z.literal("SHA-256"),
      iterations: z.literal(600_000),
      salt: z.string().min(1)
    }),
    cipher: z.strictObject({
      algorithm: z.literal("AES-GCM"),
      keyLength: z.literal(256),
      iv: z.string().min(1),
      tagLength: z.literal(128)
    })
  })
});
export type BackupEnvelopeHeaderV1 = z.infer<typeof BackupEnvelopeHeaderV1Schema>;

export const BackupEnvelopeV1Schema = BackupEnvelopeHeaderV1Schema.extend({
  payload: z.strictObject({
    encoding: z.literal("base64"),
    ciphertext: z.string().min(1)
  })
});
export type BackupEnvelopeV1 = z.infer<typeof BackupEnvelopeV1Schema>;

export interface ApiErrorBody {
  code: string;
  message: string;
  details?: unknown;
  traceId?: string;
}
