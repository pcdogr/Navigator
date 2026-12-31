package au.phev.copilot.core.updater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import au.phev.copilot.BuildConfig
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.data.remote.AppUpdateInfoDto
import au.phev.copilot.data.remote.CoPilotApi
import au.phev.copilot.di.DynamicBaseUrlHolder
import au.phev.copilot.engine.service.CoPilotStateBus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class Available(val info: AppUpdateInfoDto, val isManual: Boolean) : AppUpdateState
    data class Downloading(
        val info: AppUpdateInfoDto,
        val progressPercent: Int,
        val downloadedMb: Float,
        val totalMb: Float
    ) : AppUpdateState
    data class ReadyToInstall(
        val info: AppUpdateInfoDto,
        val apkFile: File,
        val needsInstallPermission: Boolean
    ) : AppUpdateState
    data class UpToDate(val versionName: String, val versionCode: Int) : AppUpdateState
    data class Error(
        val info: AppUpdateInfoDto?,
        val messageZh: String,
        val messageEn: String
    ) : AppUpdateState
}

object ApkIntegrityVerifier {
    fun bytesToHexLower(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append("%02x".format(b))
        }
        return sb.toString()
    }

    fun isSha256Match(expectedHex: String?, actualHex: String): Boolean {
        if (expectedHex.isNullOrBlank()) return false
        return expectedHex.trim().equals(actualHex.trim(), ignoreCase = true)
    }

    fun shouldPromptAutoUpdate(
        currentVersionCode: Int,
        remoteVersionCode: Int,
        ignoredVersionCode: Int,
        forceUpdate: Boolean,
        isDrivingAtSpeed: Boolean
    ): Boolean {
        if (remoteVersionCode <= currentVersionCode) return false
        if (isDrivingAtSpeed) return false
        if (!forceUpdate && ignoredVersionCode >= remoteVersionCode) return false
        return true
    }
}

/**
 * 应用内自动升级管理器（基于 Cloudflare R2 + Worker 签名分发）：
 * 1. 行车安全防打断：后台守护巡航且车速 > 5 km/h 时严禁自动弹窗；
 * 2. 零外部存储权限：下载至私有 `cacheDir/updates/`，启动自动清理旧安装包；
 * 3. 流式 SHA-256 完整性强校验：防止半截损坏包或篡改包进入安装器；
 * 4. 原生覆盖安装：优先使用 Android `PackageInstaller.Session`（Android 12+ 支持免二次打扰自升级），自动回退 `FileProvider`。
 */
