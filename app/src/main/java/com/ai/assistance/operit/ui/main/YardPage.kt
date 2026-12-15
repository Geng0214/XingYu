package com.ai.assistance.operit.ui.main

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

internal val yardCream = Color(0xfffff7e7)
internal val yardInk = Color(0xff403626)
internal val yardLeaf = Color(0xff315c42)
internal val yardClay = Color(0xff93461d)
internal val yardPaper = Color(0xfff4e8ce)

private enum class YardArea(val title: String) {
    MAP("小院"), FARM("种植"), POND("钓鱼"), GATHER("采集"), CRAFT("工坊"), BAG("背包")
}
internal enum class FishingStage { IDLE, CAST, BITE, EARLY, LATE }

@Composable
internal fun YardPage(
    pet: RoomPet?, atlas: ImageBitmap, working: Boolean, vm: CompanionViewModel, onHome: () -> Unit
) {
    var area by rememberSaveable { mutableStateOf(YardArea.MAP) }
    var data by remember(vm) { mutableStateOf<YardState?>(null) }
    var error by remember(vm) { mutableStateOf<String?>(null) }
    LaunchedEffect(vm) {
        try {
            vm.observeYard().collect { data = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ChatFailure) {
            error = errorText(failure.code)
        } catch (_: Exception) {
            error = errorText("STORAGE")
        }
    }
    BackHandler { if (area == YardArea.MAP || error != null) onHome() else area = YardArea.MAP }
    val message = error
    val yard = data
    when {
        message != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, Modifier.padding(18.dp), color = yardInk)
            Button(onClick = onHome) { Text("回屋") }
        }
        yard == null -> CircularProgressIndicator(color = yardLeaf)
        else -> YardGame(yard, pet, atlas, !working, area, { area = it }, onHome) { vm.playInYard(yard, it) }
    }
}

