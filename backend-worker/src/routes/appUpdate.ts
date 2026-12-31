import { Hono } from "hono";
import { Env } from "../types";

export const appUpdateRoute = new Hono<{ Bindings: Env }>();

const SAFE_APK_NAME_RE = /^[a-zA-Z0-9._-]+\.apk$/;
const SIGNATURE_MAX_SKEW_MS = 5 * 60 * 1000;

interface AppReleaseRow {
  versionCode: number;
  versionName: string;
  channel: string;
  minSupportedVersionCode: number;
  forceUpdate: number;
  fileName: string;
  r2Key: string;
  sha256: string;
  fileSizeBytes: number;
  abi: string;
  changelogZh: string;
  changelogEn: string;
  publishedAt: number;
}

function base64ToUint8Array(b64: string): Uint8Array {
  const binary = atob(b64.trim());
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export async function computeSha256Hex(buffer: ArrayBuffer): Promise<string> {
  const hashBuffer = await crypto.subtle.digest("SHA-256", buffer);
  const hashArray = new Uint8Array(hashBuffer);
  let hex = "";
  for (let i = 0; i < hashArray.length; i++) {
    hex += hashArray[i].toString(16).padStart(2, "0");
  }
  return hex;
}

/**
 * 使用 WebCrypto 验证发版脚本的 ECDSA P-256 (IEEE P1363) 签名，零共享密钥泄漏风险。
 */
export async function verifyReleaseSignature(
  publicKeySpkiB64: string,
  canonicalMessage: string,
  signatureB64: string
): Promise<boolean> {
  try {
    const spkiBytes = base64ToUint8Array(publicKeySpkiB64);
    const sigBytes = base64ToUint8Array(signatureB64);
    const cryptoKey = await crypto.subtle.importKey(
      "spki",
      spkiBytes,
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"]
    );
    const msgBytes = new TextEncoder().encode(canonicalMessage);
    return await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      cryptoKey,
      sigBytes,
      msgBytes
    );
  } catch {
    return false;
  }
}

async function readR2ChannelManifest(
  bucket: R2Bucket | undefined,
  channel: string
): Promise<AppReleaseRow | null> {
  if (!bucket) return null;
  try {
    const obj = await bucket.get(`releases/manifest-${channel}.json`);
    if (!obj) return null;
    return (await obj.json()) as AppReleaseRow;
  } catch {
    return null;
  }
}

async function readR2FileMeta(
  bucket: R2Bucket | undefined,
  fileName: string
): Promise<AppReleaseRow | null> {
  if (!bucket) return null;
  try {
    const obj = await bucket.get(`releases/meta-${fileName}.json`);
    if (!obj) return null;
    return (await obj.json()) as AppReleaseRow;
  } catch {
    return null;
  }
}

/**
 * GET /v1/app/update?versionCode=1&channel=stable
 * 安卓客户端检查新版本元数据（同时读取 R2 原子清单与 D1 版本表，取最高版本确保零单点配额阻塞）。
 */
appUpdateRoute.get("/update", async (c) => {
  const clientCodeRaw = Number(c.req.query("versionCode") ?? "0");
  const clientVersionCode = Number.isFinite(clientCodeRaw) ? Math.max(0, Math.trunc(clientCodeRaw)) : 0;
  const channel = (c.req.query("channel") || "stable").trim().toLowerCase();

  const [d1Row, r2Row] = await Promise.all([
    c.env.DB.prepare(
      `SELECT version_code AS versionCode,
              version_name AS versionName,
              channel,
              min_supported_version_code AS minSupportedVersionCode,
              force_update AS forceUpdate,
              file_name AS fileName,
              r2_key AS r2Key,
              sha256,
              file_size_bytes AS fileSizeBytes,
              abi,
              changelog_zh AS changelogZh,
              changelog_en AS changelogEn,
              published_at AS publishedAt
       FROM app_releases
       WHERE channel = ? AND is_active = 1
       ORDER BY version_code DESC
       LIMIT 1`
    )
      .bind(channel)
      .first<AppReleaseRow>()
      .catch(() => null),
    readR2ChannelManifest(c.env.RELEASES_BUCKET, channel),
  ]);

  const row =
    r2Row && (!d1Row || r2Row.versionCode >= d1Row.versionCode) ? r2Row : d1Row;

  if (!row) {
    return c.json({
      hasUpdate: false,
      forceUpdate: false,
      latestVersionCode: clientVersionCode,
      latestVersionName: "0.1.0",
      minSupportedVersionCode: 1,
      apkUrl: null,
      sha256: null,
      fileSizeBytes: 0,
      abi: "arm64-v8a",
      changelogZh: "",
      changelogEn: "",
      publishedAt: 0,
    });
  }

  const hasUpdate = row.versionCode > clientVersionCode;
  const forceUpdate =
    hasUpdate &&
    (Boolean(row.forceUpdate) || clientVersionCode < row.minSupportedVersionCode);
  const apkUrl = new URL(
    `/v1/app/download/${encodeURIComponent(row.fileName)}`,
    c.req.url
  ).toString();

  return c.json({
    hasUpdate,
    forceUpdate,
    latestVersionCode: row.versionCode,
    latestVersionName: row.versionName,
    minSupportedVersionCode: row.minSupportedVersionCode,
    apkUrl,
    sha256: row.sha256,
    fileSizeBytes: row.fileSizeBytes,
    abi: row.abi,
    changelogZh: row.changelogZh,
    changelogEn: row.changelogEn,
    publishedAt: row.publishedAt,
  });
});

