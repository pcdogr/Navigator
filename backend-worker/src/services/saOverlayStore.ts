import { Env } from "../types";

export interface OverlayTariffItem {
  operatorKey: string;
  operatorName: string;
  chargeType: "AC" | "DC";
  minKw: number;
  maxKw: number;
  offPeakAudPerKwh: number;
  peakAudPerKwh: number;
  peakHoursLocal: string | null;
}

export interface OverlayAlertPointItem {
  id: string;
  type: string;
  state: string;
  lat: number;
  lng: number;
  speedLimitKmh: number | null;
  headingDeg: number | null;
  roadName: string;
  sourceUpdatedAt: number;
}

export interface OverlayFuelStationItem {
  id: string;
  state: string;
  brand: string;
  name: string;
  address: string | null;
  lat: number;
  lng: number;
  prices: Record<string, number>; // fuelType -> priceCents
  updatedAt: number;
}

export interface OverlayEvStationItem {
  id: string;
  operatorKey: string;
  name: string;
  lat: number;
  lng: number;
  maxKw: number;
  isDc: number;
  connectorsCsv: string;
  overridePriceAud: number | null;
  updatedAt: number;
}

export interface OverlayHazardItem {
  id: string;
  type: string;
  severity: string;
  lat: number;
  lng: number;
  headline: string;
  advice: string | null;
  expiresAt: number | null;
  updatedAt: number;
}

export interface LiveRuntimeOverlay {
  updatedAt: number;
  evStations: OverlayEvStationItem[];
  saHazards: OverlayHazardItem[];
  nswHazards: OverlayHazardItem[];
  saFuelStations: OverlayFuelStationItem[];
  alertPoints: OverlayAlertPointItem[];
}

const OVERLAY_R2_KEY = "runtime-cache/live-overlay-v1.json";
const SEED_TS = 1798550000000;

let memOverlayCache: { expiresAtMs: number; data: LiveRuntimeOverlay } | null = null;

export const SA_BUILTIN_TARIFFS: OverlayTariffItem[] = [
  {
    operatorKey: "raa_dc",
    operatorName: "RAA Charge Fast / Ultra-Fast DC (SA)",
    chargeType: "DC",
    minKw: 50.0,
    maxKw: 200.0,
    offPeakAudPerKwh: 0.54,
    peakAudPerKwh: 0.64,
    peakHoursLocal: "16:00-20:00",
  },
  {
    operatorKey: "raa_ac",
    operatorName: "RAA Charge Destination AC (SA)",
    chargeType: "AC",
    minKw: 7.0,
    maxKw: 22.0,
    offPeakAudPerKwh: 0.39,
    peakAudPerKwh: 0.39,
    peakHoursLocal: null,
  },
];

