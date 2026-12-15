package com.ai.assistance.operit.data.model

import kotlin.math.abs

data class YardCell(val x: Int, val y: Int) {
    fun distance(other: YardCell) = abs(x - other.x) + abs(y - other.y)
}

data class YardResource(val tile: YardCell, val item: YardItem)

// 沿用原小院的 30 × 27 格坐标，画面、点击和小猫的路径使用同一套地形。
object YardMap {
    const val WIDTH = 30
    const val HEIGHT = 27
    val spawn = YardCell(14, 14)
    val plots = List(6) { YardCell(6 + (it % 3) * 3, 12 + (it / 3) * 3) }
    val resources = listOf(
        YardResource(YardCell(4, 8), YardItem.WOOD), YardResource(YardCell(3, 19), YardItem.WOOD),
        YardResource(YardCell(8, 21), YardItem.WOOD), YardResource(YardCell(24, 7), YardItem.WOOD),
        YardResource(YardCell(20, 22), YardItem.STONE), YardResource(YardCell(6, 22), YardItem.STONE),
        YardResource(YardCell(19, 17), YardItem.BERRY), YardResource(YardCell(5, 10), YardItem.BERRY)
    )
    val trees = listOf(YardCell(2, 4), YardCell(5, 3), YardCell(8, 2), YardCell(21, 3),
        YardCell(26, 4), YardCell(28, 9), YardCell(27, 21), YardCell(23, 24), YardCell(12, 24), YardCell(2, 24))
    val fences = (3..9).map { YardCell(it, 6) } + (20..27).map { YardCell(it, 6) } +
        (3..10).map { YardCell(it, 24) } + (17..26).map { YardCell(it, 24) }
    val pier = YardCell(21, 16)
    val bench = YardCell(17, 13)
    val fire = YardCell(17, 20)
    val workshop = YardCell(20, 9)

    fun pond(x: Int, y: Int) = (x - 25) * (x - 25) + (y - 14) * (y - 14) <= 12
    fun path(x: Int, y: Int) = x in 13..15 && y in 9..23 || x in 8..21 && y in 10..11 ||
        x in 14..21 && y in 18..19 || x in 16..21 && y in 13..14

    fun walkable(tile: YardCell): Boolean {
        val (x, y) = tile
        return x in 1 until WIDTH - 1 && y in 2 until HEIGHT - 1 &&
            !(x in 10..18 && y in 3..9) && !pond(x, y) &&
            plots.none { x in it.x..it.x+1 && y in it.y..it.y+1 } &&
            resources.none { it.tile == tile } && tile !in trees && tile !in fences &&
            tile != fire && !(y == workshop.y && x in workshop.x..workshop.x + 1) &&
            !(y == bench.y && x in bench.x..bench.x + 1)
    }

    // 点作物或树木时停在旁边，点空地或栈桥则走到该格。
    fun route(start: YardCell, target: YardCell): List<YardCell> {
        val stopDistance = if (walkable(target)) 0 else 1
        val queue = ArrayDeque<YardCell>()
        val previous = mutableMapOf(start to start)
        queue.add(start)
        while (queue.isNotEmpty()) {
            val cell = queue.removeFirst()
            if (cell.distance(target) <= stopDistance) {
                val result = mutableListOf<YardCell>()
                var cursor = cell
                while (cursor != start) {
                    result.add(cursor)
                    cursor = previous.getValue(cursor)
                }
                return result.asReversed()
            }
            val (x, y) = cell
            for (next in listOf(YardCell(x, y - 1), YardCell(x + 1, y), YardCell(x, y + 1), YardCell(x - 1, y))) {
                if (next !in previous && walkable(next)) {
                    previous[next] = cell
                    queue.add(next)
                }
            }
        }
        return emptyList()
    }
}
