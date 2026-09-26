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
const editor = (page: Page) => page.locator("ion-modal.editor-modal:visible");
async function openTransactionEditor(page: Page) {
  await visiblePage(page).getByRole("button", { name: "记一笔", exact: true }).click();
  await expect(editor(page).getByLabel("金额（元）")).toBeEnabled();
  return editor(page);
}
async function openTrashFromRecords(page: Page) {
  await Promise.all([
    page.waitForURL(/\/trash$/),
    visiblePage(page).locator('ion-button[aria-label="打开回收站"]').click(),
  ]);
  await expect(visiblePage(page).locator("main.trash-page")).toBeVisible();
}
async function openProfileSection(page: Page, name: string) {
  await visiblePage(page).getByRole("link", { name: new RegExp(`^${name}`) }).click();
  await expect(visiblePage(page).getByRole("heading", { name, exact: true })).toBeVisible();
}
async function create(
  page: Page,
  amount: string,
  note: string,
  kind: "expense" | "income" = "expense",
) {
  const form = await openTransactionEditor(page);
  if (kind === "income") {
    await form.getByRole("button", { name: "收入", exact: true }).click();
  }
  await form.getByLabel("金额（元）").fill(amount);
  await form.getByLabel("备注（可选）").fill(note);
  await form.getByRole("button", { name: "保存", exact: true }).click();
  await expect(editor(page)).toHaveCount(0);
  await expect(visiblePage(page).getByText(note, { exact: true })).toBeVisible();
}
async function transactionMore(page: Page, text: string) {
  await visiblePage(page).getByTestId("transaction-row").filter({ hasText: text }).locator("ion-button.more-button").click();
}
async function noteMore(page: Page, text: string) {
  await visiblePage(page).getByTestId("note-row").filter({ hasText: text }).locator("ion-button.more-button").click();
}
async function weightMore(page: Page, text: string) {
  await visiblePage(page).getByTestId("weight-row").filter({ hasText: text }).locator("ion-button.more-button").click();
}
async function actionSheetButton(page: Page, name: string) {
  const sheet = page.locator("ion-action-sheet:visible");
  await expect(sheet).toBeVisible();
  await sheet.getByRole("button", { name, exact: true }).click();
  await expect(sheet).toBeHidden();
}
async function alertButton(page: Page, name: string) {
  const alert = page.locator("ion-alert:visible");
  await expect(alert).toBeVisible();
  await alert.getByRole("button", { name, exact: true }).click();
  await expect(alert).toBeHidden();
}
async function restoreTransaction(page: Page, text: string) {
  const row = visiblePage(page).getByTestId("transaction-row").filter({ hasText: text });
  await row.locator("ion-button").filter({ hasText: "恢复" }).click();
  await expect(row).toHaveCount(0);
}
async function restoreNote(page: Page, text: string) {
  const row = visiblePage(page).getByTestId("note-row").filter({ hasText: text });
  await row.locator("ion-button").filter({ hasText: "恢复" }).click();
  await expect(row).toHaveCount(0);
}
async function restoreTask(page: Page, text: string) {
  const row = visiblePage(page).getByTestId("task-row").filter({ hasText: text });
  await row.locator("ion-button").filter({ hasText: "恢复" }).click();
  await expect(row).toHaveCount(0);
}
async function restoreWeight(page: Page, text: string) {
  const row = visiblePage(page).getByTestId("weight-row").filter({ hasText: text });
  await row.locator("ion-button").filter({ hasText: "恢复" }).click();
  await expect(row).toHaveCount(0);
}

test("four tabs navigate, guard unfinished drafts, and disclose unavailable features", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.goto("/");
  const form = await openTransactionEditor(page);
  await form.getByLabel("金额（元）").fill("18");
  page.once("dialog", async (dialog) => dialog.dismiss());
  await form.locator('ion-button[aria-label="关闭记一笔"]').click();
  await expect(form.getByLabel("金额（元）")).toHaveValue("18");
  page.once("dialog", async (dialog) => dialog.accept());
  await form.locator('ion-button[aria-label="关闭记一笔"]').click();
  await expect(editor(page)).toHaveCount(0);
  await tab(page, "记录");
  await expect(visiblePage(page).getByRole("heading", { name: "全部账目" })).toBeVisible();
  await tab(page, "管家");
  await expect(visiblePage(page).getByText("更聪明地整理生活")).toBeVisible();
  await tab(page, "我的");
  await expect(visiblePage(page).getByText("数据保存在当前浏览器")).toBeVisible();
  await tab(page, "今天");
  await page.goBack();
  await expect(page).toHaveURL(/#\/profile$/);
  expect(errors).toEqual([]);
});

