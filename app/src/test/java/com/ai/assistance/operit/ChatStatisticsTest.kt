package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ChatStatisticsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 1, 15)

    private fun day(date: LocalDate, user: Long, assistant: Long, calls: Long = 0) =
        ChatStatisticsDay(date, user, assistant, night = 0, pictures = 0, pictureMarkers = 0,
            voices = 0, videos = 0, calls = calls)

    @Test fun rollingWindowKeepsTheFirstMessageAndUsesTheEarlierTiedPeak() {
        val old = today.minusDays(30)
        val first = FirstChatMessage(old.atTime(23, 59).atZone(zone).toInstant(), fromUser = false)
        val data = ChatStatistics(first, 4, null, listOf(
            day(old, 6, 2),
            day(old.plusDays(1), 1, 2),
            day(today.minusDays(2), 0, 0, calls = 1),
            day(today, 1, 2)
        ))
        val recent = data.period(ChatStatisticsRange.LAST_30_DAYS, today)
        assertEquals(old.plusDays(1), recent.start)
        assertEquals(today, recent.endDate)
        assertEquals(6L, recent.total)
        assertEquals(33, recent.userPercent)
        assertEquals(67, recent.assistantPercent)
        assertEquals(2, recent.activeDays)
        assertEquals(1L, recent.calls)
        assertEquals(old.plusDays(1), recent.peak?.date)
        assertEquals(3L, recent.peak?.total)
        assertEquals(14L, data.period(ChatStatisticsRange.ALL, today).total)
        assertEquals(3L, data.period(ChatStatisticsRange.LAST_30_DAYS, today.plusDays(1)).total)
        assertEquals(4L, data.currentMemories)
        val now = today.atStartOfDay(zone).toInstant()
        assertEquals(ChatAcquaintance(old, 31), data.acquaintance(ChatAcquaintanceOrigin.FirstChat, now, zone))
    }

    @Test fun emptyConversationAndSystemOnlyEventsNeverCreateSenderShares() {
        val empty = ChatStatistics(null, 0, null, emptyList())
        val now = today.atStartOfDay(zone).toInstant()
        assertNull(empty.acquaintance(ChatAcquaintanceOrigin.FirstChat, now, zone))
        assertNull(empty.acquaintance(ChatAcquaintanceOrigin.EarliestRecord, now, zone))
        val callsOnly = empty.copy(days = listOf(day(today, 0, 0, calls = 2)))
        for (data in listOf(empty, callsOnly)) for (range in ChatStatisticsRange.entries) {
            val period = data.period(range, today)
            assertEquals(0L, period.total)
            assertEquals(0, period.activeDays)
            assertNull(period.peak)
            assertNull(period.userPercent)
            assertNull(period.assistantPercent)
        }
        assertEquals(2L, callsOnly.period(ChatStatisticsRange.ALL, today).calls)
    }

    @Test fun firstChatUsesCalendarDaysAndAlternativeOriginsUseFullDurations() {
        val newYork = ZoneId.of("America/New_York")
        val spring = LocalDate.of(2024, 3, 10)
        val start = spring.atStartOfDay(newYork).toInstant()
        val nextMidnight = spring.plusDays(1).atStartOfDay(newYork).toInstant()
        val data = ChatStatistics(FirstChatMessage(start, true), 1, spring.minusDays(1), emptyList())
        assertEquals(ChatAcquaintance(spring, 1), data.acquaintance(ChatAcquaintanceOrigin.FirstChat, start, newYork))
        assertEquals(ChatAcquaintance(spring, 2), data.acquaintance(ChatAcquaintanceOrigin.FirstChat, nextMidnight, newYork))
        assertEquals(ChatAcquaintance(spring, 0), data.acquaintance(ChatAcquaintanceOrigin.Manual(spring), nextMidnight, newYork))
        assertEquals(ChatAcquaintance(spring.minusDays(1), 1),
            data.acquaintance(ChatAcquaintanceOrigin.EarliestRecord, nextMidnight, newYork))
        assertEquals(ChatAcquaintance(spring, 0),
            data.copy(firstMemoryDate = spring.plusDays(1)).acquaintance(ChatAcquaintanceOrigin.EarliestRecord, nextMidnight, newYork))
    }

    @Test fun memoryDatesRecognizePinnedTextAndRejectInvalidCalendarDates() {
        assertEquals(LocalDate.of(2024, 2, 29), chatMemoryDate("[PINNED] 24年2月29日 第一次见面"))
        assertEquals(LocalDate.of(2003, 1, 2), chatMemoryDate("见面于 0003年1月2日"))
        assertEquals(LocalDate.of(1999, 12, 1), chatMemoryDate("1999年12月1日"))
        assertNull(chatMemoryDate("2025年2月29日"))
        assertNull(chatMemoryDate("2024年13月1日"))
        assertNull(chatMemoryDate("没有日期的记忆"))
    }
}
