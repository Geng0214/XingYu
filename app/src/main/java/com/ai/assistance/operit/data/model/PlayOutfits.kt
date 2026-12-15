package com.ai.assistance.operit.data.model

import org.json.JSONObject

// 只用于剧情和漫游已保存的服装快照，独立于宠物家园。
enum class StoryOutfit(val title:String) { APRON("围裙"), SUN_HAT("太阳帽"), GARDEN_SUIT("田园服") }

data class PlayOutfits(val user:StoryOutfit?,val role:StoryOutfit?) {
    fun encode()=JSONObject().put("user",user?.name?:JSONObject.NULL).put("role",role?.name?:JSONObject.NULL)
    fun observation()=JSONObject().put("user",user?.title?:JSONObject.NULL).put("role",role?.title?:JSONObject.NULL)
    fun description()="本次穿搭 · 我：${user?.title?:"未选择"} · 角色：${role?.title?:"未选择"}"
    companion object {
        internal fun decode(value:JSONObject):PlayOutfits {
            PlayJson.keys(value,"user","role")
            fun item(key:String):StoryOutfit?=if(value.get(key)===JSONObject.NULL)null else StoryOutfit.valueOf(PlayJson.string(value,key))
            return PlayOutfits(item("user"),item("role"))
        }
    }
}
