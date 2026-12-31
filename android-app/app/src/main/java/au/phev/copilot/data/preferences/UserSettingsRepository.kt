package au.phev.copilot.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import au.phev.copilot.BuildConfig
import au.phev.copilot.core.calendar.DateRangeRule
import au.phev.copilot.core.calendar.NswRuleCalendar
import au.phev.copilot.core.calendar.TimeWindowRule
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.data.remote.CalendarRulesDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

data class UserSettings(
    val language: AppLanguage = AppLanguage.ZH,
    val cueToSpeechDelayMs: Long = 380L,
    val normalToleranceKmh: Double = 3.0,
    val doubleDemeritToleranceKmh: Double = 1.0,
    val floatingHudEnabled: Boolean = true,
    val voiceMuted: Boolean = false,
    val apiBaseUrl: String = BuildConfig.API_BASE_URL,
    val staticBundleVersion: String? = null,
    val calendarJson: String? = null,
    val ignoredUpdateVersionCode: Int = 0,
    val lastUpdateCheckAtMs: Long = 0L,
    val preferredFuelGrade: String? = null,
    val fuelDiscountCents: Int = 0
)

@Singleton
class UserSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val json: Json
) {
    val settingsFlow: Flow<UserSettings> = dataStore.data.map { prefs ->
        UserSettings(
            language = AppLanguage.fromCode(prefs[KEY_LANG]),
            cueToSpeechDelayMs = prefs[KEY_BT_DELAY_MS] ?: 380L,
            normalToleranceKmh = prefs[KEY_TOLERANCE_KMH] ?: 3.0,
            doubleDemeritToleranceKmh = prefs[KEY_DD_TOLERANCE_KMH] ?: 1.0,
            floatingHudEnabled = prefs[KEY_FLOATING_HUD] ?: true,
            voiceMuted = prefs[KEY_VOICE_MUTED] ?: false,
            apiBaseUrl = prefs[KEY_API_BASE_URL] ?: BuildConfig.API_BASE_URL,
            staticBundleVersion = prefs[KEY_STATIC_VERSION],
            calendarJson = prefs[KEY_CALENDAR_JSON],
            ignoredUpdateVersionCode = prefs[KEY_IGNORED_UPDATE_CODE] ?: 0,
            lastUpdateCheckAtMs = prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L,
            preferredFuelGrade = prefs[KEY_PREFERRED_FUEL_GRADE],
            fuelDiscountCents = prefs[KEY_FUEL_DISCOUNT_CENTS] ?: 0
        )
    }

    val calendarFlow: Flow<NswRuleCalendar> = settingsFlow.map { s ->
        parseCalendarOrDefault(s.calendarJson)
    }

    suspend fun currentSettings(): UserSettings = settingsFlow.first()

    suspend fun setLanguage(language: AppLanguage) {
        dataStore.edit { it[KEY_LANG] = language.code }
    }

    suspend fun toggleLanguage() {
        val current = currentSettings().language
        setLanguage(current.toggle())
    }

    suspend fun setBluetoothWakeDelayMs(delayMs: Long) {
        dataStore.edit { it[KEY_BT_DELAY_MS] = delayMs.coerceIn(150L, 1000L) }
    }

    suspend fun setNormalToleranceKmh(kmh: Double) {
        dataStore.edit { it[KEY_TOLERANCE_KMH] = kmh.coerceIn(0.0, 12.0) }
    }

    suspend fun setFloatingHudEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_FLOATING_HUD] = enabled }
    }

    suspend fun setVoiceMuted(muted: Boolean) {
        dataStore.edit { it[KEY_VOICE_MUTED] = muted }
    }

    suspend fun setApiBaseUrl(url: String) {
        val normalized = normalizeApiBaseUrl(url)
        dataStore.edit { it[KEY_API_BASE_URL] = normalized }
    }

    suspend fun setIgnoredUpdateVersionCode(versionCode: Int) {
        dataStore.edit { it[KEY_IGNORED_UPDATE_CODE] = versionCode }
    }

    suspend fun setLastUpdateCheckAtMs(timestampMs: Long) {
        dataStore.edit { it[KEY_LAST_UPDATE_CHECK_MS] = timestampMs }
    }

    suspend fun setPreferredFuelGrade(gradeCode: String) {
        dataStore.edit { it[KEY_PREFERRED_FUEL_GRADE] = gradeCode.uppercase() }
    }

    suspend fun setFuelDiscountCents(cents: Int) {
        dataStore.edit { it[KEY_FUEL_DISCOUNT_CENTS] = cents.coerceIn(0, 20) }
    }

    suspend fun saveStaticSyncMeta(version: String, rules: CalendarRulesDto?) {
        dataStore.edit { prefs ->
            prefs[KEY_STATIC_VERSION] = version
            if (rules != null) {
                prefs[KEY_CALENDAR_JSON] = json.encodeToString(rules)
            }
        }
    }

    fun parseCalendarOrDefault(rawJson: String?): NswRuleCalendar {
        if (rawJson.isNullOrBlank()) return NswRuleCalendar()
        return runCatching {
            val dto = json.decodeFromString<CalendarRulesDto>(rawJson)
            val terms = dto.schoolTerms.mapNotNull {
                runCatching {
                    DateRangeRule(LocalDate.parse(it.start), LocalDate.parse(it.end), it.name)
                }.getOrNull()
            }.ifEmpty { NswRuleCalendar.defaultTerms }

            val dds = dto.doubleDemeritPeriods.mapNotNull {
                runCatching {
                    DateRangeRule(LocalDate.parse(it.start), LocalDate.parse(it.end), it.name)
                }.getOrNull()
            }.ifEmpty { NswRuleCalendar.defaultDoubleDemerits }

            val windows = dto.schoolZoneWindows.mapNotNull {
                runCatching {
                    TimeWindowRule(LocalTime.parse(it.start), LocalTime.parse(it.end))
                }.getOrNull()
            }.ifEmpty { NswRuleCalendar.defaultSchoolWindows }

            NswRuleCalendar(terms, dds, windows)
        }.getOrElse { NswRuleCalendar() }
    }

    companion object {
        private val KEY_LANG = stringPreferencesKey("app_language")
        private val KEY_BT_DELAY_MS = longPreferencesKey("bt_cue_delay_ms")
        private val KEY_TOLERANCE_KMH = doublePreferencesKey("normal_tolerance_kmh")
        private val KEY_DD_TOLERANCE_KMH = doublePreferencesKey("dd_tolerance_kmh")
        private val KEY_FLOATING_HUD = booleanPreferencesKey("floating_hud_enabled")
        private val KEY_VOICE_MUTED = booleanPreferencesKey("voice_muted")
        private val KEY_API_BASE_URL = stringPreferencesKey("api_base_url")
        private val KEY_STATIC_VERSION = stringPreferencesKey("static_bundle_version")
        private val KEY_CALENDAR_JSON = stringPreferencesKey("nsw_calendar_json")
        private val KEY_IGNORED_UPDATE_CODE = intPreferencesKey("ignored_update_version_code")
        private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        private val KEY_PREFERRED_FUEL_GRADE = stringPreferencesKey("preferred_fuel_grade")
        private val KEY_FUEL_DISCOUNT_CENTS = intPreferencesKey("fuel_discount_cents")

        fun normalizeApiBaseUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return BuildConfig.API_BASE_URL
            val withScheme = when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("localhost", ignoreCase = true) ||
                    trimmed.startsWith("127.") ||
                    trimmed.startsWith("10.") ||
                    trimmed.startsWith("192.168.") ||
                    Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\..*").matches(trimmed) -> "http://$trimmed"
                else -> "https://$trimmed"
            }
            return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
        }
    }
}
