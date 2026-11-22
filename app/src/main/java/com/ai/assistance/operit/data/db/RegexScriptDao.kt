package com.ai.assistance.operit.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.ai.assistance.operit.data.model.RegexScript

@Dao interface RegexScriptDao {
    @Query("SELECT s.* FROM regex_scripts s JOIN roles r ON r.id=s.roleId AND r.spaceId=s.spaceId WHERE r.id=:roleId AND r.spaceId=:spaceId ORDER BY s.sort,s.id")
    suspend fun read(roleId:String,spaceId:String):List<RegexScript>
    @Upsert suspend fun save(script:RegexScript)
    @Query("DELETE FROM regex_scripts WHERE id=:id AND roleId=:roleId AND spaceId=:spaceId AND version=:version")
    suspend fun delete(roleId:String,spaceId:String,id:String,version:Long):Int
    @Query("DELETE FROM regex_scripts WHERE roleId=:roleId AND spaceId=:spaceId")
    suspend fun deleteRole(roleId:String,spaceId:String)
}
