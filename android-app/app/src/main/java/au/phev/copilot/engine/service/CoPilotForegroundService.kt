package au.phev.copilot.engine.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import au.phev.copilot.data.repository.SyncRepository
import au.phev.copilot.engine.alert.AlertPointType
import au.phev.copilot.engine.alert.AlertStateMachine
import au.phev.copilot.engine.alert.RoadAlertPoint
import au.phev.copilot.engine.alert.VehicleTelemetry
import au.phev.copilot.engine.audio.AlertAudioController
import au.phev.copilot.engine.overlay.FloatingHudManager
import au.phev.copilot.engine.simulation.MockRouteSimulator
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
    private var gpsActive = false
    @Volatile private var latestSettings = UserSettings()

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            val speedKmh = (loc.speed * 3.6).toDouble().coerceAtLeast(0.0)
            val telemetry = VehicleTelemetry(
                pos = GeoPoint(loc.latitude, loc.longitude),
                speedKmh = speedKmh,
                bearingDeg = loc.bearing.toDouble(),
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

        serviceScope.launch {
            syncRepo.ensureLocalSeedData()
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
                startInForeground(isSim = true)
                startSimulationLoop()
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

    private fun startSimulationLoop() {
        if (gpsActive) {
            fusedClient.removeLocationUpdates(locationCallback)
            gpsActive = false
        }
        simulationJob?.cancel()
        stateMachine.reset()

        simulationJob = serviceScope.launch {
            syncRepo.ensureLocalSeedData()
            MockRouteSimulator.berowraNorthboundFlow(1_000L).collect { telemetry ->
                processTelemetryTick(telemetry, isSimulation = true)
            }
            // 回放自然结束后保持在已就绪状态或切换为空闲
            stateBus.updateState { it.copy(isSimulating = false, currentSpeedKmh = 0) }
        }
    }

    private suspend fun processTelemetryTick(telemetry: VehicleTelemetry, isSimulation: Boolean) {
        val keys = SpatialCorridorMatcher.surroundingGridKeys(telemetry.pos.lat, telemetry.pos.lng)
        val nearby = alertPointDao.findByGridKeys(keys).map { e ->
            RoadAlertPoint(
                id = e.id,
                type = runCatching { AlertPointType.valueOf(e.type) }
                    .getOrDefault(AlertPointType.FIXED_SPEED),
                pos = GeoPoint(e.lat, e.lng),
                speedLimitKmh = e.speedLimitKmh,
                headingDeg = e.headingDeg?.toDouble(),
                roadName = e.roadName
            )
        }
        val now = ZonedDateTime.now(NswRuleCalendar.SYDNEY_ZONE)
        val triggered = stateMachine.onLocationTick(telemetry, nearby, now)
        triggered.forEach { audioController.enqueue(it) }

        val ahead = stateMachine.latestAheadSummary
        val p2p = stateMachine.latestP2pStatus
        val speedInt = telemetry.speedKmh.roundToInt()
        val effectiveLimit = p2p?.speedLimitKmh ?: ahead?.point?.speedLimitKmh
        val isOverspeed = (p2p?.isOverspeed == true) || (ahead?.isOverspeed == true)
        val lastText = triggered.firstOrNull()?.spokenText

        val cal = stateMachine.calendar
        stateBus.updateState { prev ->
            prev.copy(
                isRunning = true,
                isSimulating = isSimulation,
                currentSpeedKmh = speedInt,
                activeSpeedLimitKmh = effectiveLimit,
                nextAlertType = ahead?.point?.type,
                nextAlertRoadName = ahead?.point?.roadName,
                nextAlertDistanceM = ahead?.distanceMeters,
                isOverspeed = isOverspeed,
                isDoubleDemeritDay = cal.isDoubleDemeritActive(now),
                doubleDemeritName = cal.activeDoubleDemeritName(now),
                isSchoolZoneActive = cal.isSchoolZoneActive(now),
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

    companion object {
        private const val NOTIFICATION_ID = 20261
        const val ACTION_START_GPS = "au.phev.copilot.action.START_GPS"
        const val ACTION_START_SIMULATION = "au.phev.copilot.action.START_SIMULATION"
        const val ACTION_STOP = "au.phev.copilot.action.STOP"

        fun startGpsGuard(context: Context) {
            val intent = Intent(context, CoPilotForegroundService::class.java).apply {
                action = ACTION_START_GPS
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startSimulation(context: Context) {
            val intent = Intent(context, CoPilotForegroundService::class.java).apply {
                action = ACTION_START_SIMULATION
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
