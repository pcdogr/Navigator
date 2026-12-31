package au.phev.copilot.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import au.phev.copilot.BuildConfig
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.core.updater.AppUpdateManager
import au.phev.copilot.core.updater.AppUpdateState
import au.phev.copilot.data.preferences.UserSettings
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.data.repository.SyncRepository
import au.phev.copilot.di.DynamicBaseUrlHolder
import au.phev.copilot.engine.audio.AlertAudioController
import au.phev.copilot.ui.theme.LocalStrings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepo: UserSettingsRepository,
    private val syncRepo: SyncRepository,
    private val audioController: AlertAudioController,
    private val baseUrlHolder: DynamicBaseUrlHolder,
    private val appUpdateManager: AppUpdateManager
) : ViewModel() {

    val settings: StateFlow<UserSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())

    val updateState: StateFlow<AppUpdateState> = appUpdateManager.state

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()

    fun checkAppUpdateManually() {
        appUpdateManager.checkForUpdate(manual = true)
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch {
            settingsRepo.setLanguage(lang)
            audioController.language = lang
        }
    }

    fun setBtDelay(ms: Long) {
        viewModelScope.launch {
            settingsRepo.setBluetoothWakeDelayMs(ms)
            audioController.cueToSpeechDelayMs = ms
        }
    }

    fun setTolerance(kmh: Double) {
        viewModelScope.launch {
            settingsRepo.setNormalToleranceKmh(kmh)
        }
    }

    fun setFloatingHud(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setFloatingHudEnabled(enabled)
        }
    }

    fun testP0Audio() {
        val s = settings.value
        audioController.cueToSpeechDelayMs = s.cueToSpeechDelayMs
        audioController.playTestAlert(s.language)
    }

    fun updateUrlAndSync(url: String) {
        viewModelScope.launch {
            val normalized = UserSettingsRepository.normalizeApiBaseUrl(url)
            settingsRepo.setApiBaseUrl(normalized)
            baseUrlHolder.baseUrl = normalized
            val outcome = syncRepo.syncStaticBundle(forceFull = true)
            _syncMessage.value = outcome.message
        }
    }
}

/**
 * 设置页（涵盖中英双语切换、M4.1 蓝牙防吞字延迟与超速容差、M4.2 电池优化白名单引导、悬浮窗权限与离线包同步）。
 */
@SuppressLint("BatteryLife")
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val syncMsg by viewModel.syncMessage.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val S = LocalStrings.current
    val context = LocalContext.current

    var apiUrlDraft by remember(s.apiBaseUrl) { mutableStateOf(s.apiBaseUrl) }
    var btSlider by remember(s.cueToSpeechDelayMs) { mutableFloatStateOf(s.cueToSpeechDelayMs.toFloat()) }
    var tolSlider by remember(s.normalToleranceKmh) { mutableFloatStateOf(s.normalToleranceKmh.toFloat()) }

    val isIgnoringBattery = remember { checkIgnoringBatteryOptimizations(context) }
    val canDrawOverlay = remember {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. 中英双语切换（界面 + TTS 语音同步热切换）
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(S.languageSectionTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterChip(
                        selected = s.language == AppLanguage.ZH,
                        onClick = { viewModel.setLanguage(AppLanguage.ZH) },
                        label = { Text("简体中文 (普通话 TTS)") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = s.language == AppLanguage.EN,
                        onClick = { viewModel.setLanguage(AppLanguage.EN) },
                        label = { Text("English (AU TTS)") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 2. Milestone 4.1: 蓝牙防吞字唤醒间隔 + 超速报警容差 + 一键试听
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(S.audioTuningTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S.btDelayLabel, style = MaterialTheme.typography.bodySmall)
                    Text("${btSlider.toInt()} ms", fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = btSlider,
                    onValueChange = { btSlider = it },
                    onValueChangeFinished = { viewModel.setBtDelay(btSlider.toLong()) },
                    valueRange = 150f..900f
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(S.toleranceLabel, style = MaterialTheme.typography.bodySmall)
                    Text("+${"%.1f".format(tolSlider)} km/h", fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = tolSlider,
                    onValueChange = { tolSlider = it },
                    onValueChangeFinished = { viewModel.setTolerance(tolSlider.toDouble()) },
                    valueRange = 0f..10f,
                    steps = 19
                )

                Button(
                    onClick = { viewModel.testP0Audio() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(S.testP0AudioBtn)
                }
            }
        }

        // 3. 顶部极简悬浮条 HUD 与电池白名单 (Milestone 3.3 & 4.2)
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(S.batterySectionTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(S.floatingHudToggleLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = s.floatingHudEnabled,
                        onCheckedChange = { viewModel.setFloatingHud(it) }
                    )
                }

                if (!canDrawOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(S.grantOverlayBtn)
                    }
                }

                if (isIgnoringBattery) {
                    Text(
                        text = "✓ ${S.batteryWhitelistedOk}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF2E7D32),
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    FilledTonalButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(S.batteryWhitelistActionBtn)
                    }
                }
            }
        }

        // 4. 云端离线包同步与 Worker 地址配置
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(S.syncSectionTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = apiUrlDraft,
                    onValueChange = { apiUrlDraft = it },
                    label = { Text(S.apiBaseUrlLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Bundle Version: ${s.staticBundleVersion ?: "local-seed"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = { viewModel.updateUrlAndSync(apiUrlDraft) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(S.syncNowBtn)
                }
                if (!syncMsg.isNullOrBlank()) {
                    Text(
                        text = syncMsg.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 5. 应用内自动升级 (Cloudflare R2 + SHA-256 完整性校验)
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
                        text = S.updateSectionTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Button(
                    onClick = { viewModel.checkAppUpdateManually() },
                    enabled = updateState !is AppUpdateState.Checking && updateState !is AppUpdateState.Downloading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (updateState is AppUpdateState.Checking) S.updateCheckingMsg
                        else S.checkUpdateBtn
                    )
                }

                when (val st = updateState) {
                    is AppUpdateState.UpToDate -> {
                        Text(
                            text = "✓ ${S.updateUpToDateMsg(st.versionName, st.versionCode)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF2E7D32),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

private fun checkIgnoringBatteryOptimizations(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}
