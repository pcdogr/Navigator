package au.phev.copilot.engine.service

import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.engine.alert.ActiveP2pStatus
import au.phev.copilot.engine.alert.AlertPointType
import au.phev.copilot.engine.simulation.VirtualSimScenario
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class CoPilotRuntimeState(
    val isRunning: Boolean = false,
    val isSimulating: Boolean = false,
    val activeScenario: VirtualSimScenario = VirtualSimScenario.NSW_TO_QLD_M1,
    val currentStateCode: String = "NSW",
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
 * 前后台状态总线：连接 `PlannerViewModel`（共享当前规划路线折线以增强弯道走廊预警）、
 * `CoPilotForegroundService`、Compose UI 与 `FloatingHudManager`。
 */
@Singleton
class CoPilotStateBus @Inject constructor() {
    private val _state = MutableStateFlow(CoPilotRuntimeState())
    val state: StateFlow<CoPilotRuntimeState> = _state.asStateFlow()

    @Volatile
    var activeRoutePolyline: List<GeoPoint> = emptyList()

    fun updateState(reducer: (CoPilotRuntimeState) -> CoPilotRuntimeState) {
        _state.update(reducer)
    }

    fun markStopped() {
        _state.update {
            CoPilotRuntimeState(
                isRunning = false,
                isSimulating = false,
                activeScenario = it.activeScenario
            )
        }
    }
}
