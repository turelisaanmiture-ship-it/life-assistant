import { describe, expect, it, vi } from "vitest";

describe("lazy store initialization", () => {
  it("retries a failed initialization instead of permanently caching its rejection", async () => {
    vi.resetModules();
    const initialize = vi.fn().mockRejectedValueOnce(new Error("temporarily unavailable")).mockResolvedValue(undefined);
    const list = vi.fn().mockResolvedValue([]);
    vi.doMock("@capacitor/core", () => ({ Capacitor: { isNativePlatform: () => false } }));
    vi.doMock("./indexeddb-transactions-store.js", () => ({
      IndexedDbTransactionsStore: class { initialize = initialize; list = list; }
    }));
    try {
      const { transactionsStore } = await import("./transactions-store.js");
      await expect(transactionsStore.list()).rejects.toThrow("temporarily unavailable");
      await expect(transactionsStore.list()).resolves.toEqual([]);
      expect(initialize).toHaveBeenCalledTimes(2);
    } finally {
      vi.doUnmock("@capacitor/core");
      vi.doUnmock("./indexeddb-transactions-store.js");
      vi.resetModules();
    }
  });
});