/**
 * GET /v1/app/latest.apk
 * 手机浏览器首次安装永久固定短链：自动 302 跳转至最新正式版 APK 下载地址。
 */
appUpdateRoute.get("/latest.apk", async (c) => {
  const channel = (c.req.query("channel") || "stable").trim().toLowerCase();
  const [d1Row, r2Row] = await Promise.all([
    c.env.DB.prepare(
      `SELECT version_code AS versionCode, file_name AS fileName
       FROM app_releases
       WHERE channel = ? AND is_active = 1
       ORDER BY version_code DESC
       LIMIT 1`
    )
      .bind(channel)
      .first<{ versionCode: number; fileName: string }>()
      .catch(() => null),
    readR2ChannelManifest(c.env.RELEASES_BUCKET, channel),
  ]);

  const fileName =
    r2Row && (!d1Row || r2Row.versionCode >= d1Row.versionCode)
      ? r2Row.fileName
      : d1Row?.fileName;

  if (!fileName) {
    return c.json({ error: "No published APK release available yet" }, 404);
  }
  const target = new URL(
    `/v1/app/download/${encodeURIComponent(fileName)}`,
    c.req.url
  ).toString();
  return c.redirect(target, 302);
});

/**
 * GET /v1/app/download/:fileName
 * 从 Cloudflare R2 (Oceania) 流式直出签名 APK，支持 HTTP Range 断点续传与边缘缓存。
 */
appUpdateRoute.get("/download/:fileName", async (c) => {
  if (!c.env.RELEASES_BUCKET) {
    return c.json({ error: "R2 RELEASES_BUCKET binding is not configured" }, 503);
  }
  const fileName = c.req.param("fileName") || "";
  if (!SAFE_APK_NAME_RE.test(fileName)) {
    return c.json({ error: "Invalid APK file name" }, 400);
  }

  const [d1Row, r2Meta] = await Promise.all([
    c.env.DB.prepare(
      `SELECT file_name AS fileName, r2_key AS r2Key, sha256, file_size_bytes AS fileSizeBytes
       FROM app_releases
       WHERE file_name = ? AND is_active = 1
       LIMIT 1`
    )
      .bind(fileName)
      .first<{ fileName: string; r2Key: string; sha256: string; fileSizeBytes: number }>()
      .catch(() => null),
    readR2FileMeta(c.env.RELEASES_BUCKET, fileName),
  ]);

  const row = r2Meta || d1Row;

  if (!row) {
    return c.json({ error: "Release package not found" }, 404);
  }

  const hasRange = c.req.raw.headers.has("range");
  const obj = await c.env.RELEASES_BUCKET.get(
    row.r2Key,
    hasRange ? { range: c.req.raw.headers } : undefined
  );
  if (!obj) {
    return c.json({ error: "APK binary missing in R2 storage" }, 404);
  }

  const headers = new Headers();
  obj.writeHttpMetadata(headers);
  headers.set("Content-Type", "application/vnd.android.package-archive");
  headers.set("Content-Disposition", `attachment; filename="${row.fileName}"`);
  headers.set("ETag", obj.httpEtag);
  headers.set("X-Content-Sha256", row.sha256);
  headers.set("Accept-Ranges", "bytes");
  headers.set("Cache-Control", "public, max-age=31536000, immutable");

  let status = 200;
  if (hasRange && obj.range && "offset" in obj.range) {
    const start = obj.range.offset ?? 0;
    const len = obj.range.length ?? (obj.size - start);
    const end = Math.max(start, start + len - 1);
    headers.set("Content-Range", `bytes ${start}-${end}/${obj.size}`);
    headers.set("Content-Length", String(len));
    status = 206;
  } else {
    headers.set("Content-Length", String(obj.size));
  }

  return new Response(obj.body, { status, headers });
});

