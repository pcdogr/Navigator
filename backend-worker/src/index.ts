import { Hono } from "hono";
import { cors } from "hono/cors";
import { Env } from "./types";
import { syncRoute } from "./routes/sync";
import { planRoute } from "./routes/plan";
import { hazardsRoute } from "./routes/hazards";
import { placesRoute } from "./routes/places";
import { appUpdateRoute, verifyReleaseSignature } from "./routes/appUpdate";
import { syncFuelCheckJob } from "./jobs/syncFuelCheck";
import { syncSaFuelJob } from "./jobs/syncSaFuel";
import { syncTrafficHazardsJob } from "./jobs/syncTrafficHazards";
import { syncSaTrafficHazardsJob } from "./jobs/syncSaTrafficHazards";
import { syncStaticDataJob } from "./jobs/syncStaticData";
import {
  CURATED_NSW_QLD_M1_ALERTS,
  syncSafetyCamerasJob,
} from "./jobs/syncSafetyCameras";
import {
  readLiveOverlay,
  SA_BUILTIN_ALERT_POINTS,
  SA_BUILTIN_FUEL_STATIONS,
} from "./services/saOverlayStore";

const app = new Hono<{ Bindings: Env }>();

app.use("*", cors());

app.get("/health", (c) =>
  c.json({
    ok: true,
    service: "au-phev-copilot-worker",
    version: c.env.STATIC_BUNDLE_VERSION,
    routingProvider: (c.env.ROUTING_PROVIDER || "MOCK").trim(),
  })
);

app.route("/v1/sync", syncRoute);
app.route("/v1/route", planRoute);
app.route("/v1/hazards", hazardsRoute);
app.route("/v1/places", placesRoute);
app.route("/v1/app", appUpdateRoute);

async function runSyncJobsAndCount(env: Env, job: string) {
  if (job === "all" || job === "fuel") {
    const fuelResults = await Promise.allSettled([
      syncFuelCheckJob(env),
      syncSaFuelJob(env),
    ]);
    for (const r of fuelResults) {
      if (r.status === "rejected") {
        console.warn("[runSyncJobsAndCount] Fuel sync partial error:", r.reason);
      }
    }
  }
  if (job === "sa_fuel") {
    await syncSaFuelJob(env);
  }
  if (job === "all" || job === "hazards") {
    const hzResults = await Promise.allSettled([
      syncTrafficHazardsJob(env),
      syncSaTrafficHazardsJob(env),
    ]);
    for (const r of hzResults) {
      if (r.status === "rejected") {
        console.warn("[runSyncJobsAndCount] Hazards sync partial error:", r.reason);
      }
    }
  }
  if (job === "sa_hazards") {
    await syncSaTrafficHazardsJob(env);
  }
  if (job === "all" || job === "static") {
    await syncStaticDataJob(env, "all");
    await syncSafetyCamerasJob(env);
  }
  if (job === "sa_static") {
    await syncStaticDataJob(env, "sa");
  }
  if (job === "cameras") {
    await syncSafetyCamerasJob(env);
  }

  const [fuelStations, d1SaFuelStations, fuelPrices, d1EvStations, d1Hazards, d1SaHazards, d1AllAlerts, overlay] =
    await Promise.all([
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM fuel_stations").first<{ cnt: number }>(),
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM fuel_stations WHERE state = 'SA'").first<{ cnt: number }>(),
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM fuel_prices").first<{ cnt: number }>(),
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM ev_stations").first<{ cnt: number }>(),
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM traffic_hazards").first<{ cnt: number }>(),
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM traffic_hazards WHERE id LIKE 'sa_dit_%'").first<{ cnt: number }>(),
      env.DB.prepare("SELECT COUNT(*) AS cnt FROM static_alert_points").first<{ cnt: number }>(),
      readLiveOverlay(env, true),
    ]);

  const effectiveSaFuel = Math.max(
    d1SaFuelStations?.cnt ?? 0,
    overlay.saFuelStations.length,
    SA_BUILTIN_FUEL_STATIONS.length
  );
  const saOverlayEvCount = overlay.evStations.filter(
    (e) => e.lat >= -39.0 && e.lat <= -25.0 && e.lng >= 128.0 && e.lng <= 142.0
  ).length;
  const effectiveEv = Math.max(d1EvStations?.cnt ?? 0, overlay.evStations.length, (d1EvStations?.cnt ?? 0) + saOverlayEvCount);
  const effectiveSaHazards = Math.max(d1SaHazards?.cnt ?? 0, overlay.saHazards.length);
  const totalAlerts = Math.max(
    d1AllAlerts?.cnt ?? 0,
    overlay.alertPoints.length,
    SA_BUILTIN_ALERT_POINTS.length + CURATED_NSW_QLD_M1_ALERTS.length
  );

  return {
    ok: true,
    job,
    saFuelLiveTokenConfigured: Boolean((env.SA_FUEL_SUBSCRIBER_TOKEN || "").trim()),
    qldFuelLiveTokenConfigured: Boolean((env.QLD_FUEL_SUBSCRIBER_TOKEN || "").trim()),
    counts: {
      fuelStations: (fuelStations?.cnt ?? 0) + ((d1SaFuelStations?.cnt ?? 0) === 0 ? effectiveSaFuel : 0),
      saFuelStations: effectiveSaFuel,
      fuelPrices: fuelPrices?.cnt ?? 0,
      evStations: effectiveEv,
      saEvStations: saOverlayEvCount,
      trafficHazards: (d1Hazards?.cnt ?? 0) + ((d1SaHazards?.cnt ?? 0) === 0 ? effectiveSaHazards : 0),
      saTrafficHazards: effectiveSaHazards,
      totalAlertPoints: totalAlerts,
    },
  };
}

