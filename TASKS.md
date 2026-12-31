# TASKS.md — Phase 1 MVP 分阶段开发任务书

请按以下 4 个里程碑依次推进。每个里程碑均有明确的交付物与验收标准。

---

## Milestone 1: 云端数据聚合服务 (`backend-worker/`)
- [x] **1.1 初始化与数据库迁移**
  - 安装依赖 (`npm install`)，验证 `migrations/0001_init.sql` 与 `migrations/0002_seed_data.sql` 可在本地 Wrangler D1 成功执行。
  - 导入 `data/au_ev_tariffs.seed.json` 和 `data/nsw_calendar_2026_2027.seed.json`（含 M1 走廊参考油站、充电桩、P0 测速点与路况样本）。
- [x] **1.2 NSW FuelCheck 实时油价定时同步 (`src/jobs/syncFuelCheck.ts`)**
  - 实现 API.NSW OAuth2 Token 获取（带内存过期缓存）及 FuelCheck v2 冷启动全量 / 常规增量油价同步。
  - 将油站静态坐标与各标号实时价格分块参数化写入 D1 `fuel_stations` 与 `fuel_prices` 表。
- [x] **1.3 TfNSW Live Traffic Hazards 定时同步 (`src/jobs/syncTrafficHazards.ts`)**
  - 拉取官方多源 GeoJSON（incident / roadwork / fire / flood / alpine），解析并写入 `traffic_hazards` 表，自动清理已过期及超过 30 分钟未刷新的事件。
- [x] **1.4 静态 P0 测速点与 EV 站点同步 (`src/jobs/syncStaticData.ts`)**
  - 对接澳洲 Open Charge Map v3 站点同步与澳洲运营商费率键自动映射器（`classifyAustralianEvOperator`），生成带版本号的 `/v1/sync/static` 响应。
- [x] **1.5 路线规划与局部锚点算路 (`src/routes/plan.ts`)**
  - 接入抽象接口 `RoutingProvider`（支持 `MOCK`、`TOMTOM`、`GOOGLE` Routes v2 无缝切换）。
  - 实现三层漏斗：走廊包围盒与路线垂直投影过滤 + 中位油价与物理电价红线剪枝 + Top 8 候选站前后 ~8 km 局部锚点绕路 $(\Delta d, \Delta t)$ 及澳式靠左行驶右转跨线惩罚识别。
- [x] **M1 验收**：本地 `wrangler dev` 下，调用 `/health`、`/v1/sync/static`、`POST /v1/route/plan`（Belrose -> Hunter Valley）与 `/v1/hazards/corridor` 全部实测返回结构与数值正确，`npm run typecheck` 与 `npm test` 全部通过。

---

## Milestone 2: Android 核心引擎与 P0 强预警 (`android-app/engine/` & `domain/`)
- [x] **2.1 完善项目 Gradle 构建、双语基础设施与基础 DI**
  - 配置 Hilt (`AppModule.kt`)、Room、DataStore (`UserSettingsRepository`)、Retrofit + Kotlinx-Serialization Converter、Play Services Location。
  - 实现全链路 **中英双语 (`AppLanguage.ZH` ⇄ `AppLanguage.EN`)** 架构（`strings.xml` + `values-zh/strings.xml` + `BilingualStrings` + 双语 TTS）。
- [x] **2.2 补齐本地 Room 数据库与同步仓库 (`SyncRepository`)**
  - 实现离线兜底种子（无网首次启动自动就绪核心 NSW P0 点位与默认插混车型）与启动静默拉取 `/v1/sync/static`，按 `gridKey` 批量 upsert `alert_points` 与 `ev_tariffs`。
  - 补全 `NswRuleCalendar` 学期时段与双倍扣分节假日动态热更新解析。
- [x] **2.3 完善 `AlertAudioController` 与真实音效资源**
  - 生成并放入 4 个 16-bit PCM WAV 提示音：`res/raw/p0_urgent_triple.wav`, `p0_normal_double.wav`, `p1_hazard_low.wav`, `p3_save_ding.wav`。
  - 修复抢占并发竞态（通过 `activePlayJob?.cancel()` 确保 `P0_FINE` 安全打断低优先级播报并成对管理 `AudioFocus`）。
- [x] **2.4 完善 `CoPilotForegroundService` 与模拟路线回放器 (`MockRouteSimulator`)**
  - 集成 `FusedLocationProviderClient` (1000ms interval, `PRIORITY_HIGH_ACCURACY`)。
  - 内置 NSW M1 Berowra 北向 **1Hz 超速 -> 刹车降速 -> 对向测速防误报模拟回放器**。

---

## Milestone 3: 插混选站 UI、车型管理与一键导航接力 (`android-app/ui/`)
- [x] **3.1 车辆 Profile 管理页 (`ProfileScreen`)**
  - 支持新增/编辑/删除/切换默认车辆，内置预设模板（插混 SUV、插混双排皮卡、纯油/轻混家用车），配备双语醒目“真实亏电油耗”警示横幅。
