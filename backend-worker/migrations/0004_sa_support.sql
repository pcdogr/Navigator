-- AU PHEV Co-Pilot D1 Migration 0004: South Australia (SA) Tariffs, P0 Cameras & Reference Fuel Corridors

-- 1. 新增南澳最大充电网络 RAA Charge 阶梯费率
INSERT OR REPLACE INTO ev_operator_tariffs (
    operator_key, operator_name, charge_type, min_kw, max_kw,
    off_peak_aud_per_kwh, peak_aud_per_kwh, peak_hours_local, updated_at
) VALUES
    ('raa_dc', 'RAA Charge Fast / Ultra-Fast DC (SA)', 'DC', 50.0, 200.0, 0.54, 0.64, '16:00-20:00', 1798550000000),
    ('raa_ac', 'RAA Charge Destination AC (SA)', 'AC', 7.0, 22.0, 0.39, 0.39, NULL, 1798550000000);

-- 2. 预置南澳 (SA) 核心 P0 手机检测摄像头 (MPDC)、五大高速区间测速、固定/红灯测速与 25km/h 学校限速区
INSERT OR REPLACE INTO static_alert_points (
    id, alert_type, state, lat, lng, speed_limit_kmh, heading_deg, road_name, updated_at
) VALUES
    -- 南澳官方手机检测摄像头 (MPDC)
    ('sa_mpdc_101', 'PHONE_SEATBELT', 'SA', -34.9182, 138.5635, 60, NULL, 'South Rd, Torrensville (SA MPDC)', 1798550000000),
    ('sa_mpdc_102', 'PHONE_SEATBELT', 'SA', -35.0235, 138.5592, 90, NULL, 'North-South Mwy / South Rd, Darlington (SA MPDC)', 1798550000000),
    ('sa_mpdc_103', 'PHONE_SEATBELT', 'SA', -34.8475, 138.6650, 60, NULL, 'North East Rd, Valley View (SA MPDC)', 1798550000000),
    ('sa_mpdc_104', 'PHONE_SEATBELT', 'SA', -34.8355, 138.5985, 80, NULL, 'Port Wakefield Rd, Gepps Cross (SA MPDC)', 1798550000000),
    ('sa_mpdc_105', 'PHONE_SEATBELT', 'SA', -34.8722, 138.5682, 60, NULL, 'Regency Rd, Regency Park (SA MPDC)', 1798550000000),
    ('sa_mpdc_106', 'PHONE_SEATBELT', 'SA', -34.8895, 138.6475, 60, NULL, 'Payneham Rd, Felixstow (SA MPDC)', 1798550000000),

    -- 南澳主干高速区间测速 (Point-to-Point Average Speed Zones)
    ('sa_p2p_201_s', 'P2P_START', 'SA', -34.9912, 138.7055, 90, 305.0, 'South Eastern Fwy Downhill P2P Start, Crafers', 1798550000000),
    ('sa_p2p_201_e', 'P2P_END',   'SA', -34.9625, 138.6455, 90, 305.0, 'South Eastern Fwy Downhill P2P End, Tollgate', 1798550000000),
    ('sa_p2p_202_s', 'P2P_START', 'SA', -34.5360, 138.4310, 110, 325.0, 'Port Wakefield Hwy P2P Start, Lower Light', 1798550000000),
    ('sa_p2p_202_e', 'P2P_END',   'SA', -34.1880, 138.1490, 110, 325.0, 'Port Wakefield Hwy P2P End, Port Wakefield', 1798550000000),
    ('sa_p2p_203_s', 'P2P_START', 'SA', -35.6950, 139.8560, 110, 140.0, 'Dukes Hwy P2P Start, Coonalpyn', 1798550000000),
    ('sa_p2p_203_e', 'P2P_END',   'SA', -35.8820, 140.0450, 110, 140.0, 'Dukes Hwy P2P End, Tintinara', 1798550000000),
    ('sa_p2p_204_s', 'P2P_START', 'SA', -34.7250, 138.5980, 110, 35.0, 'Northern Expy P2P Start, Waterloo Corner', 1798550000000),
    ('sa_p2p_204_e', 'P2P_END',   'SA', -34.6180, 138.6850, 110, 35.0, 'Northern Expy P2P End, Gawler', 1798550000000),
    ('sa_p2p_205_s', 'P2P_START', 'SA', -35.2250, 138.5560, 100, 155.0, 'Victor Harbor Rd P2P Start, McLaren Vale', 1798550000000),
    ('sa_p2p_205_e', 'P2P_END',   'SA', -35.3490, 138.6220, 100, 155.0, 'Victor Harbor Rd P2P End, Mount Compass', 1798550000000),

    -- 阿德莱德主干固定/红灯测速与 25 km/h 学校限速区
    ('sa_cam_301', 'RED_LIGHT_SPEED', 'SA', -34.9635, 138.5545, 60, NULL, 'Anzac Hwy & Marion Rd, Plympton', 1798550000000),
    ('sa_cam_302', 'RED_LIGHT_SPEED', 'SA', -34.8725, 138.5990, 60, NULL, 'Main North Rd & Regency Rd, Prospect', 1798550000000),
    ('sa_cam_303', 'FIXED_SPEED',     'SA', -34.9720, 138.6620, 90, 300.0, 'South Eastern Fwy, Leawood Gardens (Citybound)', 1798550000000),
    ('sa_cam_304', 'RED_LIGHT_SPEED', 'SA', -34.9648, 138.6075, 60, NULL, 'Cross Rd & Unley Rd, Kings Park', 1798550000000),
    ('sa_sch_401', 'SCHOOL_ZONE',     'SA', -34.9465, 138.6230, 25, NULL, 'Glen Osmond Rd School Zone, Parkside (25 when children present)', 1798550000000),
    ('sa_sch_402', 'SCHOOL_ZONE',     'SA', -34.8880, 138.5940, 25, NULL, 'Prospect Rd School Zone, Prospect (25 when children present)', 1798550000000);