test("bottom navigation keeps a compact icon-only selection indicator", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  const selected = page.locator("ion-tab-button.tab-selected");
  await expect(selected).toContainText("今天");
  await expect(selected).toHaveAttribute("aria-current", "page");
  await expect(selected.locator("ion-icon")).toHaveAttribute("data-icon-variant", "filled");
  const unselectedIcons = page.locator("ion-tab-button:not(.tab-selected) ion-icon");
  await expect(unselectedIcons).toHaveCount(3);
  expect(await unselectedIcons.evaluateAll((icons) =>
    icons.every((icon) => icon.getAttribute("data-icon-variant") === "outline")
  )).toBe(true);
  const dimensions = await selected.evaluate((tabButton) => {
    const icon = tabButton.querySelector("ion-icon");
    if (!icon) throw new Error("selected tab icon missing");
    const tabRect = tabButton.getBoundingClientRect();
    const iconRect = icon.getBoundingClientRect();
    return {
      tabWidth: tabRect.width,
      tabHeight: tabRect.height,
      iconWidth: iconRect.width,
      iconHeight: iconRect.height,
      tabBackground: getComputedStyle(tabButton).backgroundColor,
      iconBackground: getComputedStyle(icon).backgroundColor,
    };
  });
  expect(dimensions.tabHeight).toBeGreaterThanOrEqual(58);
  expect(dimensions.iconWidth).toBeGreaterThanOrEqual(55);
  expect(dimensions.iconWidth).toBeLessThanOrEqual(58);
  expect(dimensions.iconHeight).toBeGreaterThanOrEqual(31);
  expect(dimensions.iconHeight).toBeLessThanOrEqual(34);
  expect(dimensions.iconWidth).toBeLessThan(dimensions.tabWidth - 16);
  expect(dimensions.tabBackground).toBe("rgba(0, 0, 0, 0)");
  expect(dimensions.iconBackground).not.toBe("rgba(0, 0, 0, 0)");
});

test("create, validate, search, cancel delete, delete and restore survive reload", async ({ page }) => {
  await page.goto("/");
  const invalidForm = await openTransactionEditor(page);
  await invalidForm.getByLabel("金额（元）").fill("1.001");
  await invalidForm.getByRole("button", { name: "保存", exact: true }).click();
  await expect(page.getByText(/金额需为数字/)).toBeVisible();
  page.once("dialog", async (dialog) => dialog.accept());
  await invalidForm.locator('ion-button[aria-label="关闭记一笔"]').click();
  await create(page, "0.29", "精确金额测试");
  await expect(visiblePage(page).getByTestId("today-expense")).toContainText("0.29");
  await create(page, "10.01", "收入测试", "income");
  await expect(visiblePage(page).getByTestId("today-balance")).toContainText("9.72");

  await tab(page, "记录");
  await visiblePage(page).getByPlaceholder("搜索分类或备注").fill("精确");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);
  await transactionMore(page, "精确金额测试");
  await actionSheetButton(page, "删除到回收站");
  await alertButton(page, "取消");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);
  await transactionMore(page, "精确金额测试");
  await actionSheetButton(page, "删除到回收站");
  await alertButton(page, "移入回收站");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);

  await page.reload();
  await openTrashFromRecords(page);
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);
  await restoreTransaction(page, "精确金额测试");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);
  await page.goBack();
  await tab(page, "今天");
  await expect(visiblePage(page).getByTestId("today-expense")).toContainText("0.29");
  await expect(visiblePage(page).getByTestId("today-balance")).toContainText("9.72");
});

