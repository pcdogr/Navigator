-- AU PHEV Co-Pilot D1 Migration 0002: Metadata, Calendar Rules & NSW Reference Seed Data

-- 7. 新州校历与双倍扣分日历配置表
CREATE TABLE IF NOT EXISTS calendar_rules (
    rule_key TEXT PRIMARY KEY,
    payload_json TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);

-- 8. 同步状态元数据表（记录增量游标与数据版本）
CREATE TABLE IF NOT EXISTS sync_metadata (
    meta_key TEXT PRIMARY KEY,
    meta_value TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);

-- 导入澳洲充电运营商阶梯费率兜底表 (来自 data/au_ev_tariffs.seed.json)
INSERT OR REPLACE INTO ev_operator_tariffs (
    operator_key, operator_name, charge_type, min_kw, max_kw,
    off_peak_aud_per_kwh, peak_aud_per_kwh, peak_hours_local, updated_at
) VALUES
    ('council_free_ac', 'Local Council / Shopping Centre Free AC', 'AC', 3.5, 22.0, 0.00, 0.00, NULL, 1798500000000),
    ('paid_dest_ac', 'Destination Paid AC (Exploren / Jolt / Council)', 'AC', 7.0, 22.0, 0.30, 0.40, '16:00-20:00', 1798500000000),
    ('nrma_dc', 'NRMA Fast Charging', 'DC', 50.0, 150.0, 0.54, 0.59, '16:00-20:00', 1798500000000),
    ('chargefox_dc_50', 'Chargefox 50kW DC', 'DC', 25.0, 75.0, 0.48, 0.60, '16:00-20:00', 1798500000000),
    ('evie_dc', 'Evie Networks DC', 'DC', 50.0, 350.0, 0.55, 0.68, '16:00-20:00', 1798500000000),
    ('ampcharge_dc', 'Ampol AmpCharge', 'DC', 50.0, 150.0, 0.60, 0.69, '16:00-20:00', 1798500000000),
    ('bp_pulse_dc', 'BP Pulse', 'DC', 50.0, 150.0, 0.58, 0.68, '16:00-20:00', 1798500000000),
    ('tesla_supercharger_open', 'Tesla Supercharger (Non-Tesla)', 'DC', 120.0, 250.0, 0.52, 0.72, '16:00-20:00', 1798500000000);

-- 导入新州 2026-2027 学期与双倍扣分节假日日历
INSERT OR REPLACE INTO calendar_rules (rule_key, payload_json, updated_at) VALUES (
    'NSW_DEFAULT',
    '{"timezone":"Australia/Sydney","schoolZoneWindows":[{"start":"08:00","end":"09:30"},{"start":"14:30","end":"16:00"}],"schoolTerms":[{"name":"NSW 2027 Term 1 (Eastern)","start":"2027-02-01","end":"2027-04-09"},{"name":"NSW 2027 Term 2","start":"2027-04-27","end":"2027-07-02"},{"name":"NSW 2027 Term 3","start":"2027-07-19","end":"2027-09-24"},{"name":"NSW 2027 Term 4","start":"2027-10-11","end":"2027-12-20"}],"doubleDemeritPeriods":[{"name":"Christmas / New Year 2026-2027","start":"2026-12-24","end":"2027-01-03"},{"name":"Australia Day 2027","start":"2027-01-22","end":"2027-01-26"},{"name":"Easter 2027","start":"2027-03-25","end":"2027-03-29"},{"name":"ANZAC Day 2027","start":"2027-04-23","end":"2027-04-26"}]}',
    1798500000000
);

-- 预置 NSW M1 (Sydney North / Belrose -> Central Coast -> Hunter Valley) 走廊基准油站与实时油价样本
INSERT OR REPLACE INTO fuel_stations (station_code, state, brand, name, address, lat, lng, updated_at) VALUES
    ('NSW_4101', 'NSW', 'Shell', 'Shell Reddy Express Wahroonga', '1592 Pacific Hwy, Wahroonga NSW 2076', -33.7138, 151.1168, 1798501200000),
    ('NSW_4102', 'NSW', 'BP', 'BP Hornsby Highway', '197 Pacific Hwy, Hornsby NSW 2077', -33.7012, 151.0994, 1798501200000),
    ('NSW_4321', 'NSW', 'Metro', 'Metro Petroleum Berowra', '975 Pacific Hwy, Berowra NSW 2081', -33.6231, 151.1492, 1798501200000),
    ('NSW_4410', 'NSW', '7-Eleven', '7-Eleven Kariong Interchange', '4 Central Coast Hwy, Kariong NSW 2250', -33.4382, 151.2945, 1798501200000),
    ('NSW_4520', 'NSW', 'Ampol', 'Ampol Foodary Wyong M1 Northbound', 'M1 Pacific Mwy, Jilliby NSW 2259', -33.2415, 151.3962, 1798501200000),
    ('NSW_4615', 'NSW', 'Costco', 'Costco Fuel Lake Macquarie', '26 Stockland Dr, Boolaroo NSW 2284', -32.9712, 151.6130, 1798501200000),
    ('NSW_4708', 'NSW', 'United', 'United Petroleum Cessnock', '252 Maitland Rd, Cessnock NSW 2325', -32.8315, 151.3610, 1798501200000);

