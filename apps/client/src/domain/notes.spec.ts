import { describe, expect, it } from "vitest";
import type { LifeNote } from "@life-assistant/contracts";
import { parseNoteTags, searchNotes } from "./notes.js";

const base: LifeNote = {
  id: "29522c3f-84b8-4334-8c02-5a455d64a68c",
  userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
  kind: "diary",
  content: "今天完成随手记功能",
  tags: ["开发", "阶段三"],
  occurredAt: "2026-09-23T12:00:00.000Z",
  createdBy: "user",
  idempotencyKey: "notes-domain-test",
  createdAt: "2026-09-23T12:00:00.000Z",
  updatedAt: "2026-09-23T12:00:00.000Z",
  deletedAt: null
};

describe("notes domain", () => {
  it("normalizes comma-separated tags and removes duplicates", () => {
    expect(parseNoteTags(" 开发，阶段三,开发,  ")).toEqual(["开发", "阶段三"]);
  });

  it("searches content and tags and filters by kind", () => {
    const work = { ...base, id: "e462f6e8-7156-4c6d-851f-140f7c5c1c18", kind: "work" as const, content: "整理会议纪要", tags: ["工作"] };
    expect(searchNotes([base, work], "阶段三", "all")).toEqual([base]);
    expect(searchNotes([base, work], "会议", "work")).toEqual([work]);
    expect(searchNotes([base, work], "", "diary")).toEqual([base]);
  });
});
