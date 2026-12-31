package au.phev.copilot.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import au.phev.copilot.BuildConfig
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.core.updater.AppUpdateManager
import au.phev.copilot.core.updater.AppUpdateState
import au.phev.copilot.ui.theme.LocalAppLanguage
import au.phev.copilot.ui.theme.LocalStrings

@Composable
fun UpdatePromptHost(
    state: AppUpdateState,
    updater: AppUpdateManager
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                updater.refreshInstallPermissionOnResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val S = LocalStrings.current
    val lang = LocalAppLanguage.current

    when (state) {
        is AppUpdateState.Idle,
        is AppUpdateState.Checking,
        is AppUpdateState.UpToDate -> Unit

        is AppUpdateState.Available -> {
            val info = state.info
            val sizeMb = "%.1f".format(info.fileSizeBytes.coerceAtLeast(1L) / (1024f * 1024f))
            val changelog = pickChangelog(info.changelogZh, info.changelogEn, lang)

            AlertDialog(
                onDismissRequest = { if (!info.forceUpdate) updater.dismissDialog() },
                title = {
                    Text(
                        text = "${S.updateDialogTitle} v${info.latestVersionName}",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} → v${info.latestVersionName} · $sizeMb MB",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        if (changelog.isNotBlank()) {
                            Text(
                                text = changelog,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (info.forceUpdate) {
                            Text(
                                text = S.updateForceRequiredHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { updater.startDownload(info) }) {
                        Text(S.updateNowBtn)
                    }
                },
                dismissButton = {
                    if (!info.forceUpdate) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!state.isManual) {
                                TextButton(onClick = { updater.ignoreVersion(info.latestVersionCode) }) {
                                    Text(S.updateSkipVersionBtn)
                                }
                            }
                            TextButton(onClick = { updater.dismissDialog() }) {
                                Text(S.updateLaterBtn)
                            }
                        }
                    }
                }
            )
        }

        is AppUpdateState.Downloading -> {
            val pct = state.progressPercent.coerceIn(0, 100)
            AlertDialog(
                onDismissRequest = {},
                title = { Text(S.updateDownloadingTitle, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearProgressIndicator(
                            progress = { pct / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "${"%.1f".format(state.downloadedMb)} / ${"%.1f".format(state.totalMb)} MB ($pct%)",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    if (!state.info.forceUpdate) {
                        TextButton(onClick = { updater.dismissDialog() }) {
                            Text(S.cancelBtn)
                        }
                    }
                }
            )
        }

        is AppUpdateState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = { if (!state.info.forceUpdate) updater.dismissDialog() },
                title = { Text(S.updateReadyTitle, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        text = if (state.needsInstallPermission) S.updateGrantInstallPermHint else S.updateShaVerifiedHint,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    if (state.needsInstallPermission) {
                        Button(onClick = { updater.openUnknownSourcesSettings() }) {
                            Text(S.updateGrantInstallPermBtn)
                        }
                    } else {
                        Button(onClick = { updater.installApk(state.apkFile) }) {
                            Text(S.updateInstallNowBtn)
                        }
                    }
                },
                dismissButton = {
                    if (!state.info.forceUpdate) {
                        TextButton(onClick = { updater.dismissDialog() }) {
                            Text(S.updateLaterBtn)
                        }
                    }
                }
            )
        }

        is AppUpdateState.Error -> {
            AlertDialog(
                onDismissRequest = { updater.dismissDialog() },
                title = { Text(S.updateErrorTitle, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        text = if (lang.isZh) state.messageZh else state.messageEn,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    state.info?.let { info ->
                        Button(onClick = { updater.startDownload(info) }) {
                            Text(S.updateRetryBtn)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { updater.dismissDialog() }) {
                        Text(S.cancelBtn)
                    }
                }
            )
        }
    }
}

private fun pickChangelog(zh: String, en: String, lang: AppLanguage): String =
    if (lang.isZh) zh.ifBlank { en } else en.ifBlank { zh }
