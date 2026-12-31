package au.phev.copilot.ui.planner

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.handoff.NavHandoffManager
import au.phev.copilot.data.remote.PlaceSuggestionDto
import au.phev.copilot.domain.model.EnergyMode
import au.phev.copilot.domain.model.Powertrain
import au.phev.copilot.domain.model.RoutePreferencePreset
import au.phev.copilot.domain.model.ScoredEnergyStop
import au.phev.copilot.domain.model.SupportedFuelGrade
import au.phev.copilot.ui.theme.LocalStrings

/**
 * 首页：澳洲地址搜索（支持“黄金海岸”等中英地名）+ GPS 当前位置起点 + 指定油品沿线最划算透明账单 + 一键接力 Google Maps / Waze。
 */
@Composable
fun PlannerScreen(
    viewModel: PlannerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val S = LocalStrings.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var showTuningPanel by remember { mutableStateOf(false) }
    var showRejectedList by remember { mutableStateOf(false) }

    val locationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.useCurrentGpsAsOrigin(permissionDenied = !granted)
    }

    val trip = state.tripResult
    val allRecommended = remember(trip) { trip?.rankedStops?.filter { it.recommended }.orEmpty() }
    val allRejected = remember(trip) { trip?.rankedStops?.filter { !it.recommended }.orEmpty() }

    val recFuelCount = remember(allRecommended) { allRecommended.count { it.candidate.mode == EnergyMode.FUEL } }
    val recEvCount = remember(allRecommended) { allRecommended.count { it.candidate.mode == EnergyMode.CHARGE } }

    val visibleRecommended = remember(allRecommended, state.displayFilter) {
        when (state.displayFilter) {
            StopDisplayFilter.ALL -> allRecommended
            StopDisplayFilter.FUEL_ONLY -> allRecommended.filter { it.candidate.mode == EnergyMode.FUEL }
            StopDisplayFilter.EV_ONLY -> allRecommended.filter { it.candidate.mode == EnergyMode.CHARGE }
        }
    }
    val visibleRejected = remember(allRejected, state.displayFilter) {
        when (state.displayFilter) {
            StopDisplayFilter.ALL -> allRejected
            StopDisplayFilter.FUEL_ONLY -> allRejected.filter { it.candidate.mode == EnergyMode.FUEL }
            StopDisplayFilter.EV_ONLY -> allRejected.filter { it.candidate.mode == EnergyMode.CHARGE }
        }
    }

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

        // 3. 核心控制卡：起终点地址搜索 + GPS 当前定位 + 指定油品 + 补能区间
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = S.routeDestinationCardTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        AssistChip(
                            onClick = {
                                focusManager.clearFocus()
                                if (viewModel.hasLocationPermission()) {
                                    viewModel.useCurrentGpsAsOrigin()
                                } else {
                                    locationPermLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION
                                        )
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.MyLocation,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = {
                                Text(
                                    if (state.isLocatingGps) S.locatingGpsText else S.useCurrentGpsBtn,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }

                    if (!state.gpsStatusHint.isNullOrBlank()) {
                        Text(
                            text = state.gpsStatusHint!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE65100)
                        )
                    }

                    // 起点输入框 + 互换按钮 + 终点输入框
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = state.originQuery,
                                onValueChange = { viewModel.updateOriginQuery(it) },
                                label = { Text(S.originSearchLabel) },
                                leadingIcon = {
                                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                trailingIcon = {
                                    if (state.originQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.updateOriginQuery("") }) {
                                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (state.activeSearchTarget == SearchFieldTarget.ORIGIN &&
                                (state.isSearchingPlaces || state.placeSuggestions.isNotEmpty())
                            ) {
                                PlaceSuggestionsDropdownCard(
                                    isSearching = state.isSearchingPlaces,
                                    suggestions = state.placeSuggestions,
                                    onSelect = {
                                        focusManager.clearFocus()
                                        viewModel.selectPlaceSuggestion(it)
                                    }
                                )
                            }

                            OutlinedTextField(
                                value = state.destinationQuery,
                                onValueChange = { viewModel.updateDestinationQuery(it) },
                                label = { Text(S.destinationSearchLabel) },
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                trailingIcon = {
                                    if (state.destinationQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.updateDestinationQuery("") }) {
                                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        focusManager.clearFocus()
                                        viewModel.executePlan()
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (state.activeSearchTarget == SearchFieldTarget.DESTINATION &&
                                (state.isSearchingPlaces || state.placeSuggestions.isNotEmpty())
                            ) {
                                PlaceSuggestionsDropdownCard(
                                    isSearching = state.isSearchingPlaces,
                                    suggestions = state.placeSuggestions,
                                    onSelect = {
                                        focusManager.clearFocus()
                                        viewModel.selectPlaceSuggestion(it)
                                    }
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                viewModel.swapOriginAndDestination()
                            }
                        ) {
                            Icon(Icons.Default.SwapVert, contentDescription = S.swapEndpointsDesc)
                        }
                    }

                    // 快捷走廊胶囊（含 悉尼 -> 黄金海岸 M1 跨州）
                    Text(S.routeCorridorPresetTitle, style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        viewModel.corridorPresets.forEach { opt ->
                            FilterChip(
                                selected = state.selectedCorridorId == opt.id,
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.selectCorridorPreset(opt)
                                },
                                label = { Text(opt.label(state.language)) }
                            )
                        }
                    }

                    HorizontalDivider()

                    // 指定加油标号一键直选 + 超市券抵扣（非纯电车型展示）
                    if (state.activeProfile.powertrain != Powertrain.BEV) {
                        Text(
                            text = S.specifiedFuelGradeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SupportedFuelGrade.entries.forEach { grade ->
                                FilterChip(
                                    selected = state.selectedFuelGrade == grade,
                                    onClick = { viewModel.selectFuelGrade(grade) },
                                    leadingIcon = if (state.selectedFuelGrade == grade) {
                                        {
                                            Icon(
                                                Icons.Default.LocalGasStation,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    } else null,
                                    label = {
                                        Text(
                                            text = grade.displayLabel(state.language),
                                            fontWeight = if (state.selectedFuelGrade == grade) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${S.voucherDiscountLabel}:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val discountOptions = listOf(
                                0 to S.discountNone,
                                4 to S.discount4c,
                                5 to S.discount5c
                            )
                            discountOptions.forEach { (cents, label) ->
                                FilterChip(
                                    selected = state.fuelDiscountCents == cents,
                                    onClick = { viewModel.selectFuelDiscountCents(cents) },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // 期望补能里程窗口（解决 840km 黄金海岸长途满油出发筛选中后段补能站）
                    Text(S.refuelWindowLabel, style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val windows = listOf(
                            RefuelWindowPreset.ALL_ROUTE to S.windowAllRoute,
                            RefuelWindowPreset.NEAR_50_250 to S.windowNear,
                            RefuelWindowPreset.MID_200_500 to S.windowMid,
                            RefuelWindowPreset.FAR_450_PLUS to S.windowFar
                        )
                        windows.forEach { (win, label) ->
                            FilterChip(
                                selected = state.refuelWindow == win,
                                onClick = { viewModel.selectRefuelWindow(win) },
                                label = { Text(label) }
                            )
                        }
                    }

                    // 三档选站心态选择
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
                    if (state.activeProfile.powertrain != Powertrain.ICE) {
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
                    }

                    // 展开拟加油升数 / 补电度数调节
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showTuningPanel = !showTuningPanel },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (state.language.isZh)
                                "补能量调节（拟加油 ${state.litresToAdd.toInt()}L · 拟补电 ${state.kwhNeeded.toInt()}kWh）"
                            else
                                "Fill Amount (Fuel ${state.litresToAdd.toInt()}L · EV ${state.kwhNeeded.toInt()}kWh)",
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
                            if (state.activeProfile.powertrain != Powertrain.BEV) {
                                Text("${S.fuelToAddLabel}: ${state.litresToAdd.toInt()} L", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = state.litresToAdd,
                                    onValueChange = { viewModel.updateLitresToAdd(it) },
                                    onValueChangeFinished = { viewModel.executePlan() },
                                    valueRange = 10f..75f
                                )
                            }
                            if (state.activeProfile.powertrain != Powertrain.ICE) {
                                Text("${S.chargeNeededLabel}: ${"%.1f".format(state.kwhNeeded)} kWh", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = state.kwhNeeded,
                                    onValueChange = { viewModel.updateKwhNeeded(it) },
                                    onValueChangeFinished = { viewModel.executePlan() },
                                    valueRange = 2f..40f
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            viewModel.executePlan()
                        },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isLoading) S.planningLoading else S.planButton)
                    }
                }
            }
        }

        // 4. 离线提示条或跨州未配置油价源透明说明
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
        } else if (trip != null && trip.unconfiguredFuelStates.isNotEmpty()) {
            item {
                Surface(
                    color = Color(0xFFFFF8E1),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFF57F17))
                        Text(
                            text = S.unconfiguredFuelStatesBanner(trip.unconfiguredFuelStates),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF4E342E)
                        )
                    }
                }
            }
        }

        // 5. 路线总览 + 沿线指定油品行情雷达 + 插混物理电价红线
        if (trip != null) {
            item {
                Surface(
                    color = Color(0xFFE8F5E9),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = S.routeSummaryTitle(trip.distanceKm, trip.durationMin),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF1B5E20)
                        )

                        trip.corridorFuelStats?.let { stats ->
                            HorizontalDivider(color = Color(0xFFC8E6C9))
                            Text(
                                text = S.corridorFuelRadarTitle(stats.fuelGrade, stats.stationCount),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF2E7D32)
                            )
                            Text(
                                text = S.corridorFuelRadarMetrics(
                                    minCents = stats.minPriceCents,
                                    medianCents = stats.medianPriceCents,
                                    onRouteCents = stats.onRouteBaselinePriceCents,
                                    litres = state.litresToAdd.toInt()
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF1B5E20)
                            )
                            if (stats.minStationName.isNotBlank()) {
                                Text(
                                    text = S.cheapestPumpStationHint(stats.minStationName, stats.minStationProgressKm),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF33691E)
                                )
                            }
                        }
                    }
                }
            }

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
                                text = S.evCeilingExplain(
                                    trip.evPriceCeilingAudPerKwh,
                                    trip.refFuelPriceAud,
                                    trip.selectedFuelGrade
                                ),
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

            // 6. 推荐补能站标题 + 视图筛选条（全部 油+电 | 仅看指定油品 | 仅看充电）
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${S.recommendedStopsHeader} (${visibleRecommended.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (state.activeProfile.powertrain == Powertrain.PHEV) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = state.displayFilter == StopDisplayFilter.ALL,
                                onClick = { viewModel.selectDisplayFilter(StopDisplayFilter.ALL) },
                                label = { Text(S.filterAllModes(allRecommended.size)) }
                            )
                            FilterChip(
                                selected = state.displayFilter == StopDisplayFilter.FUEL_ONLY,
                                onClick = { viewModel.selectDisplayFilter(StopDisplayFilter.FUEL_ONLY) },
                                label = { Text(S.filterFuelOnly(trip.selectedFuelGrade, recFuelCount)) }
                            )
                            FilterChip(
                                selected = state.displayFilter == StopDisplayFilter.EV_ONLY,
                                onClick = { viewModel.selectDisplayFilter(StopDisplayFilter.EV_ONLY) },
                                label = { Text(S.filterEvOnly(recEvCount)) }
                            )
                        }
                    }
                }
            }

            itemsIndexed(visibleRecommended, key = { _, item -> item.candidate.id }) { idx, stop ->
                EnergyStopCard(
                    rank = idx + 1,
                    scored = stop,
                    discountCents = state.fuelDiscountCents,
                    onGoogleMaps = {
                        NavHandoffManager.handoffToGoogleMapsWithGuard(
                            context = context,
                            stop = GeoPoint(stop.candidate.lat, stop.candidate.lng),
                            destination = state.destinationPoint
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

            // 7. 已剪枝 / 绕远不划算站点解释列表（保留挂牌价展示，让车主看清为什么未推荐）
            if (visibleRejected.isNotEmpty()) {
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
                                    text = "${S.filteredStopsHeader} (${visibleRejected.size})",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Icon(
                                    if (showRejectedList) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null
                                )
                            }
                            AnimatedVisibility(visible = showRejectedList) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    visibleRejected.forEach { rej ->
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
                                                val rejSub = if (rej.candidate.mode == EnergyMode.FUEL) {
                                                    val gradeTag = rej.candidate.fuelGrade?.let { "[$it] " }.orEmpty()
                                                    "${gradeTag}${"%.1f".format(rej.candidate.unitPriceAud * 100)} ¢/L · +${"%.1f".format(rej.candidate.deltaKm)}km (+${"%.0f".format(rej.candidate.deltaDetourMin)}m)"
                                                } else {
                                                    "$${"%.2f".format(rej.candidate.unitPriceAud)}/kWh · ${rej.candidate.stationPowerKw.toInt()}kW"
                                                }
                                                Text(
                                                    text = rejSub,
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
private fun PlaceSuggestionsDropdownCard(
    isSearching: Boolean,
    suggestions: List<PlaceSuggestionDto>,
    onSelect: (PlaceSuggestionDto) -> Unit
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            if (isSearching && suggestions.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Searching Australia places...", style = MaterialTheme.typography.bodySmall)
                }
            }
            suggestions.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(item) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.subtitle.isNotBlank()) {
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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
    discountCents: Int,
    onGoogleMaps: () -> Unit,
    onWaze: () -> Unit
) {
    val S = LocalStrings.current
    val c = scored.candidate
    val isFuel = c.mode == EnergyMode.FUEL
    val gradeBadge = if (isFuel && !c.fuelGrade.isNullOrBlank()) " [${c.fuelGrade}]" else ""
    val modeLabel = when {
        isFuel -> "${S.modeFuelBadge}$gradeBadge"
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
                    // 顶部标签行：名次+油品 | 真实净省 | 沿线最低牌价 | 距起点公里数
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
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

                        if (scored.isCheapestPumpInCorridor) {
                            Surface(
                                color = Color(0xFFFFF8E1),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = S.cheapestPumpBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFE65100),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }

                        if (c.routeProgressKm > 0.1) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = S.progressFromStartBadge(c.routeProgressKm),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = c.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    if (!c.address.isNullOrBlank()) {
                        Text(
                            text = c.address,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    // 醒目澳洲油价 / 电价主显示
                    if (isFuel) {
                        val rawCents = c.unitPriceAud * 100.0
                        val effCents = scored.effectiveUnitPriceAud * 100.0
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${"%.1f".format(effCents)} ¢/L",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF1B5E20)
                            )
                            if (discountCents > 0) {
                                Text(
                                    text = "${"%.1f".format(rawCents)} ¢/L",
                                    style = MaterialTheme.typography.bodySmall,
                                    textDecoration = TextDecoration.LineThrough,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = "($${"%.3f".format(c.unitPriceAud)}/L)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (c.unitPriceAud < 0.005)
                                "FREE $0.00/kWh · ${c.stationPowerKw.toInt()} kW"
                            else
                                "$${"%.2f".format(c.unitPriceAud)}/kWh · ${c.stationPowerKw.toInt()} kW",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF0D47A1)
                        )
                    }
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

            // 透明实付总价与省钱账单行
            val billText = if (isFuel) {
                S.fuelPurchaseBillLine(
                    litres = scored.quantityAdded,
                    purchaseAud = scored.energyPurchaseAud,
                    pumpSaveAud = scored.pumpSaveVsBaselineAud,
                    detourHardAud = scored.detourHardCostAud
                )
            } else {
                S.evPurchaseBillLine(
                    kwh = scored.quantityAdded,
                    purchaseAud = scored.energyPurchaseAud,
                    rangeKm = scored.rangeAddedKm
                )
            }
            Text(
                text = billText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = S.detourAndWaitSummary(c.deltaKm, c.deltaDetourMin, scored.extraWaitMin),
                style = MaterialTheme.typography.bodySmall
            )

            S.priceFreshnessText(c.priceUpdatedAtMs)?.let { fresh ->
                Text(
                    text = "${c.brand} · $fresh",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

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
