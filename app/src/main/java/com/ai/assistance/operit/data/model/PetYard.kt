package com.ai.assistance.operit.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "pet_yard")
data class YardSave(@PrimaryKey val slot: Long = 1, val stateJson: String) {
    init { require(slot == 1L) }
}

enum class YardItem(val title: String, val price: Int) {
    CARROT("胡萝卜", 8), TOMATO("番茄", 12), COTTON("棉花", 10),
    WOOD("木材", 4), STONE("石料", 5), BERRY("浆果", 6), FISH("鲜鱼", 18),
    CLOTH("棉布", 28), CARROT_SOUP("胡萝卜汤", 22), TOMATO_SOUP("番茄汤", 30),
    SALAD("田园沙拉", 26), GRILLED_FISH("烤鱼", 28), BERRY_JAM("浆果酱", 18)
}

enum class YardCrop(val item: YardItem, val minutes: Int) {
    CARROT(YardItem.CARROT, 5), TOMATO(YardItem.TOMATO, 10), COTTON(YardItem.COTTON, 15)
}

enum class YardRecipe(val product: YardItem, val costs: Map<YardItem, Int>) {
    CLOTH(YardItem.CLOTH, mapOf(YardItem.COTTON to 2)),
    CARROT_SOUP(YardItem.CARROT_SOUP, mapOf(YardItem.CARROT to 2)),
    TOMATO_SOUP(YardItem.TOMATO_SOUP, mapOf(YardItem.TOMATO to 2)),
    SALAD(YardItem.SALAD, mapOf(YardItem.CARROT to 1, YardItem.TOMATO to 1)),
    GRILLED_FISH(YardItem.GRILLED_FISH, mapOf(YardItem.FISH to 1, YardItem.WOOD to 1)),
    BERRY_JAM(YardItem.BERRY_JAM, mapOf(YardItem.BERRY to 2))
}

data class YardPlot(val crop: YardCrop, val plantedAt: Long, val watered: Boolean = false,
                    val fertilized: Boolean = false) {
    val readyAt: Long get() = plantedAt + (crop.minutes - if (watered) 1 else 0) * 60_000L
    fun remaining(now: Long) = if (fertilized) 0L else (readyAt - now).coerceAtLeast(0L)
    fun progress(now: Long) = (1f - remaining(now).toFloat() / (readyAt - plantedAt)).coerceIn(0f, 1f)
}

sealed interface YardAction {
    data class Plant(val index: Int, val crop: YardCrop) : YardAction
    data class Water(val index: Int) : YardAction
    data class Fertilize(val index: Int) : YardAction
    data class Harvest(val index: Int) : YardAction
    data class Clear(val index: Int) : YardAction
    data class Gather(val index: Int) : YardAction
    data object Fish : YardAction
    data class Craft(val recipe: YardRecipe) : YardAction
    data class Sell(val item: YardItem, val count: Int) : YardAction
    data object FeedFish : YardAction
}

private const val MAX_YARD_TIME = 253402300799999L
private const val CAPACITY = 9999

