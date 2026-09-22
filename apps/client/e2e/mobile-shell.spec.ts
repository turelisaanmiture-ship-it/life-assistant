import { expect, test, type Page } from "@playwright/test";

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
  const snapshot = await page.evaluate(async () => new Promise<{ version: number; count: number }>((resolve, reject) => {
    const request = indexedDB.open("life-assistant");
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const db = request.result;
      const count = db.transaction("audit_logs").objectStore("audit_logs").count();
      count.onsuccess = () => { resolve({ version: db.version, count: count.result }); db.close(); };
    };
  }));
  expect(snapshot).toEqual({ version: 1, count: 1 });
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
