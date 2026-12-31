package au.phev.copilot.engine.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import au.phev.copilot.CoPilotApp
import au.phev.copilot.MainActivity
import au.phev.copilot.core.calendar.NswRuleCalendar
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.geo.SpatialCorridorMatcher
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.core.i18n.BilingualStrings
import au.phev.copilot.data.local.dao.AlertPointDao
import au.phev.copilot.data.preferences.UserSettings
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.data.remote.CoPilotApi
import au.phev.copilot.data.repository.SyncRepository
import au.phev.copilot.engine.alert.AlertPointType
import au.phev.copilot.engine.alert.AlertStateMachine
import au.phev.copilot.engine.alert.RoadAlertPoint
import au.phev.copilot.engine.alert.VehicleTelemetry
import au.phev.copilot.engine.audio.AlertAudioController
import au.phev.copilot.engine.overlay.FloatingHudManager
import au.phev.copilot.engine.simulation.MockRouteSimulator
import au.phev.copilot.engine.simulation.VirtualSimScenario
import com.google.android.gms.location.*
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 后台常驻副驾守护服务：
 * - 支持真实 1Hz 高精度 GPS 巡航与内置 NSW M1 模拟路线回放双模式
 * - 实时监听双语设置、蓝牙延迟、超速容差、静音与悬浮条开关
 * - 查询本地 Room 空间网格周边 P0 点位并驱动 AlertStateMachine + AlertAudioController + FloatingHudManager
 */
@AndroidEntryPoint
class CoPilotForegroundService : Service() {

    @Inject lateinit var alertPointDao: AlertPointDao
    @Inject lateinit var coPilotApi: CoPilotApi
    @Inject lateinit var audioController: AlertAudioController
    @Inject lateinit var settingsRepo: UserSettingsRepository
    @Inject lateinit var syncRepo: SyncRepository
    @Inject lateinit var stateBus: CoPilotStateBus

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandlerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var hudManager: FloatingHudManager
    private val stateMachine = AlertStateMachine()

    private var simulationJob: Job? = null
    private var hazardRefreshJob: Job? = null
    private var gpsActive = false
    @Volatile private var latestSettings = UserSettings()
    @Volatile private var cachedCorridorHazards: List<RoadAlertPoint> = emptyList()
    @Volatile private var simulatedExtraPoints: List<RoadAlertPoint> = emptyList()
    @Volatile private var lastHazardFetchAtMs: Long = 0L
    @Volatile private var previousGpsLocation: Location? = null
    @Volatile private var lastReliableBearingDeg: Double = 0.0

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            val curGeo = GeoPoint(loc.latitude, loc.longitude)
            val prev = previousGpsLocation
            val prevGeo = prev?.let { GeoPoint(it.latitude, it.longitude) }
            val movedMeters = if (prevGeo != null) SpatialCorridorMatcher.haversineMeters(prevGeo, curGeo) else 0.0
            val dtSec = if (prev != null) ((loc.time - prev.time) / 1000.0) else 0.0

            val speedKmh = when {
                loc.hasSpeed() -> (loc.speed * 3.6).toDouble().coerceAtLeast(0.0)
                dtSec in 0.4..6.0 && movedMeters in 1.0..250.0 -> (movedMeters / dtSec) * 3.6
                else -> 0.0
            }

            // 修复部分手机/车架不返回 loc.hasBearing() 导致 bearing 恒为 0°(正北) 引发东/南/西向漏报的缺陷
            val bearingDeg = when {
                loc.hasBearing() && speedKmh >= 4.0 -> {
                    val b = loc.bearing.toDouble()
                    lastReliableBearingDeg = b
                    b
                }
                prevGeo != null && movedMeters >= 3.5 -> {
                    val b = SpatialCorridorMatcher.bearingDegrees(prevGeo, curGeo)
                    lastReliableBearingDeg = b
                    b
                }
                else -> lastReliableBearingDeg
            }

            if (prev == null || movedMeters >= 2.0 || dtSec >= 2.0) {
                previousGpsLocation = loc
            }