test("notes can be created, edited, searched, deleted and restored after reload", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await tab(page, "记录");
  const view = visiblePage(page);
  await view.getByRole("button", { name: "随手记", exact: true }).click();
  await view.getByRole("button", { name: "写随手记", exact: true }).click();
  await editor(page).getByLabel("随手记分类").selectOption("diary");
  await editor(page).getByLabel("内容").fill("阶段三随手记初稿");
  await editor(page).getByLabel("标签（可选）").fill("开发，测试");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await expect(view.getByTestId("note-row").filter({ hasText: "阶段三随手记初稿" })).toBeVisible();

  await noteMore(page, "阶段三随手记初稿");
  await actionSheetButton(page, "编辑");
  await editor(page).getByLabel("随手记分类").selectOption("work");
  await editor(page).getByLabel("内容").fill("阶段三随手记已完成编辑");
  await editor(page).getByLabel("标签（可选）").fill("开发，已完成");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await view.getByPlaceholder("搜索内容或标签").fill("已完成");
  await expect(view.getByTestId("note-row")).toHaveCount(1);
  await expect(view.getByTestId("note-row")).toContainText("工作");

  await noteMore(page, "阶段三随手记已完成编辑");
  await actionSheetButton(page, "删除到回收站");
  await alertButton(page, "移入回收站");
  await expect(view.getByTestId("note-row")).toHaveCount(0);
  await page.reload();
  await openTrashFromRecords(page);
  await expect(visiblePage(page).getByTestId("note-row")).toContainText("阶段三随手记已完成编辑");
  await restoreNote(page, "阶段三随手记已完成编辑");
  await page.goBack();
  await visiblePage(page).getByRole("button", { name: "随手记", exact: true }).click();
  await expect(visiblePage(page).getByTestId("note-row")).toContainText("阶段三随手记已完成编辑");
});

test("tasks and long-term goals can be edited, completed, reopened, deleted and restored", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await tab(page, "记录");
  const view = visiblePage(page);
  await view.getByRole("button", { name: "待办", exact: true }).click();
  await view.getByRole("button", { name: "添加待办", exact: true }).click();
  await editor(page).getByLabel("标题").fill("完成半程马拉松");
  await editor(page).getByLabel("说明（可选）").fill("每周训练三次");
  await editor(page).getByLabel("待办类型").selectOption("goal");
  await editor(page).getByLabel("待办优先级").selectOption("high");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  const row = view.getByTestId("task-row").filter({ hasText: "完成半程马拉松" });
  await expect(row).toContainText("长期目标");
  await row.locator('ion-button[aria-label^="完成长期目标"]').click();
  await expect(row).toContainText("已完成");
  await row.locator('ion-button[aria-label^="重新打开长期目标"]').click();
  await expect(row).toContainText("未设截止时间");
  await row.locator("ion-button.more-button").click();
  await actionSheetButton(page, "编辑");
  await editor(page).getByLabel("标题").fill("完成第一次半程马拉松");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await view.getByPlaceholder("搜索待办或目标").fill("第一次");
  await expect(view.getByTestId("task-row")).toHaveCount(1);
  await view.getByTestId("task-row").locator("ion-button.more-button").click();
  await actionSheetButton(page, "删除到回收站");
  await alertButton(page, "移入回收站");
  await expect(view.getByTestId("task-row")).toHaveCount(0);
  await openTrashFromRecords(page);
  await expect(visiblePage(page).getByTestId("task-row")).toContainText("完成第一次半程马拉松");
  await restoreTask(page, "完成第一次半程马拉松");
  await page.goBack();
  await visiblePage(page).getByRole("button", { name: "待办", exact: true }).click();
  await expect(visiblePage(page).getByTestId("task-row")).toContainText("完成第一次半程马拉松");
});

test("weight records show changes and can be edited, searched, deleted and restored", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await tab(page, "记录");
  const view = visiblePage(page);
  await view.getByRole("button", { name: "体重", exact: true }).click();
  await view.getByRole("button", { name: "记录体重", exact: true }).click();
  await editor(page).getByLabel("体重（kg）").fill("68.5");
  await editor(page).getByLabel("备注（可选）").fill("晨起空腹");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await expect(view.getByTestId("weight-row").filter({ hasText: "68.5" })).toBeVisible();

  await view.getByRole("button", { name: "记录体重", exact: true }).click();
  await editor(page).getByLabel("体重（kg）").fill("68.2");
  await editor(page).getByLabel("备注（可选）").fill("运动后");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await expect(view.getByTestId("weight-row").filter({ hasText: "68.2" })).toContainText("-0.3 kg");

  await weightMore(page, "68.2");
  await actionSheetButton(page, "编辑");
  await editor(page).getByLabel("体重（kg）").fill("68.1");
  await editor(page).getByLabel("备注（可选）").fill("运动后复测");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await view.getByPlaceholder("搜索体重或备注").fill("复测");
  await expect(view.getByTestId("weight-row")).toHaveCount(1);
  await expect(view.getByTestId("weight-row")).toContainText("68.1");

  await weightMore(page, "68.1");
  await actionSheetButton(page, "删除到回收站");
  await alertButton(page, "移入回收站");
  await expect(view.getByTestId("weight-row")).toHaveCount(0);
  await openTrashFromRecords(page);
  await expect(visiblePage(page).getByTestId("weight-row")).toContainText("68.1");
  await restoreWeight(page, "68.1");
  await page.goBack();
  await visiblePage(page).getByRole("button", { name: "体重", exact: true }).click();
  await expect(visiblePage(page).getByTestId("weight-row").filter({ hasText: "68.1" })).toBeVisible();
  await tab(page, "今天");
  await expect(visiblePage(page).locator(".today-weight")).toContainText("68.1");
});