// 种子数量由正在生长的作物决定，收获或清理一块地时自然归还种子。
data class YardState(
    val plots: List<YardPlot?> = List(6) { null },
    val inventory: Map<YardItem, Int> = YardItem.entries.associateWith { 0 },
    val gatheredAt: List<Long> = List(YardMap.resources.size) { 0L },
    val fishedAt: Long = 0L,
    val coins: Int = 30,
    val updatedAt: Long = 0L
) {
    init {
        require(updatedAt in 0L..MAX_YARD_TIME && coins >= 0)
        require(plots.size == 6 && YardCrop.entries.all { seeds(it) >= 0 })
        require(plots.filterNotNull().all { it.plantedAt in 1..updatedAt && (!it.fertilized || it.watered) })
        require(fishedAt in 0..updatedAt && gatheredAt.size == YardMap.resources.size && gatheredAt.all { it in 0..updatedAt })
        require(inventory.keys == YardItem.entries.toSet() && inventory.values.all { it in 0..CAPACITY })
    }

    fun seeds(crop: YardCrop) = 2 - plots.count { it?.crop == crop }
    fun stock(item: YardItem) = inventory.getValue(item)
    fun fishWait(now: Long) = waitLeft(fishedAt, 60_000L, now)
    fun gatherWait(index: Int, now: Long) = waitLeft(gatheredAt[index], 120_000L, now)
    private fun waitLeft(last: Long, interval: Long, now: Long) =
        if (last == 0L) 0L else (last + interval - now).coerceAtLeast(0L)

    fun canCraft(recipe: YardRecipe) = recipe.costs.all { (item, cost) -> stock(item) >= cost }

    fun act(action: YardAction, now: Long): YardState {
        if (now !in 1..MAX_YARD_TIME || now < updatedAt) throw ChatFailure("YARD_CLOCK")
        val soil = plots.toMutableList()
        val stock = inventory.toMutableMap()
        val resources = gatheredAt.toMutableList()
        var catchTime = fishedAt
        var money = coins
        fun ensure(condition: Boolean) { if (!condition) throw ChatFailure("YARD_CHANGED") }
        fun growing(index: Int): YardPlot {
            val plot = soil[index] ?: throw ChatFailure("YARD_CHANGED")
            ensure(plot.remaining(now) > 0)
            return plot
        }
        fun change(item: YardItem, amount: Int) {
            val total = stock.getValue(item) + amount
            ensure(total >= 0)
            if (total > CAPACITY) throw ChatFailure("YARD_FULL")
            stock[item] = total
        }
        when (action) {
            is YardAction.Plant -> {
                ensure(soil[action.index] == null && seeds(action.crop) > 0)
                soil[action.index] = YardPlot(action.crop, now)
            }
            is YardAction.Water -> {
                val plot = growing(action.index)
                ensure(!plot.watered)
                soil[action.index] = plot.copy(watered = true)
            }
            is YardAction.Fertilize -> {
                val plot = growing(action.index)
                ensure(plot.watered && money >= FERTILIZER_PRICE)
                money -= FERTILIZER_PRICE
                soil[action.index] = plot.copy(fertilized = true)
            }
            is YardAction.Harvest -> {
                val plot = soil[action.index] ?: throw ChatFailure("YARD_CHANGED")
                ensure(plot.remaining(now) == 0L)
                change(plot.crop.item, 3)
                soil[action.index] = null
            }
            is YardAction.Clear -> {
                growing(action.index)
                soil[action.index] = null
            }
            is YardAction.Gather -> {
                ensure(gatherWait(action.index, now) == 0L)
                change(YardMap.resources[action.index].item, 2)
                resources[action.index] = now
            }
            YardAction.Fish -> {
                ensure(fishWait(now) == 0L)
                change(YardItem.FISH, 1)
                catchTime = now
            }
            is YardAction.Craft -> {
                action.recipe.costs.forEach { (item, cost) -> change(item, -cost) }
                change(action.recipe.product, 1)
            }
            is YardAction.Sell -> {
                ensure(action.count in 1..CAPACITY)
                change(action.item, -action.count)
                money = Math.addExact(money, action.item.price * action.count)
            }
            YardAction.FeedFish -> change(YardItem.GRILLED_FISH, -1)
        }
        return YardState(soil, stock, resources, catchTime, money, now)
    }

    companion object { const val FERTILIZER_PRICE = 10 }
}

// 每个地块和采集点只保留当前状态，重新进院时按实际时间结算。
internal object YardCodec {
    const val MAX_BYTES = 8192

    fun encode(state: YardState): String {
        val plots = JSONArray()
        state.plots.forEach { plot ->
            if (plot == null) plots.put(JSONObject.NULL)
            else plots.put(JSONObject().put("crop", plot.crop.name).put("plantedAt", plot.plantedAt)
                .put("watered", plot.watered).put("fertilized", plot.fertilized))
        }
        val items = JSONObject()
        state.inventory.forEach { (item, count) -> items.put(item.name, count) }
        return JSONObject().put("plots", plots).put("inventory", items)
            .put("gatheredAt", JSONArray(state.gatheredAt)).put("fishedAt", state.fishedAt)
            .put("coins", state.coins).put("updatedAt", state.updatedAt).toString()
    }

    fun decode(raw: String): YardState {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val root = PlayJson.objectValue(raw)
        PlayJson.keys(root, "plots", "inventory", "gatheredAt", "fishedAt", "coins", "updatedAt")
        val crops = root.getJSONArray("plots")
        val items = root.getJSONObject("inventory")
        val gathered = root.getJSONArray("gatheredAt")
        require(crops.length() == 6 && gathered.length() == YardMap.resources.size)
        require(items.length() == YardItem.entries.size)
        fun time(value: Any): Long {
            require(value is Int || value is Long)
            return (value as Number).toLong()
        }
        val plots = List(crops.length()) { index ->
            if (crops.isNull(index)) null else {
                val row = crops.getJSONObject(index)
                PlayJson.keys(row, "crop", "plantedAt", "watered", "fertilized")
                YardPlot(YardCrop.valueOf(PlayJson.string(row, "crop")), time(row.get("plantedAt")),
                    row.get("watered") as Boolean, row.get("fertilized") as Boolean)
            }
        }
        return YardState(plots, YardItem.entries.associateWith { PlayJson.integer(items, it.name, 0..CAPACITY) },
            List(gathered.length()) { time(gathered.get(it)) }, time(root.get("fishedAt")),
            PlayJson.integer(root, "coins", 0..Int.MAX_VALUE), time(root.get("updatedAt")))
    }
}
