package au.phev.copilot.core.i18n

/**
 * 全应用中英双语文案字典（覆盖四大底部导航页、后台通知、悬浮窗 HUD、算法卡片解释）。
 */
class BilingualStrings(val lang: AppLanguage) {
    private val zh get() = lang.isZh

    // App & Navigation
    val appTitle: String get() = if (zh) "澳洲插混副驾" else "AU PHEV Co-Pilot"
    val appSubtitle: String get() = if (zh) "澳洲油电统一选站 · P0 罚款强预警" else "AU Fuel/EV Scorer · P0 Fine Guard"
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
    val routeCorridorPresetTitle: String get() = if (zh) "快捷行程走廊" else "Quick Route Presets"
    val routeDestinationCardTitle: String get() = if (zh) "路线起终点与指定油品" else "Route & Specified Fuel Grade"
    val originSearchLabel: String get() = if (zh) "起点（当前位置或输入地址）" else "Origin (GPS or search address)"
    val destinationSearchLabel: String get() = if (zh) "终点（如“黄金海岸” / Gold Coast / 地址）" else "Destination (e.g. Gold Coast / address)"
    val useCurrentGpsBtn: String get() = if (zh) "📍 当前位置" else "📍 Current GPS"
    val locatingGpsText: String get() = if (zh) "正在定位..." else "Locating..."
    val currentGpsPlaceTitle: String get() = if (zh) "📍 当前 GPS 位置" else "📍 Current GPS Location"
    val gpsPermissionNeededHint: String get() = if (zh)
        "尚未授予定位权限，请允许定位或直接在起点框输入出发地址。"
    else
        "Location permission not granted. Allow GPS or type a starting address."
    val gpsUnavailableHint: String get() = if (zh)
        "暂未获取到 GPS 信号，已保留上次起点坐标，也可手动输入出发地。"
    else
        "GPS signal unavailable; keeping previous origin or type an address."
    val swapEndpointsDesc: String get() = if (zh) "互换起终点" else "Swap origin and destination"

    val specifiedFuelGradeLabel: String get() = if (zh) "指定加油标号（点击即按该油品重算沿线价格）" else "Specified Fuel Grade (Tap to re-rank corridor)"
    val voucherDiscountLabel: String get() = if (zh) "加油优惠抵扣" else "Fuel Voucher Discount"
    val discountNone: String get() = if (zh) "无优惠" else "None"
    val discount4c: String get() = if (zh) "-4¢/L 超市券" else "-4¢/L Docket"
    val discount5c: String get() = if (zh) "-5¢/L 会员" else "-5¢/L Member"

    val refuelWindowLabel: String get() = if (zh) "期望补能里程段" else "Refuel Range Window"
    val windowAllRoute: String get() = if (zh) "全程沿途" else "Entire Route"
    val windowNear: String get() = if (zh) "前段 50~250km" else "50–250 km"
    val windowMid: String get() = if (zh) "中段 200~500km" else "200–500 km"
    val windowFar: String get() = if (zh) "后段 450km+" else "450 km+"

    fun filterAllModes(count: Int): String = if (zh) "油电同台 ($count)" else "Fuel + EV ($count)"
    fun filterFuelOnly(grade: String, count: Int): String = if (zh) "仅看 $grade 油站 ($count)" else "$grade Fuel Only ($count)"
    fun filterEvOnly(count: Int): String = if (zh) "仅看充电 ($count)" else "EV Only ($count)"

    fun routeSummaryTitle(distanceKm: Double, durationMin: Double): String {
        val hrs = (durationMin / 60.0).toInt()
        val mins = (durationMin % 60.0).toInt()
        val timeText = if (hrs > 0) {
            if (zh) "${hrs}小时${mins}分" else "${hrs}h ${mins}m"
        } else {
            if (zh) "${mins}分钟" else "${mins} min"
        }
        return if (zh)
            "全程 ${"%.1f".format(distanceKm)} km · 预计行驶 $timeText"
        else
            "Total ${"%.1f".format(distanceKm)} km · Est. drive $timeText"
    }

    fun corridorFuelRadarTitle(grade: String, count: Int): String = if (zh)
        "沿线 $grade 实时油价行情（走廊内共 $count 站）"
    else
        "Corridor $grade Live Price Radar ($count stations)"

