import { Hono } from "hono";
import { Env } from "../types";
import { readLiveOverlay } from "../services/saOverlayStore";

export const hazardsRoute = new Hono<{ Bindings: Env }>();

hazardsRoute.get("/corridor", async (c) => {
  const minLat = Number(c.req.query("minLat"));
  const maxLat = Number(c.req.query("maxLat"));
  const minLng = Number(c.req.query("minLng"));
  const maxLng = Number(c.req.query("maxLng"));

  if ([minLat, maxLat, minLng, maxLng].some((v) => Number.isNaN(v))) {
    return c.json({ error: "Invalid bounding box parameters" }, 400);
  }

  const loLat = Math.min(minLat, maxLat);
  const hiLat = Math.max(minLat, maxLat);
  const loLng = Math.min(minLng, maxLng);
  const hiLng = Math.max(minLng, maxLng);
  const nowMs = Date.now();

  const [res, overlay] = await Promise.all([
    c.env.DB.prepare(
      `SELECT id, hazard_type AS type, severity, lat, lng, headline, advice, updated_at AS updatedAt
       FROM traffic_hazards
       WHERE lat BETWEEN ? AND ?
         AND lng BETWEEN ? AND ?
         AND (expires_at IS NULL OR expires_at > ?)
       ORDER BY updated_at DESC
       LIMIT 100`
    )
      .bind(loLat, hiLat, loLng, hiLng, nowMs)
      .all<{
        id: string;
        type: string;
        severity: string;
        lat: number;
        lng: number;
        headline: string;
        advice: string | null;
        updatedAt: number;
      }>(),
    readLiveOverlay(c.env),
  ]);

  const merged = new Map<
    string,
    {
      id: string;
      type: string;
      severity: string;
      lat: number;
      lng: number;
      headline: string;
      advice: string | null;
      updatedAt: number;
    }
  >();

  for (const row of res.results ?? []) {
    merged.set(row.id, row);
  }
  for (const hz of [...overlay.saHazards, ...overlay.nswHazards]) {
    if (
      hz.lat >= loLat &&
      hz.lat <= hiLat &&
      hz.lng >= loLng &&
      hz.lng <= hiLng &&
      (hz.expiresAt === null || hz.expiresAt > nowMs)
    ) {
      merged.set(hz.id, {
        id: hz.id,
        type: hz.type,
        severity: hz.severity,
        lat: hz.lat,
        lng: hz.lng,
        headline: hz.headline,
        advice: hz.advice,
        updatedAt: hz.updatedAt,
      });
    }
  }

  const list = Array.from(merged.values())
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, 100);

  return c.json({ hazards: list });
});
