export interface Env {
  DB: D1Database;
  ENVIRONMENT: string;
  STATIC_BUNDLE_VERSION: string;
  TFNSW_API_KEY?: string;
  FUELCHECK_CLIENT_ID?: string;
  FUELCHECK_CLIENT_SECRET?: string;
  OCM_API_KEY?: string;
  ROUTING_API_KEY?: string;
  ROUTING_PROVIDER?: "GOOGLE" | "TOMTOM" | "VALHALLA" | "MOCK";
}

export interface LatLng {
  lat: number;
  lng: number;
}

export interface RoutePlanRequest {
  origin: LatLng;
  destination: LatLng;
  fuelGrade: string;
  connectors: string[];
  hevLPer100km: number;
  evKwhPer100km: number;
  chargingEfficiency: number;
  corridorKm?: number;
  maxCandidatesPerType?: number;
}

export interface EnergyCandidateDto {
  id: string;
  mode: "FUEL" | "CHARGE";
  name: string;
  brand: string;
  lat: number;
  lng: number;
  unitPriceAud: number;
  priceSource:
    | "LIVE_FUELCHECK"
    | "STATION_OVERRIDE"
    | "OPERATOR_TARIFF_ESTIMATE";
  priceUpdatedAt: number;
  routeProgressKm: number;
  deltaKm: number;
  deltaDetourMin: number;
  stationPowerKw?: number;
  isDc?: boolean;
  rightTurnPenalty: boolean;
}

export interface TrafficHazardDto {
  id: string;
  type: string;
  severity: string;
  lat: number;
  lng: number;
  headline: string;
  advice?: string | null;
  updatedAt: number;
}

export interface CalendarRulesDto {
  timezone?: string;
  schoolZoneWindows?: Array<{ start: string; end: string }>;
  schoolTerms: Array<{ name?: string; start: string; end: string }>;
  doubleDemeritPeriods: Array<{ name: string; start: string; end: string }>;
}
