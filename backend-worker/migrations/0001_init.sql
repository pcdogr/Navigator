-- AU PHEV Co-Pilot D1 Database Schema (v1)

-- 1. 油站基础表
CREATE TABLE IF NOT EXISTS fuel_stations (
    station_code TEXT PRIMARY KEY,
    state TEXT NOT NULL DEFAULT 'NSW',
    brand TEXT NOT NULL,
    name TEXT NOT NULL,
    address TEXT,
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_fuel_stations_geo ON fuel_stations(lat, lng);

-- 2. 实时油价表
CREATE TABLE IF NOT EXISTS fuel_prices (
    station_code TEXT NOT NULL,
    fuel_type TEXT NOT NULL,         -- E10, U91, P95, P98, DL, PDL
    price_cents REAL NOT NULL,       -- 澳洲油价常用分/升，如 189.9
    last_updated INTEGER NOT NULL,
    PRIMARY KEY (station_code, fuel_type),
    FOREIGN KEY (station_code) REFERENCES fuel_stations(station_code)
);
CREATE INDEX IF NOT EXISTS idx_fuel_prices_type ON fuel_prices(fuel_type);

-- 3. 充电桩站点表
CREATE TABLE IF NOT EXISTS ev_stations (
    id TEXT PRIMARY KEY,
    operator_key TEXT NOT NULL,
    name TEXT NOT NULL,
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    max_kw REAL NOT NULL,
    is_dc INTEGER NOT NULL DEFAULT 1, -- 1=DC, 0=AC
    connectors_csv TEXT NOT NULL,     -- "Type2,CCS2"
    override_price_aud REAL,          -- 若已知该站精确电价或免费(0.0)则覆盖运营商默认表
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_ev_stations_geo ON ev_stations(lat, lng);

-- 4. 澳洲充电运营商阶梯费率兜底表
CREATE TABLE IF NOT EXISTS ev_operator_tariffs (
    operator_key TEXT PRIMARY KEY,
    operator_name TEXT NOT NULL,
    charge_type TEXT NOT NULL,        -- AC | DC
    min_kw REAL NOT NULL,
    max_kw REAL NOT NULL,
    off_peak_aud_per_kwh REAL NOT NULL,
    peak_aud_per_kwh REAL NOT NULL,
    peak_hours_local TEXT,            -- 例如 "16:00-20:00"
    updated_at INTEGER NOT NULL
);

-- 5. 实时交通突发事件表 (P1 Hazards)
CREATE TABLE IF NOT EXISTS traffic_hazards (
    id TEXT PRIMARY KEY,
    hazard_type TEXT NOT NULL,        -- ACCIDENT, ROADWORK, FLOOD, FIRE, CLOSURE, OBSTRUCTION
    severity TEXT NOT NULL,           -- HIGH, MEDIUM, LOW
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    headline TEXT NOT NULL,
    advice TEXT,
    expires_at INTEGER,
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_hazards_geo ON traffic_hazards(lat, lng);

-- 6. 静态高罚款预警点位表 (P0 Fine Points)
CREATE TABLE IF NOT EXISTS static_alert_points (
    id TEXT PRIMARY KEY,
    alert_type TEXT NOT NULL,         -- FIXED_SPEED, RED_LIGHT_SPEED, MOBILE_ZONE, PHONE_SEATBELT, P2P_START, P2P_END, SCHOOL_ZONE
    state TEXT NOT NULL DEFAULT 'NSW',
    lat REAL NOT NULL,
    lng REAL NOT NULL,
    speed_limit_kmh INTEGER,
    heading_deg REAL,                 -- NULL 表示双向
    road_name TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_static_alerts_state ON static_alert_points(state, alert_type);
