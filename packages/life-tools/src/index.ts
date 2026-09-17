import { CreateTransactionInputSchema } from "@life-assistant/contracts";

export const recordTransactionTool = {
  name: "record_transaction",
  description: "记录一笔明确的收入或支出。该工具只记录信息，不执行真实付款。",
  inputSchema: CreateTransactionInputSchema,
  risk: "write-low" as const,
  requiresConfirmation: false
};

export type LifeToolDefinition = typeof recordTransactionTool;