INSERT OR REPLACE INTO fuel_prices (station_code, fuel_type, price_cents, last_updated) VALUES
    ('NSW_4101', 'U91', 193.9, 1798501200000),
    ('NSW_4101', 'E10', 189.9, 1798501200000),
    ('NSW_4101', 'P95', 207.9, 1798501200000),
    ('NSW_4101', 'P98', 215.9, 1798501200000),
    ('NSW_4102', 'U91', 195.9, 1798501200000),
    ('NSW_4102', 'E10', 191.9, 1798501200000),
    ('NSW_4102', 'P95', 209.9, 1798501200000),
    ('NSW_4102', 'P98', 217.9, 1798501200000),
    ('NSW_4321', 'U91', 177.9, 1798501200000),
    ('NSW_4321', 'E10', 174.9, 1798501200000),
    ('NSW_4321', 'P95', 191.9, 1798501200000),
    ('NSW_4321', 'P98', 198.9, 1798501200000),
    ('NSW_4410', 'U91', 188.9, 1798501200000),
    ('NSW_4410', 'E10', 185.9, 1798501200000),
    ('NSW_4410', 'P95', 202.9, 1798501200000),
    ('NSW_4410', 'P98', 210.9, 1798501200000),
    ('NSW_4520', 'U91', 203.9, 1798501200000),
    ('NSW_4520', 'E10', 199.9, 1798501200000),
    ('NSW_4520', 'P95', 218.9, 1798501200000),
    ('NSW_4520', 'P98', 226.9, 1798501200000),
    ('NSW_4615', 'U91', 172.7, 1798501200000),
    ('NSW_4615', 'P98', 191.7, 1798501200000),
    ('NSW_4708', 'U91', 181.9, 1798501200000),
    ('NSW_4708', 'E10', 178.9, 1798501200000),
    ('NSW_4708', 'P95', 196.9, 1798501200000),
    ('NSW_4708', 'P98', 204.9, 1798501200000);

-- 预置 NSW M1 走廊充电站样本（覆盖免费慢充、付费慢充、中速 DC 与高价超充）
INSERT OR REPLACE INTO ev_stations (
    id, operator_key, name, lat, lng, max_kw, is_dc, connectors_csv, override_price_aud, updated_at
) VALUES
    ('ocm_9901', 'council_free_ac', 'Cessnock Visitor Centre Free Destination AC', -32.8362, 151.3534, 11.0, 0, 'Type2', 0.0, 1798500000000),
    ('ocm_9902', 'paid_dest_ac', 'Gosford City Park Jolt / Council AC', -33.4265, 151.3418, 22.0, 0, 'Type2', 0.25, 1798500000000),
    ('ocm_9903', 'chargefox_dc_50', 'Chargefox Kariong Visitor Info 50kW', -33.4375, 151.2932, 50.0, 1, 'CCS2,Type2', NULL, 1798500000000),
    ('ocm_9904', 'nrma_dc', 'NRMA Freemans Waterhole Fast Charger', -32.9875, 151.4820, 75.0, 1, 'CCS2', NULL, 1798500000000),
    ('ocm_9905', 'evie_dc', 'Evie Twin Servos Wyong 350kW Ultra-Fast', -33.2412, 151.3965, 350.0, 1, 'CCS2', 0.68, 1798500000000);

-- 预置 NSW P0 测速摄像头、手机安全带抓拍、区间测速及学校限速区样本
INSERT OR REPLACE INTO static_alert_points (
    id, alert_type, state, lat, lng, speed_limit_kmh, heading_deg, road_name, updated_at
) VALUES
    ('nsw_cam_1001', 'FIXED_SPEED', 'NSW', -33.7512, 151.2681, 70, 185.0, 'Warringah Rd, Brookvale', 1798500000000),
    ('nsw_cam_1002', 'FIXED_SPEED', 'NSW', -33.6215, 151.1505, 90, 10.0, 'Pacific Hwy, Berowra (Northbound)', 1798500000000),
    ('nsw_cam_1003', 'FIXED_SPEED', 'NSW', -33.6218, 151.1502, 90, 190.0, 'Pacific Hwy, Berowra (Southbound)', 1798500000000),
    ('nsw_cam_1004', 'RED_LIGHT_SPEED', 'NSW', -33.7045, 151.0988, 60, 355.0, 'Pacific Hwy & George St, Hornsby', 1798500000000),
    ('nsw_cam_1005', 'PHONE_SEATBELT', 'NSW', -33.4250, 151.3180, 110, 15.0, 'M1 Pacific Mwy, Somersby', 1798500000000),
    ('nsw_cam_1006', 'P2P_START', 'NSW', -33.2550, 151.4020, 110, 20.0, 'M1 Pacific Mwy P2P Start, Wyong', 1798500000000),
    ('nsw_cam_1007', 'P2P_END', 'NSW', -33.1120, 151.4410, 110, 20.0, 'M1 Pacific Mwy P2P End, Morisset', 1798500000000),
    ('nsw_cam_1008', 'SCHOOL_ZONE', 'NSW', -33.7260, 151.2145, 40, NULL, 'Forest Way School Zone, Belrose', 1798500000000),
    ('nsw_cam_1009', 'MOBILE_ZONE', 'NSW', -32.8340, 151.3560, 80, NULL, 'Wine Country Dr, Cessnock', 1798500000000);

-- 预置沿线实时路况样本 (P1 Hazards)
INSERT OR REPLACE INTO traffic_hazards (
    id, hazard_type, severity, lat, lng, headline, advice, expires_at, updated_at
) VALUES
    ('hz_9981', 'ROADWORK', 'MEDIUM', -33.4810, 151.2010, 'M1 Northbound lane closure near Hawkesbury River', 'Left lane closed for resurfacing, reduce speed to 80 km/h', NULL, 1798501000000),
    ('hz_9982', 'ACCIDENT', 'HIGH', -33.1850, 151.4190, 'Multi-vehicle breakdown M1 Warnervale', 'Emergency services on site, expect minor delays', NULL, 1798501100000);
