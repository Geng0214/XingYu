package com.ai.assistance.operit.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName="regex_scripts",indices=[Index(value=["roleId","spaceId"])])
data class RegexScript(@PrimaryKey val id:String,val roleId:String,val spaceId:String,val chatId:String?,
    val name:String,val findRegex:String,val replaceText:String,val placement:String,
    val disabled:Boolean,val sort:Int,val version:Long=1) {
    fun scope()=RoleAccessScope(roleId,spaceId)
}

/** 酒馆式正则脚本：按角色挂载、可限定会话；替换串支持 $N 组引用；模式在保存时预编译，坏模式进不了库。 */
object RegexScripts {
    const val MAX_ENTRIES=32
    const val NAME_LIMIT=80
    const val FIND_LIMIT=2000
    const val REPLACE_LIMIT=8000
    val PLACEMENTS=setOf("user_input","ai_output")

    fun validate(name:String,findRegex:String,replaceText:String,placement:String,sort:Int,chatId:String?) {
        require(name.isNotBlank()&&name.length<=NAME_LIMIT&&name.none(Char::isISOControl))
        require(findRegex.length in 1..FIND_LIMIT)
        Regex(findRegex)
        require(replaceText.length<=REPLACE_LIMIT&&'\u0000' !in replaceText)
        require(placement in PLACEMENTS)
        require(sort in 0..1000)
        require(chatId==null||chatId.isNotBlank())
    }

    /** 按 sort 升序串行应用；替换串里的 $N 组引用由 Regex.replace 原生支持。 */
    fun apply(text:String,scripts:List<RegexScript>,placement:String):String {
        var out=text
        scripts.filter {it.placement==placement&&!it.disabled}.sortedWith(compareBy<RegexScript>{it.sort}.thenBy{it.id})
            .forEach {script->out=Regex(script.findRegex).replace(out,script.replaceText)}
        return out
    }
}
