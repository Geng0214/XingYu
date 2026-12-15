package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.*
import org.junit.Assert.*
import org.junit.Test

class PetYardTest {
    private fun rejected(code: String, attempt: () -> Unit) {
        try {
            attempt()
            fail("Expected $code")
        } catch (failure: ChatFailure) {
            assertEquals(code, failure.code)
        }
    }

    @Test fun wateringChangesTheDeadlineAndHarvestReturnsTheSeed() {
        val planted = YardState().act(YardAction.Plant(0, YardCrop.CARROT), 1000L)
        val watered = planted.act(YardAction.Water(0), 2000L)
        assertEquals(1, watered.seeds(YardCrop.CARROT))
        val plot = requireNotNull(watered.plots[0])
        assertEquals(241000L, plot.readyAt)
        rejected("YARD_CHANGED") { watered.act(YardAction.Water(0), 3000L) }
        rejected("YARD_CHANGED") { watered.act(YardAction.Harvest(0), 240999L) }
        val done = YardCodec.decode(YardCodec.encode(watered)).act(YardAction.Harvest(0), plot.readyAt)
        assertEquals(3, done.stock(YardItem.CARROT))
        assertEquals(2, done.seeds(YardCrop.CARROT))
        assertNull(done.plots[0])
        rejected("YARD_CHANGED") { done.act(YardAction.Harvest(0), plot.readyAt) }
    }

    @Test fun fertilizersAndSaleUpdateCoinsAndSeedsCannotBeDuplicated() {
        val planted = YardState().act(YardAction.Plant(0, YardCrop.COTTON), 1L)
            .act(YardAction.Plant(1, YardCrop.COTTON), 2L)
        rejected("YARD_CHANGED") { planted.act(YardAction.Plant(2, YardCrop.COTTON), 3L) }
        rejected("YARD_CHANGED") { planted.act(YardAction.Fertilize(0), 4L) }
        val ready = planted.act(YardAction.Clear(1), 5L).act(YardAction.Water(0), 6L)
            .act(YardAction.Fertilize(0), 7L)
        assertEquals(0L, requireNotNull(ready.plots[0]).remaining(7L))
        assertEquals(20, ready.coins)
        val made = ready.act(YardAction.Harvest(0), 8L).act(YardAction.Craft(YardRecipe.CLOTH), 9L)
        val sold = made.act(YardAction.Sell(YardItem.CLOTH, 1), 10L)
        assertEquals(48, sold.coins)
        assertEquals(1, sold.stock(YardItem.COTTON))
        assertEquals(0, sold.stock(YardItem.CLOTH))
        assertEquals(2, sold.seeds(YardCrop.COTTON))
        rejected("YARD_CHANGED") { sold.act(YardAction.Sell(YardItem.CLOTH, 1), 11L) }
    }

    @Test fun fishAndWoodRegrowSeparatelyAndOneMealConsumesOneFish() {
        val raw = YardState().act(YardAction.Fish, 1000L)
        rejected("YARD_CHANGED") { raw.act(YardAction.Craft(YardRecipe.GRILLED_FISH), 2000L) }
        val supplies = raw.act(YardAction.Gather(0), 2500L)
        rejected("YARD_CHANGED") { supplies.act(YardAction.Fish, 60999L) }
        rejected("YARD_CHANGED") { supplies.act(YardAction.Gather(0), 122499L) }
        val cooked = supplies.act(YardAction.Craft(YardRecipe.GRILLED_FISH), 3000L)
        assertEquals(1, cooked.stock(YardItem.GRILLED_FISH))
        assertEquals(0, cooked.stock(YardItem.FISH))
        assertEquals(1, cooked.stock(YardItem.WOOD))
        val fed = cooked.act(YardAction.FeedFish, 4000L)
        rejected("YARD_CHANGED") { fed.act(YardAction.FeedFish, 5000L) }
        rejected("YARD_CLOCK") { fed.act(YardAction.Gather(1), 3999L) }
        val next = fed.act(YardAction.Fish, 61000L).act(YardAction.Gather(0), 122500L)
        assertEquals(3, next.stock(YardItem.WOOD))
        assertEquals(next, YardCodec.decode(YardCodec.encode(next)))
    }

    @Test fun allInteractiveCellsAreReachableWithoutWalkingThroughCropsOrWater() {
        val targets = YardMap.plots + YardMap.resources.map { it.tile } +
            listOf(YardMap.workshop, YardMap.bench, YardMap.fire, YardMap.pier)
        for (target in targets) {
            val route = YardMap.route(YardMap.spawn, target)
            assertTrue(route.all { YardMap.walkable(it) })
            assertTrue((listOf(YardMap.spawn) + route).zipWithNext().all { (a, b) -> a.distance(b) == 1 })
            assertTrue(route.last().distance(target) <= 1)
        }
    }
}