@Composable
private fun YardGame(
    yard: YardState, pet: RoomPet?, atlas: ImageBitmap, enabled: Boolean, area: YardArea,
    show: (YardArea) -> Unit, onHome: () -> Unit, play: (YardAction) -> Unit
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var gathering by rememberSaveable { mutableIntStateOf(0) }
    var walkTo by remember { mutableStateOf(YardMap.spawn) }
    var cooking by rememberSaveable { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis(), yard.updatedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val destination = when (area) {
        YardArea.FARM -> YardMap.plots[selected]
        YardArea.GATHER -> YardMap.resources[gathering].tile
        YardArea.POND -> YardMap.pier
        YardArea.CRAFT -> if (cooking) YardMap.fire else YardMap.workshop
        YardArea.BAG -> YardMap.bench
        YardArea.MAP -> walkTo
    }

    // 离开池塘会收线，切去后台不能把咬钩时间延长。
    val fishing = remember(area, yard.fishedAt) { FishingLine() }
    LaunchedEffect(fishing, fishing.stage) { fishing.waitForBite() }
    val onMap: (YardCell) -> Unit = { cell ->
        val (x, y) = cell
        val plot = YardMap.plots.indexOfFirst { x in it.x..it.x + 1 && y in it.y..it.y + 1 }
        val point = YardMap.resources.indexOfFirst {
            val tree = it.item == YardItem.WOOD
            abs(x - it.tile.x) <= 1 && y in (it.tile.y - if (tree) 2 else 1)..it.tile.y + 1
        }
        when {
            x in 10..18 && y in 3..9 -> onHome()
            plot >= 0 -> { selected = plot; show(YardArea.FARM) }
            YardMap.pond(x, y) || x in 21..22 && y in 15..17 -> show(YardArea.POND)
            x in 20..21 && y in 8..9 -> { cooking = false; show(YardArea.CRAFT) }
            cell.distance(YardMap.fire) <= 1 -> { cooking = true; show(YardArea.CRAFT) }
            x in 17..18 && y == 13 -> show(YardArea.BAG)
            point >= 0 -> { gathering = point; show(YardArea.GATHER) }
            YardMap.walkable(cell) -> { walkTo = cell; show(YardArea.MAP) }
        }
    }
    val map: @Composable () -> Unit = {
        YardScenery(yard, now, pet, atlas, destination, fishing.stage, onMap)
    }
    val controls: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(area.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
                if (area == YardArea.MAP) {
                    Text("点地图或选择一项活动", style = MaterialTheme.typography.bodySmall, color = yardLeaf)
                    Spacer(Modifier.height(48.dp))
                } else {
                    IconButton(onClick = { show(YardArea.MAP) }) { Icon(Icons.Default.Close, "回到小院地图") }
                }
            }
            key(area) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    when (area) {
                        YardArea.MAP -> {
                            val ready = yard.plots.count { it != null && it.remaining(now) == 0L }
                            val empty = yard.plots.count { it == null }
                            val wait = yard.fishWait(now)
                            val available = YardMap.resources.indices.count { yard.gatherWait(it, now) == 0L }
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                ActivityTile(YardArea.FARM, YardItem.CARROT, "${empty} 块空地 · ${ready} 块成熟") {
                                    selected = when {
                                        ready > 0 -> yard.plots.indexOfFirst { it != null && it.remaining(now) == 0L }
                                        empty > 0 -> yard.plots.indexOf(null)
                                        else -> selected
                                    }
                                    show(YardArea.FARM)
                                }
                                ActivityTile(YardArea.POND, YardItem.FISH,
                                    if (wait == 0L) "鱼儿出没" else yardDuration(wait)) { show(YardArea.POND) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                ActivityTile(YardArea.GATHER, YardItem.BERRY, "${available} 处可采") {
                                    if (available > 0) gathering = YardMap.resources.indices.first { yard.gatherWait(it, now) == 0L }
                                    show(YardArea.GATHER)
                                }
                                ActivityTile(YardArea.CRAFT, YardItem.GRILLED_FISH, "烤鱼 · 做饭 · 织布") {
                                    cooking = true
                                    show(YardArea.CRAFT)
                                }
                            }
                            Text(if (pet == null) "回屋领养小猫后，就能用烤鱼喂它。"
                                else "点草地让${pet.name}散步。钓到鱼后，捡些木材就能在工坊烤鱼。",
                                style = MaterialTheme.typography.bodySmall, color = yardLeaf)
                        }
                        YardArea.FARM -> Planting(yard, now, selected, { selected = it }, enabled, play)
                        YardArea.GATHER -> Gathering(yard, now, gathering, { gathering = it }, enabled, play)
                        YardArea.POND -> Fishing(yard, now, fishing, enabled, play) {
                            cooking = true
                            show(YardArea.CRAFT)
                        }
                        YardArea.CRAFT -> Workshop(yard, cooking, { cooking = it }, enabled, play) {
                            show(YardArea.BAG)
                        }
                        YardArea.BAG -> YardBag(yard, pet, enabled, play)
                    }
                }
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color = yardCream, contentColor = yardInk) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onHome, colors = ButtonDefaults.textButtonColors(contentColor = yardLeaf)) {
                    Icon(Icons.Default.Home, null, Modifier.size(20.dp))
                    Text(" 回屋")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Paid, "金币", Modifier.size(21.dp), tint = Color(0xffa55a19))
                    Text(" ${yard.coins}", fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { show(YardArea.BAG) },
                    colors = ButtonDefaults.textButtonColors(contentColor = yardLeaf)) {
                    Icon(Icons.Default.Inventory2, null, Modifier.size(20.dp))
                    Text(" 背包 ${yard.inventory.values.sum()}")
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val panelWidth = (maxWidth * .37f).coerceIn(285.dp, 448.dp)
                val mapHeight = minOf(maxWidth * .9f, maxHeight * .59f)
                if (maxWidth > maxHeight && maxWidth >= 560.dp) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxHeight()) { map() }
                        Box(Modifier.width(panelWidth)) { controls() }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.height(mapHeight)) { map() }
                        Box(Modifier.weight(1f)) { controls() }
                    }
                }
                YardReceipt(yard, pet, Modifier.align(Alignment.TopCenter).padding(top = 5.dp))
            }
        }
    }
}

