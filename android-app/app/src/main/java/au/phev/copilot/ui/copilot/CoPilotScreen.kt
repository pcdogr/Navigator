package au.phev.copilot.ui.copilot

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import au.phev.copilot.core.calendar.NswRuleCalendar
import au.phev.copilot.data.local.dao.AlertPointDao
import au.phev.copilot.data.preferences.UserSettings
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.engine.service.CoPilotForegroundService
import au.phev.copilot.engine.service.CoPilotRuntimeState
import au.phev.copilot.engine.service.CoPilotStateBus
import au.phev.copilot.engine.simulation.VirtualSimScenario
import au.phev.copilot.ui.theme.LocalStrings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class CoPilotViewModel @Inject constructor(
    stateBus: CoPilotStateBus,
    alertPointDao: AlertPointDao,
    private val settingsRepo: UserSettingsRepository
) : ViewModel() {

    val runtimeState: StateFlow<CoPilotRuntimeState> = stateBus.state
    val settings: StateFlow<UserSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())
    val cachedAlertCount: StateFlow<Int> = alertPointDao.observeCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val calendar: StateFlow<NswRuleCalendar> = settingsRepo.calendarFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NswRuleCalendar())

    fun toggleVoiceMute() {
        viewModelScope.launch {
            settingsRepo.setVoiceMuted(!settings.value.voiceMuted)
        }
    }
}

/**
 * 副驾守护独立仪表盘（支持 Milestone 4.4 无网独立一键开启自由巡航 + 内置 NSW M1 超速模拟回放）。
 */
@Composable
fun CoPilotScreen(
    viewModel: CoPilotViewModel = hiltViewModel()
) {
    val rt by viewModel.runtimeState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cachedCount by viewModel.cachedAlertCount.collectAsStateWithLifecycle()
    val calendar by viewModel.calendar.collectAsStateWithLifecycle()
    val S = LocalStrings.current
    val context = LocalContext.current
    var selectedScenario by remember { mutableStateOf(VirtualSimScenario.NSW_TO_QLD_M1) }

    val now = remember { ZonedDateTime.now(NswRuleCalendar.SYDNEY_ZONE) }
    val isDd = if (rt.isRunning) rt.isDoubleDemeritDay else calendar.isDoubleDemeritActive(now)
    val isSchool = if (rt.isRunning) rt.isSchoolZoneActive else calendar.isSchoolZoneActive(now)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 状态顶栏 + 静音快捷按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Default.Shield,
                    contentDescription = null,
                    tint = if (rt.isRunning) Color(0xFF2E7D32) else Color.Gray
                )
                Text(
                    text = if (rt.isRunning) "${S.guardStatusRunning} [${rt.currentStateCode}]" else S.guardStatusStopped,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(onClick = { viewModel.toggleVoiceMute() }) {
                Icon(
                    if (settings.voiceMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (settings.voiceMuted) S.hudUnmute else S.hudMute)
            }
        }

        // 核心大车速表 + 澳式红圈白底限速牌
        Surface(
            color = if (rt.isOverspeed) Color(0xFFB71C1C) else Color(0xFF18222C),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "${rt.currentSpeedKmh}",
                        fontSize = 56.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Text(
                        text = "km / h",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(0xFFB0BEC5)
                    )
                }

                // 澳式标准红圈白底限速圆牌
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .border(8.dp, Color(0xFFD32F2F), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = rt.activeSpeedLimitKmh?.toString() ?: "--",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.Black
                    )
                }
            }
        }

        // 新州日历规则徽章：双倍扣分日 & School Zone & 离线缓存数
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = if (isDd) Color(0xFFFFCDD2) else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = if (isDd) "🚨 ${S.doubleDemeritActiveTag}" else S.doubleDemeritInactiveTag,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isDd) Color(0xFFB71C1C) else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Surface(
                color = if (isSchool) Color(0xFFFFF9C4) else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = if (isSchool) "🚸 ${S.schoolZoneActiveTag}" else S.schoolZoneInactiveTag,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSchool) Color(0xFFF57F17) else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // 前方最近 P0 点位卡片
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (rt.nextAlertDistanceM != null) {
                    Text(
                        text = "${rt.nextAlertType?.name ?: "P0"} · ${rt.nextAlertDistanceM} m",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (rt.isOverspeed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = rt.nextAlertRoadName.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        text = S.hudNoAlertAhead,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "${S.cachedPointsCountLabel}: $cachedCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Milestone 4.3: 区间测速 (Point-to-Point) 实时均速追踪卡片
        rt.p2pStatus?.let { p2p ->
            Surface(
                color = if (p2p.isOverspeed) Color(0xFFFFEBEE) else Color(0xFFE3F2FD),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = S.p2pZoneTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${p2p.averageSpeedKmh.roundToInt()} km/h (Limit ${p2p.speedLimitKmh} · ${"%.2f".format(p2p.distanceTravelledKm)} km)",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (p2p.isOverspeed) Color(0xFFC62828) else Color(0xFF0D47A1)
                    )
                    Text(text = p2p.roadName, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // 最近一次语音播报记录
        if (!rt.lastSpokenAlert.isNullOrBlank()) {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = S.lastSpokenLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "“${rt.lastSpokenAlert}”",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 主操作按钮：真实 1Hz GPS 自由巡航守护 & 开发者 NSW M1 超速回放
        if (!rt.isRunning || rt.isSimulating) {
            Button(
                onClick = { CoPilotForegroundService.startGpsGuard(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(S.startCruiseGuardBtn, fontWeight = FontWeight.Bold)
            }
        } else {
            Button(
                onClick = { CoPilotForegroundService.stopGuard(context) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(S.stopGuardBtn, fontWeight = FontWeight.Bold)
            }
        }

        // 多州实景虚拟路测仿真台（支持 NSW->QLD 弯道跨州 / 南澳阿德莱德 / 悉尼北岸）
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = S.virtualSimSectionTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VirtualSimScenario.entries.forEach { scen ->
                        FilterChip(
                            selected = selectedScenario == scen,
                            onClick = { selectedScenario = scen },
                            label = { Text(scen.label(settings.language)) }
                        )
                    }
                }
                if (!rt.isSimulating) {
                    FilledTonalButton(
                        onClick = { CoPilotForegroundService.startSimulation(context, selectedScenario) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(S.startSimBtn)
                    }
                } else {
                    OutlinedButton(
                        onClick = { CoPilotForegroundService.stopGuard(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(S.stopSimBtn)
                    }
                }
            }
        }
    }
}
