package com.ai.assistance.operit.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONObject
import java.util.Random

@Entity(tableName="worldbook_entries",indices=[Index(value=["roleId","spaceId"])])
data class WorldbookEntry(@PrimaryKey val id:String,val roleId:String,val spaceId:String,
    val chatId:String?,val title:String,val content:String,val trigger:String,val keywords:String,
    val enabled:Boolean,val priority:Int,val version:Long=1,
    @ColumnInfo(defaultValue="{}") val extensions:String="{}") {
    fun scope()=RoleAccessScope(roleId,spaceId)
}

data class WorldbookDecision(val id:String,val version:Long,val title:String,val reason:String,val characters:Int,val tokens:Int=0)
data class WorldbookDepthTurn(val depth:Int,val role:String,val content:String)
data class WorldbookSelection(val instruction:String,val decisions:List<WorldbookDecision>,val characters:Int,
    val usedTokens:Int=0,val depthTurns:List<WorldbookDepthTurn> = emptyList(),
    val beforeInstruction:String="",val afterInstruction:String="")

/** ST 世界书条目规则：来自导入卡的 extensions（V2）或条目级字段（V3），未知键忽略，边界在这里收紧。 */
data class EntryRules(val position:Int,val depth:Int,val role:String,val secondaryKeys:List<String>,
    val selectiveLogic:Int,val probability:Int,val useProbability:Boolean,val preventRecursion:Boolean,
    val excludeRecursion:Boolean,val useRegex:Boolean)

/** SillyTavern 位置语义：0 前于角色、4 按深度；1/2/3/5/6（后于角色、作者注释上下、示例消息上下）无独立落点，统一按「后于角色」处理——差异记录在兼容边界文档。 */
object WorldbookRules {
    const val MAX_JSON=8192
    val POSITIONS=0..6
    val LOGIC=0..3
    val ROLES=setOf("system","user","assistant")
    fun parse(extensions:String):EntryRules {
        require(extensions.length<=MAX_JSON)
        val o=try {JSONObject(extensions)} catch(_:Exception){throw ChatFailure("WORLDBOOK_FORMAT")}
        val secondary=buildList {
            val a=o.optJSONArray("secondary_keys")?:return@buildList
            for(i in 0 until a.length()) {val v=a.optString(i).trim();if(v.isNotEmpty())add(v)}
        }
        val position=o.optInt("position",1)
        require(position in POSITIONS)
        val role=o.optString("role","system")
        require(role in ROLES)
        val logic=o.optInt("selectiveLogic",0)
        require(logic in LOGIC)
        val probability=o.optInt("probability",100)
        require(probability in 0..100)
        return EntryRules(position,o.optInt("depth",4).coerceIn(0,32),role,
            secondary.also{require(it.size<=20&&it.all{k->k.length<=80})},logic,probability,
            o.optBoolean("useProbability",o.has("probability")),o.optBoolean("prevent_recursion",false),
            o.optBoolean("exclude_recursion",false),o.optBoolean("use_regex",false))
    }
}

/** Literal, bounded matching; recursion is loop-bounded and content stays data, never an executable program. */
object Worldbook {
    const val MAX_ENTRIES=64
    const val CONTENT_LIMIT=4000
    const val MAX_RECURSION=10
    const val DEFAULT_SCAN_DEPTH=4
    const val MAX_REGEX_TARGET=4000
    /** 预算按 token 计；估算器确定性，用于预算控制而非模型分词。 */
    const val BUDGET=2048
    private const val HEADER="\n\n当前角色空间的世界书设定："
    fun keywords(text:String)=text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()

    /** 确定性 token 估算：CJK／全角字符按 1，其余每 4 个字符按 1。 */
    fun tokens(text:String):Int {
        var cjk=0;var other=0
        text.forEach {c->if(c.code>=0x2E80||Character.isHighSurrogate(c))cjk++ else other++}
        return cjk+(other+3)/4
    }

    fun validate(title:String,content:String,trigger:String,keys:String,priority:Int,extensions:String="{}") {
        require(title.isNotBlank()&&title.length<=80&&title.none(Char::isISOControl))
        require(content.isNotBlank()&&content.length<=CONTENT_LIMIT&&'\u0000' !in content)
        require(trigger in setOf("always","keywords")&&priority in 0..100)
        require(keys.length<=1620)
        val parsed=keywords(keys)
        require(parsed.size<=20&&parsed.all {it.length<=80&&it.none(Char::isISOControl)})
        require(trigger!="keywords"||parsed.isNotEmpty())
        val rules=WorldbookRules.parse(extensions)
        // 正则键在保存时就编译一遍，坏模式进不了库。
        if(rules.useRegex)parsed.forEach {Regex(it,RegexOption.IGNORE_CASE)}
        listOf(title,content,keys).forEach {text->
            var i=0
            while(i<text.length) {
                val c=text[i++]
                if(Character.isHighSurrogate(c)){require(i<text.length&&Character.isLowSurrogate(text[i]));i++}
                else require(!Character.isLowSurrogate(c))
            }
        }
    }