/**
 * PUT /v1/app/releases/upload/:fileName
 * 由本地/CI 发版脚本调用：经 ECDSA P-256 签名鉴权 + 服务端 SHA-256 校验后写入 R2。
 */
appUpdateRoute.put("/releases/upload/:fileName", async (c) => {
  if (!c.env.RELEASES_BUCKET || !c.env.RELEASE_PUBLIC_KEY_SPKI) {
    return c.json({ error: "Release storage or public verification key not configured" }, 503);
  }
  const fileName = c.req.param("fileName") || "";
  if (!SAFE_APK_NAME_RE.test(fileName)) {
    return c.json({ error: "Invalid APK file name" }, 400);
  }

  const tsRaw = Number(c.req.header("X-Release-Timestamp") || "0");
  const expectedSha256 = (c.req.header("X-Release-Sha256") || "").trim().toLowerCase();
  const expectedSize = Number(c.req.header("X-Release-Size") || "0");
  const signatureB64 = (c.req.header("X-Release-Signature") || "").trim();

  if (
    !Number.isFinite(tsRaw) ||
    Math.abs(Date.now() - tsRaw) > SIGNATURE_MAX_SKEW_MS ||
    !/^[a-f0-9]{64}$/.test(expectedSha256) ||
    !Number.isFinite(expectedSize) ||
    expectedSize <= 0 ||
    !signatureB64
  ) {
    return c.json({ error: "Invalid or expired release upload headers" }, 401);
  }

  const canonical = `UPLOAD|${tsRaw}|${fileName}|${expectedSha256}|${expectedSize}`;
  const validSig = await verifyReleaseSignature(
    c.env.RELEASE_PUBLIC_KEY_SPKI,
    canonical,
    signatureB64
  );
  if (!validSig) {
    return c.json({ error: "Invalid ECDSA release signature" }, 403);
  }

  const bodyBuf = await c.req.arrayBuffer();
  if (bodyBuf.byteLength !== expectedSize) {
    return c.json(
      { error: `Size mismatch: expected ${expectedSize}, got ${bodyBuf.byteLength}` },
      400
    );
  }

  const actualSha256 = await computeSha256Hex(bodyBuf);
  if (actualSha256 !== expectedSha256) {
    return c.json(
      { error: `SHA-256 mismatch: expected ${expectedSha256}, got ${actualSha256}` },
      400
    );
  }

  const r2Key = `releases/${fileName}`;
  await c.env.RELEASES_BUCKET.put(r2Key, bodyBuf, {
    httpMetadata: {
      contentType: "application/vnd.android.package-archive",
    },
    customMetadata: {
      sha256: actualSha256,
    },
  });

  return c.json({
    ok: true,
    r2Key,
    fileName,
    sha256: actualSha256,
    fileSizeBytes: bodyBuf.byteLength,
  });
});

/**
 * POST /v1/app/releases/publish
 * 校验 R2 对象已就绪且 ECDSA P-256 签名合法后，原子写入/更新 D1 `app_releases` 版本表。
 */
