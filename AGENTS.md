# AGENTS.md — AI Coding Agent 开发指南与架构铁律

本文件为接管本仓库的 AI Coding Agent（Cline / OpenClaw / Claude Code / Cursor / Codex 等）的最高执行规范。开始写代码前必须通读本文件与 `docs/PRD_AND_ARCHITECTURE.md`。

## 1. 项目边界与目标（Phase 1 MVP）
- **仅面向 Android 平台**（minSdk 26, targetSdk 35, Kotlin 2.x, Jetpack Compose, Material 3）。
- **后端**：Cloudflare Workers + TypeScript + Hono + Cloudflare D1 (SQLite) + Cron Triggers。追求零/极低月费、边缘缓存、保护第三方 API Key。
- **定位分工**：不从零重造完整实时导航与众包地图。本 App 负责 **(A) 插混油电补能选站 -> 一键跳转 Google Maps / Waze** 与 **(B) 后台常驻 P0 罚款强预警音频引擎**。

## 2. 不可破坏的核心业务逻辑（Invariants）
1. **PHEV 亏电油耗原则**：`PhevEnergyScorer` 中燃油能耗必须使用 `VehicleProfile.hevLPer100km`（真实亏电油耗），严禁替换为 WLTP/NEDC 综合油耗。
2. **统一量纲原则**：加油站与充电站必须统一换算为 **等效每公里成本（¢/km）** 排序；且进入精细算路前，先用物理电价红线公式 $p_{\text{elec}}^{\max} = \frac{f_{\text{HEV}} \cdot p_{\text{fuel}} \cdot \eta_{\text{chg}}}{e_{\text{EV}}}$ 剪枝高价商业快充。
3. **计划休息重叠原则**：充电时间成本只计算超出 `plannedBreakMin` 的额外等待时长，并在需要时按计划停留时长截断有效充入电量（禁止强行算到 100%）。
4. **P0 罚款预警绝对优先原则**：
   - `P0_FINE` 级别必须无条件打断正在播放的 `P1/P2/P3` 语音播报。
   - 必须通过 `AudioManager` 申请 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` 压低音乐，播报结束释放焦点。
   - 必须先用 `SoundPool` 播放预加载短音效（~350-450ms）唤醒车载蓝牙音频通道，再衔接 TTS 语音，防止吞字。
   - 必须同时满足防误报三重门：**横向偏移/路线垂直距离 < 35m** + **位于车辆前方** + **航向角夹角 < 45°**（若点位带方向角）。
   - 未超速：远/中/近三段复报；**当前超速**：每 3.5 秒循环急促警报直至车速降回限速 + 容差以内。
5. **离线安全兜底原则**：所有 P0 测速点、学校区规则与双倍扣分日历必须缓存于本地 Room DB，隧道/无网环境 P0 预警必须正常工作。

## 3. 代码组织与质量要求
- **Android 架构**：严格遵守 `core` / `data` / `domain` / `engine` / `ui` 分层。
  - `domain` 层禁止引入任何 `android.*` 依赖，确保纯 JVM 单元测试可直接运行。
  - 每次修改 `PhevEnergyScorer` 或 `AlertStateMachine` 后，必须更新并运行对应单元测试（`./gradlew testDebugUnitTest`）。
- **Backend 架构**：
  - 所有外部 API Key 必须通过 Wrangler Secrets (`env.TFNSW_API_KEY`, `env.ROUTES_API_KEY`) 注入，严禁硬编码或提交进 git。
  - D1 查询必须使用参数化绑定（`.bind(...)`），严禁字符串拼接 SQL。
- **注释与命名**：代码标识符使用清晰英文，业务注释和面向用户的澳洲本地化文案保持简洁准确（支持中/英切换预留 `strings.xml`）。

## 4. 推荐开发顺序
严格按 `TASKS.md` 的 Milestone 1 -> 2 -> 3 -> 4 推进，每完成一个 Milestone 请：
1. 跑通对应构建与单元测试；
2. 在 `TASKS.md` 中勾选完成项；
3. 输出简明的变更摘要和待人工配置项（如 API Key、音效文件替换）。