test("trash supports permanent delete, emptying and retention settings", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await create(page, "3", "永久删除测试");
  await create(page, "4", "清空回收站测试");
  await tab(page, "记录");
  for (const note of ["永久删除测试", "清空回收站测试"]) {
    await transactionMore(page, note);
    await actionSheetButton(page, "删除到回收站");
    await alertButton(page, "移入回收站");
  }
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);
  await openTrashFromRecords(page);
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(2);
  await transactionMore(page, "永久删除测试");
  await actionSheetButton(page, "彻底删除");
  await alertButton(page, "彻底删除");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(1);

  await visiblePage(page).getByLabel("回收站自动清理").selectOption("7");
  await expect(visiblePage(page).getByLabel("回收站自动清理")).toHaveValue("7");
  await expect(visiblePage(page).getByText(/超过 7 天后会自动彻底删除/)).toBeVisible();
  await visiblePage(page).getByRole("button", { name: "清空", exact: true }).click();
  await alertButton(page, "清空回收站");
  await expect(visiblePage(page).getByTestId("transaction-row")).toHaveCount(0);
  await page.reload();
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
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await create(page, "5", "到期自动清理");
  await tab(page, "记录");
  await transactionMore(page, "到期自动清理");
  await actionSheetButton(page, "删除到回收站");
  await alertButton(page, "移入回收站");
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
  await openTrashFromRecords(page);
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
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await create(page, "18", "备份端到端测试");
  await tab(page, "记录");
  await visiblePage(page).getByRole("button", { name: "随手记", exact: true }).click();
  await visiblePage(page).getByRole("button", { name: "写随手记", exact: true }).click();
  await editor(page).getByLabel("内容").fill("备份中的随手记");
  await editor(page).getByLabel("标签（可选）").fill("备份");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await visiblePage(page).getByRole("button", { name: "待办", exact: true }).click();
  await visiblePage(page).getByRole("button", { name: "添加待办", exact: true }).click();
  await editor(page).getByLabel("标题").fill("备份中的长期目标");
  await editor(page).getByLabel("待办类型").selectOption("goal");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await visiblePage(page).getByRole("button", { name: "体重", exact: true }).click();
  await visiblePage(page).getByRole("button", { name: "记录体重", exact: true }).click();
  await editor(page).getByLabel("体重（kg）").fill("68.5");
  await editor(page).getByLabel("备注（可选）").fill("备份中的体重");
  await editor(page).getByRole("button", { name: "保存", exact: true }).click();
  await tab(page, "我的");
  await openProfileSection(page, "回收站");
  await visiblePage(page).getByLabel("回收站自动清理").selectOption("30");
  await page.goBack();
  await openProfileSection(page, "备份与恢复");
  const view = visiblePage(page);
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
  expect(snapshot.app.version).toBe("0.8.0-alpha.1");
  expect(snapshot.schemaVersion).toBe(4);
  expect(snapshot.data.settings.trashRetentionDays).toBe(30);
  expect(snapshot.data.transactions).toHaveLength(1);
  expect(snapshot.data.transactions[0]?.note).toBe("备份端到端测试");
  if (snapshot.schemaVersion !== 4) throw new Error("expected schema version 4");
  expect(snapshot.data.notes).toHaveLength(1);
  expect(snapshot.data.notes[0]?.content).toBe("备份中的随手记");
  expect(snapshot.data.tasks).toHaveLength(1);
  expect(snapshot.data.tasks[0]?.title).toBe("备份中的长期目标");
  expect(snapshot.data.weights).toHaveLength(1);
  expect(snapshot.data.weights[0]?.weightGrams).toBe(68_500);
  expect(snapshot.data.auditLogs).toHaveLength(4);
  expect(snapshot.data.auditLogs.some((row) => row.targetId === snapshot.data.transactions[0]?.id)).toBe(true);
  expect(snapshot.data.auditLogs.some((row) => row.targetId === snapshot.data.notes[0]?.id)).toBe(true);
  expect(snapshot.data.auditLogs.some((row) => row.targetId === snapshot.data.tasks[0]?.id)).toBe(true);
  expect(snapshot.data.auditLogs.some((row) => row.targetId === snapshot.data.weights[0]?.id)).toBe(true);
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
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
  await create(page, "5", "恢复前当前数据");
  await tab(page, "我的");
  await openProfileSection(page, "备份与恢复");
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
  await expect(preview.getByText("1 笔", { exact: true })).toBeVisible();
  await expect(preview.getByText("1 条", { exact: true })).toBeVisible();
  await expect(preview.getByText("3 条", { exact: true })).toBeVisible();

  await view.getByRole("button", { name: "下载恢复点并恢复", exact: true }).click();
  const safetyDownloadPromise = page.waitForEvent("download");
  await alertButton(page, "继续恢复");
  const safetyDownload = await safetyDownloadPromise;
  expect(safetyDownload.suggestedFilename()).toMatch(/^life-assistant-restore-point-.*\.labackup$/);
  const safetyPath = await safetyDownload.path();
  const safetySnapshot = await decryptBackup(await readFile(safetyPath!, "utf8"), password);
  expect(safetySnapshot.data.transactions[0]?.note).toBe("恢复前当前数据");

  await expect(view.getByText("恢复完成", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => localStorage.getItem("life-assistant.trash-retention-days"))).toBe("90");
  await page.goBack();
  await tab(page, "记录");
  await expect(visiblePage(page).getByText("从备份恢复的记录", { exact: true })).toBeVisible();
  await expect(visiblePage(page).getByText("恢复前当前数据", { exact: true })).toHaveCount(0);
  await openTrashFromRecords(page);
  await expect(visiblePage(page).getByText("备份中的回收站记录", { exact: true })).toBeVisible();
});

