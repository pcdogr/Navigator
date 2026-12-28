package au.phev.copilot.engine.service

import au.phev.copilot.engine.alert.ActiveP2pStatus
import au.phev.copilot.engine.alert.AlertPointType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class CoPilotRuntimeState(
    val isRunning: Boolean = false,
    val isSimulating: Boolean = false,
    val currentSpeedKmh: Int = 0,
    val activeSpeedLimitKmh: Int? = null,
    val nextAlertType: AlertPointType? = null,
    val nextAlertRoadName: String? = null,
    val nextAlertDistanceM: Int? = null,
    val isOverspeed: Boolean = false,
    val isDoubleDemeritDay: Boolean = false,
    val doubleDemeritName: String? = null,
    val isSchoolZoneActive: Boolean = false,
    val p2pStatus: ActiveP2pStatus? = null,
    val lastSpokenAlert: String? = null
)

/**
 * 前后台状态总线：连接 `CoPilotForegroundService`、Compose UI 与 `FloatingHudManager`。
 */
@Singleton
class CoPilotStateBus @Inject constructor() {
    private val _state = MutableStateFlow(CoPilotRuntimeState())
    val state: StateFlow<CoPilotRuntimeState> = _state.asStateFlow()

    fun updateState(reducer: (CoPilotRuntimeState) -> CoPilotRuntimeState) {
        _state.update(reducer)
    }

    fun markStopped() {
        _state.value = CoPilotRuntimeState(isRunning = false, isSimulating = false)
    }
}
