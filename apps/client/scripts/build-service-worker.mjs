import { createHash } from "node:crypto";
import { readdir, readFile, writeFile } from "node:fs/promises";
import { resolve } from "node:path";

const root = resolve("dist");
const files = (await readdir(root, { recursive: true, withFileTypes: true }))
  .filter((entry) => entry.isFile() && entry.name !== "sw.js")
  .map((entry) => resolve(entry.parentPath, entry.name).slice(root.length).replaceAll("\\", "/"))
  .sort();
const digest = createHash("sha256");
for (const file of files) digest.update(file).update(await readFile(root + file));
const cacheName = "life-assistant-shell-" + digest.digest("hex").slice(0, 16);
const assets = ["/", ...files];
const source = `
const CACHE_NAME = ${JSON.stringify(cacheName)};
const ASSETS = ${JSON.stringify(assets)};
self.addEventListener("install", (event) => {
  // All generated chunks must be available before this worker may activate.
  event.waitUntil(caches.open(CACHE_NAME).then((cache) => cache.addAll(ASSETS)));
});
self.addEventListener("activate", (event) => {
  event.waitUntil((async () => {
    const names = await caches.keys();
    await Promise.all(names.filter((name) =>
      (name.startsWith("life-assistant-shell-") || name === "life-assistant-v2") && name !== CACHE_NAME
    ).map((name) => caches.delete(name)));
    await self.clients.claim();
  })());
});
self.addEventListener("fetch", (event) => {
  const url = new URL(event.request.url);
  if (event.request.method !== "GET" || url.origin !== self.location.origin) return;
  const path = event.request.mode === "navigate" ? "/" : url.pathname;
  // Never cache business data, API responses, or third-party requests.
  if (!ASSETS.includes(path)) return;
  event.respondWith(caches.open(CACHE_NAME).then(async (cache) =>
    (await cache.match(path)) || fetch(event.request)
  ));
});
`;
await writeFile(resolve(root, "sw.js"), source);
console.log("Offline shell:", cacheName, "(" + assets.length + " assets)");