test("no external requests; cached production app works after offline reload", async ({ page, context }) => {
  const external: string[] = [];
  context.on("request", (request) => {
    if (!new URL(request.url()).hostname.match(/^(127\.0\.0\.1|localhost)$/)) external.push(request.url());
  });
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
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
  await expect(visiblePage(page).getByText("更聪明地整理生活")).toBeVisible();
  expect(external).toEqual([]);
});

test("today summary rolls over at local midnight while app stays open", async ({ page }) => {
  await page.clock.install({ time: new Date("2026-09-22T15:59:20Z") });
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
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
  const snapshot = await page.evaluate(async () => new Promise<{ version: number; count: number; hasNotes: boolean; hasTasks: boolean; hasWeights: boolean }>((resolve, reject) => {
    const request = indexedDB.open("life-assistant");
    request.onerror = () => reject(request.error);
    request.onsuccess = () => {
      const db = request.result;
      const count = db.transaction("audit_logs").objectStore("audit_logs").count();
      count.onsuccess = () => { resolve({ version: db.version, count: count.result, hasNotes: db.objectStoreNames.contains("notes"), hasTasks: db.objectStoreNames.contains("tasks"), hasWeights: db.objectStoreNames.contains("weights") }); db.close(); };
    };
  }));
  expect(snapshot).toEqual({ version: 4, count: 1, hasNotes: true, hasTasks: true, hasWeights: true });
});

test("a post-write refresh failure does not encourage duplicate submission", async ({ page }) => {
  await page.goto("/");
  await expect(visiblePage(page).getByRole("button", { name: "记一笔", exact: true })).toBeEnabled();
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
  const form = await openTransactionEditor(page);
  await form.getByLabel("金额（元）").fill("18");
  await form.getByLabel("备注（可选）").fill("已写入但刷新失败");
  await form.getByRole("button", { name: "保存", exact: true }).click();
  const view = visiblePage(page);
  await expect(view.getByRole("alert")).toContainText("读取失败");
  await view.getByRole("button", { name: "重试", exact: true }).click();
  await expect(view.getByText("已写入但刷新失败", { exact: true })).toBeVisible();
});
