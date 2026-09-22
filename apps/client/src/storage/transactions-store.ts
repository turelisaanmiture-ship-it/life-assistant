import type {
  CreateTransactionInput,
  Transaction,
  TransactionListQuery,
  TransactionSummary
} from "@life-assistant/contracts";
import { Capacitor } from "@capacitor/core";

export interface TransactionsStore {
  list(query?: TransactionListQuery): Promise<Transaction[]>;
  summary(query: TransactionListQuery): Promise<TransactionSummary>;
  create(input: CreateTransactionInput): Promise<Transaction>;
  softDelete(id: string): Promise<Transaction>;
  restore(id: string): Promise<Transaction>;
}

let storePromise: Promise<TransactionsStore> | undefined;

async function loadStore(): Promise<TransactionsStore> {
  if (Capacitor.isNativePlatform()) {
    const { NativeSqliteTransactionsStore } = await import("./native-sqlite-transactions-store.js");
    const store = new NativeSqliteTransactionsStore();
    await store.initialize();
    return store;
  }

  const { IndexedDbTransactionsStore } = await import("./indexeddb-transactions-store.js");
  const store = new IndexedDbTransactionsStore();
  await store.initialize();
  return store;
}

async function getStore(): Promise<TransactionsStore> {
  storePromise ??= loadStore();
  return storePromise;
}

export const transactionsStore: TransactionsStore = {
  async list(query = { includeDeleted: false }) {
    return (await getStore()).list(query);
  },
  async summary(query) {
    return (await getStore()).summary(query);
  },
  async create(input) {
    return (await getStore()).create(input);
  },
  async softDelete(id) {
    return (await getStore()).softDelete(id);
  },
  async restore(id) {
    return (await getStore()).restore(id);
  }
};
