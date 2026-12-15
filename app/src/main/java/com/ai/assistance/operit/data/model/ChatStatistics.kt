package com.ai.assistance.operit.data.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class ChatStatisticsRange { LAST_30_DAYS, ALL }

data class FirstChatMessage(val at: Instant, val fromUser: Boolean)

data class ChatStatisticsDay(
    val date: LocalDate,
    val user: Long,
    val assistant: Long,
    val night: Long,
    val pictures: Long,
    val pictureMarkers: Long,
    val voices: Long,
    val videos: Long,
    val calls: Long
) {
    val total get() = user + assistant
}

data class ChatStatistics(
    val first: FirstChatMessage?,
    val currentMemories: Long,
    val firstMemoryDate: LocalDate?,
    // 按日期升序，只保存实际有消息或通话的日期。相识信息不受查看范围影响。
    val days: List<ChatStatisticsDay>
) {
    fun period(range: ChatStatisticsRange, today: LocalDate): ChatStatisticsPeriod = when (range) {
        ChatStatisticsRange.LAST_30_DAYS -> {
            val start = today.minusDays(29)
            ChatStatisticsPeriod(start, today, days.filter { it.date in start..today })
        }
        ChatStatisticsRange.ALL -> {
            val last = days.lastOrNull()?.date
            val end = if (last != null && last > today) last else today
            ChatStatisticsPeriod(days.firstOrNull()?.date, end, days)
        }
    }

    fun acquaintance(origin: ChatAcquaintanceOrigin, now: Instant, zone: ZoneId): ChatAcquaintance? {
        val today = now.atZone(zone).toLocalDate()
        val start = when (origin) {
            ChatAcquaintanceOrigin.FirstChat -> {
                val date = first?.at?.atZone(zone)?.toLocalDate() ?: return null
                // 首聊当天就是第 1 天，跨午夜和夏令时都按设备上的日历翻页。
                val number = if (date <= today) ChronoUnit.DAYS.between(date, today) + 1 else null
                return ChatAcquaintance(date, number)
            }
            ChatAcquaintanceOrigin.EarliestRecord -> listOfNotNull(
                first?.at, firstMemoryDate?.atStartOfDay(zone)?.toInstant()
            ).minOrNull() ?: return null
            is ChatAcquaintanceOrigin.Manual -> origin.date.atStartOfDay(zone).toInstant()
        }
        val elapsed = if (start <= now) Duration.between(start, now).toDays() else null
        return ChatAcquaintance(start.atZone(zone).toLocalDate(), elapsed)
    }
}

sealed interface ChatAcquaintanceOrigin {
    data object FirstChat : ChatAcquaintanceOrigin
    data object EarliestRecord : ChatAcquaintanceOrigin
    data class Manual(val date: LocalDate) : ChatAcquaintanceOrigin
}

data class ChatAcquaintance(val date: LocalDate, val days: Long?)

class ChatStatisticsPeriod(val start: LocalDate?, val endDate: LocalDate, val days: List<ChatStatisticsDay>) {
    val user = days.sumOf { it.user }
    val assistant = days.sumOf { it.assistant }
    val total = user + assistant
    val userPercent = if (total == 0L) null else (user * 100 / total).toInt()
    val assistantPercent = userPercent?.let { 100 - it }
    val activeDays = days.count { it.total > 0 }
    // maxByOrNull 在并列时保留第一项。只有通话记录的日期不能成为聊天峰值。
    val peak = days.maxByOrNull { it.total }?.takeIf { it.total > 0 }
    val night = days.sumOf { it.night }
    val pictures = days.sumOf { it.pictures }
    val pictureMarkers = days.sumOf { it.pictureMarkers }
    val voices = days.sumOf { it.voices }
    val videos = days.sumOf { it.videos }
    val calls = days.sumOf { it.calls }
}

private val memoryDate = Regex("""(?<!\d)(\d{4}|\d{2})年(\d{1,2})月(\d{1,2})日""")

internal fun chatMemoryDate(content: String): LocalDate? {
    val match = memoryDate.find(content.trimStart().removePrefix("[PINNED]")) ?: return null
    return memoryCalendarDate(match)
}

internal fun memoryCalendarDate(match: MatchResult): LocalDate? {
    val (year, month, day) = match.destructured
    val rawYear = year.toInt()
    val monthNumber = month.toInt()
    if (monthNumber !in 1..12) return null
    val yearMonth = YearMonth.of(if (rawYear < 100) rawYear + 2000 else rawYear, monthNumber)
    val dayNumber = day.toInt()
    return if (yearMonth.isValidDay(dayNumber)) yearMonth.atDay(dayNumber) else null
}
