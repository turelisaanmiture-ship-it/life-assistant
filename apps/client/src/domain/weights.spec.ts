import { describe, expect, it } from "vitest";
import type { WeightRecord } from "@life-assistant/contracts";
import { currentWeight, formatWeight, parseWeightGrams, searchWeights } from "./weights.js";

const base: WeightRecord = {
  id: "918d49f0-bb7c-4239-86ae-9d4bed46cf40",
  userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
  weightGrams: 68_500,
  note: "晨起空腹",
  measuredAt: "2026-09-23T06:30:00.000Z",
  createdBy: "user",
  idempotencyKey: "weight-domain-test",
  createdAt: "2026-09-23T06:30:00.000Z",
  updatedAt: "2026-09-23T06:30:00.000Z",
  deletedAt: null
};

describe("weight domain", () => {
  it("converts kg text to exact integer grams", () => {
    expect(parseWeightGrams("68.125")).toBe(68_125);
    expect(parseWeightGrams("1")).toBe(1_000);
    expect(parseWeightGrams("500")).toBe(500_000);
    expect(() => parseWeightGrams("68.1234")).toThrow();
    expect(() => parseWeightGrams("500.001")).toThrow();
  });

  it("finds the latest active record and computes the previous change", () => {
    const latest = {
      ...base,
      id: "f323406c-d98d-45a0-98c3-eb8027d589b1",
      weightGrams: 68_200,
      measuredAt: "2026-09-24T06:30:00.000Z"
    };
    expect(currentWeight([base, latest])).toEqual({ latest, changeGrams: -300 });
    expect(formatWeight(-300)).toBe("-0.3");
  });

  it("searches notes and formatted weight while excluding deleted records at the caller", () => {
    expect(searchWeights([base], "空腹")).toEqual([base]);
    expect(searchWeights([base], "68.5")).toEqual([base]);
    expect(searchWeights([base], "无结果")).toEqual([]);
  });
});
