# AU PHEV Co-Pilot · 澳洲插混智能选站与高罚款强预警副驾 (Phase 1 MVP)

专为澳洲（首发聚焦新南威尔士州 NSW）打造的 **中英双语（中文 ⇄ English）Android 插电混动（PHEV）油电统一补能选站 + 后台常驻 P0 高罚款强预警副驾系统**。

Built for Australian (NSW-first) Plug-in Hybrid (PHEV) drivers: **Unified Petrol vs. EV `¢/km` Energy Stop Planner + Background P0 High-Fine Camera Audio Guard** with instant **Chinese / English** UI & TTS voice switching.

---

## 核心特性 / Key Features

1. **插混油电统一选站大脑 (`PhevEnergyScorer` + `/v1/route/plan`)**
   - 将沿途加油站（NSW FuelCheck 实时油价）与充电桩（OCM / 澳洲主流运营商峰谷费率表）统一折算为 **每公里等效补能成本 (`¢/km`)**。
   - 严格基于 **真实亏电油耗 (`hevLPer100km`)** 计算物理充电电价红线 $p_{\text{elec}}^{\max} = \frac{f_{\text{HEV}} \cdot p_{\text{fuel}} \cdot \eta_{\text{chg}}}{e_{\text{EV}}}$，自动剪枝比烧油更贵的高价商业快充。
   - 支持 **计划休息时间重叠（顺便充 vs 专程等充）**、三档绕路心态（顺路优先 / 日常均衡 / 佛系省钱）及澳洲靠左行驶**跨对向车道右转摩擦惩罚**。
   - 一键 Deep-Link 接力 **Google Maps（含补能途经点）** 或 **Waze**，并同步拉起后台 P0 守护与顶部可拖动极简悬浮条 HUD。
2. **后台常驻 P0 罚款强预警引擎 (`CoPilotForegroundService` + `AlertStateMachine` + `AlertAudioController`)**
   - 覆盖固定测速、闯红灯测速、手机/安全带抓拍、流动测速高发区、**区间测速（Point-to-Point 实时均速追踪）**、**School Zone (40 km/h 校历生效时段)** 与 **新州双倍扣分日（Double Demerits 容差自动收紧）**。
   - **防误报三重门**：横向偏移 `< 35m` + 正前方 + 航向夹角 `<= 45°`。
   - **强穿透防吞字播报**：`AudioFocus` 自动压低车载音乐 -> `SoundPool` 先播高辨识度 WAV 提示音唤醒车机蓝牙 -> 可调延迟后衔接双语 TTS；超速时每 **3.5 秒**持续急促三连音催促直至降速。
   - **100% 离线兜底 + 内置模拟回放**：Room 空间网格（`0.02°` GeoGrid）离线缓存全部 P0 点位，无网隧道照常报警；内置 NSW M1 Berowra 超速回放器，足不出户即可测试全链路语音抢占。
3. **全链路中英双语实时切换 (`中文` ⇄ `English`)**
   - 顶栏或设置页一键切换，界面文案、算法淘汰解释与后台 TTS 语音（普通话 / 澳洲英语 `en-AU`）即时同步生效。
4. **应用内自动升级 (`AppUpdateManager` + Cloudflare R2 澳洲边缘分发)**
   - 正式签名 `arm64-v8a` 瘦身包托管于 Cloudflare R2 (Oceania)，内置行车防打断保护（车速 `> 5 km/h` 禁止自动弹窗）、`SHA-256` 流式完整性强校验与 Android `PackageInstaller` 无缝覆盖升级。
   - 手机首次安装永久直链：`https://au-phev-copilot-worker.pcdogr.workers.dev/v1/app/latest.apk`
   - 本地一键编译并发布新版本：
     ```powershell
     .\scripts\release-android.ps1 -VersionCode 2 -VersionName "0.2.0" -ChangelogZh "新功能说明" -ChangelogEn "Release notes"
     ```

---

## 仓库结构 / Repository Layout

```text
Navigator/
├── AGENTS.md                        # AI Coding Agent 架构铁律与业务不变量
├── TASKS.md                         # M1–M4 开发任务完成状态与待人工配置项
├── docs/
│   ├── PRD_AND_ARCHITECTURE.md      # 完整需求规格、数学模型与架构图
│   ├── API_CONTRACTS.md             # 前后端 REST 接口契约与数据源说明
│   └── EXTERNAL_API_KEYS_GUIDE.md   # 外部免费 API Key 申请清单（可交给 Agent 执行）
├── backend-worker/                  # Cloudflare Workers (TypeScript + Hono + D1 + Cron)
└── android-app/                     # Android 原生工程 (Kotlin 2.1 + Compose + Hilt + Room + MapLibre)
```

---

## 快速启动 / Quick Start

### 1. 云端数据聚合服务 (`backend-worker/`)

本地无需任何外部 API Key 即可基于 `ROUTING_PROVIDER=MOCK` 与内置 NSW M1 种子数据完整运行：

```powershell
cd backend-worker
npm install
npm run typecheck
npm run db:migrate:local
npm test
npm run dev
```

接入真实外部数据源时，将 `backend-worker/.dev.vars.example` 复制为 `backend-worker/.dev.vars` 并填入密钥（申请步骤见 [docs/EXTERNAL_API_KEYS_GUIDE.md](./docs/EXTERNAL_API_KEYS_GUIDE.md)）。

### 2. Android 客户端 (`android-app/`)

使用 **Android Studio Ladybug+ (JDK 17, Android SDK 35)** 打开 `android-app/` 目录：

```powershell
cd android-app
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

- Android 模拟器默认连接本机 `http://10.0.2.2:8787/`（可在 App **设置 / Settings** 页面随时修改为局域网 IP 或线上 `https://<your-worker>.workers.dev/`）。
- 即使后端未启动，App 也会自动启用**离线兜底模式**，可正常体验选站打分、双语切换、车型管理与 **副驾守护 -> NSW M1 模拟超速回放**。