    private fun hit(entry:WorldbookEntry,rules:EntryRules,scan:List<String>):Boolean {
        if(entry.trigger=="always")return true
        val primary=keywords(entry.keywords).any {key->scan.any {line->
            if(rules.useRegex)Regex(key,RegexOption.IGNORE_CASE).containsMatchIn(line.take(MAX_REGEX_TARGET))
            else line.contains(key,ignoreCase=true)}}
        if(!primary)return false
        if(rules.secondaryKeys.isEmpty())return true
        val matched=rules.secondaryKeys.map {key->scan.any {line->
            if(rules.useRegex)Regex(key,RegexOption.IGNORE_CASE).containsMatchIn(line.take(MAX_REGEX_TARGET))
            else line.contains(key,ignoreCase=true)}}
        return when(rules.selectiveLogic) {
            0->matched.any {it}          // AND ANY
            1->!matched.all {it}         // NOT ALL
            2->!matched.any {it}         // NOT ANY
            else->matched.all {it}       // AND ALL
        }
    }

    fun select(scope:RoleAccessScope,chat:ChatEntity,history:List<MessageEntity>,text:String,entries:List<WorldbookEntry>,
        raw:Boolean=false,random:Random=Random(),scanDepth:Int=DEFAULT_SCAN_DEPTH):WorldbookSelection {
        if(chat.roleId!=scope.roleId||history.any {it.chatId!=chat.id}||entries.any {it.scope()!=scope})throw ChatFailure("ACCESS")
        require(text.length<=12000&&entries.size<=MAX_ENTRIES&&entries.map {it.id}.distinct().size==entries.size)
        require(scanDepth in 1..20)
        val complete=history.filter {it.kind=="assistant"&&it.state==MessageState.COMPLETE}.map {it.requestId}.toSet()
        // Only recent user turns trigger lore: generated lore and assistant replies cannot trigger more entries.
        val initial=listOf(text)+history.filter {it.kind=="user"&&it.requestId in complete}.takeLast(scanDepth).map {it.content}
        val ordered=entries.sortedWith(compareBy<WorldbookEntry>{it.priority}.thenBy{it.id})
        val rules=ordered.associate {it.id to WorldbookRules.parse(it.extensions)}
        val reasons=linkedMapOf<String,WorldbookDecision>()
        fun decide(entry:WorldbookEntry,reason:String,block:String="",blockTokens:Int=0) {
            reasons[entry.id]=WorldbookDecision(entry.id,entry.version,entry.title,reason,block.length,blockTokens)
        }
        val activated=linkedSetOf<String>()
        var usedTokens=0;var chars=0
        val scan=ArrayDeque(initial)
        var pass=0
        while(pass<=MAX_RECURSION) {
            var progressed=false
            for(entry in ordered) {
                if(entry.id in activated)continue
                val rule=rules.getValue(entry.id)
                val state=when {
                    raw->"raw_mode"; !entry.enabled->"disabled"; entry.chatId!=null&&entry.chatId!=chat.id->"other_chat"
                    pass>0&&rule.excludeRecursion->"recursion"
                    else->""
                }
                if(state.isNotEmpty()) {decide(entry,state);continue}
                // exclude_recursion 的语义：只能被初始扫描激活；由其他条目内容（同轮或后续轮）喂进来的命中一律算递归。
                val hitNow=hit(entry,rule,scan.toList())
                val hitInitial=hit(entry,rule,initial)
                if(hitNow&&!hitInitial&&rule.excludeRecursion) {decide(entry,"recursion");continue}
                if(!hitNow) {decide(entry,"no_match");continue}
                if(rule.useProbability&&random.nextInt(100)>=rule.probability) {decide(entry,"probability");continue}
                val blockTokens=tokens(entry.content)+2
                if(usedTokens+blockTokens>BUDGET) {decide(entry,"budget");continue}
                activated+=entry.id;usedTokens+=blockTokens;chars+=entry.content.length+entry.title.length
                if(!rule.preventRecursion)scan.addLast(entry.content)
                progressed=true
                decide(entry,"included","【${entry.title}】\n${entry.content}",blockTokens)
            }
            pass++
            if(!progressed||activated.size==entries.size)break
        }
        val included=ordered.filter {it.id in activated}
        val beforeBlock=included.filter {rules.getValue(it.id).position==0}.joinToString(""){"\n\n【${it.title}】\n${it.content}"}
        val afterBlock=included.filter {rules.getValue(it.id).position!=0&&rules.getValue(it.id).position!=4}.joinToString(""){"\n\n【${it.title}】\n${it.content}"}
        // atDepth 按（深度,角色）合并成一条；按位置过滤而非深度键，避免常驻条目的默认深度混入。
        val depthTurns=included.map {it to rules.getValue(it.id)}.filter {it.second.position==4}
            .groupBy {it.second.depth to it.second.role}
            .map {(key,list)->WorldbookDepthTurn(key.first,key.second,HEADER+list.joinToString(""){"\n\n【${it.first.title}】\n${it.first.content}"})}
        val instruction=if(activated.isEmpty())"" else HEADER+beforeBlock+afterBlock
        val decisions=ordered.mapNotNull {reasons[it.id]}
        // 组装侧用 before/after（after 段自带标头，插在角色提示之后）；instruction 保留完整可读视图。
        val afterInstruction=if(afterBlock.isEmpty())"" else HEADER+afterBlock
        return WorldbookSelection(instruction,decisions,chars,usedTokens,depthTurns,beforeBlock,afterInstruction)
    }
}
