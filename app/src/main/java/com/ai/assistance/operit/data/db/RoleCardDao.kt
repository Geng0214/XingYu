package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.ai.assistance.operit.data.model.RoleCardMeta

@Dao interface RoleCardDao {
    @Query("SELECT c.* FROM role_card_meta c JOIN roles r ON r.id=c.roleId AND r.spaceId=c.spaceId WHERE r.id=:roleId AND r.spaceId=:spaceId LIMIT 1")
    suspend fun read(roleId:String,spaceId:String):RoleCardMeta?
    @Upsert suspend fun save(meta:RoleCardMeta)
    @Query("DELETE FROM role_card_meta WHERE roleId=:roleId AND spaceId=:spaceId")
    suspend fun deleteRole(roleId:String,spaceId:String)
}
