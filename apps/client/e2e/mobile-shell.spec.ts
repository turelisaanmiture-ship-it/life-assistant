import { expect, test, type Page } from "@playwright/test";
import { Buffer } from "node:buffer";
import { readFile } from "node:fs/promises";
import type { BackupSnapshotV1 } from "@life-assistant/contracts";
import { decryptBackup, encryptBackup } from "../src/backup/encrypted-backup.js";

// IonTabs itself is an ion-page; scope to routed pages so hidden tab contents are excluded.
const visiblePage = (page: Page) => page.locator("ion-router-outlet > .ion-page:not(.ion-page-hidden)");
async function tab(page: Page, name: string) {
  await page.locator("ion-tab-button").filter({ hasText: name }).click();
}
async function create(page: Page, amount: string, note: string) {
  const view = visiblePage(page);
  await view.getByLabel("金额（元）").fill(amount);
  await view.getByLabel("备注（可选）").fill(note);
  await view.getByRole("button", { name: "保存记录", exact: true }).click();
  await expect(view.getByTestId("transaction-row").filter({ hasText: note })).toBeVisible();
}

test("four tabs navigate, preserve drafts, and disclose unavailable features", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await visiblePage(page).getByLabel("金额（元）").fill("18");
  await tab(page, "记录");
  await expect(visiblePage(page).getByRole("heading", { name: "我的账本" })).toBeVisible();
  await tab(page, "管家");
  await expect(visiblePage(page).getByText("AI 管家正在规划中")).toBeVisible();
  await tab(page, "我的");
  await expect(visiblePage(page).getByText("当前浏览器 IndexedDB（未加密）")).toBeVisible();
  await tab(page, "今天");
  await expect(visiblePage(page).getByLabel("金额（元）")).toHaveValue("18");
  await page.goBack();
  await expect(page).toHaveURL(/#\/profile$/);
  expect(errors).toEqual([]);
});

test("create, validate, search, cancel delete, delete and restore survive reload", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await visiblePage(page).getByLabel("金额（元）").fill("1.001");
  await visiblePage(page).getByRole("button", { name: "保存记录", exact: true }).click();
  await expect(page.getByText(/金额需为数字/)).toBeVisible();
  await create(page, "0.29", "精确金额测试");
  await expect(visiblePage(page).getByTestId("today-expense")).toContainText("0.29");
  await visiblePage(page).getByRole("button", { name: "收入", exact: true }).click();
  await create(page, "10.01", "收入测试");
  await expect(visiblePage(page).getByTestId("today-balance")).toContainText("9.72");

  await tab(page, "记录");
  await visiblePage(page).getByLabel("搜索收支记录").fill("精确");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);
  await visiblePage(page).getByRole("button", { name: "删除记录：餐饮 精确金额测试" }).click();
  await page.getByRole("button", { name: "取消", exact: true }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);
  await visiblePage(page).getByRole("button", { name: "删除记录：餐饮 精确金额测试" }).click();
  await page.getByRole("button", { name: "移入回收站", exact: true }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);

  await page.reload();
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);
  await visiblePage(page).getByRole("button", { name: "恢复记录：餐饮 精确金额测试" }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);
  await tab(page, "今天");
  await expect(visiblePage(page).getByTestId("today-expense")).toContainText("0.29");
  await expect(visiblePage(page).getByTestId("today-balance")).toContainText("9.72");
});

