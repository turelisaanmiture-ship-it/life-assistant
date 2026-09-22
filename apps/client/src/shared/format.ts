export function money(cents: number): string {
  return new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" }).format(cents / 100);
}

export function recordTime(value: string): string {
  return new Intl.DateTimeFormat("zh-CN", {
    month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit"
  }).format(new Date(value));
}

export function friendlyError(reason: unknown): string {
  return reason instanceof Error ? reason.message : "操作失败，请重试";
}
