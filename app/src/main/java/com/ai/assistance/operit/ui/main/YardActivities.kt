package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.data.model.*

internal fun yardDuration(millis: Long): String {
    val seconds = (millis + 999) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
internal fun YardButtonAction(
    label: String, enabled: Boolean, highlight: Boolean = false, onClick: () -> Unit
) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (highlight) yardClay else yardLeaf,
            contentColor = yardCream, disabledContainerColor = yardPaper, disabledContentColor = yardInk.copy(.62f))) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RowScope.Choice(label: String, chosen: Boolean, pick: () -> Unit) {
    Surface(onClick = pick, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        .semantics { selected = chosen; role = Role.RadioButton }, shape = RoundedCornerShape(13.dp),
        color = if (chosen) yardLeaf else yardPaper, contentColor = if (chosen) yardCream else yardInk) {
        Box(contentAlignment = Alignment.Center) { Text(label, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun StockLine(
    item: YardItem, title: String, detail: String, action: String, enabled: Boolean, press: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        YardItemPicture(item, Modifier.size(35.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = yardInk.copy(.78f))
        }
        FilledTonalButton(onClick = press, enabled = enabled,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = yardPaper, contentColor = yardLeaf,
                disabledContainerColor = yardPaper, disabledContentColor = yardInk.copy(.55f)),
            contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp)) {
            Text(action)
        }
    }
}

@Composable
internal fun Planting(
    yard: YardState, now: Long, index: Int, pick: (Int) -> Unit, enabled: Boolean, play: (YardAction) -> Unit
) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        yard.plots.indices.forEach { i -> Choice("${i + 1}", i == index) { pick(i) } }
    }
    val plot = yard.plots[index]
    if (plot == null) {
        Text("第 ${index + 1} 块田 · 选种子播下，收获后归还种子", style = MaterialTheme.typography.bodySmall)
        YardCrop.entries.forEach { crop ->
            val seeds = yard.seeds(crop)
            StockLine(crop.item, crop.item.title, "${crop.minutes} 分钟成熟 · 余 $seeds 粒", "播种",
                enabled && seeds > 0) { play(YardAction.Plant(index, crop)) }
        }
        return
    }
    val remaining = plot.remaining(now)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        YardItemPicture(plot.crop.item, Modifier.size(36.dp))
        Text(plot.crop.item.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Text(if (remaining == 0L) "已成熟" else "距成熟 ${yardDuration(remaining)}", color = yardLeaf)
    }
    LinearProgressIndicator(progress = { plot.progress(now) }, modifier = Modifier.fillMaxWidth().height(7.dp),
        color = yardLeaf, trackColor = yardPaper)
    if (remaining == 0L) {
        YardButtonAction("收获${plot.crop.item.title} × 3", enabled) { play(YardAction.Harvest(index)) }
    } else {
        if (plot.watered) {
            val price = YardState.FERTILIZER_PRICE
            Text("已浇水，等它长大或购买肥料。", style = MaterialTheme.typography.bodySmall)
            YardButtonAction("施肥立刻成熟 · $price 金币", enabled && yard.coins >= price) {
                play(YardAction.Fertilize(index))
            }
        } else {
            YardButtonAction("浇水 · 提早 1 分钟成熟", enabled) { play(YardAction.Water(index)) }
        }
        var clearing by remember(index, plot) { mutableStateOf(false) }
        TextButton(onClick = { clearing = true }, enabled = enabled,
            colors = ButtonDefaults.textButtonColors(contentColor = yardClay)) { Text("清理这块田") }
        if (clearing) {
            AlertDialog(onDismissRequest = { clearing = false },
                title = { Text("清理第 ${index + 1} 块田？") },
                text = { Text("会归还种子，${plot.crop.item.title}本次的生长进度将被清除。") },
                confirmButton = {
                    TextButton(enabled = enabled, onClick = {
                        clearing = false
                        play(YardAction.Clear(index))
                    }) { Text("确认清理") }
                }, dismissButton = { TextButton(onClick = { clearing = false }) { Text("继续种") } })
        }
    }
}

@Composable
internal fun Gathering(
    yard: YardState, now: Long, index: Int, pick: (Int) -> Unit, enabled: Boolean, play: (YardAction) -> Unit
) {
    val item = YardMap.resources[index].item
    val wait = yard.gatherWait(index, now)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        YardItemPicture(item, Modifier.size(43.dp))
        Column {
            Text("${item.title} × 2", fontWeight = FontWeight.Bold)
            Text("背包已有 ${yard.stock(item)} · 采集后 2 分钟再生", style = MaterialTheme.typography.bodySmall)
        }
    }
    YardButtonAction(if (wait > 0) "再等 ${yardDuration(wait)}" else "采集${item.title}", enabled && wait == 0L) {
        play(YardAction.Gather(index))
    }
    YardMap.resources.indices.chunked(4).forEach { group ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            group.forEach { i ->
                val time = yard.gatherWait(i, now)
                val current = i == index
                Surface(onClick = { pick(i) }, modifier = Modifier.weight(1f).semantics { selected = current },
                    shape = RoundedCornerShape(14.dp), color = if (current) yardLeaf else yardPaper,
                    contentColor = if (current) yardCream else yardInk) {
                    Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val node = YardMap.resources[i]
                        YardItemPicture(node.item, Modifier.size(27.dp))
                        Text(if (time == 0L) node.item.title else yardDuration(time),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Workshop(
    yard: YardState, cooking: Boolean, select: (Boolean) -> Unit, enabled: Boolean,
    play: (YardAction) -> Unit, onBag: () -> Unit
) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Choice("篝火做饭", cooking) { select(true) }
        Choice("工作台", !cooking) { select(false) }
    }
    val recipes = if (cooking) listOf(YardRecipe.GRILLED_FISH, YardRecipe.CARROT_SOUP, YardRecipe.TOMATO_SOUP,
        YardRecipe.SALAD, YardRecipe.BERRY_JAM) else listOf(YardRecipe.CLOTH)
    recipes.forEach { recipe ->
        val product = recipe.product
        val costs = recipe.costs.entries.joinToString("  ") { (item, n) -> "${item.title} ${yard.stock(item)}/$n" }
        StockLine(product, "${product.title} × ${yard.stock(product)}", costs, "制作",
            enabled && yard.canCraft(recipe)) { play(YardAction.Craft(recipe)) }
    }
    TextButton(onClick = onBag, colors = ButtonDefaults.textButtonColors(contentColor = yardLeaf)) {
        Text("去背包喂猫或出售")
    }
}

@Composable
internal fun YardBag(yard: YardState, pet: RoomPet?, enabled: Boolean, play: (YardAction) -> Unit) {
    val items = YardItem.entries.filter { yard.stock(it) > 0 }
    if (items.isEmpty()) {
        Text("背包还是空的。试试去池塘钓鱼，或在田里种些胡萝卜。")
        return
    }
    if (YardItem.GRILLED_FISH in items && pet != null) {
        YardButtonAction("给${pet.name}喂一条烤鱼", enabled) { play(YardAction.FeedFish) }
    }
    items.forEach { item ->
        StockLine(item, "${item.title} × ${yard.stock(item)}", "每份 ${item.price} 金币", "卖一份", enabled) {
            play(YardAction.Sell(item, 1))
        }
    }
}
