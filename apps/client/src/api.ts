import type {
  CreateTransactionInput,
  Transaction,
  TransactionListQuery,
  TransactionSummary
} from "@life-assistant/contracts";
import { Capacitor } from "@capacitor/core";

const devUserId = import.meta.env.VITE_DEV_USER_ID ?? "00000000-0000-4000-8000-000000000001";

function apiBaseUrl(): string {
  const configured = import.meta.env.VITE_API_BASE_URL?.trim().replace(/\/$/, "");

  if (!Capacitor.isNativePlatform()) {
    return configured || "/api/v1";
  }

  if (!configured) {
    throw new Error("Android 版本尚未配置服务器地址");
  }

  let url: URL;
  try {
    url = new URL(configured);
  } catch {
    throw new Error("Android 版本需要完整的 HTTPS API 地址");
  }

  if (url.protocol !== "https:") {
    throw new Error("Android 版本只允许连接 HTTPS API");
  }

  return configured;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`${apiBaseUrl()}${path}`, {
    ...init,
    headers: {
      "content-type": "application/json",
      "x-user-id": devUserId,
      ...init?.headers
    }
  });

  if (!response.ok) {
    const body = await response.json().catch(() => null) as { message?: string } | null;
    throw new Error(body?.message ?? `请求失败（${response.status}）`);
  }

  return response.json() as Promise<T>;
}

function toQuery(query: TransactionListQuery): string {
  const params = new URLSearchParams();
  if (query.from) params.set("from", query.from);
  if (query.to) params.set("to", query.to);
  if (query.includeDeleted) params.set("includeDeleted", "true");
  const value = params.toString();
  return value ? `?${value}` : "";
}

export const transactionsApi = {
  list: (query: TransactionListQuery = { includeDeleted: false }) =>
    request<Transaction[]>(`/transactions${toQuery(query)}`),
  summary: (query: TransactionListQuery) =>
    request<TransactionSummary>(`/transactions/summary${toQuery(query)}`),
  create: (input: CreateTransactionInput) =>
    request<Transaction>("/transactions", { method: "POST", body: JSON.stringify(input) }),
  softDelete: (id: string) =>
    request<Transaction>(`/transactions/${id}`, { method: "DELETE" }),
  restore: (id: string) =>
    request<Transaction>(`/transactions/${id}/restore`, { method: "POST" })
};