test("notes can be created, edited, searched, deleted and restored after reload", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await tab(page, "记录");
  const view = visiblePage(page);
  await view.getByRole("button", { name: "随手记", exact: true }).click();
  await view.getByLabel("随手记分类").selectOption("diary");
  await view.getByLabel("内容").fill("阶段三随手记初稿");
  await view.getByLabel("标签（可选）").fill("开发，测试");
  await view.getByRole("button", { name: "保存随手记", exact: true }).click();
  await expect(view.getByTestId("note-row").filter({ hasText: "阶段三随手记初稿" })).toBeVisible();

  await view.getByRole("button", { name: "编辑", exact: true }).click();
  await view.getByLabel("随手记分类").selectOption("work");
  await view.getByLabel("内容").fill("阶段三随手记已完成编辑");
  await view.getByLabel("标签（可选）").fill("开发，已完成");
  await view.getByRole("button", { name: "保存修改", exact: true }).click();
  await view.getByLabel("搜索随手记").fill("已完成");
  await expect(view.getByTestId("note-row")).toHaveCount(1);
  await expect(view.getByTestId("note-row")).toContainText("工作");

  await view.getByRole("button", { name: /删除随手记：阶段三随手记已完成编辑/ }).click();
  await page.getByRole("button", { name: "移入回收站", exact: true }).click();
  await expect(view.getByTestId("note-row")).toHaveCount(0);
  await page.reload();
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByTestId("note-row")).toContainText("阶段三随手记已完成编辑");
  await visiblePage(page).getByRole("button", { name: /恢复随手记：阶段三随手记已完成编辑/ }).click();
  await visiblePage(page).getByRole("button", { name: "随手记", exact: true }).click();
  await expect(visiblePage(page).getByTestId("note-row")).toContainText("阶段三随手记已完成编辑");
});

test("trash supports permanent delete, emptying and retention settings", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await create(page, "3", "永久删除测试");
  await create(page, "4", "清空回收站测试");
  await tab(page, "记录");
  for (const note of ["永久删除测试", "清空回收站测试"]) {
    await visiblePage(page).getByRole("button", { name: `删除记录：餐饮 ${note}` }).click();
    await page.getByRole("button", { name: "移入回收站", exact: true }).click();
  }
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(2);
  await visiblePage(page).getByRole("button", { name: "彻底删除记录：餐饮 永久删除测试" }).click();
  await page.getByRole("button", { name: "彻底删除", exact: true }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);

  await tab(page, "我的");
  await visiblePage(page).getByLabel("回收站自动清理").selectOption("7");
  await expect(visiblePage(page).getByLabel("回收站自动清理")).toHaveValue("7");
  await tab(page, "记录");
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByText(/天.*自动删除/)).toBeVisible();
  await visiblePage(page).getByRole("button", { name: "清空回收站", exact: true }).click();
  await page.getByRole("button", { name: "清空回收站", exact: true }).click();
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);
  await page.reload();
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByText("回收站是空的。", { exact: true })).toBeVisible();
  await expect.poll(() => page.evaluate(async () => new Promise<number>((resolve, reject) => {
    const request = indexedDB.open("life-assistant");
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const database = request.result;
      const count = database.transaction("audit_logs").objectStore("audit_logs").count();
      count.onerror = () => reject(count.error);
      count.onsuccess = () => { resolve(count.result); database.close(); };
    };
  }))).toBe(0);
});

test("expired trash is permanently removed with its audit history on reload", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await create(page, "5", "到期自动清理");
  await tab(page, "记录");
  await visiblePage(page).getByRole("button", { name: "删除记录：餐饮 到期自动清理" }).click();
  await page.getByRole("button", { name: "移入回收站", exact: true }).click();
  const targetId = await page.evaluate(async () => new Promise<string>((resolve, reject) => {
    const request = indexedDB.open("life-assistant");
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const database = request.result;
      const transaction = database.transaction("transactions", "readwrite");
      const store = transaction.objectStore("transactions");
      const all = store.getAll();
      all.onerror = () => reject(all.error);
      all.onsuccess = () => {
        const row = all.result.find((item) => item.note === "到期自动清理");
        row.deletedAt = "2026-01-01T00:00:00.000Z";
        store.put(row);
        transaction.oncomplete = () => { resolve(row.id); database.close(); };
      };
    };
  }));
  await page.evaluate(() => localStorage.setItem("life-assistant.trash-retention-days", "7"));
  await page.reload();
  await tab(page, "记录");
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByText("回收站是空的。", { exact: true })).toBeVisible();
  const remaining = await page.evaluate(async (id) => new Promise<{ record: number; audit: number }>((resolve, reject) => {
    const request = indexedDB.open("life-assistant");
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const database = request.result;
      const transaction = database.transaction(["transactions", "audit_logs"]);
      const record = transaction.objectStore("transactions").get(id);
      const audits = transaction.objectStore("audit_logs").getAll();
      transaction.onerror = () => reject(transaction.error);
      transaction.oncomplete = () => {
        resolve({ record: record.result ? 1 : 0, audit: audits.result.filter((row) => row.targetId === id).length });
        database.close();
      };
    };
  }), targetId);
  expect(remaining).toEqual({ record: 0, audit: 0 });
});

