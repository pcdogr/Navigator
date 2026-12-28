package au.phev.copilot.core.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class DateRangeRule(
    val start: LocalDate,
    val end: LocalDate,
    val name: String = ""
)

data class TimeWindowRule(
    val start: LocalTime,
    val end: LocalTime
)

/**
 * 新州 School Zone (40 km/h) 生效时段与 Double Demerits 日历判定器。
 * 支持通过 `/v1/sync/static` 下发的 `calendarRules` 热更新。
 */
class NswRuleCalendar(
    private val schoolTerms: List<DateRangeRule> = defaultTerms,
    private val doubleDemerits: List<DateRangeRule> = defaultDoubleDemerits,
    private val schoolZoneWindows: List<TimeWindowRule> = defaultSchoolWindows
) {
    fun isSchoolZoneActive(now: ZonedDateTime = ZonedDateTime.now(SYDNEY_ZONE)): Boolean {
        val sydneyNow = now.withZoneSameInstant(SYDNEY_ZONE)
        val day = sydneyNow.dayOfWeek
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return false

        val date = sydneyNow.toLocalDate()
        val inTerm = schoolTerms.any { !date.isBefore(it.start) && !date.isAfter(it.end) }
        if (!inTerm) return false

        val t = sydneyNow.toLocalTime()
        return schoolZoneWindows.any { !t.isBefore(it.start) && !t.isAfter(it.end) }
    }

    fun isDoubleDemeritActive(now: ZonedDateTime = ZonedDateTime.now(SYDNEY_ZONE)): Boolean =
        activeDoubleDemeritName(now) != null

    fun activeDoubleDemeritName(now: ZonedDateTime = ZonedDateTime.now(SYDNEY_ZONE)): String? {
        val date = now.withZoneSameInstant(SYDNEY_ZONE).toLocalDate()
        return doubleDemerits.firstOrNull { !date.isBefore(it.start) && !date.isAfter(it.end) }?.let {
            it.name.ifBlank { "NSW Double Demerits" }
        }
    }

    companion object {
        val SYDNEY_ZONE: ZoneId = ZoneId.of("Australia/Sydney")

        val defaultSchoolWindows = listOf(
            TimeWindowRule(LocalTime.of(8, 0), LocalTime.of(9, 30)),
            TimeWindowRule(LocalTime.of(14, 30), LocalTime.of(16, 0))
        )

        val defaultTerms = listOf(
            DateRangeRule(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 4, 9), "NSW 2027 Term 1"),
            DateRangeRule(LocalDate.of(2027, 4, 27), LocalDate.of(2027, 7, 2), "NSW 2027 Term 2"),
            DateRangeRule(LocalDate.of(2027, 7, 19), LocalDate.of(2027, 9, 24), "NSW 2027 Term 3"),
            DateRangeRule(LocalDate.of(2027, 10, 11), LocalDate.of(2027, 12, 20), "NSW 2027 Term 4")
        )

        val defaultDoubleDemerits = listOf(
            DateRangeRule(LocalDate.of(2026, 12, 24), LocalDate.of(2027, 1, 3), "Christmas / New Year 2026-27"),
            DateRangeRule(LocalDate.of(2027, 1, 22), LocalDate.of(2027, 1, 26), "Australia Day 2027"),
            DateRangeRule(LocalDate.of(2027, 3, 25), LocalDate.of(2027, 3, 29), "Easter 2027"),
            DateRangeRule(LocalDate.of(2027, 4, 23), LocalDate.of(2027, 4, 26), "ANZAC Day 2027")
        )
    }
}
