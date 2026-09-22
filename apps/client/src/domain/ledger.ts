import type { Transaction, TransactionKind, TransactionSummary } from "@life-assistant/contracts";

export interface TransactionDraft {
  kind: TransactionKind;
  amount: string;
  category: string;
  note: string;
}

/** Parse decimal text into integer cents, without floating-point rounding. */
export function parseAmountCents(value: string): number {
  const amount = value.trim();
  if (!/^\d{1,9}(?:\.\d{1,2})?$/.test(amount)) {
    throw new Error("金额需为数字，最多两位小数，且不超过 999999999.99 元");
  }
  const [whole = "", fraction = ""] = amount.split(".");
  const cents = Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
  if (cents <= 0) throw new Error("金额必须大于零");
  return cents;
}

export function localDayRange(now: Date): { from: string; to: string } {
  return {
    from: new Date(now.getFullYear(), now.getMonth(), now.getDate()).toISOString(),
    to: new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1).toISOString()
  };
}

export function ledgerView(rows: Transaction[], now: Date) {
  const range = localDayRange(now);
  const active = rows.filter((row) => !row.deletedAt);
  const deleted = rows.filter((row) => row.deletedAt);
  const today = active.filter((row) => row.occurredAt >= range.from && row.occurredAt < range.to);
  const summary: TransactionSummary = { incomeCents: 0, expenseCents: 0, balanceCents: 0 };
  for (const row of today) {
    if (row.kind === "income") summary.incomeCents += row.amountCents;
    else summary.expenseCents += row.amountCents;
  }
  summary.balanceCents = summary.incomeCents - summary.expenseCents;
  return { active, deleted, today, summary };
}

export function searchTransactions(rows: Transaction[], keyword: string): Transaction[] {
  const needle = keyword.trim().toLocaleLowerCase();
  return needle ? rows.filter((row) =>
    [row.category, row.note ?? ""].some((text) => text.toLocaleLowerCase().includes(needle))
  ) : rows;
}