test("creates a password-encrypted backup with records, audit and settings", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await create(page, "18", "备份端到端测试");
  await tab(page, "记录");
  await visiblePage(page).getByRole("button", { name: "随手记", exact: true }).click();
  await visiblePage(page).getByLabel("内容").fill("备份中的随手记");
  await visiblePage(page).getByLabel("标签（可选）").fill("备份");
  await visiblePage(page).getByRole("button", { name: "保存随手记", exact: true }).click();
  await tab(page, "我的");
  const view = visiblePage(page);
  await view.getByLabel("回收站自动清理").selectOption("30");
  await view.getByRole("button", { name: "创建备份", exact: true }).click();
  await view.getByLabel("备份密码", { exact: true }).fill("正确马电池订书钉-2026");
  await view.getByLabel("再次输入备份密码").fill("正确马电池订书钉-2026");
  const downloadPromise = page.waitForEvent("download");
  await view.getByRole("button", { name: "下载备份文件", exact: true }).click();
  const download = await downloadPromise;
  expect(download.suggestedFilename()).toMatch(/^life-assistant-backup-\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}\.labackup$/);
  const path = await download.path();
  expect(path).not.toBeNull();
  const encrypted = await readFile(path!, "utf8");
  expect(encrypted).not.toContain("备份端到端测试");
  const snapshot = await decryptBackup(encrypted, "正确马电池订书钉-2026");
  expect(snapshot.app.version).toBe("0.6.0-alpha.1");
  expect(snapshot.schemaVersion).toBe(2);
  expect(snapshot.data.settings.trashRetentionDays).toBe(30);
  expect(snapshot.data.transactions).toHaveLength(1);
  expect(snapshot.data.transactions[0]?.note).toBe("备份端到端测试");
  if (snapshot.schemaVersion !== 2) throw new Error("expected schema version 2");
  expect(snapshot.data.notes).toHaveLength(1);
  expect(snapshot.data.notes[0]?.content).toBe("备份中的随手记");
  expect(snapshot.data.auditLogs).toHaveLength(2);
  expect(snapshot.data.auditLogs.some((row) => row.targetId === snapshot.data.transactions[0]?.id)).toBe(true);
  expect(snapshot.data.auditLogs.some((row) => row.targetId === snapshot.data.notes[0]?.id)).toBe(true);
  await expect(view.getByText("备份已保存", { exact: true })).toBeVisible();
  await expect(view.getByText(/文件 SHA-256：/)).toBeVisible();
});

