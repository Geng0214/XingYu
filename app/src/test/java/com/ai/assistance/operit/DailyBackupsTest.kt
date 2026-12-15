package com.ai.assistance.operit

import com.ai.assistance.operit.data.backup.backupDue
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class DailyBackupsTest {
    @Test fun usesLocalMidnightAndDoesNotRotateOnClockRollback() {
        val day = LocalDate.of(2026,12,13)
        val zone = ZoneId.of("Asia/Shanghai")
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        assertTrue(backupDue(null, day, zone))
        assertTrue(backupDue(midnight - 1, day, zone))
        assertFalse(backupDue(midnight, day, zone))
        assertFalse(backupDue(midnight, day.minusDays(1), zone))
    }
}
