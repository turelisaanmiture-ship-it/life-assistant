import "reflect-metadata";
import type { INestApplication } from "@nestjs/common";
import { NestFactory } from "@nestjs/core";
import type { AddressInfo } from "node:net";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { AppModule } from "./app.module.js";

const userId = "00000000-0000-4000-8000-000000000001";

describe("API vertical slice", () => {
  let app: INestApplication;
  let baseUrl: string;

  beforeAll(async () => {
    process.env.AUTH_MODE = "dev";
    process.env.DEV_USER_ID = userId;
    app = await NestFactory.create(AppModule, { logger: false });
    app.setGlobalPrefix("api/v1");
    await app.listen(0, "127.0.0.1");
    const address = app.getHttpServer().address() as AddressInfo;
    baseUrl = `http://127.0.0.1:${address.port}/api/v1`;
  });

  afterAll(async () => {
    await app.close();
  });

  it("creates, summarizes, soft deletes and restores a transaction", async () => {
    const headers = { "content-type": "application/json", "x-user-id": userId };
    const health = await fetch(`${baseUrl}/health`).then((response) => response.json()) as { status: string };
    expect(health.status).toBe("ok");

    const created = await fetch(`${baseUrl}/transactions`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        kind: "expense",
        amountCents: 1800,
        category: "餐饮",
        note: "端到端验证",
        occurredAt: "2026-09-17T12:00:00+08:00",
        idempotencyKey: "e2e-runtime-check"
      })
    }).then((response) => response.json()) as { id: string; amountCents: number };
    expect(created.amountCents).toBe(1800);

    const summary = await fetch(
      `${baseUrl}/transactions/summary?from=2026-09-16T16:00:00.000Z&to=2026-09-17T16:00:00.000Z`,
      { headers }
    ).then((response) => response.json()) as { expenseCents: number };
    expect(summary.expenseCents).toBe(1800);

    const deleted = await fetch(`${baseUrl}/transactions/${created.id}`, {
      method: "DELETE",
      headers
    }).then((response) => response.json()) as { deletedAt: string | null };
    expect(deleted.deletedAt).not.toBeNull();

    const restored = await fetch(`${baseUrl}/transactions/${created.id}/restore`, {
      method: "POST",
      headers
    }).then((response) => response.json()) as { deletedAt: string | null };
    expect(restored.deletedAt).toBeNull();
  });
});
