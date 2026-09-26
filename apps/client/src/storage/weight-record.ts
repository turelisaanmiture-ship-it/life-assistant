import {
  CreateWeightRecordInputSchema,
  WeightRecordSchema,
  type CreateWeightRecordInput,
  type WeightRecord,
  type WeightRecordListQuery
} from "@life-assistant/contracts";
import { sortWeights } from "../domain/weights.js";
import { LOCAL_USER_ID } from "./transaction-record.js";

export function createWeightRecord(
  input: CreateWeightRecordInput,
  now = new Date().toISOString()
): WeightRecord {
  const parsed = CreateWeightRecordInputSchema.parse(input);
  return WeightRecordSchema.parse({
    id: crypto.randomUUID(),
    userId: LOCAL_USER_ID,
    ...parsed,
    createdAt: now,
    updatedAt: now,
    deletedAt: null
  });
}

export function selectWeightRecords(
  rows: WeightRecord[],
  query: WeightRecordListQuery
): WeightRecord[] {
  return sortWeights(rows.filter((row) => query.includeDeleted || row.deletedAt === null));
}
