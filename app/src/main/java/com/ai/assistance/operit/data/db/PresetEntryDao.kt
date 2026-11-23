package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.ai.assistance.operit.data.model.PresetEntry
import kotlinx.coroutines.flow.Flow

@Dao interface PresetEntryDao {
    @Query("SELECT p.* FROM preset_entries p JOIN roles r ON r.id=p.roleId AND r.spaceId=p.spaceId WHERE r.id=:roleId AND r.spaceId=:spaceId ORDER BY p.sort,p.id")
    fun observe(roleId:String,spaceId:String):Flow<List<PresetEntry>>
    @Query("SELECT p.* FROM preset_entries p JOIN roles r ON r.id=p.roleId AND r.spaceId=p.spaceId WHERE r.id=:roleId AND r.spaceId=:spaceId ORDER BY p.sort,p.id")
    suspend fun read(roleId:String,spaceId:String):List<PresetEntry>
    @Upsert suspend fun save(entry:PresetEntry)
    @Query("DELETE FROM preset_entries WHERE id=:id AND roleId=:roleId AND spaceId=:spaceId AND version=:version")
    suspend fun delete(roleId:String,spaceId:String,id:String,version:Long):Int
    @Query("DELETE FROM preset_entries WHERE roleId=:roleId AND spaceId=:spaceId")
    suspend fun deleteRole(roleId:String,spaceId:String)
}
