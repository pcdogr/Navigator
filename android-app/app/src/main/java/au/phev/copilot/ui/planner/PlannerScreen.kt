package au.phev.copilot.ui.planner

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.handoff.NavHandoffManager
import au.phev.copilot.domain.model.EnergyMode
import au.phev.copilot.domain.model.Powertrain
import au.phev.copilot.domain.model.RoutePreferencePreset
import au.phev.copilot.domain.model.ScoredEnergyStop
import au.phev.copilot.ui.theme.LocalStrings

/**
 * 首页：插混油电统一选站规划 + MapLibre 走廊预览 + 一键接力 Google Maps / Waze 并拉起后台 P0 守护。
 */
@Composable
fun PlannerScreen(
    viewModel: PlannerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val S = LocalStrings.current
    val context = LocalContext.current
    var showTuningPanel by remember { mutableStateOf(false) }
    var showRejectedList by remember { mutableStateOf(false) }

    val trip = state.tripResult
    val recommendedStops = remember(trip) { trip?.rankedStops?.filter { it.recommended }.orEmpty() }
    val rejectedStops = remember(trip) { trip?.rankedStops?.filter { !it.recommended }.orEmpty() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 顶栏：标题 + 一键中英双语切换
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = S.appTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = S.appSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(
                    onClick = { viewModel.toggleLanguage() },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(S.switchLangButton, fontWeight = FontWeight.Bold)
                }
            }
        }

        // 2. 激活车型胶囊选择
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "${S.activeVehicleLabel}: ${state.activeProfile.name} (${state.activeProfile.hevLPer100km} L/100km)",
                    style = MaterialTheme.typography.labelLarge
                )
                if (state.profiles.size > 1) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.profiles.forEach { prof ->
                            FilterChip(
                                selected = prof.id == state.activeProfile.id,
                                onClick = { viewModel.selectActiveVehicle(prof.id) },
                                label = { Text(prof.name) }
                            )
                        }
                    }
                }
            }
        }

        // 3. NSW 路线预设胶囊 + 折叠详细行程参数
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(S.routeCorridorPresetTitle, style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        viewModel.corridorPresets.forEach { opt ->
                            FilterChip(
                                selected = state.selectedCorridorId == opt.id,
                                onClick = { viewModel.selectCorridorPreset(opt) },
                                label = { Text(opt.label(state.language)) }
                            )
                        }
                    }

                    // 三档心态选择
                    Text(S.mindsetLabel, style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val presets = listOf(
                            RoutePreferencePreset.FAST to S.presetFast,
                            RoutePreferencePreset.BALANCED to S.presetBalanced,
                            RoutePreferencePreset.SAVER to S.presetSaver
                        )
                        presets.forEach { (p, label) ->
                            FilterChip(
                                selected = state.preset == p,
                                onClick = { viewModel.selectPreset(p) },
                                label = { Text(label) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // 计划顺便休息/吃饭滑块（顺便充核心变量）
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(S.plannedBreakLabel, style = MaterialTheme.typography.labelMedium)
                            Text(
                                "${state.plannedBreakMin.toInt()} min",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = state.plannedBreakMin,
                            onValueChange = { viewModel.updatePlannedBreakMin(it) },
                            onValueChangeFinished = { viewModel.executePlan() },
                            valueRange = 0f..60f,
                            steps = 11
                        )
                    }

                    // 展开自定义坐标与补能量
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showTuningPanel = !showTuningPanel },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (state.language.isZh)
                                "高级参数（自定义坐标 / 拟加油 ${state.litresToAdd.toInt()}L / 补电 ${state.kwhNeeded.toInt()}kWh）"
                            else
                                "Advanced (Coords / Fuel ${state.litresToAdd.toInt()}L / EV ${state.kwhNeeded.toInt()}kWh)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Icon(
                            if (showTuningPanel) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null
                        )
                    }

                    AnimatedVisibility(visible = showTuningPanel) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = state.originText,
                                onValueChange = { viewModel.updateOriginText(it) },
                                label = { Text(S.originLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = state.destinationText,
                                onValueChange = { viewModel.updateDestinationText(it) },
                                label = { Text(S.destinationLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (state.activeProfile.powertrain != Powertrain.BEV) {
                                Text("${S.fuelToAddLabel}: ${state.litresToAdd.toInt()} L", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = state.litresToAdd,
                                    onValueChange = { viewModel.updateLitresToAdd(it) },
                                    valueRange = 10f..65f
                                )
                            }
                            if (state.activeProfile.powertrain != Powertrain.ICE) {
                                Text("${S.chargeNeededLabel}: ${"%.1f".format(state.kwhNeeded)} kWh", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = state.kwhNeeded,
                                    onValueChange = { viewModel.updateKwhNeeded(it) },
                                    valueRange = 2f..35f
                                )
                            }
                        }
                    }

                    Button(
                        onClick = { viewModel.executePlan() },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isLoading) S.planningLoading else S.planButton)
                    }
                }
            }
        }

        // 4. 离线提示条（仅当后端未连接时展示）
        if (trip?.isOfflineFallback == true) {
            item {
                Surface(
                    color = Color(0xFFFFF3E0),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFE65100))
                        Text(
                            text = S.offlineFallbackBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF4E342E)
                        )
                    }
                }
            }
        }

        // 5. 物理电价红线横幅 + 路线预览图
        if (trip != null) {
            if (state.activeProfile.powertrain == Powertrain.PHEV) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = S.evCeilingBannerTitle,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "$${"%.3f".format(trip.evPriceCeilingAudPerKwh)} / kWh",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = S.evCeilingExplain(trip.evPriceCeilingAudPerKwh, trip.refFuelPriceAud),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            item {
                RouteCorridorPreviewCard(
                    routePoints = trip.routePoints,
                    stops = trip.rankedStops,
                    showInteractiveMapLibre = state.showMapLibre,
                    onToggleMapMode = { viewModel.toggleMapMode() },
                    language = state.language
                )
            }

            // 6. 推荐补能站卡片列表
            item {
                Text(
                    text = "${S.recommendedStopsHeader} (${recommendedStops.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            itemsIndexed(recommendedStops, key = { _, item -> item.candidate.id }) { idx, stop ->
                EnergyStopCard(
                    rank = idx + 1,
                    scored = stop,
                    onGoogleMaps = {
                        NavHandoffManager.handoffToGoogleMapsWithGuard(
                            context = context,
                            stop = GeoPoint(stop.candidate.lat, stop.candidate.lng),
                            destination = state.parsedDestination()
                        )
                    },
                    onWaze = {
                        NavHandoffManager.handoffToWazeWithGuard(
                            context = context,
                            stop = GeoPoint(stop.candidate.lat, stop.candidate.lng)
                        )
                    }
                )
            }

            // 7. 已剪枝 / 不划算站点解释列表
            if (rejectedStops.isNotEmpty()) {
                item {
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showRejectedList = !showRejectedList }
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${S.filteredStopsHeader} (${rejectedStops.size})",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Icon(
                                    if (showRejectedList) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null
                                )
                            }
                            AnimatedVisibility(visible = showRejectedList) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rejectedStops.forEach { rej ->
                                        HorizontalDivider()
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = rej.candidate.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = if (rej.candidate.mode == EnergyMode.FUEL)
                                                        "$${"%.3f".format(rej.candidate.unitPriceAud)}/L"
                                                    else
                                                        "$${"%.2f".format(rej.candidate.unitPriceAud)}/kWh · ${rej.candidate.stationPowerKw.toInt()}kW",
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(
                                                    text = rej.rejectionReason ?: "Filtered",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 8. 沿线 P1 路况预警
            if (trip.hazards.isNotEmpty()) {
                item {
                    Text(
                        text = S.hazardsAlongRouteHeader,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                itemsIndexed(trip.hazards, key = { _, hz -> hz.id }) { _, hz ->
                    Surface(
                        color = Color(0xFFFFEBEE),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "[${hz.type} · ${hz.severity}] ${hz.headline}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFB71C1C)
                            )
                            if (!hz.advice.isNullOrBlank()) {
                                Text(
                                    text = hz.advice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF5D4037)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EnergyStopCard(
    rank: Int,
    scored: ScoredEnergyStop,
    onGoogleMaps: () -> Unit,
    onWaze: () -> Unit
) {
    val S = LocalStrings.current
    val c = scored.candidate
    val isFuel = c.mode == EnergyMode.FUEL
    val modeLabel = when {
        isFuel -> S.modeFuelBadge
        c.isDc -> S.modeChargeDcBadge
        else -> S.modeChargeAcBadge
    }
    val badgeColor = when {
        isFuel -> Color(0xFF2E7D32)
        c.isDc -> Color(0xFF1565C0)
        else -> Color(0xFF00838F)
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = badgeColor,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    if (isFuel) Icons.Default.LocalGasStation else Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "#$rank $modeLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Surface(
                            color = Color(0xFFE8F5E9),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = S.saveBadgeText(scored.netSaveVsBaselineAud),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF1B5E20),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = c.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val unitText = if (isFuel) {
                        "${"%.1f".format(c.unitPriceAud * 100)} ¢/L ($${"%.3f".format(c.unitPriceAud)}/L)"
                    } else {
                        "$${"%.2f".format(c.unitPriceAud)}/kWh · ${c.stationPowerKw.toInt()} kW"
                    }
                    Text(
                        text = unitText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // 核心统一尺子：每公里等效成本 (¢/km)
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${"%.1f".format(scored.effectiveCentsPerKm)}",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "¢ / km",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = S.detourAndWaitSummary(c.deltaKm, c.deltaDetourMin, scored.extraWaitMin),
                style = MaterialTheme.typography.bodySmall
            )

            if (c.frictionAud > 0.01) {
                Text(
                    text = "• ${S.rightTurnFrictionTag} (+$${"%.2f".format(c.frictionAud)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE65100)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onGoogleMaps,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(S.handoffGoogleMaps, style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(
                    onClick = onWaze,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(S.handoffWaze, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