@Composable
private fun RowScope.ActivityTile(area: YardArea, item: YardItem, status: String, pick: () -> Unit) {
    Surface(onClick = pick, modifier = Modifier.weight(1f), shape = RoundedCornerShape(17.dp),
        color = yardPaper, contentColor = yardInk) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                YardItemPicture(item, Modifier.size(28.dp))
                Text("  ${area.title}", fontWeight = FontWeight.Bold)
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun YardReceipt(yard: YardState, pet: RoomPet?, modifier: Modifier) {
    var previous by remember { mutableStateOf(yard) }
    var text by remember { mutableStateOf("") }
    // 仅根据已经提交的物品变化给出提示，失败时不会误报收获或扣款。
    LaunchedEffect(yard) {
        val before = previous
        previous = yard
        val gained = YardItem.entries.firstOrNull { yard.stock(it) > before.stock(it) }
        text = when {
            gained != null -> "${gained.title}  +${yard.stock(gained) - before.stock(gained)}"
            yard.coins > before.coins -> "金币  +${yard.coins - before.coins}"
            pet != null && yard.stock(YardItem.GRILLED_FISH) < before.stock(YardItem.GRILLED_FISH) ->
                "${pet.name}吃完了烤鱼，饱食已恢复"
            else -> ""
        }
        delay(2000)
        text = ""
    }
    if (text.isNotEmpty()) Text(text, modifier.background(yardLeaf, RoundedCornerShape(18.dp))
        .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 18.dp, vertical = 7.dp),
        style = MaterialTheme.typography.labelLarge, color = yardCream)
}

private class FishingLine {
    var stage by mutableStateOf(FishingStage.IDLE)
        private set
    private var biteAt = 0L

    suspend fun waitForBite() {
        when (stage) {
            FishingStage.CAST -> {
                delay((biteAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                stage = FishingStage.BITE
            }
            FishingStage.BITE -> {
                delay((biteAt + WINDOW - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                stage = FishingStage.LATE
            }
            else -> Unit
        }
    }

    fun press(onCatch: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        when (stage) {
            FishingStage.CAST, FishingStage.BITE -> {
                stage = when {
                    now < biteAt -> FishingStage.EARLY
                    now >= biteAt + WINDOW -> FishingStage.LATE
                    else -> FishingStage.IDLE
                }
                if (stage == FishingStage.IDLE) onCatch()
            }
            else -> {
                biteAt = now + Random.nextLong(1400, 3500)
                stage = FishingStage.CAST
            }
        }
    }

    companion object { const val WINDOW = 2500L }
}

@Composable
private fun Fishing(
    yard: YardState, now: Long, line: FishingLine, enabled: Boolean, play: (YardAction) -> Unit,
    onCook: () -> Unit
) {
    val wait = yard.fishWait(now)
    val stage = line.stage
    val hint = when {
        wait > 0L -> "下一条鱼还有 ${yardDuration(wait)} 出现"
        stage == FishingStage.CAST -> "鱼漂还在晃，等它下沉……"
        stage == FishingStage.BITE -> "咬钩了，快收竿！"
        stage == FishingStage.EARLY -> "收早了，等鱼漂下沉再试。"
        stage == FishingStage.LATE -> "鱼跑了，下次快一点！"
        else -> "抛竿后，等鱼漂下沉再收竿。"
    }
    Text(hint, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = yardInk,
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    YardButtonAction(when (stage) {
        FishingStage.CAST -> "收竿"
        FishingStage.BITE -> "立即收竿！"
        else -> "抛竿"
    }, enabled && wait == 0L, highlight = stage == FishingStage.BITE) { line.press { play(YardAction.Fish) } }
    Text("鲜鱼 × ${yard.stock(YardItem.FISH)}    木材 × ${yard.stock(YardItem.WOOD)}",
        style = MaterialTheme.typography.bodyMedium)
    TextButton(onClick = onCook, colors = ButtonDefaults.textButtonColors(contentColor = yardLeaf)) {
        Text("去工坊烤鱼")
    }
}
