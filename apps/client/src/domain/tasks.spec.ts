import { describe, expect, it } from "vitest";
import type { LifeTask } from "@life-assistant/contracts";
import { dashboardTasks, searchTasks, taskDueText } from "./tasks.js";

const base: LifeTask = {
  id: "6411b4b1-f817-4053-a959-e101b4c78d25",
  userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
  kind: "task",
  title: "预约年度体检",
  details: "带上既往检查结果",
  priority: "high",
  dueAt: "2026-09-24T14:00:00.000Z",
  completedAt: null,
  createdBy: "user",
  idempotencyKey: "task-domain-test",
  createdAt: "2026-09-24T08:00:00.000Z",
  updatedAt: "2026-09-24T08:00:00.000Z",
  deletedAt: null
};

describe("task views", () => {
  it("filters tasks, goals and completion state by title or details", () => {
    const completed = { ...base, id: "9f0d50df-7878-43e2-88c6-5b1911f99400", title: "整理书桌", completedAt: "2026-09-24T09:00:00.000Z" };
    const goal = { ...base, id: "c093f77a-e0f3-44b7-b82c-81d7b35844a8", kind: "goal" as const, title: "完成半程马拉松", details: "每周训练" };
    expect(searchTasks([completed, goal, base], "训练", "goal")).toEqual([goal]);
    expect(searchTasks([completed, goal, base], "", "completed")).toEqual([completed]);
  });

  it("puts overdue and today tasks first on the dashboard", () => {
    const now = new Date("2026-09-24T10:00:00.000Z");
    const overdue = { ...base, id: "a66ca5f7-bdc3-4317-a0f7-eb913fa22a66", dueAt: "2026-09-24T09:00:00.000Z" };
    const later = { ...base, id: "bfdcf1e1-420a-46d4-b6b1-ea3f22b265fc", dueAt: "2026-09-27T09:00:00.000Z" };
    expect(dashboardTasks([later, overdue], now).map((row) => row.id)).toEqual([overdue.id, later.id]);
    expect(taskDueText(overdue.dueAt, now)).toContain("已逾期");
  });
});
