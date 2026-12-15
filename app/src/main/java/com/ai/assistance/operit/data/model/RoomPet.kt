package com.ai.assistance.operit.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CatBreed(val suggested: String) {
    CLOUD("团子"), SUN("小满"), RAIN("雨点")
}

enum class PetCare(val room: String, val action: String, val need: String, val hours: Int) {
    FEED("餐厅", "喂食", "饱食", 12),
    BATH("卫生间", "洗澡", "清洁", 36),
    REST("卧室", "休息", "精力", 18)
}

// 家园属于本机。只记录最近一次照顾的时间，房间切换和动画帧都不写库。
@Entity(
    tableName = "pet_space",
    foreignKeys = [ForeignKey(entity = RoleEntity::class, parentColumns = ["id"],
        childColumns = ["coOwnerId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index(value = ["coOwnerId"])]
)
data class RoomPet(
    @PrimaryKey val slot: Long = 1,
    val name: String,
    val breed: CatBreed,
    val adoptedAt: Long,
    val fedAt: Long = 0,
    val bathedAt: Long = 0,
    val restedAt: Long = 0,
    val coOwnerId: String? = null
) {
    init {
        require(slot == 1L && name == name.trim() && name.isNotEmpty() && name.length <= 12 && name.none(Char::isISOControl))
        require(coOwnerId == null || coOwnerId.isNotBlank() && coOwnerId.length <= 128)
        require(adoptedAt in 1..MAX_TIME)
        require(listOf(fedAt, bathedAt, restedAt).all { it == 0L || it in adoptedAt..MAX_TIME })
    }

    fun lastTime(care: PetCare) = when (care) {
        PetCare.FEED -> fedAt
        PetCare.BATH -> bathedAt
        PetCare.REST -> restedAt
    }

    fun value(care: PetCare, now: Long): Int {
        val last = lastTime(care)
        val elapsed = (now - maxOf(last, adoptedAt)).coerceAtLeast(0L)
        val initial = if (last == 0L) 70 else 100
        return (initial - elapsed / (care.hours * 36_000L)).coerceAtLeast(0L).toInt()
    }

    fun care(action: PetCare, now: Long): RoomPet {
        if (now < maxOf(adoptedAt, fedAt, bathedAt, restedAt) || now > MAX_TIME) throw ChatFailure("PET_CLOCK")
        return when (action) {
            PetCare.FEED -> copy(fedAt = now)
            PetCare.BATH -> copy(bathedAt = now)
            PetCare.REST -> copy(restedAt = now)
        }
    }

    companion object {
        private const val MAX_TIME = 253402300799999L
    }
}