appUpdateRoute.post("/releases/publish", async (c) => {
  if (!c.env.RELEASES_BUCKET || !c.env.RELEASE_PUBLIC_KEY_SPKI) {
    return c.json({ error: "Release storage or public verification key not configured" }, 503);
  }

  let body: {
    versionCode: number;
    versionName: string;
    channel?: string;
    minSupportedVersionCode?: number;
    forceUpdate?: boolean;
    fileName: string;
    sha256: string;
    fileSizeBytes: number;
    abi?: string;
    changelogZh?: string;
    changelogEn?: string;
    timestampMs: number;
    signatureBase64: string;
  };
  try {
    body = await c.req.json();
  } catch {
    return c.json({ error: "Invalid JSON body" }, 400);
  }

  const versionCode = Math.trunc(Number(body.versionCode));
  const versionName = (body.versionName || "").trim();
  const channel = (body.channel || "stable").trim().toLowerCase();
  const minSupported = Math.max(1, Math.trunc(Number(body.minSupportedVersionCode ?? 1)));
  const forceUpdateInt = body.forceUpdate ? 1 : 0;
  const fileName = (body.fileName || "").trim();
  const sha256 = (body.sha256 || "").trim().toLowerCase();
  const fileSizeBytes = Math.trunc(Number(body.fileSizeBytes));
  const abi = (body.abi || "arm64-v8a").trim();
  const changelogZh = (body.changelogZh || "").trim();
  const changelogEn = (body.changelogEn || "").trim();
  const timestampMs = Number(body.timestampMs);
  const signatureBase64 = (body.signatureBase64 || "").trim();

  if (
    !Number.isFinite(versionCode) ||
    versionCode < 1 ||
    !versionName ||
    !SAFE_APK_NAME_RE.test(fileName) ||
    !/^[a-f0-9]{64}$/.test(sha256) ||
    !Number.isFinite(fileSizeBytes) ||
    fileSizeBytes <= 0 ||
    !Number.isFinite(timestampMs) ||
    Math.abs(Date.now() - timestampMs) > SIGNATURE_MAX_SKEW_MS ||
    !signatureBase64
  ) {
    return c.json({ error: "Invalid release metadata or expired timestamp" }, 400);
  }

  const canonical = `PUBLISH|${timestampMs}|${versionCode}|${versionName}|${channel}|${minSupported}|${forceUpdateInt}|${fileName}|${sha256}|${fileSizeBytes}`;
  const validSig = await verifyReleaseSignature(
    c.env.RELEASE_PUBLIC_KEY_SPKI,
    canonical,
    signatureBase64
  );
  if (!validSig) {
    return c.json({ error: "Invalid ECDSA publish signature" }, 403);
  }

  const r2Key = `releases/${fileName}`;
  const headObj = await c.env.RELEASES_BUCKET.head(r2Key);
  if (!headObj || headObj.size !== fileSizeBytes) {
    return c.json(
      { error: "R2 object missing or byte size mismatch; upload APK before publishing" },
      400
    );
  }

  const publishedAt = Date.now();
  const releaseRecord: AppReleaseRow = {
    versionCode,
    versionName,
    channel,
    minSupportedVersionCode: minSupported,
    forceUpdate: forceUpdateInt,
    fileName,
    r2Key,
    sha256,
    fileSizeBytes,
    abi,
    changelogZh,
    changelogEn,
    publishedAt,
  };

  // 1. 原子写入 R2 版本清单与文件元数据（与 APK 二进制同域持久化，不受 D1 免费每日行写入上限影响）
  const existingChannel = await readR2ChannelManifest(c.env.RELEASES_BUCKET, channel);
  await Promise.all([
    c.env.RELEASES_BUCKET.put(
      `releases/meta-${fileName}.json`,
      JSON.stringify(releaseRecord),
      { httpMetadata: { contentType: "application/json" } }
    ),
    !existingChannel || versionCode >= existingChannel.versionCode
      ? c.env.RELEASES_BUCKET.put(
          `releases/manifest-${channel}.json`,
          JSON.stringify(releaseRecord),
          { httpMetadata: { contentType: "application/json" } }
        )
      : Promise.resolve(),
  ]);

  // 2. 同步写入 D1 版本历史表（若触发免费版每日行写入配额则自动降级仅依赖 R2 清单）
  try {
    await c.env.DB.prepare(
      `INSERT INTO app_releases (
         version_code, version_name, channel, min_supported_version_code, force_update,
         file_name, r2_key, sha256, file_size_bytes, abi, changelog_zh, changelog_en,
         is_active, published_at
       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
       ON CONFLICT(version_code) DO UPDATE SET
         version_name = excluded.version_name,
         channel = excluded.channel,
         min_supported_version_code = excluded.min_supported_version_code,
         force_update = excluded.force_update,
         file_name = excluded.file_name,
         r2_key = excluded.r2_key,
         sha256 = excluded.sha256,
         file_size_bytes = excluded.file_size_bytes,
         abi = excluded.abi,
         changelog_zh = excluded.changelog_zh,
         changelog_en = excluded.changelog_en,
         is_active = 1,
         published_at = excluded.published_at`
    )
      .bind(
        versionCode,
        versionName,
        channel,
        minSupported,
        forceUpdateInt,
        fileName,
        r2Key,
        sha256,
        fileSizeBytes,
        abi,
        changelogZh,
        changelogEn,
        publishedAt
      )
      .run();
  } catch (err) {
    console.warn("[appUpdate] D1 release table write deferred (R2 manifest active):", err);
  }

  const downloadUrl = new URL(
    `/v1/app/download/${encodeURIComponent(fileName)}`,
    c.req.url
  ).toString();

  return c.json({
    ok: true,
    versionCode,
    versionName,
    channel,
    downloadUrl,
    latestShortcutUrl: new URL("/v1/app/latest.apk", c.req.url).toString(),
    publishedAt,
  });
});