-- 3. 预置南澳阿德莱德与跨州走廊基准油站兜底样本（待填入 SA_FUEL_SUBSCRIBER_TOKEN 后由 syncSaFuel 自动切换为全州 ~650+ 实时站）
INSERT OR REPLACE INTO fuel_stations (station_code, state, brand, name, address, lat, lng, updated_at) VALUES
    ('SA_SEED_5001', 'SA', 'Costco',        'Costco Fuel Adelaide (Kilburn)',      '404-406 Churchill Rd, Kilburn SA 5084',        -34.8615, 138.5845, 1798550000000),
    ('SA_SEED_5002', 'SA', 'X Convenience', 'X Convenience Prospect',              '312 Main North Rd, Prospect SA 5082',          -34.8765, 138.6012, 1798550000000),
    ('SA_SEED_5003', 'SA', 'OTR',           'OTR West Terrace Adelaide CBD',       '92 West Terrace, Adelaide SA 5000',            -34.9295, 138.5878, 1798550000000),
    ('SA_SEED_5004', 'SA', 'Liberty',       'Liberty Plympton Anzac Hwy',          '295 Anzac Hwy, Plympton SA 5038',              -34.9612, 138.5582, 1798550000000),
    ('SA_SEED_5005', 'SA', 'United',        'United Gawler Main North Rd',         '17 Main North Rd, Evanston SA 5116',           -34.6195, 138.7380, 1798550000000),
    ('SA_SEED_5006', 'SA', 'Ampol',         'Ampol Foodary Nuriootpa (Barossa)',   '62 Murray St, Nuriootpa SA 5355',              -34.4712, 138.9935, 1798550000000),
    ('SA_SEED_5007', 'SA', 'BP',            'BP On The Run Crafers (SE Freeway)',  '2 Main St, Crafers SA 5152',                   -34.9965, 138.7095, 1798550000000),
    ('SA_SEED_5008', 'SA', 'Shell',         'Shell Reddy Express Murray Bridge',   '189 Adelaide Rd, Murray Bridge SA 5253',       -35.1210, 139.2565, 1798550000000),
    ('SA_SEED_5009', 'SA', 'OTR',           'OTR Motorsports Park Tailem Bend',    '543 Dukes Hwy, Tailem Bend SA 5260',           -35.2885, 139.4920, 1798550000000),
    ('SA_SEED_5010', 'SA', 'Liberty',       'Liberty McLaren Vale',                '118 Main Rd, McLaren Vale SA 5171',            -35.2185, 138.5410, 1798550000000),
    ('SA_SEED_5011', 'SA', 'BP',            'BP Port Wakefield Highway Travel',    '32 Snowtown Rd, Port Wakefield SA 5550',       -34.1842, 138.1485, 1798550000000);

