package au.phev.copilot.core.i18n

/**
 * 全应用中英双语文案字典（覆盖四大底部导航页、后台通知、悬浮窗 HUD、算法卡片解释）。
 */
class BilingualStrings(val lang: AppLanguage) {
    private val zh get() = lang.isZh

    // App & Navigation
    val appTitle: String get() = if (zh) "澳洲插混副驾" else "AU PHEV Co-Pilot"
    val appSubtitle: String get() = if (zh) "NSW 油电统一选站 · P0 罚款强预警" else "NSW Fuel/EV Scorer · P0 Fine Guard"
    val navPlanner: String get() = if (zh) "选站规划" else "Planner"
    val navCoPilot: String get() = if (zh) "副驾守护" else "Co-Pilot"
    val navProfiles: String get() = if (zh) "我的车型" else "Vehicles"
    val navSettings: String get() = if (zh) "设置" else "Settings"
    val switchLangButton: String get() = if (zh) "EN" else "中文"

    // Foreground Service & HUD
    val notifChannelName: String get() = if (zh) "副驾后台守护通道" else "Co-Pilot Background Guard"
    val notifGuardTitle: String get() = if (zh) "AU PHEV 副驾守护运行中" else "AU PHEV Co-Pilot Guard Active"
    val notifGuardBodyGps: String get() = if (zh) "1Hz GPS · P0 测速与高罚款点位实时监控中" else "1Hz GPS · Real-time P0 camera & fine guard running"
    val notifGuardBodySim: String get() = if (zh) "模拟路线回放中 · 验证三段复报与超速警报" else "Simulating NSW M1 route · Testing 3-stage P0 alerts"
    val hudNoAlertAhead: String get() = if (zh) "前方安全畅通" else "Clear ahead"
    val hudMute: String get() = if (zh) "静音" else "Mute"
    val hudUnmute: String get() = if (zh) "播报" else "Unmute"

    // Planner Screen
    val activeVehicleLabel: String get() = if (zh) "当前车型" else "Active Vehicle"
    val routeCorridorPresetTitle: String get() = if (zh) "NSW 快捷行程走廊" else "NSW Corridor Presets"
    val originLabel: String get() = if (zh) "起点 (lat, lng)" else "Origin (lat, lng)"
    val destinationLabel: String get() = if (zh) "终点 (lat, lng)" else "Destination (lat, lng)"
    val fuelToAddLabel: String get() = if (zh) "拟加油量" else "Fuel to Add"
    val chargeNeededLabel: String get() = if (zh) "需补电量" else "Battery Top-up"
    val plannedBreakLabel: String get() = if (zh) "计划顺便休息/用餐" else "Planned Meal / Rest Break"
    val mindsetLabel: String get() = if (zh) "选站心态" else "Detour Mindset"
    val presetFast: String get() = if (zh) "顺路优先" else "Fastest"
    val presetBalanced: String get() = if (zh) "日常均衡" else "Balanced"
    val presetSaver: String get() = if (zh) "佛系省钱" else "Max Saver"
    val planButton: String get() = if (zh) "计算油电最优补能站" else "Rank Fuel & EV Stops"
    val planningLoading: String get() = if (zh) "正在执行走廊粗筛与绕路精算..." else "Evaluating corridor stops & detours..."
    val offlineFallbackBanner: String get() = if (zh)
        "当前未连接后端，已使用内置 NSW M1 离线走廊数据演示油电打分（后台 P0 守护不受影响）。"
    else
        "Backend unreachable — showing built-in NSW M1 corridor offline demo (P0 camera guard works 100% offline)."
    val evCeilingBannerTitle: String get() = if (zh) "物理电价红线" else "EV Physical Price Ceiling"
    fun evCeilingExplain(ceilingAud: Double, refFuelAud: Double): String = if (zh)
        "参考油价 $${"%.2f".format(refFuelAud)}/L 下，电价超过 $${"%.2f".format(ceilingAud)}/kWh 的充电桩比直接烧油更贵。"
    else
        "At ref fuel $${"%.2f".format(refFuelAud)}/L, chargers above $${"%.2f".format(ceilingAud)}/kWh cost more per km than petrol."

    val recommendedStopsHeader: String get() = if (zh) "推荐补能站（按等效 ¢/km 排序）" else "Recommended Stops (by Effective ¢/km)"
    val filteredStopsHeader: String get() = if (zh) "已剪枝 / 不划算站点（点击展开原因）" else "Pruned / Unviable Stops (Tap to inspect)"
    val hazardsAlongRouteHeader: String get() = if (zh) "沿线实时路况预警 (P1)" else "Live Corridor Hazards (P1)"
    val handoffGoogleMaps: String get() = if (zh) "Google Maps 接力 (+守护)" else "Google Maps (+Guard)"
    val handoffWaze: String get() = if (zh) "Waze 接力 (+守护)" else "Waze (+Guard)"
    val modeFuelBadge: String get() = if (zh) "加油" else "FUEL"
    val modeChargeDcBadge: String get() = if (zh) "直流快充" else "DC FAST"
    val modeChargeAcBadge: String get() = if (zh) "顺便慢充" else "DEST AC"
    val rightTurnFrictionTag: String get() = if (zh) "含右转跨线惩罚" else "Right-turn penalty"

    fun detourAndWaitSummary(deltaKm: Double, detourMin: Double, extraWaitMin: Double): String = if (zh)
        "绕路 +${"%.1f".format(deltaKm)} km (+${"%.1f".format(detourMin)} min) · 额外等待 ${"%.0f".format(extraWaitMin)} min"
    else
        "Detour +${"%.1f".format(deltaKm)} km (+${"%.1f".format(detourMin)} min) · Extra wait ${"%.0f".format(extraWaitMin)} min"

