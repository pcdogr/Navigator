import { Hono } from "hono";
import { CalendarRulesDto, Env } from "../types";
import {
  readLiveOverlay,
  SA_BUILTIN_ALERT_POINTS,
  SA_BUILTIN_TARIFFS,
} from "../services/saOverlayStore";
import { CURATED_NSW_QLD_M1_ALERTS } from "../jobs/syncSafetyCameras";

export const syncRoute = new Hono<{ Bindings: Env }>();

const DEFAULT_NSW_CALENDAR: CalendarRulesDto = {
  timezone: "Australia/Sydney",
  schoolZoneWindows: [
    { start: "08:00", end: "09:30" },
    { start: "14:30", end: "16:00" },
  ],
  schoolTerms: [
    { name: "NSW 2027 Term 1 (Eastern)", start: "2027-02-01", end: "2027-04-09" },
    { name: "NSW 2027 Term 2", start: "2027-04-27", end: "2027-07-02" },
    { name: "NSW 2027 Term 3", start: "2027-07-19", end: "2027-09-24" },
    { name: "NSW 2027 Term 4", start: "2027-10-11", end: "2027-12-20" },
  ],
  doubleDemeritPeriods: [
    { name: "Christmas / New Year 2026-2027", start: "2026-12-24", end: "2027-01-03" },
    { name: "Australia Day 2027", start: "2027-01-22", end: "2027-01-26" },
    { name: "Easter 2027", start: "2027-03-25", end: "2027-03-29" },
    { name: "ANZAC Day 2027", start: "2027-04-23", end: "2027-04-26" },
  ],
};

syncRoute.get("/static", async (c) => {
  const clientVersion = c.req.query("version");
  const serverVersion = c.env.STATIC_BUNDLE_VERSION || "2026.12.29.01";

  if (clientVersion && clientVersion === serverVersion) {
    return c.json({ version: serverVersion, upToDate: true });
  }

  const [alertsRes, tariffsRes, calRow, overlay] = await Promise.all([
    c.env.DB.prepare(
      `SELECT id, alert_type AS type, state, lat, lng, speed_limit_kmh AS speedLimitKmh,
              heading_deg AS headingDeg, road_name AS roadName, updated_at AS sourceUpdatedAt
       FROM static_alert_points
       ORDER BY id ASC`
    ).all(),
    c.env.DB.prepare(
      `SELECT operator_key AS operatorKey, operator_name AS operatorName, charge_type AS chargeType,
              min_kw AS minKw, max_kw AS maxKw, off_peak_aud_per_kwh AS offPeakAudPerKwh,
              peak_aud_per_kwh AS peakAudPerKwh, peak_hours_local AS peakHoursLocal
       FROM ev_operator_tariffs
       ORDER BY operator_key ASC`
    ).all(),
    c.env.DB.prepare(
      `SELECT payload_json AS payloadJson FROM calendar_rules WHERE rule_key = ?`
    )
      .bind("NSW_DEFAULT")
      .first<{ payloadJson: string }>()
      .catch(() => null),
    readLiveOverlay(c.env),
  ]);

  let calendarRules: CalendarRulesDto = DEFAULT_NSW_CALENDAR;
  if (calRow?.payloadJson) {
    try {
      calendarRules = JSON.parse(calRow.payloadJson) as CalendarRulesDto;
    } catch {
      calendarRules = DEFAULT_NSW_CALENDAR;
    }
  }

  const alertMap = new Map<string, Record<string, unknown>>();
  for (const pt of [...SA_BUILTIN_ALERT_POINTS, ...CURATED_NSW_QLD_M1_ALERTS]) {
    alertMap.set(pt.id, { ...pt });
  }
  for (const pt of overlay.alertPoints) {
    alertMap.set(pt.id, { ...pt });
  }
  for (const row of (alertsRes.results ?? []) as Array<Record<string, unknown>>) {
    if (typeof row.id === "string") {
      alertMap.set(row.id, row);
    }
  }

  const tariffMap = new Map<string, Record<string, unknown>>();
  for (const t of SA_BUILTIN_TARIFFS) {
    tariffMap.set(t.operatorKey, { ...t, confidence: "ESTIMATED" });
  }
  for (const row of (tariffsRes.results ?? []) as Array<Record<string, unknown>>) {
    if (typeof row.operatorKey === "string") {
      tariffMap.set(row.operatorKey, { ...row, confidence: "ESTIMATED" });
    }
  }

  return c.json({
    version: serverVersion,
    upToDate: false,
    alertPoints: Array.from(alertMap.values()),
    evOperatorTariffs: Array.from(tariffMap.values()),
    calendarRules,
  });
});
