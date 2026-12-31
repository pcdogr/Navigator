#!/usr/bin/env node
/**
 * 将已签名的 Android Release APK 通过 ECDSA P-256 数字签名上传至 Cloudflare R2 (Oceania)
 * 并原子登记到 Cloudflare D1 `app_releases` 表，立即对全网客户端生效。
 *
 * 用法:
 *   node scripts/publish-apk-release.mjs \
 *     --apk ../android-app/app/build/outputs/apk/release/app-release.apk \
 *     --version-code 1 \
 *     --version-name 0.1.0 \
 *     --changelog-zh "首个正式签名基线包，支持 Cloudflare R2 自动升级" \
 *     --changelog-en "Initial signed release with Cloudflare R2 in-app auto-update"
 */
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

function parseArgs(argv) {
  const out = {};
  for (let i = 2; i < argv.length; i++) {
    const arg = argv[i];
    if (arg.startsWith("--")) {
      const key = arg.slice(2);
      const next = argv[i + 1];
      if (!next || next.startsWith("--")) {
        out[key] = "true";
      } else {
        out[key] = next;
        i++;
      }
    }
  }
  return out;
}

const args = parseArgs(process.argv);
const workerUrl = (
  args["worker-url"] ||
  process.env.WORKER_BASE_URL ||
  "https://au-phev-copilot-worker.pcdogr.workers.dev"
).replace(/\/+$/, "");

const apkPath = path.resolve(
  args.apk || path.join(__dirname, "../../android-app/app/build/outputs/apk/release/app-release.apk")
);
const versionCode = Number.parseInt(args["version-code"] || "1", 10);
const versionName = (args["version-name"] || "0.1.0").trim();
const channel = (args.channel || "stable").trim().toLowerCase();
const minSupportedVersionCode = Number.parseInt(args["min-supported"] || "1", 10);
const forceUpdate = args["force-update"] === "true";
const changelogZh = args["changelog-zh"] || `v${versionName} 常规体验与性能优化`;
const changelogEn = args["changelog-en"] || `v${versionName} performance and reliability improvements`;

if (!fs.existsSync(apkPath)) {
  console.error(`[publish-apk-release] APK file not found: ${apkPath}`);
  process.exit(1);
}

const privateKeyPem =
  process.env.RELEASE_SIGNING_PRIVATE_KEY_PEM ||
  (() => {
    const keyFile = path.join(__dirname, "../.release-signing-key.pem");
    if (!fs.existsSync(keyFile)) {
      console.error(
        `[publish-apk-release] Missing signing key: set RELEASE_SIGNING_PRIVATE_KEY_PEM or create ${keyFile}`
      );
      process.exit(1);
    }
    return fs.readFileSync(keyFile, "utf8");
  })();

const privateKey = crypto.createPrivateKey(privateKeyPem);
const apkBytes = fs.readFileSync(apkPath);
const fileSizeBytes = apkBytes.byteLength;
const sha256 = crypto.createHash("sha256").update(apkBytes).digest("hex");
const safeVer = versionName.replace(/[^a-zA-Z0-9._-]/g, "_");
const fileName = `au-phev-copilot-v${safeVer}-b${versionCode}-arm64.apk`;

function signCanonical(canonical) {
  return crypto
    .sign("sha256", Buffer.from(canonical, "utf8"), {
      key: privateKey,
      dsaEncoding: "ieee-p1363",
    })
    .toString("base64");
}

console.log(`[1/2] Uploading ${fileName} (${(fileSizeBytes / 1048576).toFixed(2)} MB, sha256=${sha256.slice(0, 16)}...) to Cloudflare R2...`);
const uploadTs = Date.now();
const uploadSig = signCanonical(`UPLOAD|${uploadTs}|${fileName}|${sha256}|${fileSizeBytes}`);

const uploadResp = await fetch(`${workerUrl}/v1/app/releases/upload/${encodeURIComponent(fileName)}`, {
  method: "PUT",
  headers: {
    "Content-Type": "application/vnd.android.package-archive",
    "X-Release-Timestamp": String(uploadTs),
    "X-Release-Sha256": sha256,
    "X-Release-Size": String(fileSizeBytes),
    "X-Release-Signature": uploadSig,
  },
  body: apkBytes,
});

const uploadJson = await uploadResp.json().catch(() => ({}));
if (!uploadResp.ok) {
  console.error(`[publish-apk-release] R2 upload failed (HTTP ${uploadResp.status}):`, uploadJson);
  process.exit(1);
}

console.log(`[2/2] Registering release v${versionName} (versionCode=${versionCode}) in Cloudflare D1...`);
const pubTs = Date.now();
const forceInt = forceUpdate ? 1 : 0;
const pubSig = signCanonical(
  `PUBLISH|${pubTs}|${versionCode}|${versionName}|${channel}|${minSupportedVersionCode}|${forceInt}|${fileName}|${sha256}|${fileSizeBytes}`
);

const pubResp = await fetch(`${workerUrl}/v1/app/releases/publish`, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({
    versionCode,
    versionName,
    channel,
    minSupportedVersionCode,
    forceUpdate,
    fileName,
    sha256,
    fileSizeBytes,
    abi: "arm64-v8a",
    changelogZh,
    changelogEn,
    timestampMs: pubTs,
    signatureBase64: pubSig,
  }),
});

const pubJson = await pubResp.json().catch(() => ({}));
if (!pubResp.ok) {
  console.error(`[publish-apk-release] D1 publish failed (HTTP ${pubResp.status}):`, pubJson);
  process.exit(1);
}

console.log("\n=== Release Published Successfully to Cloudflare R2 + D1 ===");
console.log(`Version         : v${versionName} (versionCode ${versionCode})`);
console.log(`Size / SHA-256  : ${(fileSizeBytes / 1048576).toFixed(2)} MB / ${sha256}`);
console.log(`Direct APK URL  : ${pubJson.downloadUrl}`);
console.log(`Latest Shortcut : ${pubJson.latestShortcutUrl}`);
