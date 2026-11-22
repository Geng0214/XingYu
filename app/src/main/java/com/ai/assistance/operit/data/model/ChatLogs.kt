package com.ai.assistance.operit.data.model

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class ChatLogMessage(val speaker:String,val isUser:Boolean,val text:String,val createdAt:Long,val swipes:List<String>)
data class ChatLogFile(val userName:String,val characterName:String,val messages:List<ChatLogMessage>)

sealed interface ChatLogResult {
    data class Success(val file:ChatLogFile):ChatLogResult
    data class Rejected(val reason:String):ChatLogResult
}

/** SillyTavern 聊天记录（jsonl）的解析与序列化。行内字段缺失、超限或系统行一律拒绝，不截断。 */
object ChatLogs {
    const val MAX_BYTES=2*1024*1024
    const val MAX_LINES=2000
    const val MAX_TEXT=65536
    const val MAX_SWIPES=8
    const val MAX_NAME=128
    private const val DATE_PATTERN="yyyy-MM-dd'T'HH'@'mm'@'ssSSS"

    fun parse(bytes:ByteArray):ChatLogResult {
        if(bytes.size>MAX_BYTES)return ChatLogResult.Rejected("聊天记录超过 2 MB")
        val text=try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch(_:Exception){return ChatLogResult.Rejected("聊天记录不是 UTF-8 文本")}
        val lines=text.split('\n').map(String::trim).filter(String::isNotEmpty)
        if(lines.isEmpty())return ChatLogResult.Rejected("聊天记录为空")
        if(lines.size>MAX_LINES+1)return ChatLogResult.Rejected("聊天记录 ${lines.size-1} 行，超出 $MAX_LINES 行上限")
        val meta=try {JSONObject(lines.first())} catch(_:Exception){return ChatLogResult.Rejected("首行不是 JSON 元数据")}
        val userName=meta.optString("user_name").trim()
        val characterName=meta.optString("character_name").trim()
        if(userName.isEmpty()||characterName.isEmpty())return ChatLogResult.Rejected("首行缺少 user_name 或 character_name")
        if(userName.length>MAX_NAME||characterName.length>MAX_NAME)return ChatLogResult.Rejected("说话人名字超出 $MAX_NAME 字上限")
        val messages=mutableListOf<ChatLogMessage>()
        for(i in 1 until lines.size) {
            val row=try {JSONObject(lines[i])} catch(_:Exception){return ChatLogResult.Rejected("第 ${i+1} 行不是 JSON 对象")}
            if(row.optBoolean("is_system",false))return ChatLogResult.Rejected("第 ${i+1} 行是系统消息，当前版本不导入")
            val speaker=row.optString("name").trim()
            if(speaker.isEmpty())return ChatLogResult.Rejected("第 ${i+1} 行缺少说话人")
            val value=row.optString("mes")
            if(value.isEmpty())return ChatLogResult.Rejected("第 ${i+1} 行没有正文")
            if(value.length>MAX_TEXT)return ChatLogResult.Rejected("第 ${i+1} 行正文超出 $MAX_TEXT 字上限")
            val date=row.optString("create_date")
            val createdAt=try {
                SimpleDateFormat(DATE_PATTERN,Locale.US).parse(date)?.time ?: throw Exception()
            } catch(_:Exception){return ChatLogResult.Rejected("第 ${i+1} 行日期不是酒馆格式（yyyy-MM-ddTHH@mm@ssSSS）")}
            val swipes=buildList {
                val array=row.optJSONArray("swipes")?:JSONArray()
                if(array.length()>MAX_SWIPES)return ChatLogResult.Rejected("第 ${i+1} 行 swipes 超出 $MAX_SWIPES 条上限")
                for(k in 0 until array.length())add(array.optString(k))
            }
            if(swipes.any {it.length>MAX_TEXT})return ChatLogResult.Rejected("第 ${i+1} 行 swipes 正文超出 $MAX_TEXT 字上限")
            messages+=ChatLogMessage(speaker,row.optBoolean("is_user",false),value,createdAt,swipes)
        }
        return ChatLogResult.Success(ChatLogFile(userName,characterName,messages.toList()))
    }

    fun serialize(file:ChatLogFile,startedAt:Long):ByteArray {
        val format=SimpleDateFormat(DATE_PATTERN,Locale.US)
        val stamp=format.format(startedAt)
        val meta=JSONObject().put("user_name",file.userName).put("character_name",file.characterName).put("create_date",stamp)
        val rows=StringBuilder(meta.toString()).append('\n')
        file.messages.forEach {message->
            val row=JSONObject().put("name",message.speaker).put("is_user",message.isUser).put("is_system",false)
                .put("send_date",format.format(message.createdAt)).put("create_date",format.format(message.createdAt))
                .put("mes",message.text).put("swipes",JSONArray(message.swipes)).put("swipe_id",0)
            rows.append(row.toString()).append('\n')
        }
        return rows.toString().toByteArray(Charsets.UTF_8)
    }
}
