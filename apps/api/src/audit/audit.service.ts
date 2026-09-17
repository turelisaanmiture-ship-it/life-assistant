import { Injectable } from "@nestjs/common";
import { randomUUID } from "node:crypto";

export interface AuditEvent {
  id: string;
  userId: string;
  action: "create" | "update" | "soft_delete" | "restore";
  targetType: "transaction";
  targetId: string;
  before: unknown;
  after: unknown;
  createdAt: string;
}

@Injectable()
export class AuditService {
  private readonly events: AuditEvent[] = [];

  record(event: Omit<AuditEvent, "id" | "createdAt">): AuditEvent {
    const stored: AuditEvent = {
      ...event,
      id: randomUUID(),
      createdAt: new Date().toISOString()
    };
    this.events.push(stored);
    return structuredClone(stored);
  }

  listForUser(userId: string): AuditEvent[] {
    return this.events.filter((event) => event.userId === userId).map((event) => structuredClone(event));
  }
}
