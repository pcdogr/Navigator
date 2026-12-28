package au.phev.copilot.ui.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.data.repository.PlannedTripResult
import au.phev.copilot.data.repository.PlannerRepository
import au.phev.copilot.data.repository.SyncRepository
import au.phev.copilot.data.repository.toDomain
import au.phev.copilot.domain.model.RoutePreferencePreset
import au.phev.copilot.domain.model.VehicleProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CorridorPresetOption(
    val id: String,
    val titleZh: String,
    val titleEn: String,
    val origin: GeoPoint,
    val destination: GeoPoint
) {
    fun label(lang: AppLanguage): String = if (lang.isZh) titleZh else titleEn
}

data class PlannerUiState(
    val profiles: List<VehicleProfile> = emptyList(),
    val activeProfile: VehicleProfile = VehicleProfile(id = "default", name = "PHEV SUV"),
    val originText: String = "-33.7275, 151.2130",
    val destinationText: String = "-32.7850, 151.3120",
    val selectedCorridorId: String = "belrose_hunter",
    val litresToAdd: Float = 42f,
    val kwhNeeded: Float = 12.5f,
    val plannedBreakMin: Float = 25f,
    val preset: RoutePreferencePreset = RoutePreferencePreset.BALANCED,
    val showMapLibre: Boolean = false,
    val isLoading: Boolean = false,
    val tripResult: PlannedTripResult? = null,
    val language: AppLanguage = AppLanguage.ZH
) {
    fun parsedOrigin(): GeoPoint = parseLatLng(originText) ?: GeoPoint(-33.7275, 151.2130)
    fun parsedDestination(): GeoPoint = parseLatLng(destinationText) ?: GeoPoint(-32.7850, 151.3120)

    companion object {
        fun parseLatLng(raw: String): GeoPoint? {
            val parts = raw.split(",").map { it.trim() }
            if (parts.size != 2) return null
            val lat = parts[0].toDoubleOrNull() ?: return null
            val lng = parts[1].toDoubleOrNull() ?: return null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
            return GeoPoint(lat, lng)
        }
    }
}

@HiltViewModel
class PlannerViewModel @Inject constructor(
    private val vehicleDao: VehicleDao,
    private val syncRepo: SyncRepository,
    private val plannerRepo: PlannerRepository,
    private val settingsRepo: UserSettingsRepository
) : ViewModel() {

    val corridorPresets = listOf(
        CorridorPresetOption(
            id = "belrose_hunter",
            titleZh = "Belrose → 猎人谷 (M1)",
            titleEn = "Belrose → Hunter Valley (M1)",
            origin = GeoPoint(-33.7275, 151.2130),
            destination = GeoPoint(-32.7850, 151.3120)
        ),
        CorridorPresetOption(
            id = "cbd_newcastle",
            titleZh = "悉尼 CBD → 纽卡斯尔",
            titleEn = "Sydney CBD → Newcastle",
            origin = GeoPoint(-33.8688, 151.2093),
            destination = GeoPoint(-32.9283, 151.7817)
        ),
        CorridorPresetOption(
            id = "hornsby_gosford",
            titleZh = "Hornsby → 中央海岸 Gosford",
            titleEn = "Hornsby → Central Coast Gosford",
            origin = GeoPoint(-33.7025, 151.0990),
            destination = GeoPoint(-33.4269, 151.3420)
        )
    )

    private val _uiState = MutableStateFlow(PlannerUiState())
    val uiState: StateFlow<PlannerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            syncRepo.syncStaticBundle(forceFull = false)
            executePlan()
        }
        viewModelScope.launch {
            vehicleDao.observeAll().collect { entities ->
                val list = entities.map { it.toDomain() }
                val active = entities.firstOrNull { it.isActive }?.toDomain() ?: list.firstOrNull()
                if (active != null) {
                    _uiState.update { it.copy(profiles = list, activeProfile = active) }
                }
            }
        }
        viewModelScope.launch {
            settingsRepo.settingsFlow
                .map { it.language }
                .distinctUntilChanged()
                .collect { lang ->
                    _uiState.update { it.copy(language = lang) }
                    if (_uiState.value.tripResult != null) {
                        executePlan()
                    }
                }
        }
    }

    fun toggleLanguage() {
        viewModelScope.launch { settingsRepo.toggleLanguage() }
    }

    fun selectActiveVehicle(id: String) {
        viewModelScope.launch {
            vehicleDao.setActiveProfile(id)
            executePlan()
        }
    }

    fun selectCorridorPreset(option: CorridorPresetOption) {
        _uiState.update {
            it.copy(
                selectedCorridorId = option.id,
                originText = "${option.origin.lat}, ${option.origin.lng}",
                destinationText = "${option.destination.lat}, ${option.destination.lng}"
            )
        }
        executePlan()
    }

    fun updateOriginText(text: String) {
        _uiState.update { it.copy(originText = text, selectedCorridorId = "custom") }
    }

    fun updateDestinationText(text: String) {
        _uiState.update { it.copy(destinationText = text, selectedCorridorId = "custom") }
    }

    fun updateLitresToAdd(value: Float) {
        _uiState.update { it.copy(litresToAdd = value) }
    }

    fun updateKwhNeeded(value: Float) {
        _uiState.update { it.copy(kwhNeeded = value) }
    }

    fun updatePlannedBreakMin(value: Float) {
        _uiState.update { it.copy(plannedBreakMin = value) }
    }

    fun selectPreset(preset: RoutePreferencePreset) {
        _uiState.update { it.copy(preset = preset) }
        executePlan()
    }

    fun toggleMapMode() {
        _uiState.update { it.copy(showMapLibre = !it.showMapLibre) }
    }

    fun executePlan() {
        val snap = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val result = plannerRepo.planAndRank(
                origin = snap.parsedOrigin(),
                destination = snap.parsedDestination(),
                profile = snap.activeProfile,
                preset = snap.preset,
                litresToAdd = snap.litresToAdd.toDouble(),
                kwhNeeded = snap.kwhNeeded.toDouble(),
                plannedBreakMin = snap.plannedBreakMin.toDouble(),
                language = snap.language
            )
            _uiState.update { it.copy(isLoading = false, tripResult = result) }
        }
    }
}