export const SA_BUILTIN_ALERT_POINTS: OverlayAlertPointItem[] = [
  { id: "sa_mpdc_101", type: "PHONE_SEATBELT", state: "SA", lat: -34.9182, lng: 138.5635, speedLimitKmh: 60, headingDeg: null, roadName: "South Rd, Torrensville (SA MPDC)", sourceUpdatedAt: SEED_TS },
  { id: "sa_mpdc_102", type: "PHONE_SEATBELT", state: "SA", lat: -35.0235, lng: 138.5592, speedLimitKmh: 90, headingDeg: null, roadName: "North-South Mwy / South Rd, Darlington (SA MPDC)", sourceUpdatedAt: SEED_TS },
  { id: "sa_mpdc_103", type: "PHONE_SEATBELT", state: "SA", lat: -34.8475, lng: 138.6650, speedLimitKmh: 60, headingDeg: null, roadName: "North East Rd, Valley View (SA MPDC)", sourceUpdatedAt: SEED_TS },
  { id: "sa_mpdc_104", type: "PHONE_SEATBELT", state: "SA", lat: -34.8355, lng: 138.5985, speedLimitKmh: 80, headingDeg: null, roadName: "Port Wakefield Rd, Gepps Cross (SA MPDC)", sourceUpdatedAt: SEED_TS },
  { id: "sa_mpdc_105", type: "PHONE_SEATBELT", state: "SA", lat: -34.8722, lng: 138.5682, speedLimitKmh: 60, headingDeg: null, roadName: "Regency Rd, Regency Park (SA MPDC)", sourceUpdatedAt: SEED_TS },
  { id: "sa_mpdc_106", type: "PHONE_SEATBELT", state: "SA", lat: -34.8895, lng: 138.6475, speedLimitKmh: 60, headingDeg: null, roadName: "Payneham Rd, Felixstow (SA MPDC)", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_201_s", type: "P2P_START", state: "SA", lat: -34.9912, lng: 138.7055, speedLimitKmh: 90, headingDeg: 305.0, roadName: "South Eastern Fwy Downhill P2P Start, Crafers", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_201_e", type: "P2P_END", state: "SA", lat: -34.9625, lng: 138.6455, speedLimitKmh: 90, headingDeg: 305.0, roadName: "South Eastern Fwy Downhill P2P End, Tollgate", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_202_s", type: "P2P_START", state: "SA", lat: -34.5360, lng: 138.4310, speedLimitKmh: 110, headingDeg: 325.0, roadName: "Port Wakefield Hwy P2P Start, Lower Light", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_202_e", type: "P2P_END", state: "SA", lat: -34.1880, lng: 138.1490, speedLimitKmh: 110, headingDeg: 325.0, roadName: "Port Wakefield Hwy P2P End, Port Wakefield", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_203_s", type: "P2P_START", state: "SA", lat: -35.6950, lng: 139.8560, speedLimitKmh: 110, headingDeg: 140.0, roadName: "Dukes Hwy P2P Start, Coonalpyn", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_203_e", type: "P2P_END", state: "SA", lat: -35.8820, lng: 140.0450, speedLimitKmh: 110, headingDeg: 140.0, roadName: "Dukes Hwy P2P End, Tintinara", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_204_s", type: "P2P_START", state: "SA", lat: -34.7250, lng: 138.5980, speedLimitKmh: 110, headingDeg: 35.0, roadName: "Northern Expy P2P Start, Waterloo Corner", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_204_e", type: "P2P_END", state: "SA", lat: -34.6180, lng: 138.6850, speedLimitKmh: 110, headingDeg: 35.0, roadName: "Northern Expy P2P End, Gawler", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_205_s", type: "P2P_START", state: "SA", lat: -35.2250, lng: 138.5560, speedLimitKmh: 100, headingDeg: 155.0, roadName: "Victor Harbor Rd P2P Start, McLaren Vale", sourceUpdatedAt: SEED_TS },
  { id: "sa_p2p_205_e", type: "P2P_END", state: "SA", lat: -35.3490, lng: 138.6220, speedLimitKmh: 100, headingDeg: 155.0, roadName: "Victor Harbor Rd P2P End, Mount Compass", sourceUpdatedAt: SEED_TS },
  { id: "sa_cam_301", type: "RED_LIGHT_SPEED", state: "SA", lat: -34.9635, lng: 138.5545, speedLimitKmh: 60, headingDeg: null, roadName: "Anzac Hwy & Marion Rd, Plympton", sourceUpdatedAt: SEED_TS },
  { id: "sa_cam_302", type: "RED_LIGHT_SPEED", state: "SA", lat: -34.8725, lng: 138.5990, speedLimitKmh: 60, headingDeg: null, roadName: "Main North Rd & Regency Rd, Prospect", sourceUpdatedAt: SEED_TS },
  { id: "sa_cam_303", type: "FIXED_SPEED", state: "SA", lat: -34.9720, lng: 138.6620, speedLimitKmh: 90, headingDeg: 300.0, roadName: "South Eastern Fwy, Leawood Gardens (Citybound)", sourceUpdatedAt: SEED_TS },
  { id: "sa_cam_304", type: "RED_LIGHT_SPEED", state: "SA", lat: -34.9648, lng: 138.6075, speedLimitKmh: 60, headingDeg: null, roadName: "Cross Rd & Unley Rd, Kings Park", sourceUpdatedAt: SEED_TS },
  { id: "sa_sch_401", type: "SCHOOL_ZONE", state: "SA", lat: -34.9465, lng: 138.6230, speedLimitKmh: 25, headingDeg: null, roadName: "Glen Osmond Rd School Zone, Parkside (25 when children present)", sourceUpdatedAt: SEED_TS },
  { id: "sa_sch_402", type: "SCHOOL_ZONE", state: "SA", lat: -34.8880, lng: 138.5940, speedLimitKmh: 25, headingDeg: null, roadName: "Prospect Rd School Zone, Prospect (25 when children present)", sourceUpdatedAt: SEED_TS },
];

export const SA_BUILTIN_FUEL_STATIONS: OverlayFuelStationItem[] = [
  { id: "SA_SEED_5001", state: "SA", brand: "Costco", name: "Costco Fuel Adelaide (Kilburn)", address: "404-406 Churchill Rd, Kilburn SA 5084", lat: -34.8615, lng: 138.5845, prices: { U91: 169.7, P98: 188.7, PDL: 181.7 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5002", state: "SA", brand: "X Convenience", name: "X Convenience Prospect", address: "312 Main North Rd, Prospect SA 5082", lat: -34.8765, lng: 138.6012, prices: { U91: 173.9, E10: 171.9, P95: 187.9, P98: 195.9, DL: 184.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5003", state: "SA", brand: "OTR", name: "OTR West Terrace Adelaide CBD", address: "92 West Terrace, Adelaide SA 5000", lat: -34.9295, lng: 138.5878, prices: { U91: 191.9, E10: 189.9, P95: 206.9, P98: 214.9, PDL: 195.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5004", state: "SA", brand: "Liberty", name: "Liberty Plympton Anzac Hwy", address: "295 Anzac Hwy, Plympton SA 5038", lat: -34.9612, lng: 138.5582, prices: { U91: 174.5, P95: 188.5, P98: 196.5, DL: 185.5 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5005", state: "SA", brand: "United", name: "United Gawler Main North Rd", address: "17 Main North Rd, Evanston SA 5116", lat: -34.6195, lng: 138.7380, prices: { U91: 176.9, E10: 174.9, P95: 190.9, P98: 198.9, DL: 187.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5006", state: "SA", brand: "Ampol", name: "Ampol Foodary Nuriootpa (Barossa)", address: "62 Murray St, Nuriootpa SA 5355", lat: -34.4712, lng: 138.9935, prices: { U91: 183.9, P95: 198.9, P98: 206.9, PDL: 191.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5007", state: "SA", brand: "BP", name: "BP On The Run Crafers (SE Freeway)", address: "2 Main St, Crafers SA 5152", lat: -34.9965, lng: 138.7095, prices: { U91: 193.9, P95: 208.9, P98: 216.9, PDL: 197.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5008", state: "SA", brand: "Shell", name: "Shell Reddy Express Murray Bridge", address: "189 Adelaide Rd, Murray Bridge SA 5253", lat: -35.1210, lng: 139.2565, prices: { U91: 179.9, E10: 177.9, P95: 194.9, P98: 202.9, DL: 188.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5009", state: "SA", brand: "OTR", name: "OTR Motorsports Park Tailem Bend", address: "543 Dukes Hwy, Tailem Bend SA 5260", lat: -35.2885, lng: 139.4920, prices: { U91: 189.9, P98: 212.9, DL: 194.9 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5010", state: "SA", brand: "Liberty", name: "Liberty McLaren Vale", address: "118 Main Rd, McLaren Vale SA 5171", lat: -35.2185, lng: 138.5410, prices: { U91: 177.5, P95: 191.5, P98: 199.5, DL: 186.5 }, updatedAt: SEED_TS },
  { id: "SA_SEED_5011", state: "SA", brand: "BP", name: "BP Port Wakefield Highway Travel", address: "32 Snowtown Rd, Port Wakefield SA 5550", lat: -34.1842, lng: 138.1485, prices: { U91: 186.9, P98: 209.9, PDL: 193.9 }, updatedAt: SEED_TS },
];

function emptyOverlay(): LiveRuntimeOverlay {
  return {
    updatedAt: 0,
    evStations: [],
    saHazards: [],
    nswHazards: [],
    saFuelStations: [],
    alertPoints: [],
  };
}

export async function readLiveOverlay(env: Env, bypassMemCache = false): Promise<LiveRuntimeOverlay> {
  const now = Date.now();
  if (!bypassMemCache && memOverlayCache && memOverlayCache.expiresAtMs > now) {
    return memOverlayCache.data;
  }
  if (!env.RELEASES_BUCKET) {
    return emptyOverlay();
  }
  try {
    const obj = await env.RELEASES_BUCKET.get(OVERLAY_R2_KEY);
    if (!obj) return emptyOverlay();
    const parsed = (await obj.json()) as Partial<LiveRuntimeOverlay>;
    const normalized: LiveRuntimeOverlay = {
      updatedAt: parsed.updatedAt ?? 0,
      evStations: Array.isArray(parsed.evStations) ? parsed.evStations : [],
      saHazards: Array.isArray(parsed.saHazards) ? parsed.saHazards : [],
      nswHazards: Array.isArray(parsed.nswHazards) ? parsed.nswHazards : [],
      saFuelStations: Array.isArray(parsed.saFuelStations) ? parsed.saFuelStations : [],
      alertPoints: Array.isArray(parsed.alertPoints) ? parsed.alertPoints : [],
    };
    memOverlayCache = { expiresAtMs: now + 60_000, data: normalized };
    return normalized;
  } catch {
    return emptyOverlay();
  }
}

export async function updateLiveOverlay(
  env: Env,
  patch: Partial<LiveRuntimeOverlay>
): Promise<void> {
  if (!env.RELEASES_BUCKET) return;
  const current = await readLiveOverlay(env, true);
  const next: LiveRuntimeOverlay = {
    updatedAt: Date.now(),
    evStations: patch.evStations ?? current.evStations,
    saHazards: patch.saHazards ?? current.saHazards,
    nswHazards: patch.nswHazards ?? current.nswHazards,
    saFuelStations: patch.saFuelStations ?? current.saFuelStations,
    alertPoints: patch.alertPoints ?? current.alertPoints,
  };
  await env.RELEASES_BUCKET.put(OVERLAY_R2_KEY, JSON.stringify(next), {
    httpMetadata: { contentType: "application/json" },
  });
  memOverlayCache = { expiresAtMs: Date.now() + 60_000, data: next };
}
