import {
  CreateLifeTaskInputSchema,
  LifeTaskSchema,
  type CreateLifeTaskInput,
  type LifeTask,
  type LifeTaskListQuery
} from "@life-assistant/contracts";
import { sortTasks } from "../domain/tasks.js";
import { LOCAL_USER_ID } from "./transaction-record.js";

export function createLifeTaskRecord(
  input: CreateLifeTaskInput,
  now = new Date().toISOString()
): LifeTask {
  const parsed = CreateLifeTaskInputSchema.parse(input);
  return LifeTaskSchema.parse({
    id: crypto.randomUUID(),
    userId: LOCAL_USER_ID,
    ...parsed,
    completedAt: null,
    createdAt: now,
    updatedAt: now,
    deletedAt: null
  });
}

export function selectLifeTasks(rows: LifeTask[], query: LifeTaskListQuery): LifeTask[] {
  return sortTasks(rows.filter((row) => query.includeDeleted || row.deletedAt === null));
}
