package com.ai.assistance.operit.ui.main

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.ai.assistance.operit.R
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.delay
import kotlin.math.sin

private const val TILE = 32
private val bark = Color(0xff654734)
private val pine = Color(0xff336047)
private val straw = Color(0xffffe198)
private val shade = Color(0x44304b31)

// 复用小院原图集，世界坐标始终按每格 32 像素绘制。整幅地图等比缩放，触点按同一格网还原。
@Composable
internal fun YardScenery(
    yard: YardState, now: Long, pet: RoomPet?, atlas: ImageBitmap,
    destination: YardCell, fishing: FishingStage, onTap: (YardCell) -> Unit
) {
    val town = ImageBitmap.imageResource(R.drawable.yard_town)
    val farm = ImageBitmap.imageResource(R.drawable.yard_farm)
    val tap by rememberUpdatedState(onTap)
    val phase = rememberInfiniteTransition(label = "小院").animateFloat(
        initialValue = 0f, targetValue = 1f, label = "水面",
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing))
    )
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xff739d5b)), contentAlignment = Alignment.Center) {
        val unit = minOf(maxWidth / YardMap.WIDTH, maxHeight / YardMap.HEIGHT)
        Box(Modifier.size(unit * YardMap.WIDTH, unit * YardMap.HEIGHT).clipToBounds()
            .semantics { contentDescription = "小院地图，左边是田地，右边是池塘，上方是家" }
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val x = (p.x * YardMap.WIDTH / size.width).toInt()
                    val y = (p.y * YardMap.HEIGHT / size.height).toInt()
                    tap(YardCell(x, y))
                }
            }) {
            // 静态地形不随水面、猫咪和倒计时重绘。
            Canvas(Modifier.matchParentSize().graphicsLayer()) { world { ground(town, farm) } }
            Canvas(Modifier.matchParentSize().graphicsLayer()) {
                world {
                    YardMap.resources.forEachIndexed { i, node ->
                        resource(town, farm, node.tile, node.item, yard.gatherWait(i, now) == 0L)
                    }
                    YardMap.plots.forEachIndexed { i, cell -> plot(farm, cell, yard.plots[i], now) }
                }
            }
            Canvas(Modifier.matchParentSize()) {
                world { water(phase.value, fishing, yard.fishWait(now) == 0L) }
            }
            if (pet != null) {
                var cell by remember { mutableStateOf(YardMap.spawn) }
                LaunchedEffect(destination) {
                    YardMap.route(cell, destination).forEach {
                        cell = it
                        delay(145)
                    }
                }
                val x = animateFloatAsState(cell.x.toFloat(), tween(145, easing = LinearEasing), label = "走动横坐标")
                val y = animateFloatAsState(cell.y.toFloat(), tween(145, easing = LinearEasing), label = "走动纵坐标")
                RoomKitten(atlas, pet.breed, PetCare.REST, { phase.value }, { 0f },
                    Modifier.offset {
                        IntOffset((unit * (x.value - .95f)).roundToPx(), (unit * (y.value - 1.48f)).roundToPx())
                    }.size(unit * 2.9f, unit * 2.4f))
            }
            Canvas(Modifier.matchParentSize()) {
                world {
                    if (destination != YardMap.spawn) {
                        val (x, y) = destination
                        val width = if (destination in YardMap.plots) 64 else 32
                        val pos = Offset(x * 32f - 2, y * 32f - 2)
                        val area = Size(width + 4f, width + 4f)
                        drawRect(pine, pos, area, style = Stroke(7f))
                        drawRect(straw, pos, area, style = Stroke(4f))
                    }
                }
            }
        }
    }
}

private fun DrawScope.world(draw: DrawScope.() -> Unit) {
    withTransform({
        scale(size.width / (YardMap.WIDTH * TILE), size.height / (YardMap.HEIGHT * TILE), Offset.Zero)
    }, draw)
}

private fun DrawScope.tile(atlas: ImageBitmap, id: Int, x: Int, y: Int, w: Int = 32, h: Int = 32) {
    drawImage(atlas, srcOffset = IntOffset(id % 12 * 16, id / 12 * 16), srcSize = IntSize(16, 16),
        dstOffset = IntOffset(x, y), dstSize = IntSize(w, h), filterQuality = FilterQuality.None)
}

