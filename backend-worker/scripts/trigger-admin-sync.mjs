#!/usr/bin/env node
/**
 * 使用本地 ECDSA P-256 私钥 (.release-signing-key.pem) 对生产环境 Worker 触发即时数据源热同步：
 *   node scripts/trigger-admin-sync.mjs --job all
 */
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jobIdx = process.argv.indexOf("--job");
const job = (jobIdx >= 0 && process.argv[jobIdx + 1] ? process.argv[jobIdx + 1] : "all").toLowerCase();
const workerUrl = (
  process.env.WORKER_BASE_URL ||
  "https://au-phev-copilot-worker.pcdogr.workers.dev"
).replace(/\/+$/, "");

const keyFile = path.join(__dirname, "../.release-signing-key.pem");
const privateKeyPem =
  process.env.RELEASE_SIGNING_PRIVATE_KEY_PEM ||
  (fs.existsSync(keyFile) ? fs.readFileSync(keyFile, "utf8") : "");

if (!privateKeyPem) {
  console.error("[trigger-admin-sync] Missing .release-signing-key.pem or RELEASE_SIGNING_PRIVATE_KEY_PEM");
  process.exit(1);
}

const privateKey = crypto.createPrivateKey(privateKeyPem);
const ts = Date.now();
const canonical = `ADMIN_SYNC|${ts}|${job}`;
const sigB64 = crypto
  .sign("sha256", Buffer.from(canonical, "utf8"), {
    key: privateKey,
    dsaEncoding: "ieee-p1363",
  })
  .toString("base64");

console.log(`[trigger-admin-sync] Triggering '${job}' sync on ${workerUrl} ...`);
const resp = await fetch(`${workerUrl}/v1/admin/sync?job=${encodeURIComponent(job)}`, {
  method: "POST",
  headers: {
    "X-Admin-Timestamp": String(ts),
    "X-Admin-Signature": sigB64,
  },
});

const payload = await resp.json().catch(() => ({}));
if (!resp.ok) {
  console.error(`[trigger-admin-sync] Failed (HTTP ${resp.status}):`, payload);
  process.exit(1);
}

console.log("[trigger-admin-sync] Success:", JSON.stringify(payload, null, 2));
