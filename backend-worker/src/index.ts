import { Hono } from "hono";
import { cors } from "hono/cors";
import { Env } from "./types";
import { syncRoute } from "./routes/sync";
import { planRoute } from "./routes/plan";
import { hazardsRoute } from "./routes/hazards";
import { syncFuelCheckJob } from "./jobs/syncFuelCheck";
import { syncTrafficHazardsJob } from "./jobs/syncTrafficHazards";
import { syncStaticDataJob } from "./jobs/syncStaticData";

const app = new Hono<{ Bindings: Env }>();

app.use("*", cors());

app.get("/health", (c) =>
  c.json({
    ok: true,
    service: "au-phev-copilot-worker",
    version: c.env.STATIC_BUNDLE_VERSION,
    routingProvider: c.env.ROUTING_PROVIDER || "MOCK",
  })
);

app.route("/v1/sync", syncRoute);
app.route("/v1/route", planRoute);
app.route("/v1/hazards", hazardsRoute);

/**
 * 仅限本地开发模式 (`ENVIRONMENT === "development"`) 的手动同步触发端点，
 * 用于在 `wrangler dev --local` 下立即拉取真实 NSW FuelCheck / TfNSW / OCM 数据验证。
 */
app.post("/v1/dev/sync", async (c) => {
  if (c.env.ENVIRONMENT !== "development") {
    return c.json({ error: "Forbidden outside development environment" }, 403);
  }
  const job = (c.req.query("job") || "all").toLowerCase();

  if (job === "all" || job === "fuel") {
    await syncFuelCheckJob(c.env);
  }
  if (job === "all" || job === "hazards") {
    await syncTrafficHazardsJob(c.env);
  }
  if (job === "all" || job === "static") {
    await syncStaticDataJob(c.env);
  }

  const [fuelStations, fuelPrices, evStations, hazards] = await Promise.all([
    c.env.DB.prepare("SELECT COUNT(*) AS cnt FROM fuel_stations").first<{ cnt: number }>(),
    c.env.DB.prepare("SELECT COUNT(*) AS cnt FROM fuel_prices").first<{ cnt: number }>(),
    c.env.DB.prepare("SELECT COUNT(*) AS cnt FROM ev_stations").first<{ cnt: number }>(),
    c.env.DB.prepare("SELECT COUNT(*) AS cnt FROM traffic_hazards").first<{ cnt: number }>(),
  ]);

  return c.json({
    ok: true,
    job,
    counts: {
      fuelStations: fuelStations?.cnt ?? 0,
      fuelPrices: fuelPrices?.cnt ?? 0,
      evStations: evStations?.cnt ?? 0,
      trafficHazards: hazards?.cnt ?? 0,
    },
  });
});

export default {
  fetch: app.fetch,
  async scheduled(event: ScheduledEvent, env: Env, ctx: ExecutionContext) {
    switch (event.cron) {
      case "*/2 * * * *":
        ctx.waitUntil(syncTrafficHazardsJob(env));
        break;
      case "*/30 * * * *":
      case "*/10 * * * *":
        ctx.waitUntil(syncFuelCheckJob(env));
        break;
      case "0 17 * * 0":
        ctx.waitUntil(syncStaticDataJob(env));
        break;
      default:
        console.warn("Unhandled cron trigger:", event.cron);
    }
  },
};
