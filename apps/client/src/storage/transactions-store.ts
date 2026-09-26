import { Capacitor } from "@capacitor/core";
import type { TransactionsRepository } from "../domain/transactions-repository.js";

export type TransactionsStore = TransactionsRepository;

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
  storePromise ??= loadStore().catch((error: unknown) => {
    storePromise = undefined;
    throw error;
  });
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
  },
  async hardDelete(id) {
    return (await getStore()).hardDelete(id);
  },
  async emptyTrash() {
    return (await getStore()).emptyTrash();
  },
  async purgeDeletedBefore(cutoff) {
    return (await getStore()).purgeDeletedBefore(cutoff);
  },
  async listNotes(query = { includeDeleted: false }) {
    return (await getStore()).listNotes(query);
  },
  async createNote(input) {
    return (await getStore()).createNote(input);
  },
  async updateNote(id, input) {
    return (await getStore()).updateNote(id, input);
  },
  async softDeleteNote(id) {
    return (await getStore()).softDeleteNote(id);
  },
  async restoreNote(id) {
    return (await getStore()).restoreNote(id);
  },
  async hardDeleteNote(id) {
    return (await getStore()).hardDeleteNote(id);
  },
  async listTasks(query = { includeDeleted: false }) {
    return (await getStore()).listTasks(query);
  },
  async createTask(input) {
    return (await getStore()).createTask(input);
  },
  async updateTask(id, input) {
    return (await getStore()).updateTask(id, input);
  },
  async completeTask(id) {
    return (await getStore()).completeTask(id);
  },
  async reopenTask(id) {
    return (await getStore()).reopenTask(id);
  },
  async softDeleteTask(id) {
    return (await getStore()).softDeleteTask(id);
  },
  async restoreTask(id) {
    return (await getStore()).restoreTask(id);
  },
  async hardDeleteTask(id) {
    return (await getStore()).hardDeleteTask(id);
  },
  async listWeights(query = { includeDeleted: false }) {
    return (await getStore()).listWeights(query);
  },
  async createWeight(input) {
    return (await getStore()).createWeight(input);
  },
  async updateWeight(id, input) {
    return (await getStore()).updateWeight(id, input);
  },
  async softDeleteWeight(id) {
    return (await getStore()).softDeleteWeight(id);
  },
  async restoreWeight(id) {
    return (await getStore()).restoreWeight(id);
  },
  async hardDeleteWeight(id) {
    return (await getStore()).hardDeleteWeight(id);
  },
  async readBackupSnapshot() {
    return (await getStore()).readBackupSnapshot();
  },
  async restoreBackupSnapshot(snapshot) {
    return (await getStore()).restoreBackupSnapshot(snapshot);
  }
};