    fun corridorFuelRadarMetrics(
        minCents: Double,
        medianCents: Double,
        onRouteCents: Double,
        litres: Int
    ): String {
        val maxSpreadSave = ((onRouteCents - minCents).coerceAtLeast(0.0) / 100.0) * litres
        return if (zh)
            "最低 ${"%.1f".format(minCents)} ¢/L · 中位 ${"%.1f".format(medianCents)} ¢/L · 高速顺路 ${"%.1f".format(onRouteCents)} ¢/L\n" +
                "按拟加 ${litres}L 计算，沿线选对油站牌价最多可少花 $${"%.2f".format(maxSpreadSave)}"
        else
            "Lowest ${"%.1f".format(minCents)} ¢/L · Median ${"%.1f".format(medianCents)} ¢/L · On-route ${"%.1f".format(onRouteCents)} ¢/L\n" +
                "For ${litres}L fill-up, picking the right stop saves up to $${"%.2f".format(maxSpreadSave)} at the pump"
    }

    fun cheapestPumpStationHint(name: String, progressKm: Double): String = if (zh)
        "沿线最低挂牌站：$name（距起点 +${"%.0f".format(progressKm)} km）"
    else
        "Lowest pump price: $name (+${"%.0f".format(progressKm)} km from start)"

    val cheapestPumpBadge: String get() = if (zh) "沿线最低牌价" else "LOWEST PUMP"
    fun progressFromStartBadge(km: Double): String = if (zh)
        "距起点 +${"%.1f".format(km)} km"
    else
        "+${"%.1f".format(km)} km"

    fun fuelPurchaseBillLine(litres: Double, purchaseAud: Double, pumpSaveAud: Double, detourHardAud: Double): String = if (zh) {
        val pumpPart = if (pumpSaveAud >= 0.05) " · 牌价少花 $${"%.2f".format(pumpSaveAud)}" else ""
        val detourPart = if (detourHardAud >= 0.05) " · 绕路油损 $${"%.2f".format(detourHardAud)}" else ""
        "加 ${litres.toInt()}L 柜台实付 $${"%.2f".format(purchaseAud)}$pumpPart$detourPart"
    } else {
        val pumpPart = if (pumpSaveAud >= 0.05) " · Pump save $${"%.2f".format(pumpSaveAud)}" else ""
        val detourPart = if (detourHardAud >= 0.05) " · Detour fuel $${"%.2f".format(detourHardAud)}" else ""
        "Fill ${litres.toInt()}L = $${"%.2f".format(purchaseAud)}$pumpPart$detourPart"
    }

    fun evPurchaseBillLine(kwh: Double, purchaseAud: Double, rangeKm: Double): String = if (zh) {
        val costText = if (purchaseAud < 0.01) "免费 $0.00" else "电费实付 $${"%.2f".format(purchaseAud)}"
        "充 ${"%.1f".format(kwh)} kWh ($costText · 补能约 +${"%.0f".format(rangeKm)} km)"
    } else {
        val costText = if (purchaseAud < 0.01) "FREE $0.00" else "Pay $${"%.2f".format(purchaseAud)}"
        "Charge ${"%.1f".format(kwh)} kWh ($costText · +${"%.0f".format(rangeKm)} km range)"
    }