            val telemetry = VehicleTelemetry(
                pos = curGeo,
                speedKmh = speedKmh,
                bearingDeg = bearingDeg,
                timestampMs = System.currentTimeMillis()
            )
            serviceScope.launch {
                processTelemetryTick(telemetry, isSimulation = false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        audioController.init()
        hudManager = FloatingHudManager(
            context = this,
            onToggleMute = {
                serviceScope.launch {
                    settingsRepo.setVoiceMuted(!latestSettings.voiceMuted)
                }
            },
            onCloseRequested = {
                mainHandlerScope.launch { hudManager.hide() }
            }
        )

        serviceScope.launch(Dispatchers.IO) {
            syncRepo.syncStaticBundle(forceFull = false)
        }

        serviceScope.launch {
            settingsRepo.settingsFlow.collectLatest { s ->
                latestSettings = s
                stateMachine.language = s.language
                stateMachine.normalToleranceKmh = s.normalToleranceKmh
                stateMachine.doubleDemeritToleranceKmh = s.doubleDemeritToleranceKmh
                stateMachine.calendar = settingsRepo.parseCalendarOrDefault(s.calendarJson)

                audioController.language = s.language
                audioController.cueToSpeechDelayMs = s.cueToSpeechDelayMs
                audioController.isMuted = s.voiceMuted

                mainHandlerScope.launch {
                    if (stateBus.state.value.isRunning && s.floatingHudEnabled && hudManager.canDraw()) {
                        hudManager.show(s.language, s.voiceMuted)
                    } else if (!s.floatingHudEnabled) {
                        hudManager.hide()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllAndSelf()
                return START_NOT_STICKY
            }
            ACTION_START_SIMULATION -> {
                val scenName = intent.getStringExtra(EXTRA_SIM_SCENARIO)
                val scenario = runCatching {
                    if (scenName != null) VirtualSimScenario.valueOf(scenName) else null
                }.getOrNull() ?: VirtualSimScenario.NSW_TO_QLD_M1
                startInForeground(isSim = true)
                startSimulationLoop(scenario)
            }
            else -> {
                startInForeground(isSim = false)
                startRealGpsUpdates()
            }
        }
        return START_STICKY
    }

    private fun startInForeground(isSim: Boolean) {
        val lang = latestSettings.language
        startForeground(NOTIFICATION_ID, buildNotification(lang, isSim))
        val now = ZonedDateTime.now(NswRuleCalendar.SYDNEY_ZONE)
        val cal = stateMachine.calendar
        stateBus.updateState {
            it.copy(
                isRunning = true,
                isSimulating = isSim,
                isDoubleDemeritDay = cal.isDoubleDemeritActive(now),
                doubleDemeritName = cal.activeDoubleDemeritName(now),
                isSchoolZoneActive = cal.isSchoolZoneActive(now)
            )
        }
        if (latestSettings.floatingHudEnabled && hudManager.canDraw()) {
            mainHandlerScope.launch {
                hudManager.show(latestSettings.language, latestSettings.voiceMuted)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRealGpsUpdates() {
        simulationJob?.cancel()
        simulationJob = null
        stateMachine.reset()

        val hasFine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            return
        }
        if (!gpsActive) {
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
                .setMinUpdateIntervalMillis(800L)
                .build()
            fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
            gpsActive = true
        }
    }

    private fun startSimulationLoop(scenario: VirtualSimScenario) {
        if (gpsActive) {
            fusedClient.removeLocationUpdates(locationCallback)
            gpsActive = false
        }
        simulationJob?.cancel()
        stateMachine.reset()

        val bundle = MockRouteSimulator.scenarioBundle(scenario)
        val previousUserRoute = stateBus.activeRoutePolyline
        stateBus.activeRoutePolyline = bundle.routePolyline
        simulatedExtraPoints = bundle.guaranteedPoints
        stateBus.updateState { it.copy(activeScenario = scenario) }

        simulationJob = serviceScope.launch {
            syncRepo.ensureLocalSeedData()
            try {
                MockRouteSimulator.simulationFlow(scenario, 1_000L).collect { telemetry ->
                    processTelemetryTick(telemetry, isSimulation = true)
                }
            } finally {
                simulatedExtraPoints = emptyList()
                stateBus.activeRoutePolyline = previousUserRoute
                stateBus.updateState { it.copy(isSimulating = false, currentSpeedKmh = 0) }
            }
        }
    }

    private suspend fun processTelemetryTick(telemetry: VehicleTelemetry, isSimulation: Boolean) {
        if (!isSimulation) {
            maybeRefreshCorridorHazardsAsync(telemetry.pos)
        }

        val keys = SpatialCorridorMatcher.surroundingGridKeys(telemetry.pos.lat, telemetry.pos.lng)
        val roomP0 = alertPointDao.findByGridKeys(keys).map { e ->
            RoadAlertPoint(
                id = e.id,
                type = runCatching { AlertPointType.valueOf(e.type) }
                    .getOrDefault(AlertPointType.FIXED_SPEED),
                pos = GeoPoint(e.lat, e.lng),
                speedLimitKmh = e.speedLimitKmh,
                headingDeg = e.headingDeg?.toDouble(),
                roadName = e.roadName,
                state = e.state
            )
        }
        val mergedP0 = if (isSimulation && simulatedExtraPoints.isNotEmpty()) {
            val map = LinkedHashMap<String, RoadAlertPoint>()
            roomP0.forEach { map[it.id] = it }
            simulatedExtraPoints.forEach { map.putIfAbsent(it.id, it) }
            map.values.toList()
        } else {
            roomP0
        }
        val nearby = if (cachedCorridorHazards.isEmpty()) mergedP0 else mergedP0 + cachedCorridorHazards
        val now = ZonedDateTime.now(NswRuleCalendar.SYDNEY_ZONE)
        val triggered = stateMachine.onLocationTick(
            telemetry = telemetry,
            nearbyPoints = nearby,
            now = now,
            activeRoutePolyline = stateBus.activeRoutePolyline
        )
        triggered.forEach { audioController.enqueue(it) }

        val ahead = stateMachine.latestAheadSummary
        val p2p = stateMachine.latestP2pStatus
        val speedInt = telemetry.speedKmh.roundToInt()
        val effectiveLimit = p2p?.speedLimitKmh ?: ahead?.point?.speedLimitKmh
        val isOverspeed = (p2p?.isOverspeed == true) || (ahead?.isOverspeed == true)
        val lastText = triggered.firstOrNull()?.spokenText

        val cal = stateMachine.calendar
        val stateCode = inferStateFromPosition(telemetry.pos)
        val effectiveDoubleDemerit =
            AlertStateMachine.stateUsesDoubleDemerits(stateCode) && cal.isDoubleDemeritActive(now)
        stateBus.updateState { prev ->
            prev.copy(
                isRunning = true,
                isSimulating = isSimulation,
                currentStateCode = stateCode,
                currentSpeedKmh = speedInt,
                activeSpeedLimitKmh = effectiveLimit,
                nextAlertType = ahead?.point?.type,
                nextAlertRoadName = ahead?.point?.roadName,
                nextAlertDistanceM = ahead?.distanceMeters,
                isOverspeed = isOverspeed,
                isDoubleDemeritDay = effectiveDoubleDemerit,
                doubleDemeritName = if (effectiveDoubleDemerit) cal.activeDoubleDemeritName(now) else null,
                isSchoolZoneActive = if (stateCode == "SA") true else cal.isSchoolZoneActive(now),
                p2pStatus = p2p,
                lastSpokenAlert = lastText ?: prev.lastSpokenAlert
            )
        }

        mainHandlerScope.launch {
            hudManager.update(
                speedKmh = speedInt,
                speedLimitKmh = effectiveLimit,
                nextAlertDistM = ahead?.distanceMeters,
                p2pAvgKmh = p2p?.averageSpeedKmh?.roundToInt(),
                isOverspeed = isOverspeed,
                language = latestSettings.language,
                muted = latestSettings.voiceMuted
            )
        }
    }

    /**
     * 低频（每 90 秒）静默拉取车辆周边 ~13km 的 TfNSW 实时突发事件（P1_HAZARD）。
     * 无网/隧道失败时完全静默忽略，绝不影响本地 Room P0 离线预警（不变量 #5）。
     */
    private fun maybeRefreshCorridorHazardsAsync(pos: GeoPoint) {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastHazardFetchAtMs < 90_000L || hazardRefreshJob?.isActive == true) return
        lastHazardFetchAtMs = nowMs
        hazardRefreshJob = serviceScope.launch(Dispatchers.IO) {
            runCatching {
                val delta = 0.12
                val res = coPilotApi.getCorridorHazards(
                    minLat = pos.lat - delta,
                    maxLat = pos.lat + delta,
                    minLng = pos.lng - delta,
                    maxLng = pos.lng + delta
                )
                cachedCorridorHazards = res.hazards.map { hz ->
                    RoadAlertPoint(
                        id = "hz_${hz.id}",
                        type = AlertPointType.HAZARD,
                        pos = GeoPoint(hz.lat, hz.lng),
                        speedLimitKmh = null,
                        headingDeg = null,
                        roadName = hz.headline
                    )
                }
            }
        }
    }

    private fun buildNotification(lang: AppLanguage, isSim: Boolean): Notification {
        val strings = BilingualStrings(lang)
        val launchIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CoPilotApp.CHANNEL_COPILOT_SERVICE)
            .setContentTitle(strings.notifGuardTitle)
            .setContentText(if (isSim) strings.notifGuardBodySim else strings.notifGuardBodyGps)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun stopAllAndSelf() {
        simulationJob?.cancel()
        simulationJob = null
        if (gpsActive) {
            fusedClient.removeLocationUpdates(locationCallback)
            gpsActive = false
        }
        audioController.stopCurrentAndClear()
        mainHandlerScope.launch { hudManager.hide() }
        stateBus.markStopped()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        simulationJob?.cancel()
        if (gpsActive) {
            fusedClient.removeLocationUpdates(locationCallback)
        }
        mainHandlerScope.launch { hudManager.hide() }
        stateBus.markStopped()
        serviceScope.cancel()
        mainHandlerScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun inferStateFromPosition(pos: GeoPoint): String {
        if (pos.lng < 129.0) return "WA"
        if (pos.lat < -39.5) return "TAS"
        if (pos.lng in 129.0..141.0) return if (pos.lat > -26.0) "NT" else "SA"
        if (pos.lat in -35.92..-35.12 && pos.lng in 148.76..149.4) return "ACT"
        if (pos.lng >= 138.0) {
            val qldLat = when {
                pos.lng >= 153.35 -> -28.168
                pos.lng >= 152.3 -> -28.35
                pos.lng >= 149.0 -> -28.9
                else -> -29.0
            }
            if (pos.lat > qldLat) return "QLD"
        }
        if (pos.lng in 141.0..150.0 && pos.lat < -36.0) return "VIC"
        return "NSW"
    }

    companion object {
        private const val NOTIFICATION_ID = 20261
        const val ACTION_START_GPS = "au.phev.copilot.action.START_GPS"
        const val ACTION_START_SIMULATION = "au.phev.copilot.action.START_SIMULATION"
        const val ACTION_STOP = "au.phev.copilot.action.STOP"
        const val EXTRA_SIM_SCENARIO = "extra_sim_scenario"

        fun startGpsGuard(context: Context) {
            val intent = Intent(context, CoPilotForegroundService::class.java).apply {
                action = ACTION_START_GPS
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startSimulation(
            context: Context,
            scenario: VirtualSimScenario = VirtualSimScenario.NSW_TO_QLD_M1
        ) {
            val intent = Intent(context, CoPilotForegroundService::class.java).apply {
                action = ACTION_START_SIMULATION
                putExtra(EXTRA_SIM_SCENARIO, scenario.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopGuard(context: Context) {
            val intent = Intent(context, CoPilotForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
