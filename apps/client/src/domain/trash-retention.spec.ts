import { describe, expect, it } from "vitest";
import {
  parseTrashRetentionDays,
  trashCutoff,
  trashExpiryText
} from "./trash-retention.js";

describe("trash retention", () => {
  const now = new Date("2026-09-22T12:00:00.000Z");

  it("accepts only supported retention periods", () => {
    expect(parseTrashRetentionDays("7")).toBe(7);
    expect(parseTrashRetentionDays(30)).toBe(30);
    expect(parseTrashRetentionDays("90")).toBe(90);
    expect(parseTrashRetentionDays("off")).toBeNull();
    expect(parseTrashRetentionDays("14")).toBeNull();
  });

  it("computes cleanup cutoffs and readable countdowns", () => {
    expect(trashCutoff(now, 30)).toBe("2026-08-23T12:00:00.000Z");
    expect(trashCutoff(now, null)).toBeNull();
    expect(trashExpiryText("2026-09-21T12:00:01.000Z", 7, now)).toBe("7 天后自动删除");
    expect(trashExpiryText("2026-09-15T11:59:59.000Z", 7, now)).toBe("等待自动清理");
    expect(trashExpiryText("2026-09-01T00:00:00.000Z", null, now)).toBe("不会自动删除");
    expect(trashExpiryText(null, 7, now)).toBeNull();
  });
});