    fun priceFreshnessText(updatedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String? {
        if (updatedAtMs <= 1_000_000_000_000L || updatedAtMs > nowMs + 86_400_000L) return null
        val diffMin = ((nowMs - updatedAtMs) / 60_000L).coerceAtLeast(1L)
        return when {
            diffMin < 60L -> if (zh) "官方油价更新于 ${diffMin} 分钟前" else "Price updated ${diffMin}m ago"
            diffMin < 1440L -> if (zh) "官方油价更新于 ${diffMin / 60L} 小时前" else "Price updated ${diffMin / 60L}h ago"
            else -> if (zh) "官方油价更新于 ${diffMin / 1440L} 天前" else "Price updated ${diffMin / 1440L}d ago"
        }
    }

    val originLabel: String get() = if (zh) "起点坐标 (lat, lng)" else "Origin Coords (lat, lng)"
    val destinationLabel: String get() = if (zh) "终点坐标 (lat, lng)" else "Destination Coords (lat, lng)"
    val fuelToAddLabel: String get() = if (zh) "拟加油量" else "Fuel to Add"
    val chargeNeededLabel: String get() = if (zh) "需补电量" else "Battery Top-up"
    val plannedBreakLabel: String get() = if (zh) "计划顺便休息/用餐" else "Planned Meal / Rest Break"
    val mindsetLabel: String get() = if (zh) "选站心态" else "Detour Mindset"
    val presetFast: String get() = if (zh) "顺路优先" else "Fastest"
    val presetBalanced: String get() = if (zh) "日常均衡" else "Balanced"
    val presetSaver: String get() = if (zh) "佛系省钱" else "Max Saver"
    val planButton: String get() = if (zh) "计算沿线最划算补能站" else "Find Best Fuel & EV Stops"
    val planningLoading: String get() = if (zh) "正在检索沿线油站挂牌价与绕路成本..." else "Scanning corridor prices & detours..."
    val offlineFallbackBanner: String get() = if (zh)
        "当前未连接后端，已使用内置离线走廊数据演示油电打分（后台 P0 守护不受影响）。"
    else
        "Backend unreachable — showing built-in corridor offline demo (P0 camera guard works 100% offline)."
    fun unconfiguredFuelStatesBanner(states: List<String>): String {
        val joined = states.joinToString(" / ")
        return if (zh)
            "提示：路线途经 $joined 州，该州官方实时油价 Token 待接入（当前已为您过滤 14 天内新鲜油价，并完整覆盖新州/南澳实时油站、沿线充电桩与全澳 2,000+ 测速预警）。"
        else
            "Note: Route enters $joined where live state fuel token is not yet configured (showing verified fresh NSW/SA fuel prices, all corridor EV chargers & 2,000+ AU safety cameras)."
    }
    val evCeilingBannerTitle: String get() = if (zh) "当前油品对应的物理电价红线" else "EV Physical Price Ceiling"
    fun evCeilingExplain(ceilingAud: Double, refFuelAud: Double, grade: String = ""): String {
        val g = if (grade.isNotBlank()) "$grade " else ""
        return if (zh)
            "按沿线 ${g}参考油价 $${"%.2f".format(refFuelAud)}/L 折算，电价高于 $${"%.2f".format(ceilingAud)}/kWh 的快充桩比直接加油更贵。"
        else
            "At ${g}ref fuel $${"%.2f".format(refFuelAud)}/L, chargers above $${"%.2f".format(ceilingAud)}/kWh cost more per km than petrol."
    }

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
    val virtualSimSectionTitle: String get() = if (zh) "跨州实景虚拟路测仿真台" else "Multi-State Virtual Road-Trip Testbench"
    val startSimBtn: String get() = if (zh) "启动所选场景虚拟路测回放" else "Run Selected Virtual Road-Trip"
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
    val syncNowBtn: String get() = if (zh) "立即同步澳洲多州离线包" else "Sync AU Multi-State Bundle Now"

    // In-App Auto-Update (Cloudflare R2)
    val updateSectionTitle: String get() = if (zh) "应用版本与自动升级 (Cloudflare R2)" else "App Version & Auto-Update (R2)"
    val checkUpdateBtn: String get() = if (zh) "检查新版本" else "Check for Updates"
    val updateCheckingMsg: String get() = if (zh) "正在连接澳洲边缘节点检查新版本..." else "Checking Cloudflare R2 for updates..."
    fun updateUpToDateMsg(verName: String, verCode: Int): String = if (zh)
        "当前已是最新版本 v$verName (Build $verCode)"
    else
        "You are on the latest version v$verName (Build $verCode)"
    val updateDialogTitle: String get() = if (zh) "发现新版本" else "New Version Available"
    val updateNowBtn: String get() = if (zh) "立即下载升级" else "Download & Update"
    val updateLaterBtn: String get() = if (zh) "稍后" else "Later"
    val updateSkipVersionBtn: String get() = if (zh) "忽略此版" else "Skip Version"
    val updateDownloadingTitle: String get() = if (zh) "正在高速下载并校验安装包..." else "Downloading & Verifying APK..."
    val updateReadyTitle: String get() = if (zh) "安装包校验通过，准备安装" else "SHA-256 Verified · Ready to Install"
    val updateInstallNowBtn: String get() = if (zh) "立即覆盖安装" else "Install Update Now"
    val updateGrantInstallPermBtn: String get() = if (zh) "前往开启“允许安装更新”权限" else "Allow App Update Permission"
    val updateGrantInstallPermHint: String get() = if (zh)
        "首次应用内升级需授权“允许来自此来源的应用”，开启后返回即可一键覆盖升级（所有车型与权限完整保留）。"
    else
        "First in-app update requires enabling 'Allow from this source'. Return after toggling to install seamlessly without losing data."
    val updateShaVerifiedHint: String get() = if (zh)
        "安装包 SHA-256 完整性校验已通过，点击下方按钮完成无缝覆盖升级。"
    else
        "APK SHA-256 integrity verified. Tap below to upgrade seamlessly."
    val updateForceRequiredHint: String get() = if (zh)
        "* 此版本包含关键协议升级，需更新后继续使用云端服务。"
    else
        "* Critical compatibility update required."
    val updateErrorTitle: String get() = if (zh) "升级提示" else "Update Notice"
    val updateRetryBtn: String get() = if (zh) "重试下载" else "Retry"
}