test("previews and restores a backup only after downloading a safety copy", async ({ page }) => {
  const password = "正确马电池订书钉-2026";
  const active = {
    id: "4d2e3458-7a7f-4c45-8393-d67c25c38967",
    userId: "1afaa1d0-9b9c-45a0-a431-b2b001422fca",
    kind: "income" as const,
    amountCents: 6600,
    category: "恢复测试",
    note: "从备份恢复的记录",
    occurredAt: "2026-09-23T08:00:00.000Z",
    createdBy: "user" as const,
    idempotencyKey: "e2e-restored-active",
    createdAt: "2026-09-23T08:00:00.000Z",
    updatedAt: "2026-09-23T08:00:00.000Z",
    deletedAt: null
  };
  const deletedBefore = {
    ...active,
    id: "9f8189f6-d66e-4260-b3a9-33f0374242b3",
    kind: "expense" as const,
    amountCents: 1200,
    note: "备份中的回收站记录",
    idempotencyKey: "e2e-restored-trash"
  };
  const deleted = {
    ...deletedBefore,
    updatedAt: "2026-09-23T08:10:00.000Z",
    deletedAt: "2026-09-23T08:10:00.000Z"
  };
  const snapshot: BackupSnapshotV1 = {
    schemaVersion: 1,
    createdAt: "2026-09-23T09:00:00.000Z",
    app: { id: "life-assistant", version: "0.4.0-alpha.1" },
    databaseVersion: 1,
    data: {
      transactions: [active, deleted],
      auditLogs: [
        {
          id: "ae700052-246e-4a36-8bb6-447cba5752f5",
          action: "create",
          targetType: "transaction",
          targetId: active.id,
          before: null,
          after: active,
          createdAt: active.createdAt
        },
        {
          id: "3f95fe66-3e9c-4c7c-8d33-7a8249d29e7a",
          action: "create",
          targetType: "transaction",
          targetId: deleted.id,
          before: null,
          after: deletedBefore,
          createdAt: deletedBefore.createdAt
        },
        {
          id: "c8ffec61-b9a3-4a80-af84-5227f2bf4cd2",
          action: "soft_delete",
          targetType: "transaction",
          targetId: deleted.id,
          before: deletedBefore,
          after: deleted,
          createdAt: deleted.deletedAt
        }
      ],
      settings: { trashRetentionDays: 90 }
    }
  };
  const encrypted = await encryptBackup(snapshot, password);

  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await create(page, "5", "恢复前当前数据");
  await tab(page, "我的");
  const view = visiblePage(page);
  const chooserPromise = page.waitForEvent("filechooser");
  await view.getByRole("button", { name: "选择备份文件", exact: true }).click();
  const chooser = await chooserPromise;
  await chooser.setFiles({
    name: "life-assistant-backup-e2e.labackup",
    mimeType: "application/vnd.life-assistant.backup+json",
    buffer: Buffer.from(encrypted, "utf8")
  });
  await expect(view.getByText("life-assistant-backup-e2e.labackup", { exact: true })).toBeVisible();
  await expect.poll(() => view.locator(".restore-file").evaluate((element) =>
    element.scrollWidth <= element.clientWidth
  )).toBe(true);
  await expect.poll(() => page.evaluate(() =>
    document.documentElement.scrollWidth <= document.documentElement.clientWidth
  )).toBe(true);
  await view.getByLabel("恢复密码").fill(password);
  await view.getByRole("button", { name: "验证并预览", exact: true }).click();
  const preview = view.locator(".restore-preview");
  await expect(preview.getByText("备份已通过密码和完整性校验", { exact: true })).toBeVisible();
  await expect(preview.getByText("1 笔", { exact: true })).toHaveCount(2);
  await expect(preview.getByText("3 条", { exact: true })).toBeVisible();

  await view.getByRole("button", { name: "下载恢复点并恢复", exact: true }).click();
  const safetyDownloadPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: "继续恢复", exact: true }).click();
  const safetyDownload = await safetyDownloadPromise;
  expect(safetyDownload.suggestedFilename()).toMatch(/^life-assistant-restore-point-.*\.labackup$/);
  const safetyPath = await safetyDownload.path();
  const safetySnapshot = await decryptBackup(await readFile(safetyPath!, "utf8"), password);
  expect(safetySnapshot.data.transactions[0]?.note).toBe("恢复前当前数据");

  await expect(view.getByText("恢复完成", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => localStorage.getItem("life-assistant.trash-retention-days"))).toBe("90");
  await tab(page, "记录");
  await expect(visiblePage(page).getByText("从备份恢复的记录", { exact: true })).toBeVisible();
  await expect(visiblePage(page).getByText("恢复前当前数据", { exact: true })).toHaveCount(0);
  await visiblePage(page).getByRole("button", { name: "回收站", exact: true }).click();
  await expect(visiblePage(page).getByText("备份中的回收站记录", { exact: true })).toBeVisible();
});

test("no external requests; cached production app works after offline reload", async ({ page, context }) => {
  const external: string[] = [];
  context.on("request", (request) => {
    if (!new URL(request.url()).hostname.match(/^(127\.0\.0\.1|localhost)$/)) external.push(request.url());
  });
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await page.evaluate(async () => { await navigator.serviceWorker.ready; });
  await expect.poll(() => page.evaluate(() => !!navigator.serviceWorker.controller)).toBe(true);
  await create(page, "18", "离线前记录");
  await context.setOffline(true);
  await page.reload();
  await expect(visiblePage(page).getByText("离线前记录", { exact: true })).toBeVisible();
  await create(page, "2", "断网新增");
  await tab(page, "记录");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(2);
  await tab(page, "管家");
  await expect(visiblePage(page).getByText("AI 管家正在规划中")).toBeVisible();
  expect(external).toEqual([]);
});