private fun DrawScope.block(color: Color, x: Int, y: Int, w: Int, h: Int) {
    drawRect(color, Offset(x.toFloat(), y.toFloat()), Size(w.toFloat(), h.toFloat()))
}

private fun DrawScope.ground(town: ImageBitmap, farm: ImageBitmap) {
    for (y in 0 until YardMap.HEIGHT) for (x in 0 until YardMap.WIDTH) {
        val left = x * TILE
        val top = y * TILE
        tile(town, 0, left, top)
        val seed = (x * 73 + y * 137) % 41
        if (seed < 8) tile(town, 1, left, top)
        if (seed == 10) tile(town, 2, left, top)
        if (x == 0 || y < 2 || x == YardMap.WIDTH - 1 || y == YardMap.HEIGHT - 1)
            block(shade, left, top, 32, 32)
        if (YardMap.path(x, y)) {
            val col = when {
                !YardMap.path(x - 1, y) -> 0
                !YardMap.path(x + 1, y) -> 2
                else -> 1
            }
            val row = when {
                !YardMap.path(x, y - 1) -> 1
                !YardMap.path(x, y + 1) -> 3
                else -> 2
            }
            tile(town, row * 12 + col, left, top)
        }
        if (YardMap.pond(x, y)) {
            val bank = Color(0xffd0da9c)
            block(Color(0xff79adb3), left, top, 32, 32)
            if (!YardMap.pond(x - 1, y)) block(bank, left, top, 5, 32)
            if (!YardMap.pond(x + 1, y)) block(bank, left + 27, top, 5, 32)
            if (!YardMap.pond(x, y - 1)) block(bank, left, top, 32, 5)
            if (!YardMap.pond(x, y + 1)) block(bank, left, top + 27, 32, 5)
        }
    }
    YardMap.fences.forEach { tile(town, 81, it.x * TILE, it.y * TILE) }
    YardMap.trees.forEach { resource(town, farm, it, YardItem.WOOD, true) }

    block(shade, 320, 298, 288, 30)
    for (y in 3..9) for (x in 10..18) {
        val col = when (x) { 10 -> 4; 18 -> 6; else -> 5 }
        val id = when {
            y >= 7 -> when (x) { 10 -> 72; 18 -> 75; else -> 73 }
            y == 3 -> 48 + col
            else -> 60 + col
        }
        tile(town, id, x * TILE, y * TILE)
    }
    tile(town, 84, 352, 256)
    tile(town, 84, 544, 256)
    tile(town, 85, 448, 256, 32, 64)
    block(bark, 518, 86, 14, 36)
    block(Color(0xffd5b17d), 516, 82, 18, 6)

    val oak = Color(0xffc28b58)
    for (plank in 0 until 8) {
        val y = (YardMap.pier.y - 1) * TILE + plank * 12
        block(bark, 665, y, 60, 12)
        block(oak, 668, y, 54, 9)
        block(straw, 669, y, 52, 2)
    }
    for (cell in listOf(YardMap.workshop, YardMap.bench)) {
        val x = cell.x * TILE
        val y = cell.y * TILE
        block(bark, x + 5, y + 15, 5, 19)
        block(bark, x + 54, y + 15, 5, 19)
        block(bark, x, y, 64, 27)
        block(oak, x + 3, y + 3, 58, 13)
        block(straw, x + 3, y + 19, 58, 5)
        if (cell == YardMap.workshop) {
            tile(farm, 72, x + 12, y - 23)
            tile(farm, 73, x + 32, y - 19)
        }
    }
    val fireX = YardMap.fire.x * TILE
    val fireY = YardMap.fire.y * TILE
    block(bark, fireX - 7, fireY + 18, 46, 12)
    block(oak, fireX - 3, fireY + 21, 37, 5)
    block(Color(0xffb54625), fireX, fireY, 32, 21)
    block(Color(0xffef8734), fireX + 5, fireY - 10, 21, 30)
    block(straw, fireX + 10, fireY + 3, 11, 17)
}

