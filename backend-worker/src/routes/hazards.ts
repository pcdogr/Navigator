import { Hono } from "hono";
import { Env } from "../types";

export const hazardsRoute = new Hono<{ Bindings: Env }>();

hazardsRoute.get("/corridor", async (c) => {
  const minLat = Number(c.req.query("minLat"));
  const maxLat = Number(c.req.query("maxLat"));
  const minLng = Number(c.req.query("minLng"));
  const maxLng = Number(c.req.query("maxLng"));

  if ([minLat, maxLat, minLng, maxLng].some((v) => Number.isNaN(v))) {
    return c.json({ error: "Invalid bounding box parameters" }, 400);
  }

  const nowMs = Date.now();
  const res = await c.env.DB.prepare(
    `SELECT id, hazard_type AS type, severity, lat, lng, headline, advice, updated_at AS updatedAt
     FROM traffic_hazards
     WHERE lat BETWEEN ? AND ?
       AND lng BETWEEN ? AND ?
       AND (expires_at IS NULL OR expires_at > ?)
     ORDER BY updated_at DESC
     LIMIT 100`
  )
    .bind(
      Math.min(minLat, maxLat),
      Math.max(minLat, maxLat),
      Math.min(minLng, maxLng),
      Math.max(minLng, maxLng),
      nowMs
    )
    .all();

  return c.json({ hazards: res.results ?? [] });
});
