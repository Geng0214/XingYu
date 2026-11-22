package com.ai.assistance.operit.data.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.Random

/** ST 花括号宏的单趟解析。未知或残缺的宏保持原样；嵌套不展开（参数里的 {{ 不再解析）；结果不回扫，无宏炸弹。 */
object Macros {
    const val MAX_OPTIONS=16
    const val MAX_ROLL=100000
    fun resolve(text:String,charName:String,userName:String,now:Long,zone:ZoneId=ZoneId.systemDefault(),
        chatKey:String="",random:Random=Random()):String {
        if(!text.contains("{{"))return text
        val out=StringBuilder(text.length)
        var i=0
        while(i<text.length) {
            val start=text.indexOf("{{",i)
            if(start<0){out.append(text,i,text.length);break}
            val end=text.indexOf("}}",start+2)
            if(end<0){out.append(text,i,start);out.append(text,start,text.length);break}
            out.append(text,i,start)
            val raw=text.substring(start,end+2)
            val inner=text.substring(start+2,end).trim()
            out.append(if(inner.contains("{{"))raw else eval(inner,charName,userName,now,zone,chatKey,random,raw))
            i=end+2
        }
        return out.toString()
    }

    private fun eval(inner:String,charName:String,userName:String,now:Long,zone:ZoneId,chatKey:String,random:Random,raw:String):String {
        if(inner.startsWith("//"))return ""
        val name=inner.substringBefore(':').trim().lowercase(Locale.US)
        val arg=inner.substringAfter(':', "").trim()
        val instant=Instant.ofEpochMilli(now).atZone(zone)
        return when(name) {
            "char"->charName
            "user"->userName
            "time"->instant.format(DateTimeFormatter.ofPattern("HH:mm"))
            "date"->instant.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
            "weekday"->instant.dayOfWeek.getDisplayName(TextStyle.FULL,Locale.CHINESE)
            "reverse"->arg.reversed()
            "comment"->""
            "random"->pickOptions(arg)?.let {options->options[random.nextInt(options.size)]} ?: raw
            "pick"->pickOptions(arg)?.let {options->options[Math.floorMod((chatKey+"\u0000"+arg).hashCode(),options.size)]} ?: raw
            "roll"->roll(arg,random)?.toString() ?: raw
            else->raw
        }
    }

    private fun pickOptions(arg:String):List<String>? {
        if(arg.isEmpty())return null
        val options=arg.split(',').map(String::trim).filter(String::isNotEmpty)
        if(options.isEmpty()||options.size>MAX_OPTIONS)return null
        return options
    }

    private fun roll(arg:String,random:Random):Int? {
        val bounds=when {
            arg.matches(Regex("[0-9]{1,6}"))->1L to arg.toLong()
            arg.matches(Regex("[0-9]{1,6}\\.\\.[0-9]{1,6}"))->arg.substringBefore("..").toLong() to arg.substringAfter("..").toLong()
            else->return null
        }
        if(bounds.first<1||bounds.second<bounds.first||bounds.second>MAX_ROLL)return null
        return bounds.first.toInt()+random.nextInt((bounds.second-bounds.first+1).toInt())
    }
}
