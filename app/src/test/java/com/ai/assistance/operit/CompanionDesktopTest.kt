package com.ai.assistance.operit

import com.ai.assistance.operit.ui.main.CompanionDockDestination
import com.ai.assistance.operit.ui.main.DesktopLayout
import com.ai.assistance.operit.ui.main.DesktopLayoutValues
import com.ai.assistance.operit.ui.main.DesktopSection
import com.ai.assistance.operit.ui.main.DesktopWidgetSize
import com.ai.assistance.operit.ui.main.TodayOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionDesktopTest {
    @Test fun fixedDockKeepsMomentsSecondAndHomeCentered() {
        assertEquals(CompanionDockDestination.MOMENTS, CompanionDockDestination.entries[1])
        assertEquals(CompanionDockDestination.HOME, CompanionDockDestination.entries[2])
    }

    @Test fun desktopLayoutEncodingRoundTripsPersonalSectionsAndSizes() {
        val defaults=DesktopLayout.DEFAULT
        val layout=defaults.copy(
            order=listOf(DesktopSection.ACTIVITIES,DesktopSection.TODAY,DesktopSection.READING),
            visible=setOf(DesktopSection.ACTIVITIES,DesktopSection.TODAY),
            sizes=defaults.sizes+(DesktopSection.TODAY to DesktopWidgetSize.COMPACT)
        )

        assertEquals(layout,DesktopLayout.fromStoredValues(layout.storedValues()))
    }

    @Test fun desktopLayoutDropsUnknownsDeduplicatesAndCompletesSectionOrders() {
        val layout=DesktopLayout.fromStoredValues(DesktopLayoutValues(
            sectionOrder="activities,today,activities,unknown",
            visibleSections="today",
            sizes="today:compact,unknown:expanded,reading:missing"
        ))
        assertEquals(
            listOf(DesktopSection.ACTIVITIES,DesktopSection.TODAY,DesktopSection.READING),
            layout.order
        )
        assertEquals(setOf(DesktopSection.TODAY),layout.visible)
        assertEquals(DesktopWidgetSize.COMPACT,layout.sizes.getValue(DesktopSection.TODAY))
        assertTrue(layout.sizes.filterKeys {it!=DesktopSection.TODAY}.values.all {it==DesktopWidgetSize.STANDARD})
    }

    @Test fun todaySummaryOptionsPreserveFirstReadDefaultsAndExplicitEmptySelection() {
        assertEquals(TodayOptions(),TodayOptions.fromStoredValue(null))
        assertEquals(TodayOptions(false,false),TodayOptions.fromStoredValue(""))
        val saved=TodayOptions(schedule=true,tasks=false)
        assertEquals(saved,TodayOptions.fromStoredValue(saved.storedValue()))
    }
}