- [x] **3.2 行程规划与选站结果页 (`PlannerScreen`)**
  - 支持 NSW 快捷走廊预设、自定义起终点坐标、拟加油量/补电量、计划休息时长滑块 (`plannedBreakMin`)、三档心态切换与顶栏一键 **中文 / EN** 切换。
  - 集成离线矢量走廊雷达图 + MapLibre 原生交互地图一键切换。
  - 推荐卡片清晰展示等效成本 (`¢/km`)、单价、绕路耗时、净省金额 (`Save $X.XX`)、右转跨线摩擦提示及被剪枝高价快充解释列表。
- [x] **3.3 一键导航接力与悬浮条 (`NavHandoffManager` + `FloatingHudManager`)**
  - 点击推荐站一键启动 `CoPilotForegroundService` 并唤起 Google Maps（带途经点）或 Waze。
  - 使用原生轻量级 `WindowManager` View 实现可拖动极简顶部悬浮条（车速、澳式红圈限速标、前方距离/区间均速、静音与关闭按钮）。

---

## Milestone 4: 实车联调、性能与鲁棒性打磨
- [x] **4.1 蓝牙防吞字调优 (`SettingsScreen`)**：暴露“提示音与 TTS 语音间隔（150–900 ms）”、“超速容差（0–10 km/h）”滑块及一键试听 P0 警报 + 双语 TTS 按钮。
- [x] **4.2 电池优化与自启引导 (`SettingsScreen`)**：检测 `PowerManager.isIgnoringBatteryOptimizations` 与悬浮窗权限，提供一键跳转系统授权设置。
- [x] **4.3 区间测速（Point-to-Point）平均车速追踪 (`AlertStateMachine`)**：驶过 `P2P_START` 自动追踪累计里程与平均车速，超标按 3.5 秒循环触发 P0 警报，驶过 `P2P_END` 自动播报结算。
- [x] **4.4 异常与弱网降级 (`PlannerRepository` & `CoPilotScreen`)**：无网时规划页提示离线并展示本地参考演示数据；副驾守护页支持完全脱网一键启动自由巡航 P0 测速守护。

---

## 待人工配置与真机编译验收项
- [x] 在 `backend-worker/.dev.vars`（本地）填入真实外部 API Key 并通过 Google Routes v2 + NSW FuelCheck + TfNSW 实测联调；线上 Oceania D1 `phev_copilot_db`、Oceania R2 `au-phev-copilot-releases` 与公网 Worker（`https://au-phev-copilot-worker.pcdogr.workers.dev`）已部署上线（待本机终端首次 `npx wrangler login` 后执行 `npm run secrets:push` 同步加密密钥以激活线上定时拉取）。
- [x] 在本机配置 JDK 17 + Android SDK 35 + Gradle 8.10.2 Wrapper + 专属 4096-bit 正式签名密钥 `release.jks`，跑通 `./gradlew :app:testDebugUnitTest`（10/10 全绿）与 `:app:assembleRelease`（23.53 MB `arm64-v8a`），并完成 Cloudflare R2 应用内自动升级体系与首发包 `v0.1.0` 上线。
- [x] 手机浏览器访问 `https://au-phev-copilot-worker.pcdogr.workers.dev/v1/app/latest.apk` 直接下载安装正式签名包，完成实车跨州（NSW -> QLD）联调并通过 R2 自动升级持续迭代。

---

## Phase 1.1–1.4 实车跨州反馈迭代 (`v0.2.0` -> `v0.4.0`)
- [x] **中英地址搜索与当前 GPS 起点 (`v0.2.0`)**：新增 `/v1/places/search`（Google Places + OSM Nominatim + 澳洲高频词典三级解析）与一键当前 GPS 起点。
- [x] **指定油品沿线最划算透明账单 (`v0.2.0`)**：首页直选 `E10 / U91 / P95 / P98 / 柴油 (DL+PDL)` 与超市券抵扣，展示沿线行情雷达、单站柜台实付总价与扣绕路后真净省，并支持记忆所选油品。
- [x] **南澳 (SA) 全量实时数据与交规适配 (`v0.3.0` -> `v0.4.0`)**：接入南澳官方 SAFPIS 实时油价 (`728` 站 / `2,600+` 实时油价，含 `ULSD` 柴油映射)、Traffic SA 官方实时事故封路、南澳 `160+` 充电桩与 RAA Charge 费率，以及南澳无双倍扣分日 + `25 km/h` 学校区规则。
- [x] **全澳 2,000+ 真实测速点扩充与高速弯道防漏报 (`v0.4.0`)**：同步全澳（NSW / QLD / SA / VIC / ACT / WA / TAS）2,000+ 真实执法摄像头与新昆 M1 手机安全带门架；新增激活路线折线走廊投影（解决 900m 高速弯道远距漏报）与 GPS 缺失航向角矢量恢复。
- [x] **油价全量保鲜与跨州虚拟路测仿真环境 (`v0.4.0`)**：修复 NSW FuelCheck 全量快照差异入库并清洗 >14 天歇业僵尸低价；新增前后端跨州虚拟路测自动化套件（`VirtualRoadTripSimulationTest`、`npm run sim:live`）与手机端三场景虚拟路测仿真台。
