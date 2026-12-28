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
  })
);

app.route("/v1/sync", syncRoute);
app.route("/v1/route", planRoute);
app.route("/v1/hazards", hazardsRoute);

export default {
  fetch: app.fetch,
  async scheduled(event: ScheduledEvent, env: Env, ctx: ExecutionContext) {
    switch (event.cron) {
      case "*/2 * * * *":
        ctx.waitUntil(syncTrafficHazardsJob(env));
        break;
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
