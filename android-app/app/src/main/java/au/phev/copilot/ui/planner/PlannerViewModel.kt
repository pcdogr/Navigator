package au.phev.copilot.ui.planner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.core.i18n.BilingualStrings
import au.phev.copilot.core.location.CurrentLocationProvider
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.preferences.UserSettingsRepository
import au.phev.copilot.data.remote.PlaceSuggestionDto
import au.phev.copilot.data.repository.PlannedTripResult
import au.phev.copilot.data.repository.PlannerRepository
import au.phev.copilot.data.repository.SyncRepository
import au.phev.copilot.data.repository.toDomain
import au.phev.copilot.domain.model.Powertrain
import au.phev.copilot.domain.model.RoutePreferencePreset
import au.phev.copilot.domain.model.SupportedFuelGrade
import au.phev.copilot.domain.model.VehicleProfile
import au.phev.copilot.engine.service.CoPilotStateBus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SearchFieldTarget { ORIGIN, DESTINATION }

enum class RefuelWindowPreset(val minKm: Double?, val maxKm: Double?) {
    ALL_ROUTE(null, null),
    NEAR_50_250(50.0, 250.0),
    MID_200_500(200.0, 500.0),
    FAR_450_PLUS(450.0, null)
}

enum class StopDisplayFilter { ALL, FUEL_ONLY, EV_ONLY }

data class CorridorPresetOption(
    val id: String,
    val titleZh: String,
    val titleEn: String,
    val originLabelZh: String,
    val originLabelEn: String,
    val destLabelZh: String,
    val destLabelEn: String,
    val origin: GeoPoint,
    val destination: GeoPoint
) {
    fun label(lang: AppLanguage): String = if (lang.isZh) titleZh else titleEn
    fun originLabel(lang: AppLanguage): String = if (lang.isZh) originLabelZh else originLabelEn
    fun destLabel(lang: AppLanguage): String = if (lang.isZh) destLabelZh else destLabelEn
}

