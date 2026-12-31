# API 契约与外部数据源对接说明

## 1. 内部前后端 REST API (`backend-worker`)

Base URL: `https://<your-worker>.workers.dev` (本地开发 `http://127.0.0.1:8787`)

### 1.1 `GET /v1/sync/static?version={clientVersion}`
用于安卓客户端启动或 Wi-Fi 环境下同步本地离线数据包（P0 测速点、EV 费率表、新州学校区与双倍扣分日历）。

**Response `200 OK`:**
```json
{
  "version": "2026.12.29.01",
  "upToDate": false,
  "alertPoints": [
    {
      "id": "nsw_cam_1001",
      "type": "FIXED_SPEED",
      "lat": -33.7512,
      "lng": 151.2681,
      "speedLimitKmh": 70,
      "headingDeg": 185.0,
      "roadName": "Warringah Rd, Brookvale",
      "sourceUpdatedAt": 1798500000000
    }
  ],
  "evOperatorTariffs": [
    {
      "operatorKey": "chargefox_dc_50",
      "operatorName": "Chargefox",
      "chargeType": "DC",
      "minKw": 25,
      "maxKw": 75,
      "offPeakAudPerKwh": 0.45,
      "peakAudPerKwh": 0.60,
      "peakHoursLocal": "16:00-20:00",
      "confidence": "ESTIMATED"
    }
  ],
  "calendarRules": {
    "schoolTerms": [
      { "start": "2027-02-01", "end": "2027-04-09" }
    ],
    "doubleDemeritPeriods": [
      { "name": "New Year 2026-27", "start": "2026-12-24", "end": "2027-01-03" }
    ]
  }
}
```

### 1.2 `POST /v1/route/plan`
接收行程起终点与车辆参数摘要，返回路线 Polyline、经过走廊筛选及真实绕路估算的油站与充电站候选，以及沿线实时路况。

**Request Body:**
```json
{
  "origin": { "lat": -33.7275, "lng": 151.2130 },
  "destination": { "lat": -32.7850, "lng": 151.3120 },
  "fuelGrade": "U91",
  "connectors": ["Type2", "CCS2"],
  "hevLPer100km": 6.0,
  "evKwhPer100km": 17.5,
  "chargingEfficiency": 0.90,
  "corridorKm": 6.0,
  "maxCandidatesPerType": 8
}
```

**Response `200 OK`:**
```json
{
  "route": {
    "polyline": "encoded_polyline_string",
    "distanceKm": 162.4,
    "durationMin": 128.0
  },
  "refFuelPriceAud": 1.899,
  "evPriceCeilingAudPerKwh": 0.586,
  "candidates": [
    {
      "id": "fuel_nsw_4321",
      "mode": "FUEL",
      "name": "Metro Petroleum Berowra",
      "brand": "Metro",
      "lat": -33.6231,
      "lng": 151.1492,
      "unitPriceAud": 1.799,
      "priceSource": "LIVE_FUELCHECK",
      "priceUpdatedAt": 1798501200000,
      "routeProgressKm": 32.5,
      "deltaKm": 0.8,
      "deltaDetourMin": 2.1,
      "rightTurnPenalty": false
    },
    {
      "id": "ev_ocm_9912",
      "mode": "CHARGE",
      "name": "Council Destination AC Charger",
      "brand": "Council",
      "lat": -33.0120,
      "lng": 151.3510,
      "unitPriceAud": 0.25,
      "priceSource": "OPERATOR_TARIFF_ESTIMATE",
      "priceUpdatedAt": 1798410000000,
      "routeProgressKm": 115.0,
      "deltaKm": 1.4,
      "deltaDetourMin": 3.5,
      "stationPowerKw": 7.0,
      "isDc": false,
      "rightTurnPenalty": false
    }
  ],
  "hazards": [
    {
      "id": "hz_9981",
      "type": "ROADWORK",
      "severity": "MEDIUM",
      "lat": -33.4810,
      "lng": 151.2010,
      "headline": "M1 Northbound lane closure",
      "updatedAt": 1798501000000
    }
  ]
}
```

### 1.3 `GET /v1/hazards/corridor?minLat=&maxLat=&minLng=&maxLng=`
行驶中低频拉取前方区域的实时突发事件（P1 级别）。

### 1.4 `GET /v1/app/update?versionCode={currentCode}&channel=stable`
用于安卓客户端启动或设置页检查 Cloudflare R2 托管的新版本 APK（含强制升级判定、SHA-256 摘要与双语更新日志）。

**Response `200 OK`:**
```json
{
  "hasUpdate": true,
  "forceUpdate": false,
  "latestVersionCode": 2,
  "latestVersionName": "0.2.0",
  "minSupportedVersionCode": 1,
  "apkUrl": "https://au-phev-copilot-worker.pcdogr.workers.dev/v1/app/download/au-phev-copilot-v0.2.0-b2-arm64.apk",
  "sha256": "64_char_hex_sha256",
  "fileSizeBytes": 28451200,
  "abi": "arm64-v8a",
  "changelogZh": "1. 体验优化",
  "changelogEn": "1. UX improvements",
  "publishedAt": 1798600000000
}
```

### 1.5 `GET /v1/app/latest.apk` 与 `GET /v1/app/download/:fileName`
- `/v1/app/latest.apk`：手机浏览器首次安装的永久固定下载短链（302 跳转至最新激活版 APK）。
- `/v1/app/download/:fileName`：由 Cloudflare R2（Oceania 节点）边缘流式直出签名 APK，支持 `Range` 断点续传与 `X-Content-Sha256` 校验头。
- 发版上传与登记由 `backend-worker/scripts/publish-apk-release.mjs` 使用本地 ECDSA P-256 私钥签名鉴权后调用 `PUT /v1/app/releases/upload/:fileName` 与 `POST /v1/app/releases/publish`。

---

## 2. 澳洲外部开放数据源接入说明（需在部署前申请免费 Key）
1. **TfNSW Open Data Hub** (`https://opendata.transport.nsw.gov.au/`):
   - **Fuel API v2 (FuelCheck)**: 实时油价与油站静态信息。
   - **Live Traffic Hazards**: 实时事故、封路、施工、山火/洪水 GeoJSON。
   - **NSW Speed Cameras / School Zones**: 静态 CSV/GeoJSON 数据集。
   - **EV Charging Locations**: NSW 公开充电桩位置与功率数据。
2. **Open Charge Map (OCM)** (`https://openchargemap.org/site/develop/api`):
   - 补充全澳充电桩位置、接口类型、功率与社区备注。
3. **算路引擎（可插拔 `RoutingProvider`）**:
   - **首选（含实时拥堵）**: Google Routes API（月度免费额度覆盖个人高频使用）或 TomTom Routing API。
   - **零费用自托管备选**: 自建 Docker 运行 `Valhalla` / `OSRM`（加载 Geofabrik Australia OSM 路网）。
