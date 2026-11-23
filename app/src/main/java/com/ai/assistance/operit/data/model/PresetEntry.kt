package com.ai.assistance.operit.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName="preset_entries",indices=[Index(value=["roleId","spaceId"])])
data class PresetEntry(@PrimaryKey val id:String,val roleId:String,val spaceId:String,
    val title:String,val content:String,val position:String,val sort:Int,val enabled:Boolean,val version:Long=1) {
    fun scope()=RoleAccessScope(roleId,spaceId)
}

/** 预设提示词条目：角色域的固定提示块，前于/后于角色人设，按 sort 升序注入。 */
object PresetEntries {
    const val MAX_ENTRIES=32
    const val TITLE_LIMIT=80
    const val CONTENT_LIMIT=4000
    const val SORT_LIMIT=1000
    val POSITIONS=setOf("before","after")

    fun validate(title:String,content:String,position:String,sort:Int) {
        require(title.isNotBlank()&&title.length<=TITLE_LIMIT&&title.none(Char::isISOControl))
        require(content.isNotBlank()&&content.length<=CONTENT_LIMIT&&'\u0000' !in content)
        require(position in POSITIONS)
        require(sort in 0..SORT_LIMIT)
    }
}