    fun saveBadgeText(netSaveAud: Double): String = if (zh) {
        if (netSaveAud >= 0.05) "净省 $${"%.2f".format(netSaveAud)}" else "顺路基准"
    } else {
        if (netSaveAud >= 0.05) "Save $${"%.2f".format(netSaveAud)}" else "On-route baseline"
    }

    // Co-Pilot Guard Screen
    val guardStatusRunning: String get() = if (zh) "后台强预警守护中" else "Background Guard Running"
    val guardStatusStopped: String get() = if (zh) "守护未开启" else "Guard Idle"
    val startCruiseGuardBtn: String get() = if (zh) "一键开启自由巡航守护 (1Hz GPS)" else "Start Free-Cruise Guard (1Hz GPS)"
    val stopGuardBtn: String get() = if (zh) "停止后台守护" else "Stop Background Guard"
    val startSimBtn: String get() = if (zh) "运行 NSW M1 模拟超速回放" else "Run NSW M1 Overspeed Simulation"
    val stopSimBtn: String get() = if (zh) "停止模拟回放" else "Stop Route Simulation"
    val doubleDemeritActiveTag: String get() = if (zh) "双倍扣分日生效中（容差自动收紧）" else "Double Demerits Active (Stricter Tolerance)"
    val doubleDemeritInactiveTag: String get() = if (zh) "常规扣分日" else "Standard Demerit Day"
    val schoolZoneActiveTag: String get() = if (zh) "School Zone 40 限速时段生效中" else "School Zone 40 km/h Window Active"
    val schoolZoneInactiveTag: String get() = if (zh) "非 School Zone 生效时段" else "Outside School Zone Hours"
    val p2pZoneTitle: String get() = if (zh) "区间测速实时平均车速" else "Point-to-Point Average Speed"
    val lastSpokenLabel: String get() = if (zh) "最近一次语音播报" else "Last Voice Alert"
    val cachedPointsCountLabel: String get() = if (zh) "本地离线缓存 P0 点位" else "Offline Cached P0 Points"

    // Vehicle Profiles Screen
    val depletedFuelWarningBanner: String get() = if (zh)
        "⚠️ 核心铁律：插混车型必须填写【真实亏电油耗 (Charge-Sustaining L/100km)】，严禁填写官方 WLTP 综合百公里 1.x L 油耗，否则电价红线将严重失真！"
    else
        "⚠️ Critical Rule: Enter real CHARGE-SUSTAINING (depleted battery) L/100km — NEVER enter official combined WLTP 1.x L/100km figures!"
    val addFromTemplateTitle: String get() = if (zh) "一键新增预设车型模板" else "Add from Vehicle Template"
    val tplPhevSuv: String get() = if (zh) "+ 插混 SUV 模板 (6.0L / 17.5kWh)" else "+ PHEV SUV Template (6.0L / 17.5kWh)"
    val tplPhevUte: String get() = if (zh) "+ 插混皮卡模板 (7.9L / 22.0kWh)" else "+ PHEV Dual-Cab Ute (7.9L / 22.0kWh)"
    val tplIceCar: String get() = if (zh) "+ 纯油/轻混家用车模板 (6.5L)" else "+ Petrol / HEV Car (6.5L)"
    val setActiveBtn: String get() = if (zh) "设为当前" else "Set Active"
    val activeTag: String get() = if (zh) "当前使用" else "ACTIVE"
    val editBtn: String get() = if (zh) "编辑参数" else "Edit"
    val saveBtn: String get() = if (zh) "保存" else "Save"
    val cancelBtn: String get() = if (zh) "取消" else "Cancel"

    // Settings Screen
    val languageSectionTitle: String get() = if (zh) "界面与 TTS 语音双语切换" else "UI & TTS Voice Language"
    val audioTuningTitle: String get() = if (zh) "车机蓝牙防吞字与超速容差" else "Bluetooth Audio & Overspeed Tuning"
    val btDelayLabel: String get() = if (zh) "提示音与 TTS 语音间隔" else "Cue-to-Speech Bluetooth Wake Delay"
    val toleranceLabel: String get() = if (zh) "常规日超速报警容差" else "Normal Day Overspeed Tolerance"
    val testP0AudioBtn: String get() = if (zh) "试听 P0 急促三连音 + 双语 TTS" else "Test P0 Urgent Cue + TTS Ducking"
    val floatingHudToggleLabel: String get() = if (zh) "导航接力时显示顶部悬浮条 HUD" else "Show Floating Overlay HUD on Handoff"
    val grantOverlayBtn: String get() = if (zh) "前往授权悬浮窗权限" else "Grant Overlay Permission"
    val batterySectionTitle: String get() = if (zh) "后台保活与电池优化白名单" else "Background Survival & Battery Whitelist"
    val batteryWhitelistedOk: String get() = if (zh) "已加入系统电池优化白名单" else "Ignoring battery optimizations (OK)"
    val batteryWhitelistActionBtn: String get() = if (zh) "一键申请免除电池限制（防杀后台）" else "Whitelist from Battery Optimization"
    val syncSectionTitle: String get() = if (zh) "云端离线数据包同步" else "Offline P0 Data & Tariff Sync"
    val apiBaseUrlLabel: String get() = if (zh) "Cloudflare Worker API 地址" else "Cloudflare Worker Base URL"
    val syncNowBtn: String get() = if (zh) "立即同步 NSW 离线包" else "Sync NSW Static Bundle Now"
}