private fun DrawScope.resource(town: ImageBitmap, farm: ImageBitmap, cell: YardCell, item: YardItem, ready: Boolean) {
    val x = cell.x * TILE
    val y = cell.y * TILE
    when (item) {
        YardItem.WOOD -> if (ready) {
            block(shade, x - 10, y + 18, 52, 14)
            block(bark, x + 9, y - 12, 14, 40)
            block(Color(0xffc28b58), x + 12, y - 10, 5, 36)
            if ((cell.x + cell.y) % 2 == 0) tile(town, 5, x - 24, y - 67, 80, 80)
            else tile(farm, 15, x - 16, y - 60, 64, 80)
        } else {
            block(bark, x + 7, y + 18, 20, 12)
            block(Color(0xffca9562), x + 7, y + 16, 20, 7)
        }
        YardItem.STONE -> tile(farm, if (ready) 89 else 77, x - 6, y - 9, 44, 44)
        YardItem.BERRY -> tile(farm, if (ready) 78 else 39, x - 6, y - 9, 44, 44)
        else -> error("无效采集点")
    }
}

private fun DrawScope.plot(farm: ImageBitmap, cell: YardCell, plot: YardPlot?, now: Long) {
    val x = cell.x * TILE
    val y = cell.y * TILE
    block(bark, x - 2, y - 2, 68, 68)
    block(if (plot?.watered == true) Color(0xff78513e) else Color(0xffac744d), x, y, 64, 64)
    repeat(6) { block(shade, x + 3, y + it * 10 + 4, 58, 4) }
    if (plot == null) {
        block(straw, x + 29, y + 19, 6, 26)
        block(straw, x + 19, y + 29, 26, 6)
        return
    }
    val stage = (plot.progress(now) * 4).toInt()
    val sprite = when (plot.crop) {
        YardCrop.CARROT -> 4 + stage
        YardCrop.TOMATO -> 36 + intArrayOf(4, 4, 5, 6, 8)[stage]
        YardCrop.COTTON -> 48 + intArrayOf(4, 5, 6, 6, 8)[stage]
    }
    repeat(4) {
        val sx = x + it % 2 * 32
        val sy = y + it / 2 * 32 - 6
        tile(farm, sprite, sx, sy)
        if (stage == 4 && plot.crop == YardCrop.COTTON) {
            block(Color.White, sx + 6, sy + 9, 10, 10)
            block(Color.White, sx + 15, sy + 6, 11, 11)
        }
    }
    val done = stage == 4
    block(bark, x, y + 60, 64, 8)
    block(if (done) straw else Color(0xff96cfb1), x, y + 61, (64 * plot.progress(now)).toInt(), 6)
    if (done) {
        block(straw, x + 52, y - 12, 6, 20)
        block(straw, x + 45, y - 5, 20, 6)
    }
}

private fun DrawScope.water(phase: Float, fishing: FishingStage, ready: Boolean) {
    val angle = phase * 6.2831855f
    for (x in 22..28) for (y in 11..17) if (YardMap.pond(x, y)) {
        val drift = sin(angle + x * .6f + y)
        block(Color(0xffb4dedd), x * TILE + 9 + (drift * 4).toInt(), y * TILE + 12, 11, 3)
    }
    val bite = fishing == FishingStage.BITE
    if (fishing == FishingStage.CAST || bite) {
        drawLine(bark, Offset(696f, 515f), Offset(752f, 437f), 6f)
        val bob = if (bite) 485 + (sin(angle * 8) * 6).toInt() else 473 + (sin(angle) * 4).toInt()
        drawLine(Color.White, Offset(752f, 437f), Offset(800f, bob.toFloat()), 2f)
        drawOval(Color(0xffc2ece3), Offset(773f, bob - 7f), Size(54f, 16f), style = Stroke(3f))
        block(Color.White, 794, bob - 10, 12, 10)
        block(Color(0xffd45134), 794, bob - 19, 12, 9)
        if (bite) {
            block(straw, 795, bob - 73, 10, 27)
            block(straw, 795, bob - 39, 10, 10)
        }
    } else if (ready) {
        val x = 804 + (sin(angle) * 33).toInt()
        block(Color(0xff46838b), x, 440, 30, 14)
        block(Color(0xff46838b), x - 7, 437, 7, 20)
        block(Color.White, x + 22, 443, 4, 4)
    }
}
