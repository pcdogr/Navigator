package au.phev.copilot

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.phev.copilot.core.updater.AppUpdateManager
import au.phev.copilot.data.preferences.UserSettings
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.ui.components.UpdatePromptHost
import au.phev.copilot.ui.copilot.CoPilotScreen
import au.phev.copilot.ui.planner.PlannerScreen
import au.phev.copilot.ui.profile.ProfileScreen
import au.phev.copilot.ui.settings.SettingsScreen
import au.phev.copilot.ui.theme.CoPilotTheme
import au.phev.copilot.ui.theme.LocalStrings
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

private enum class MainTab(val icon: ImageVector) {
    PLANNER(Icons.Default.Map),
    COPILOT(Icons.Default.Shield),
    PROFILES(Icons.Default.DirectionsCar),
    SETTINGS(Icons.Default.Settings)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settingsRepository: UserSettingsRepository
    @Inject lateinit var appUpdateManager: AppUpdateManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appUpdateManager.onAppLaunchCheck()
        setContent {
            val settings by settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = UserSettings())
            val updateState by appUpdateManager.state
                .collectAsStateWithLifecycle()

            CoPilotTheme(language = settings.language) {
                RequestRuntimePermissionsOnce()
                MainScaffold()
                UpdatePromptHost(state = updateState, updater = appUpdateManager)
            }
        }
    }
}

@Composable
private fun RequestRuntimePermissionsOnce() {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = {}
    )
    LaunchedEffect(Unit) {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        launcher.launch(perms.toTypedArray())
    }
}

@Composable
private fun MainScaffold() {
    val S = LocalStrings.current
    var currentTab by remember { mutableStateOf(MainTab.PLANNER) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == MainTab.PLANNER,
                    onClick = { currentTab = MainTab.PLANNER },
                    icon = { Icon(MainTab.PLANNER.icon, contentDescription = S.navPlanner) },
                    label = { Text(S.navPlanner) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.COPILOT,
                    onClick = { currentTab = MainTab.COPILOT },
                    icon = { Icon(MainTab.COPILOT.icon, contentDescription = S.navCoPilot) },
                    label = { Text(S.navCoPilot) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.PROFILES,
                    onClick = { currentTab = MainTab.PROFILES },
                    icon = { Icon(MainTab.PROFILES.icon, contentDescription = S.navProfiles) },
                    label = { Text(S.navProfiles) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.SETTINGS,
                    onClick = { currentTab = MainTab.SETTINGS },
                    icon = { Icon(MainTab.SETTINGS.icon, contentDescription = S.navSettings) },
                    label = { Text(S.navSettings) }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                MainTab.PLANNER -> PlannerScreen()
                MainTab.COPILOT -> CoPilotScreen()
                MainTab.PROFILES -> ProfileScreen()
                MainTab.SETTINGS -> SettingsScreen()
            }
        }
    }
}
