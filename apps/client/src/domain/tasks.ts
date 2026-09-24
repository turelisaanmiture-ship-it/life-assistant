import type { LifeTask, LifeTaskKind, LifeTaskPriority } from "@life-assistant/contracts";

export type TaskDraft = {
  kind: LifeTaskKind;
  title: string;
  details: string | null;
  priority: LifeTaskPriority;
  dueAt: string | null;
};

export type TaskFilter = "all" | "open" | "completed" | "goal";

export const TASK_KIND_OPTIONS: Array<{ value: LifeTaskKind; label: string }> = [
  { value: "task", label: "待办" },
  { value: "goal", label: "长期目标" }
];

export const TASK_PRIORITY_OPTIONS: Array<{ value: LifeTaskPriority; label: string }> = [
  { value: "low", label: "低优先级" },
  { value: "medium", label: "普通" },
  { value: "high", label: "高优先级" }
];

export function taskKindLabel(kind: LifeTaskKind): string {
  return TASK_KIND_OPTIONS.find((option) => option.value === kind)?.label ?? kind;
}

export function taskPriorityLabel(priority: LifeTaskPriority): string {
  return TASK_PRIORITY_OPTIONS.find((option) => option.value === priority)?.label ?? priority;
}

export function searchTasks(rows: LifeTask[], keyword: string, filter: TaskFilter): LifeTask[] {
  const needle = keyword.trim().toLocaleLowerCase();
  return sortTasks(rows.filter((row) => {
    if (filter === "open" && row.completedAt) return false;
    if (filter === "completed" && !row.completedAt) return false;
    if (filter === "goal" && row.kind !== "goal") return false;
    return !needle || row.title.toLocaleLowerCase().includes(needle) ||
      (row.details ?? "").toLocaleLowerCase().includes(needle);
  }));
}

export function sortTasks(rows: LifeTask[]): LifeTask[] {
  const priority = { high: 0, medium: 1, low: 2 } as const;
  return [...rows].sort((left, right) => {
    if (!!left.completedAt !== !!right.completedAt) return left.completedAt ? 1 : -1;
    if (!left.completedAt && left.dueAt !== right.dueAt) {
      if (left.dueAt === null) return 1;
      if (right.dueAt === null) return -1;
      const dueOrder = left.dueAt.localeCompare(right.dueAt);
      if (dueOrder !== 0) return dueOrder;
    }
    if (!left.completedAt && priority[left.priority] !== priority[right.priority]) {
      return priority[left.priority] - priority[right.priority];
    }
    return right.updatedAt.localeCompare(left.updatedAt);
  });
}

export function dashboardTasks(rows: LifeTask[], now: Date, limit = 4): LifeTask[] {
  const active = sortTasks(rows.filter((row) => row.deletedAt === null && row.completedAt === null));
  const endOfToday = new Date(now);
  endOfToday.setHours(23, 59, 59, 999);
  const urgent = active.filter((row) => row.dueAt && new Date(row.dueAt) <= endOfToday);
  const remaining = active.filter((row) => !urgent.includes(row));
  return [...urgent, ...remaining].slice(0, limit);
}

export function taskDueText(dueAt: string | null, now: Date): string {
  if (!dueAt) return "未设截止时间";
  const due = new Date(dueAt);
  const startToday = new Date(now);
  startToday.setHours(0, 0, 0, 0);
  const endToday = new Date(startToday);
  endToday.setDate(endToday.getDate() + 1);
  if (due < now) return `已逾期 · ${formatDue(due)}`;
  if (due < endToday) return `今天 · ${new Intl.DateTimeFormat("zh-CN", { hour: "2-digit", minute: "2-digit" }).format(due)}`;
  return formatDue(due);
}

function formatDue(value: Date): string {
  return new Intl.DateTimeFormat("zh-CN", {
    month: "numeric",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit"
  }).format(value);
}
