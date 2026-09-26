import type { WeightRecord } from "@life-assistant/contracts";

export type WeightDraft = {
  weight: string;
  note: string | null;
  measuredAt: string;
};

export function parseWeightGrams(value: string): number {
  const normalized = value.trim();
  if (!/^\d{1,3}(?:\.\d{1,3})?$/.test(normalized)) {
    throw new Error("体重请输入 1–500 kg，最多三位小数");
  }
  const [whole, fraction = ""] = normalized.split(".");
  const grams = Number(whole) * 1_000 + Number(fraction.padEnd(3, "0"));
  if (grams < 1_000 || grams > 500_000) throw new Error("体重请输入 1–500 kg");
  return grams;
}

export function formatWeight(weightGrams: number): string {
  return new Intl.NumberFormat("zh-CN", {
    minimumFractionDigits: 1,
    maximumFractionDigits: 3
  }).format(weightGrams / 1_000);
}

export function sortWeights(rows: WeightRecord[]): WeightRecord[] {
  return [...rows].sort((left, right) =>
    right.measuredAt.localeCompare(left.measuredAt) || right.updatedAt.localeCompare(left.updatedAt)
  );
}

export function searchWeights(rows: WeightRecord[], keyword: string): WeightRecord[] {
  const needle = keyword.trim().toLocaleLowerCase();
  return sortWeights(rows.filter((row) => !needle ||
    (row.note ?? "").toLocaleLowerCase().includes(needle) ||
    formatWeight(row.weightGrams).includes(needle)
  ));
}

export function currentWeight(rows: WeightRecord[]): {
  latest: WeightRecord | null;
  changeGrams: number | null;
} {
  const active = sortWeights(rows.filter((row) => row.deletedAt === null));
  return {
    latest: active[0] ?? null,
    changeGrams: active.length > 1 ? active[0]!.weightGrams - active[1]!.weightGrams : null
  };
}