@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: CoPilotApi,
    private val settingsRepo: UserSettingsRepository,
    private val baseUrlHolder: DynamicBaseUrlHolder,
    private val stateBus: CoPilotStateBus
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val downloadHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private fun updatesDir(): File = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * 冷启动入口：先清理已升级完成的历史 APK 缓存，延迟 1.5s 后按 12 小时节流静默检查新版本。
     */
    fun onAppLaunchCheck() {
        scope.launch {
            cleanupStaleApks()
            delay(1_500L)
            val s = settingsRepo.currentSettings()
            val now = System.currentTimeMillis()
            if (now - s.lastUpdateCheckAtMs < AUTO_CHECK_INTERVAL_MS) {
                return@launch
            }
            checkForUpdate(manual = false)
        }
    }

    fun checkForUpdate(manual: Boolean) {
        if (_state.value is AppUpdateState.Downloading) return
        scope.launch {
            if (manual) {
                _state.value = AppUpdateState.Checking
            }
            val s = settingsRepo.currentSettings()
            baseUrlHolder.baseUrl = s.apiBaseUrl

            val rt = stateBus.state.value
            val isDriving = rt.isRunning && !rt.isSimulating && rt.currentSpeedKmh > 5
            if (!manual && isDriving) {
                return@launch
            }

            runCatching {
                val info = api.checkAppUpdate(
                    versionCode = BuildConfig.VERSION_CODE,
                    channel = "stable"
                )
                settingsRepo.setLastUpdateCheckAtMs(System.currentTimeMillis())

                val hasNewer = info.hasUpdate && info.latestVersionCode > BuildConfig.VERSION_CODE && !info.apkUrl.isNullOrBlank()
                if (!hasNewer) {
                    _state.value = if (manual) {
                        AppUpdateState.UpToDate(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                    } else {
                        AppUpdateState.Idle
                    }
                    return@launch
                }

                if (!manual && !ApkIntegrityVerifier.shouldPromptAutoUpdate(
                        currentVersionCode = BuildConfig.VERSION_CODE,
                        remoteVersionCode = info.latestVersionCode,
                        ignoredVersionCode = s.ignoredUpdateVersionCode,
                        forceUpdate = info.forceUpdate,
                        isDrivingAtSpeed = isDriving
                    )
                ) {
                    return@launch
                }

                // 若本地已缓存同版本且 SHA-256 校验一致的 APK，直接进入待安装态免重复下载
                val targetFile = File(updatesDir(), "au-phev-copilot-v${info.latestVersionCode}.apk")
                if (targetFile.exists() && verifyExistingFileSha256(targetFile, info.sha256)) {
                    _state.value = AppUpdateState.ReadyToInstall(
                        info = info,
                        apkFile = targetFile,
                        needsInstallPermission = !canRequestPackageInstalls()
                    )
                } else {
                    _state.value = AppUpdateState.Available(info = info, isManual = manual)
                }
            }.onFailure { err ->
                if (manual) {
                    _state.value = AppUpdateState.Error(
                        info = null,
                        messageZh = "检查更新失败：${err.message ?: "网络不可达"}",
                        messageEn = "Update check failed: ${err.message ?: "Network unreachable"}"
                    )
                }
            }
        }
    }

    fun startDownload(info: AppUpdateInfoDto) {
        val url = info.apkUrl ?: return
        if (downloadJob?.isActive == true) return

        downloadJob = scope.launch {
            val dir = updatesDir()
            val partFile = File(dir, "au-phev-copilot-v${info.latestVersionCode}.apk.part")
            val finalFile = File(dir, "au-phev-copilot-v${info.latestVersionCode}.apk")

            runCatching {
                if (partFile.exists()) partFile.delete()
                val totalExpected = info.fileSizeBytes.coerceAtLeast(1L)
                _state.value = AppUpdateState.Downloading(
                    info = info,
                    progressPercent = 0,
                    downloadedMb = 0f,
                    totalMb = totalExpected / (1024f * 1024f)
                )

                val req = Request.Builder().url(url).get().build()
                downloadHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty APK response body")
                    val contentLen = body.contentLength().takeIf { it > 0 } ?: totalExpected
                    val totalMb = contentLen / (1024f * 1024f)

                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastEmitMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (isActive) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L) {
                                    lastEmitMs = now
                                    val pct = ((downloaded * 100L) / contentLen).toInt().coerceIn(0, 99)
                                    _state.value = AppUpdateState.Downloading(
                                        info = info,
                                        progressPercent = pct,
                                        downloadedMb = downloaded / (1024f * 1024f),
                                        totalMb = totalMb
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSha256 = ApkIntegrityVerifier.bytesToHexLower(digest.digest())
                    if (!ApkIntegrityVerifier.isSha256Match(info.sha256, actualSha256)) {
                        partFile.delete()
                        throw SecurityException("APK SHA-256 integrity mismatch")
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }

                    val needsPerm = !canRequestPackageInstalls()
                    _state.value = AppUpdateState.ReadyToInstall(
                        info = info,
                        apkFile = finalFile,
                        needsInstallPermission = needsPerm
                    )
                    if (!needsPerm) {
                        installApk(finalFile)
                    }
                }
            }.onFailure { err ->
                partFile.delete()
                if (err !is CancellationException) {
                    _state.value = AppUpdateState.Error(
                        info = info,
                        messageZh = "安装包下载或校验失败：${err.message ?: "请重试"}",
                        messageEn = "APK download or SHA-256 check failed: ${err.message ?: "Please retry"}"
                    )
                }
            }
        }
    }

    fun canRequestPackageInstalls(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }
    }

    /**
     * 用户从系统“允许安装未知应用”设置页返回前台时自动刷新权限状态；若已授权则可直接触发安装。
     */
    fun refreshInstallPermissionOnResume() {
        val current = _state.value
        if (current is AppUpdateState.ReadyToInstall) {
            val needsPerm = !canRequestPackageInstalls()
            if (current.needsInstallPermission && !needsPerm) {
                _state.value = current.copy(needsInstallPermission = false)
                installApk(current.apkFile)
            }
        }
    }

    fun installApk(apkFile: File) {
        if (!apkFile.exists()) return
        if (!canRequestPackageInstalls()) {
            openUnknownSourcesSettings()
            return
        }

        // 优先走 PackageInstaller.Session（Android 12+ 自更新支持 USER_ACTION_NOT_REQUIRED）
        val sessionSucceeded = runCatching {
            val packageInstaller = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = packageInstaller.createSession(params)
            packageInstaller.openSession(sessionId).use { session ->
                apkFile.inputStream().use { input ->
                    session.openWrite("au_phev_copilot_update", 0, apkFile.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                val callbackIntent = Intent(context, UpdateInstallReceiver::class.java).apply {
                    setPackage(context.packageName)
                }
                val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(context, sessionId, callbackIntent, pendingFlags)
                session.commit(pending.intentSender)
            }
            true
        }.getOrDefault(false)

        if (!sessionSucceeded) {
            // 兼容兜底：标准 FileProvider ACTION_VIEW 唤起系统安装器
            runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(viewIntent)
            }
        }
    }

    fun dismissDialog() {
        val current = _state.value
        if (current is AppUpdateState.Available && current.info.forceUpdate) return
        if (current is AppUpdateState.Downloading) {
            downloadJob?.cancel()
            downloadJob = null
        }
        _state.value = AppUpdateState.Idle
    }

    fun ignoreVersion(versionCode: Int) {
        scope.launch {
            settingsRepo.setIgnoredUpdateVersionCode(versionCode)
            _state.value = AppUpdateState.Idle
        }
    }

    private fun verifyExistingFileSha256(file: File, expectedSha256: String?): Boolean =
        runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    digest.update(buf, 0, r)
                }
            }
            ApkIntegrityVerifier.isSha256Match(
                expectedSha256,
                ApkIntegrityVerifier.bytesToHexLower(digest.digest())
            )
        }.getOrDefault(false)

    private fun cleanupStaleApks() {
        runCatching {
            val currentCode = BuildConfig.VERSION_CODE
            updatesDir().listFiles()?.forEach { f ->
                if (f.name.endsWith(".part")) {
                    f.delete()
                } else if (f.name.startsWith("au-phev-copilot-v") && f.name.endsWith(".apk")) {
                    val ver = f.name
                        .removePrefix("au-phev-copilot-v")
                        .removeSuffix(".apk")
                        .toIntOrNull()
                    if (ver == null || ver <= currentCode) {
                        f.delete()
                    }
                }
            }
        }
    }

    companion object {
        // 缩短冷启动静默检测间隔至 15 分钟，确保推送新版后用户打开 App 即可自动收到升级提示
        private const val AUTO_CHECK_INTERVAL_MS = 15L * 60L * 1000L
    }
}
