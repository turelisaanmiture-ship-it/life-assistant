import {
  CreateLifeNoteInputSchema,
  LifeNoteSchema,
  type CreateLifeNoteInput,
  type LifeNote,
  type LifeNoteListQuery
} from "@life-assistant/contracts";
import { LOCAL_USER_ID } from "./transaction-record.js";

export function createLifeNoteRecord(
  input: CreateLifeNoteInput,
  now = new Date().toISOString()
): LifeNote {
  const parsed = CreateLifeNoteInputSchema.parse(input);
  return LifeNoteSchema.parse({
    id: crypto.randomUUID(),
    userId: LOCAL_USER_ID,
    ...parsed,
    createdAt: now,
    updatedAt: now,
    deletedAt: null
  });
}

export function selectLifeNotes(rows: LifeNote[], query: LifeNoteListQuery): LifeNote[] {
  return rows
    .filter((row) => query.includeDeleted || row.deletedAt === null)
    .sort((left, right) => right.occurredAt.localeCompare(left.occurredAt));
}
