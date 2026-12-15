package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.CatBreed
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.PetCare
import com.ai.assistance.operit.data.model.RoomPet
import org.junit.Assert.*
import org.junit.Test

class RoomPetTest {
    private val pet = RoomPet(name = "团子", breed = CatBreed.CLOUD, adoptedAt = 1000L)

    @Test fun eachRoomChangesOnlyItsOwnNeed() {
        assertEquals(listOf("餐厅喂食", "卫生间洗澡", "卧室休息"), PetCare.entries.map { it.room + it.action })
        for (room in PetCare.entries) {
            val cared = pet.care(room, 2000L)
            for (need in PetCare.entries) {
                assertEquals(if (room == need) 100 else 70, cared.value(need, 2000L))
                assertEquals(if (room == need) 2000L else 0L, cared.lastTime(need))
            }
        }
    }

    @Test fun offlineTimeHasBoundsAndRepeatedCareRefreshesOnlyOneTimestamp() {
        for (room in PetCare.entries) {
            val duration = room.hours * 3_600_000L
            val cared = pet.care(room, 2000L)
            assertEquals(50, cared.value(room, 2000L + duration / 2))
            assertEquals(0, cared.value(room, 2000L + duration * 3))
            assertEquals(100, cared.care(room, 2000L + duration).value(room, 2000L + duration))
        }
    }

    @Test fun clockCannotMoveBehindAnotherRoomsLastAction() {
        val saved = pet.care(PetCare.BATH, 3000L)
        try {
            saved.care(PetCare.FEED, 2999L)
            fail("Expected clock rejection")
        } catch (failure: ChatFailure) {
            assertEquals("PET_CLOCK", failure.code)
        }
    }
}
