const DAY_MS = 24 * 60 * 60 * 1000;
const STORAGE_KEY = "life-assistant.trash-retention-days";

export type TrashRetentionDays = 7 | 30 | 90 | null;

export const TRASH_RETENTION_OPTIONS: ReadonlyArray<{
  value: TrashRetentionDays;
  label: string;
}> = [
  { value: null, label: "不自动清理" },
  { value: 7, label: "保留 7 天" },
  { value: 30, label: "保留 30 天" },
  { value: 90, label: "保留 90 天" }
];

export function parseTrashRetentionDays(value: unknown): TrashRetentionDays {
  if (value === 7 || value === 30 || value === 90) return value;
  if (value === "7" || value === "30" || value === "90") return Number(value) as 7 | 30 | 90;
  return null;
}

export function readTrashRetentionDays(): TrashRetentionDays {
  try {
    return parseTrashRetentionDays(window.localStorage.getItem(STORAGE_KEY));
  } catch {
    return null;
  }
}

export function writeTrashRetentionDays(days: TrashRetentionDays): boolean {
  try {
    if (days === null) window.localStorage.removeItem(STORAGE_KEY);
    else window.localStorage.setItem(STORAGE_KEY, String(days));
    return true;
  } catch {
    return false;
  }
}

export function trashCutoff(now: Date, days: TrashRetentionDays): string | null {
  return days === null ? null : new Date(now.getTime() - days * DAY_MS).toISOString();
}

export function trashExpiryText(
  deletedAt: string | null,
  days: TrashRetentionDays,
  now: Date
): string | null {
  if (!deletedAt) return null;
  if (days === null) return "不会自动删除";
  const remaining = new Date(deletedAt).getTime() + days * DAY_MS - now.getTime();
  if (remaining <= 0) return "等待自动清理";
  const remainingDays = Math.ceil(remaining / DAY_MS);
  return remainingDays === 1 ? "1 天内自动删除" : `${remainingDays} 天后自动删除`;
}