/**
 * 仅限本地开发模式 (`ENVIRONMENT === "development"`) 的手动同步触发端点。
 */
app.post("/v1/dev/sync", async (c) => {
  if (c.env.ENVIRONMENT !== "development") {
    return c.json({ error: "Forbidden outside development environment" }, 403);
  }
  const job = (c.req.query("job") || "all").toLowerCase();
  return c.json(await runSyncJobsAndCount(c.env, job));
});

/**
 * 生产环境受 ECDSA P-256 签名保护的数据源即时热同步端点（零共享密钥泄露风险）。
 */
app.post("/v1/admin/sync", async (c) => {
  if (!c.env.RELEASE_PUBLIC_KEY_SPKI) {
    return c.json({ error: "RELEASE_PUBLIC_KEY_SPKI not configured" }, 503);
  }
  const job = (c.req.query("job") || "all").toLowerCase();
  const tsRaw = Number(c.req.header("X-Admin-Timestamp") || "0");
  const sigB64 = (c.req.header("X-Admin-Signature") || "").trim();

  if (
    !Number.isFinite(tsRaw) ||
    Math.abs(Date.now() - tsRaw) > 5 * 60 * 1000 ||
    !sigB64
  ) {
    return c.json({ error: "Invalid or expired admin sync headers" }, 401);
  }

  const canonical = `ADMIN_SYNC|${tsRaw}|${job}`;
  const valid = await verifyReleaseSignature(
    c.env.RELEASE_PUBLIC_KEY_SPKI,
    canonical,
    sigB64
  );
  if (!valid) {
    return c.json({ error: "Invalid ECDSA admin signature" }, 403);
  }

  try {
    return c.json(await runSyncJobsAndCount(c.env, job));
  } catch (err) {
    console.error("[admin/sync] Error:", err);
    return c.json({ error: err instanceof Error ? err.message : String(err) }, 500);
  }
});

export default {
  fetch: app.fetch,
  async scheduled(event: ScheduledEvent, env: Env, ctx: ExecutionContext) {
    switch (event.cron) {
      case "*/15 * * * *":
      case "*/2 * * * *":
        ctx.waitUntil(
          Promise.allSettled([
            syncTrafficHazardsJob(env),
            syncSaTrafficHazardsJob(env),
          ])
        );
        break;
      case "*/30 * * * *":
      case "*/10 * * * *":
        ctx.waitUntil(
          Promise.allSettled([
            syncFuelCheckJob(env),
            syncSaFuelJob(env),
          ])
        );
        break;
      case "0 17 * * SUN":
      case "0 17 * * 1":
      case "0 17 * * 0":
        ctx.waitUntil(
          Promise.allSettled([
            syncStaticDataJob(env, "all"),
            syncSafetyCamerasJob(env),
          ])
        );
        break;
      default:
        console.warn("Unhandled cron trigger:", event.cron);
    }
  },
};
