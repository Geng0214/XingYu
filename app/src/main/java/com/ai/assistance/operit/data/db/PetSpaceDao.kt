package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ai.assistance.operit.data.model.PetCare
import com.ai.assistance.operit.data.model.RoomPet
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.YardAction
import com.ai.assistance.operit.data.model.YardCodec
import com.ai.assistance.operit.data.model.YardSave
import com.ai.assistance.operit.data.model.YardState
import kotlinx.coroutines.flow.Flow

@Dao
abstract class PetSpaceDao {
    @Query("SELECT * FROM pet_space WHERE slot = 1")
    abstract fun observe(): Flow<RoomPet?>

    @Query("SELECT * FROM pet_space WHERE slot = 1")
    abstract suspend fun current(): RoomPet?

    @Insert
    abstract suspend fun adopt(pet: RoomPet)

    @Query("UPDATE pet_space SET coOwnerId = :roleId WHERE slot = 1")
    abstract suspend fun chooseOwner(roleId: String?): Int

    @Update
    protected abstract suspend fun save(pet: RoomPet): Int

    @Query("SELECT * FROM pet_yard WHERE slot = 1")
    abstract suspend fun yard(): YardSave?

    @Query("SELECT * FROM pet_yard WHERE slot = 1")
    abstract fun observeYard(): Flow<YardSave>

    @Insert
    protected abstract suspend fun createYard(yard: YardSave)

    @Update
    protected abstract suspend fun saveYard(yard: YardSave): Int

    @Transaction
    open suspend fun visitYard() {
        if (yard() == null) createYard(YardSave(stateJson = YardCodec.encode(YardState())))
    }

    @Transaction
    open suspend fun play(expected: YardState, action: YardAction, now: Long) {
        val row = checkNotNull(yard())
        val state = YardCodec.decode(row.stateJson)
        if (state != expected) throw ChatFailure("YARD_CHANGED")
        val next = state.act(action, now)
        // 喂烤鱼必须与背包扣除同一笔提交，避免切页或锁屏时只完成一半。
        if (action == YardAction.FeedFish) care(PetCare.FEED, now)
        check(saveYard(row.copy(stateJson = YardCodec.encode(next))) == 1)
    }

    @Transaction
    open suspend fun care(action: PetCare, now: Long) {
        val pet = checkNotNull(current())
        check(save(pet.care(action, now)) == 1)
    }
}

internal object PetSpaceMigration : Migration(43, 44) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 旧事件引用世界，先移除子表。旧家园和合养存档按要求整套清除，不读取旧 JSON。
        db.execSQL("DROP TABLE home_events")
        db.execSQL("DROP TABLE home_world")
        db.execSQL("""CREATE TABLE pet_space (
            slot INTEGER NOT NULL PRIMARY KEY, name TEXT NOT NULL, breed TEXT NOT NULL,
            adoptedAt INTEGER NOT NULL, fedAt INTEGER NOT NULL, bathedAt INTEGER NOT NULL,
            restedAt INTEGER NOT NULL)""")
    }
}

internal object PetYardMigration : Migration(44, 45) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 已领养的小猫和三项照顾时间原样保留，删除角色只解除合养关联。
        db.execSQL("ALTER TABLE pet_space ADD COLUMN coOwnerId TEXT REFERENCES roles(id) ON DELETE SET NULL")
        db.execSQL("CREATE INDEX index_pet_space_coOwnerId ON pet_space(coOwnerId)")
        db.execSQL("CREATE TABLE pet_yard (slot INTEGER NOT NULL PRIMARY KEY, stateJson TEXT NOT NULL)")
    }
}