test("today summary rolls over at local midnight while app stays open", async ({ page }) => {
  await page.clock.install({ time: new Date("2026-09-22T15:59:20Z") });
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await create(page, "18", "午夜前");
  await expect(visiblePage(page).getByTestId("today-expense")).toContainText("18.00");
  await page.clock.fastForward(70_000);
  await expect(visiblePage(page).getByTestId("today-expense")).toContainText("0.00");
  await expect(visiblePage(page).getByText("午夜前", { exact: true })).toBeVisible();
});

test("existing version-1 IndexedDB records and audit survive the new shell", async ({ page }) => {
  await page.goto("/icon.svg");
  await page.evaluate(async () => {
    await new Promise<void>((resolve, reject) => {
      const request = indexedDB.open("life-assistant", 1);
      request.onupgradeneeded = () => {
        const db = request.result;
        const transactions = db.createObjectStore("transactions", { keyPath: "id" });
        transactions.createIndex("idempotency_key", "idempotencyKey", { unique: true });
        transactions.createIndex("occurred_at", "occurredAt");
        db.createObjectStore("audit_logs", { keyPath: "id" });
      };
      request.onerror = () => reject(request.error);
      request.onsuccess = () => {
        const db = request.result;
        const tx = db.transaction(["transactions", "audit_logs"], "readwrite");
        const row = {
          id: "00000000-0000-4000-8000-000000000001",
          userId: "00000000-0000-4000-8000-000000000002",
          kind: "expense", amountCents: 1800, category: "餐饮", note: "旧版保留记录",
          occurredAt: "2026-09-21T12:00:00Z", createdBy: "user", idempotencyKey: "legacy-record-key",
          createdAt: "2026-09-21T12:00:00Z", updatedAt: "2026-09-21T12:00:00Z", deletedAt: null
        };
        tx.objectStore("transactions").add(row);
        tx.objectStore("audit_logs").add({ id: "old-audit", action: "create", targetId: row.id, after: row });
        tx.oncomplete = () => { db.close(); resolve(); };
        tx.onerror = () => reject(tx.error);
      };
    });
  });
  await page.goto("/");
  await expect(visiblePage(page).getByText("旧版保留记录", { exact: true })).toBeVisible();
  const snapshot = await page.evaluate(async () => new Promise<{ version: number; count: number; hasNotes: boolean }>((resolve, reject) => {
    const request = indexedDB.open("life-assistant");
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const db = request.result;
      const count = db.transaction("audit_logs").objectStore("audit_logs").count();
      count.onsuccess = () => { resolve({ version: db.version, count: count.result, hasNotes: db.objectStoreNames.contains("notes") }); db.close(); };
    };
  }));
  expect(snapshot).toEqual({ version: 2, count: 1, hasNotes: true });
});

test("a post-write refresh failure does not encourage duplicate submission", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByLabel("金额（元）")).toBeEnabled();
  await page.evaluate(() => {
    const originalAdd = IDBObjectStore.prototype.add;
    const originalGetAll = IDBObjectStore.prototype.getAll;
    let failNextRead = false;
    IDBObjectStore.prototype.add = function (...args) {
      if (this.name === "transactions") failNextRead = true;
      return originalAdd.apply(this, args);
    };
    IDBObjectStore.prototype.getAll = function (...args) {
      if (this.name === "transactions" && failNextRead) {
        failNextRead = false;
        throw new Error("模拟读取失败");
      }
      return originalGetAll.apply(this, args);
    };
  });
  const view = visiblePage(page);
  await view.getByLabel("金额（元）").fill("18");
  await view.getByLabel("备注（可选）").fill("已写入但刷新失败");
  await view.getByRole("button", { name: "保存记录", exact: true }).click();
  await expect(view.getByRole("alert")).toContainText("读取失败");
  await expect(view.getByLabel("金额（元）")).toHaveValue("");
  await view.getByRole("button", { name: "重试", exact: true }).click();
  await expect(view.getByTestId("transaction-row")).toHaveCount(1);
  await expect(view.getByText("已写入但刷新失败", { exact: true })).toBeVisible();
});