data class PlannerUiState(
    val profiles: List<VehicleProfile> = emptyList(),
    val activeProfile: VehicleProfile = VehicleProfile(id = "default", name = "PHEV SUV"),
    val originQuery: String = "Belrose NSW",
    val destinationQuery: String = "猎人谷 (Hunter Valley)",
    val originPoint: GeoPoint = GeoPoint(-33.7275, 151.2130),
    val destinationPoint: GeoPoint = GeoPoint(-32.7850, 151.3120),
    val originResolved: Boolean = true,
    val destinationResolved: Boolean = true,
    val useCurrentGpsOrigin: Boolean = false,
    val isLocatingGps: Boolean = false,
    val gpsStatusHint: String? = null,
    val activeSearchTarget: SearchFieldTarget? = null,
    val placeSuggestions: List<PlaceSuggestionDto> = emptyList(),
    val isSearchingPlaces: Boolean = false,
    val selectedCorridorId: String = "belrose_hunter",
    val selectedFuelGrade: SupportedFuelGrade = SupportedFuelGrade.U91,
    val userOverrodeFuelGrade: Boolean = false,
    val fuelDiscountCents: Int = 0,
    val refuelWindow: RefuelWindowPreset = RefuelWindowPreset.ALL_ROUTE,
    val displayFilter: StopDisplayFilter = StopDisplayFilter.ALL,
    val litresToAdd: Float = 42f,
    val kwhNeeded: Float = 12.5f,
    val plannedBreakMin: Float = 25f,
    val preset: RoutePreferencePreset = RoutePreferencePreset.BALANCED,
    val showMapLibre: Boolean = false,
    val isLoading: Boolean = false,
    val tripResult: PlannedTripResult? = null,
    val language: AppLanguage = AppLanguage.ZH
) {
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
    private val settingsRepo: UserSettingsRepository,
    private val locationProvider: CurrentLocationProvider,
    private val stateBus: CoPilotStateBus
) : ViewModel() {

    val corridorPresets = listOf(
        CorridorPresetOption(
            id = "sydney_gold_coast",
            titleZh = "悉尼 → 黄金海岸 (M1 跨州)",
            titleEn = "Sydney → Gold Coast (M1)",
            originLabelZh = "悉尼市中心 (Sydney CBD)",
            originLabelEn = "Sydney CBD",
            destLabelZh = "黄金海岸 (Gold Coast)",
            destLabelEn = "Gold Coast QLD",
            origin = GeoPoint(-33.8688, 151.2093),
            destination = GeoPoint(-28.0167, 153.4000)
        ),
        CorridorPresetOption(
            id = "belrose_hunter",
            titleZh = "Belrose → 猎人谷 (M1)",
            titleEn = "Belrose → Hunter Valley (M1)",
            originLabelZh = "Belrose NSW",
            originLabelEn = "Belrose NSW",
            destLabelZh = "猎人谷 (Hunter Valley)",
            destLabelEn = "Hunter Valley (Pokolbin)",
            origin = GeoPoint(-33.7275, 151.2130),
            destination = GeoPoint(-32.7850, 151.3120)
        ),
        CorridorPresetOption(
            id = "cbd_newcastle",
            titleZh = "悉尼 CBD → 纽卡斯尔",
            titleEn = "Sydney CBD → Newcastle",
            originLabelZh = "悉尼市中心 (Sydney CBD)",
            originLabelEn = "Sydney CBD",
            destLabelZh = "纽卡斯尔 (Newcastle)",
            destLabelEn = "Newcastle NSW",
            origin = GeoPoint(-33.8688, 151.2093),
            destination = GeoPoint(-32.9283, 151.7817)
        ),
        CorridorPresetOption(
            id = "hornsby_gosford",
            titleZh = "Hornsby → 中央海岸",
            titleEn = "Hornsby → Central Coast",
            originLabelZh = "Hornsby NSW",
            originLabelEn = "Hornsby NSW",
            destLabelZh = "中央海岸 (Gosford)",
            destLabelEn = "Gosford (Central Coast)",
            origin = GeoPoint(-33.7025, 151.0990),
            destination = GeoPoint(-33.4269, 151.3420)
        )
    )

    private val _uiState = MutableStateFlow(PlannerUiState())
    val uiState: StateFlow<PlannerUiState> = _uiState.asStateFlow()
    private var placeSearchJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = settingsRepo.currentSettings()
            _uiState.update { prev ->
                prev.copy(
                    language = saved.language,
                    selectedFuelGrade = saved.preferredFuelGrade?.let { SupportedFuelGrade.fromCode(it) }
                        ?: prev.selectedFuelGrade,
                    userOverrodeFuelGrade = !saved.preferredFuelGrade.isNullOrBlank(),
                    fuelDiscountCents = saved.fuelDiscountCents
                )
            }
            syncRepo.syncStaticBundle(forceFull = false)
            if (locationProvider.hasForegroundLocationPermission()) {
                val gps = locationProvider.getCurrentGeoPoint()
                if (gps != null) {
                    val strings = BilingualStrings(_uiState.value.language)
                    _uiState.update {
                        it.copy(
                            useCurrentGpsOrigin = true,
                            originPoint = gps,
                            originResolved = true,
                            originQuery = "${strings.currentGpsPlaceTitle} (${"%.4f".format(gps.lat)}, ${"%.4f".format(gps.lng)})"
                        )
                    }
                }
            }
            executePlan()
        }
        viewModelScope.launch {
            vehicleDao.observeAll().collect { entities ->
                val list = entities.map { it.toDomain() }
                val active = entities.firstOrNull { it.isActive }?.toDomain() ?: list.firstOrNull()
                if (active != null) {
                    _uiState.update { prev ->
                        val nextGrade = if (prev.userOverrodeFuelGrade && prev.activeProfile.id == active.id) {
                            prev.selectedFuelGrade
                        } else {
                            SupportedFuelGrade.fromCode(active.fuelGrade)
                        }
                        val nextFilter = when {
                            active.powertrain == Powertrain.ICE && prev.displayFilter == StopDisplayFilter.EV_ONLY ->
                                StopDisplayFilter.FUEL_ONLY
                            active.powertrain == Powertrain.BEV && prev.displayFilter == StopDisplayFilter.FUEL_ONLY ->
                                StopDisplayFilter.EV_ONLY
                            else -> prev.displayFilter
                        }
                        prev.copy(
                            profiles = list,
                            activeProfile = active,
                            selectedFuelGrade = nextGrade,
                            userOverrodeFuelGrade = if (prev.activeProfile.id != active.id) false else prev.userOverrodeFuelGrade,
                            displayFilter = nextFilter
                        )
                    }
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
            _uiState.update { it.copy(userOverrodeFuelGrade = false) }
            vehicleDao.setActiveProfile(id)
            delay(80)
            executePlan()
        }
    }

    fun selectCorridorPreset(option: CorridorPresetOption) {
        placeSearchJob?.cancel()
        val lang = _uiState.value.language
        _uiState.update {
            it.copy(
                selectedCorridorId = option.id,
                useCurrentGpsOrigin = false,
                gpsStatusHint = null,
                originQuery = option.originLabel(lang),
                destinationQuery = option.destLabel(lang),
                originPoint = option.origin,
                destinationPoint = option.destination,
                originResolved = true,
                destinationResolved = true,
                activeSearchTarget = null,
                placeSuggestions = emptyList(),
                isSearchingPlaces = false
            )
        }
        executePlan()
    }

    fun hasLocationPermission(): Boolean = locationProvider.hasForegroundLocationPermission()

    fun useCurrentGpsAsOrigin(permissionDenied: Boolean = false) {
        val strings = BilingualStrings(_uiState.value.language)
        if (permissionDenied || !locationProvider.hasForegroundLocationPermission()) {
            _uiState.update {
                it.copy(
                    gpsStatusHint = strings.gpsPermissionNeededHint,
                    isLocatingGps = false
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLocatingGps = true,
                    gpsStatusHint = null,
                    activeSearchTarget = null,
                    placeSuggestions = emptyList()
                )
            }
            val pt = locationProvider.getCurrentGeoPoint()
            if (pt != null) {
                _uiState.update {
                    it.copy(
                        isLocatingGps = false,
                        useCurrentGpsOrigin = true,
                        selectedCorridorId = "custom",
                        originPoint = pt,
                        originResolved = true,
                        originQuery = "${strings.currentGpsPlaceTitle} (${"%.4f".format(pt.lat)}, ${"%.4f".format(pt.lng)})"
                    )
                }
                executePlan()
            } else {
                _uiState.update {
                    it.copy(
                        isLocatingGps = false,
                        gpsStatusHint = strings.gpsUnavailableHint
                    )
                }
            }
        }
    }

    fun updateOriginQuery(text: String) {
        val directCoord = PlannerUiState.parseLatLng(text)
        _uiState.update {
            it.copy(
                originQuery = text,
                useCurrentGpsOrigin = false,
                gpsStatusHint = null,
                selectedCorridorId = "custom",
                originPoint = directCoord ?: it.originPoint,
                originResolved = directCoord != null,
                activeSearchTarget = SearchFieldTarget.ORIGIN
            )
        }
        triggerDebouncedPlaceSearch(text, SearchFieldTarget.ORIGIN)
    }

    fun updateDestinationQuery(text: String) {
        val directCoord = PlannerUiState.parseLatLng(text)
        _uiState.update {
            it.copy(
                destinationQuery = text,
                selectedCorridorId = "custom",
                destinationPoint = directCoord ?: it.destinationPoint,
                destinationResolved = directCoord != null,
                activeSearchTarget = SearchFieldTarget.DESTINATION
            )
        }
        triggerDebouncedPlaceSearch(text, SearchFieldTarget.DESTINATION)
    }

    private fun triggerDebouncedPlaceSearch(raw: String, target: SearchFieldTarget) {
        placeSearchJob?.cancel()
        val trimmed = raw.trim()
        if (trimmed.length < 2 || PlannerUiState.parseLatLng(trimmed) != null) {
            _uiState.update { it.copy(placeSuggestions = emptyList(), isSearchingPlaces = false) }
            return
        }
        placeSearchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearchingPlaces = true) }
            delay(300)
            val snap = _uiState.value
            val results = plannerRepo.searchPlaces(
                query = trimmed,
                language = snap.language,
                bias = snap.originPoint
            )
            if (_uiState.value.activeSearchTarget == target) {
                _uiState.update {
                    it.copy(placeSuggestions = results, isSearchingPlaces = false)
                }
            }
        }
    }

    fun selectPlaceSuggestion(suggestion: PlaceSuggestionDto) {
        placeSearchJob?.cancel()
        val target = _uiState.value.activeSearchTarget ?: SearchFieldTarget.DESTINATION
        val pt = GeoPoint(suggestion.lat, suggestion.lng)
        _uiState.update { prev ->
            if (target == SearchFieldTarget.ORIGIN) {
                prev.copy(
                    originQuery = suggestion.title,
                    originPoint = pt,
                    originResolved = true,
                    useCurrentGpsOrigin = false,
                    selectedCorridorId = "custom",
                    activeSearchTarget = null,
                    placeSuggestions = emptyList(),
                    isSearchingPlaces = false
                )
            } else {
                prev.copy(
                    destinationQuery = suggestion.title,
                    destinationPoint = pt,
                    destinationResolved = true,
                    selectedCorridorId = "custom",
                    activeSearchTarget = null,
                    placeSuggestions = emptyList(),
                    isSearchingPlaces = false
                )
            }
        }
        executePlan()
    }

    fun dismissSuggestions() {
        placeSearchJob?.cancel()
        _uiState.update {
            it.copy(
                activeSearchTarget = null,
                placeSuggestions = emptyList(),
                isSearchingPlaces = false
            )
        }
    }

    fun swapOriginAndDestination() {
        placeSearchJob?.cancel()
        _uiState.update {
            it.copy(
                originQuery = it.destinationQuery,
                destinationQuery = it.originQuery,
                originPoint = it.destinationPoint,
                destinationPoint = it.originPoint,
                originResolved = it.destinationResolved,
                destinationResolved = it.originResolved,
                useCurrentGpsOrigin = false,
                selectedCorridorId = "custom",
                activeSearchTarget = null,
                placeSuggestions = emptyList()
            )
        }
        executePlan()
    }

    fun selectFuelGrade(grade: SupportedFuelGrade) {
        _uiState.update {
            it.copy(selectedFuelGrade = grade, userOverrodeFuelGrade = true)
        }
        viewModelScope.launch { settingsRepo.setPreferredFuelGrade(grade.code) }
        executePlan()
    }

    fun selectFuelDiscountCents(cents: Int) {
        _uiState.update { it.copy(fuelDiscountCents = cents) }
        viewModelScope.launch { settingsRepo.setFuelDiscountCents(cents) }
        executePlan()
    }

    fun selectRefuelWindow(window: RefuelWindowPreset) {
        _uiState.update { it.copy(refuelWindow = window) }
        executePlan()
    }

    fun selectDisplayFilter(filter: StopDisplayFilter) {
        _uiState.update { it.copy(displayFilter = filter) }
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
        placeSearchJob?.cancel()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    activeSearchTarget = null,
                    placeSuggestions = emptyList(),
                    isSearchingPlaces = false
                )
            }

            var snap = _uiState.value
            var finalOrigin = snap.originPoint
            var finalDest = snap.destinationPoint

            // 若用户在输入框敲了“黄金海岸”后没点下拉项而是直接点“计算”按钮，自动帮其解析首条匹配地址
            if (!snap.originResolved && !snap.useCurrentGpsOrigin && snap.originQuery.trim().length >= 2) {
                val parsed = PlannerUiState.parseLatLng(snap.originQuery)
                if (parsed != null) {
                    finalOrigin = parsed
                    _uiState.update { it.copy(originPoint = parsed, originResolved = true) }
                } else {
                    val top = plannerRepo.searchPlaces(snap.originQuery, snap.language, null).firstOrNull()
                    if (top != null) {
                        finalOrigin = GeoPoint(top.lat, top.lng)
                        _uiState.update {
                            it.copy(originQuery = top.title, originPoint = finalOrigin, originResolved = true)
                        }
                    }
                }
            }

            if (!snap.destinationResolved && snap.destinationQuery.trim().length >= 2) {
                val parsed = PlannerUiState.parseLatLng(snap.destinationQuery)
                if (parsed != null) {
                    finalDest = parsed
                    _uiState.update { it.copy(destinationPoint = parsed, destinationResolved = true) }
                } else {
                    val top = plannerRepo.searchPlaces(snap.destinationQuery, snap.language, finalOrigin).firstOrNull()
                    if (top != null) {
                        finalDest = GeoPoint(top.lat, top.lng)
                        _uiState.update {
                            it.copy(destinationQuery = top.title, destinationPoint = finalDest, destinationResolved = true)
                        }
                    }
                }
            }

            snap = _uiState.value
            val result = plannerRepo.planAndRank(
                origin = finalOrigin,
                destination = finalDest,
                profile = snap.activeProfile,
                selectedFuelGrade = snap.selectedFuelGrade.code,
                personalFuelDiscountAud = snap.fuelDiscountCents / 100.0,
                minProgressKm = snap.refuelWindow.minKm,
                maxProgressKm = snap.refuelWindow.maxKm,
                preset = snap.preset,
                litresToAdd = snap.litresToAdd.toDouble(),
                kwhNeeded = snap.kwhNeeded.toDouble(),
                plannedBreakMin = snap.plannedBreakMin.toDouble(),
                language = snap.language
            )
            stateBus.activeRoutePolyline = result.routePoints
            _uiState.update { it.copy(isLoading = false, tripResult = result) }
        }
    }
}