INSERT OR REPLACE INTO fuel_prices (station_code, fuel_type, price_cents, last_updated) VALUES
    ('SA_SEED_5001', 'U91', 169.7, 1798550000000), ('SA_SEED_5001', 'P98', 188.7, 1798550000000), ('SA_SEED_5001', 'PDL', 181.7, 1798550000000),
    ('SA_SEED_5002', 'U91', 173.9, 1798550000000), ('SA_SEED_5002', 'E10', 171.9, 1798550000000), ('SA_SEED_5002', 'P95', 187.9, 1798550000000), ('SA_SEED_5002', 'P98', 195.9, 1798550000000), ('SA_SEED_5002', 'DL', 184.9, 1798550000000),
    ('SA_SEED_5003', 'U91', 191.9, 1798550000000), ('SA_SEED_5003', 'E10', 189.9, 1798550000000), ('SA_SEED_5003', 'P95', 206.9, 1798550000000), ('SA_SEED_5003', 'P98', 214.9, 1798550000000), ('SA_SEED_5003', 'PDL', 195.9, 1798550000000),
    ('SA_SEED_5004', 'U91', 174.5, 1798550000000), ('SA_SEED_5004', 'P95', 188.5, 1798550000000), ('SA_SEED_5004', 'P98', 196.5, 1798550000000), ('SA_SEED_5004', 'DL', 185.5, 1798550000000),
    ('SA_SEED_5005', 'U91', 176.9, 1798550000000), ('SA_SEED_5005', 'E10', 174.9, 1798550000000), ('SA_SEED_5005', 'P95', 190.9, 1798550000000), ('SA_SEED_5005', 'P98', 198.9, 1798550000000), ('SA_SEED_5005', 'DL', 187.9, 1798550000000),
    ('SA_SEED_5006', 'U91', 183.9, 1798550000000), ('SA_SEED_5006', 'P95', 198.9, 1798550000000), ('SA_SEED_5006', 'P98', 206.9, 1798550000000), ('SA_SEED_5006', 'PDL', 191.9, 1798550000000),
    ('SA_SEED_5007', 'U91', 193.9, 1798550000000), ('SA_SEED_5007', 'P95', 208.9, 1798550000000), ('SA_SEED_5007', 'P98', 216.9, 1798550000000), ('SA_SEED_5007', 'PDL', 197.9, 1798550000000),
    ('SA_SEED_5008', 'U91', 179.9, 1798550000000), ('SA_SEED_5008', 'E10', 177.9, 1798550000000), ('SA_SEED_5008', 'P95', 194.9, 1798550000000), ('SA_SEED_5008', 'P98', 202.9, 1798550000000), ('SA_SEED_5008', 'DL', 188.9, 1798550000000),
    ('SA_SEED_5009', 'U91', 189.9, 1798550000000), ('SA_SEED_5009', 'P98', 212.9, 1798550000000), ('SA_SEED_5009', 'DL', 194.9, 1798550000000),
    ('SA_SEED_5010', 'U91', 177.5, 1798550000000), ('SA_SEED_5010', 'P95', 191.5, 1798550000000), ('SA_SEED_5010', 'P98', 199.5, 1798550000000), ('SA_SEED_5010', 'DL', 186.5, 1798550000000),
    ('SA_SEED_5011', 'U91', 186.9, 1798550000000), ('SA_SEED_5011', 'P98', 209.9, 1798550000000), ('SA_SEED_5011', 'PDL', 193.9, 1798550000000);
