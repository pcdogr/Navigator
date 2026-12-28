# PRD 与系统架构说明书 — AU PHEV Co-Pilot (Phase 1 MVP)

## 1. 产品背景与核心痛点
在澳洲（尤其是新州 NSW）驾驶插电混动（PHEV）长途出行时，车主同时面临两大痛点：
1. **油电补能决策复杂**：油价实时波动且各站价差常达 15–35 ¢/L，商业快充往往高达 `$0.55–$0.75/kWh`（实际比烧油贵），需要同时权衡油价、电价、真实亏电油耗、绕路时间成本以及是否能与吃饭/休息时间重叠。
2. **高额罚款风险**：澳洲测速、闯红灯、手机/安全带抓拍、学校区域（School Zone）及双倍扣分日（Double Demerits）罚款与扣分极重，普通导航提醒音量弱、只报一次，听音乐或聊天时极易漏听。

## 2. 核心数学模型（插混油电统一评分）

### 2.1 物理电价红线（第一步快速剪枝）
在零绕路、零额外等待的前提下，充电比烧油更便宜的最高电价红线（AUD/kWh）：
$$p_{\text{elec}}^{\max} = \frac{f_{\text{HEV}} \cdot p_{\text{fuel}} \cdot \eta_{\text{chg}}}{e_{\text{EV}}}$$
- $f_{\text{HEV}}$：真实亏电油耗（L/100km）
- $p_{\text{fuel}}$：沿途参考油价（AUD/L）
- $\eta_{\text{chg}}$：充电效率（默认 0.90，计入充电机与温控损耗）
- $e_{\text{EV}}$：纯电电耗（kWh/100km，高速路段可乘修正系数如 1.15）

### 2.2 等效每公里补能成本（统一尺子，单位：¢/km）
无论加油站还是充电站，统一计算其补能带来的每公里综合成本 $U(i)$：
$$U(i) = \frac{100}{R_i} \left( E_i \cdot p_i + \Delta d_i \cdot \frac{f_{\text{HEV}}}{100} \cdot p_{\text{ref}} + \frac{\Delta t_{\text{detour}, i} + \Delta t_{\text{wait}, i}}{60} \cdot v_{\text{time}} + C_{\text{friction}, i} - R_i \cdot b_{\text{EV}} \right)$$

关键变量定义：
- $R_i$：单次补能换来的等效续航里程（km）。加油为 $L_i / (f_{\text{HEV}}/100)$；充电为 $E_{\text{batt}, i} / (e_{\text{EV}}/100)$。
- **计划停留重叠（顺便充）**：
  $$\Delta t_{\text{wait}, i} = \max(0,\; t_{\text{service}, i} - t_{\text{planned\_break}})$$
  若用户选择“仅利用休息时间顺便充”，则充电量按 $t_{\text{planned\_break}}$ 截断，不产生额外等待。
- $C_{\text{friction}, i}$：跨车道右转（澳洲靠左行驶）、掉头、高排队概率摩擦成本（AUD，默认 0–1.50）。
- $b_{\text{EV}}$：用户对纯电静谧/平顺体验的主观偏好补贴（AUD/km，默认 0）。
- **最低净省门槛 $\tau$**：只有当相对顺路基准站的总净省金额 $\text{NetSave} = R_i \cdot (U_{\text{baseline}} - U_i) / 100 \ge \tau$（默认 `$1.50`）时，才推荐绕路。

### 2.3 三档预设参数
| 模式 | 时间估值 $v_{\text{time}}$ | 最低净省门槛 $\tau$ | 最大容忍绕路耗时 |
| :--- | :--- | :--- | :--- |
| 顺路优先 (`FAST`) | `$50/h` | `$3.00` | `4 min` |
| 日常均衡 (`BALANCED`) | `$28/h` | `$1.50` | `8 min` |
| 佛系省钱 (`SAVER`) | `$15/h` | `$0.50` | `15 min` |

### 2.4 三层漏斗选站流程
1. **几何走廊粗筛**（云端 D1 索引）：沿路线 Polyline 生成走廊包围盒，按续航窗口过滤。
2. **下界剪枝**（零算路成本）：用垂直距离 $\times 2 \times 1.25$ 估算最乐观绕路，剔除肯定打不过顺路基准站的点位；充电站同步应用物理电价红线剪枝，最多留 Top 8。
3. **局部锚点真实算路**：在原路线上取候选站前后各 ~8 km 锚点 $(P_{\text{before}}, P_{\text{after}})$，仅对 Top 8 调真实算路 API 获取含实时拥堵的 $\Delta d_i, \Delta t_i$。

---

## 3. 四级行车预警与 P0 强提醒规范

### 3.1 优先级队列（高优先级打断低优先级）
- **P0_FINE（罚款红线）**：固定测速、闯红灯测速、手机/安全带摄像头、流动测速高发区、区间测速、生效中的 School Zone、实时超速、双倍扣分日提醒。
- **P1_HAZARD（安全突发）**：TfNSW 实时事故、封路、洪水/山火、严重施工。
- **P2_TRAFFIC（交通效率）**：前方严重拥堵变化。
- **P3_ENERGY（补能省钱）**：临近高性价比低价油站/充电站提示。

### 3.2 P0 三段式复报与超速死磕策略
- **车速自适应距离**：
  - 远距 `farDistM = max(350m, speedKmh * 9.0)`
  - 中距 `midDistM = max(150m, speedKmh * 4.5)`
  - 近距 `closeDistM = 100m`
- **未超速**：到达远/中/近三个阈值分别触发提示音 + 语音（由全句递减为短句确认）。
- **超速状态**（`speedKmh > speedLimit + tolerance`，双倍扣分日容差自动收紧）：进入 `farDistM` 后，立刻响起三连紧急警报音 + 减速语音，此后只要仍超速，每 **3.5 秒**重复急促警报直至车速降回限速内。
- **防误报三重门**：横向/路线投影距离 `< 35m` + 位于前方 + 航向夹角 `< 45°`（若抓拍有方向性）。

---

## 4. 前后端技术架构图
```text
[TfNSW FuelCheck]   [TfNSW Hazards]   [NSW Cameras / OCM EV]
        \                  |                    /
         v                 v                   v
  +----------------------------------------------------+
  | Cloudflare Workers (Hono + Cron) + D1 (SQLite)     |
  | - 定时采集清洗缓存                                  |
  | - /v1/sync/static  /v1/route/plan  /v1/hazards     |
  +-------------------------+--------------------------+
                            | HTTPS JSON
                            v
  +----------------------------------------------------+
  | Android App (Kotlin + Compose + Hilt + Room)       |
  |                                                    |
  |  [前台 Planner UI]        [后台 ForegroundService]  |
  |   - Profile 管理           - 1Hz FusedLocation     |
  |   - MapLibre 路线预览       - GeoGrid 本地离线匹配   |
  |   - PhevEnergyScorer       - AlertStateMachine     |
  |   - NavHandoffManager      - AlertAudioController  |
  |           |                  (AudioFocus + TTS)    |
  |           v                - FloatingHudManager    |
  |   一键拉起 Waze / Google Maps                       |
  +----------------------------------------------------+
```
