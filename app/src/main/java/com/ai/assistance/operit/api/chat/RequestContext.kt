package com.ai.assistance.operit.api.chat

import com.ai.assistance.operit.data.model.*

object RequestContext {
    const val TEXT_LIMIT = 64_000

    data class Resolved(val turns:List<PromptTurn>,val worldbook:WorldbookSelection,val relationships:RelationshipSelection,
        val memories:MemorySelection=MemorySelection("",emptyList(),0),val environment:EnvironmentSelection=EnvironmentSelection(),val planner:PlannerSelection=PlannerSelection(),
        val historyRounds: Int = 0) {
        val systemInstruction:String get()=turns.filter {it.role=="system"}.joinToString("\n\n"){it.content}
    }
    // The editor preview and every real send/retry use exactly the same system prompt builder.
    fun systemPrompt(role:RoleEntity):String {
        if(role.isRaw())return ""
        val identity=role.prompt+UserPersona.instruction(role)
        return if(role.replyStyle=="short")identity+"\n\n回复格式：像即时聊天一样自然交流。通常回复 1–5 条简短消息，每条独立成段，条与条之间用一个空行分隔。不要加编号或角色名前缀，不要为了分段拆散一句话。需要详细解释或代码时可保持完整。保持 AI 身份，不虚构真实转账、通话或现实行动。"else identity
    }
    fun build(scope: RoleAccessScope, role: RoleEntity, chat: ChatEntity, history: List<MessageEntity>, text: String,
        entries:List<WorldbookEntry> = emptyList(),relationships:List<RelationshipEntry> = emptyList(),memories:List<MemoryEntry> = emptyList(),
        context:PrivateChatContext=PrivateChatContextJson.decode(chat.privateContextJson)):List<PromptTurn> =
        resolve(scope,role,chat,history,text,entries,relationships,memories=memories,context=context).turns
    fun resolve(scope:RoleAccessScope,role:RoleEntity,chat:ChatEntity,history:List<MessageEntity>,text:String,entries:List<WorldbookEntry>,relationships:List<RelationshipEntry> = emptyList(),
        attachments:List<MessageAttachment> = emptyList(),currentImage:PromptImage? = null,materials:List<MessageMaterial> = emptyList(),currentMaterial:PromptMaterial? = null,
        stickers:List<MessageSticker> = emptyList(),currentSticker:PromptSticker? = null,includeVisuals:Boolean = true,
    memories:List<MemoryEntry> = emptyList(),environmentProfile:EnvironmentProfile?=null,now:Long=System.currentTimeMillis(),deviceZone:java.time.ZoneId=java.time.ZoneId.systemDefault(),
    random:java.util.Random=java.util.Random(),
    plannerEntries:List<PlannerEntry> = emptyList(),cycleRecords:List<CycleRecord> = emptyList(),
    presets:List<PresetEntry> = emptyList(),context:PrivateChatContext=PrivateChatContextJson.decode(chat.privateContextJson),
    currentQuote:MessageQuoteSnapshot?=null, timeAware: Boolean = false,
    coreSnapshot: CoreSnapshot? = null, memoryTokenBudget: Int = if (coreSnapshot == null) 600 else coreSnapshot.limits.daily):Resolved {
        if(role.scope()!=scope || chat.roleId!=role.id || history.any { it.chatId!=chat.id }) throw ChatFailure("ACCESS")
        if(presets.any {it.roleId!=scope.roleId || it.spaceId!=scope.spaceId})throw ChatFailure("ACCESS")
        require((text.isNotBlank()||currentImage!=null||currentMaterial!=null||currentSticker!=null) && text.length<=12000)
        require(listOfNotNull(currentImage,currentMaterial,currentSticker).size<=1)
        currentImage?.validate()
        currentMaterial?.validate()
        currentSticker?.validate()
        val historyById=history.associateBy {it.id}
        // 引用属于当前请求，不能挤占用户本次输入的 12,000 字额度，也不能随被引用的旧轮次移出。
        val quotePrefix = if (currentQuote == null) "" else {
            val original = historyById[currentQuote.messageId] ?: throw ChatFailure("QUOTE_SOURCE")
            val speaker = if (original.kind == "user") role.selfName() else role.name
            if (original.state != MessageState.COMPLETE || original.content.take(12000) != currentQuote.preview ||
                currentQuote.speaker != speaker) throw ChatFailure("QUOTE_SOURCE")
            "引用消息（$speaker）：\n${currentQuote.preview}\n\n用户回复：\n"
        }
        val recallText = quotePrefix + text
        attachments.forEach {attachment->
            val owner=historyById[attachment.messageId]
            if(owner==null||owner.chatId!=attachment.chatId||owner.requestId!=attachment.requestId||owner.kind!="user")throw ChatFailure("ACCESS")
            attachment.promptImage().validate()
        }
        materials.forEach {material->
            val owner=historyById[material.messageId]
            if(owner==null||owner.chatId!=material.chatId||owner.requestId!=material.requestId||owner.kind!="user")throw ChatFailure("ACCESS")
            material.promptMaterial().validate()
        }
        stickers.forEach {sticker->
            val owner=historyById[sticker.messageId]
            if(owner==null||owner.chatId!=sticker.chatId||owner.requestId!=sticker.requestId||owner.kind!="user")throw ChatFailure("ACCESS")
            sticker.promptSticker().validate()
        }
        val payloadIds=listOf(attachments.map {it.messageId}.toSet(),materials.map {it.messageId}.toSet(),stickers.map {it.messageId}.toSet())
        if(payloadIds.indices.any {a->payloadIds.indices.any {b->a<b&&payloadIds[a].intersect(payloadIds[b]).isNotEmpty()}})throw ChatFailure("ACCESS")
        val timeline = PrivateTimeline(chat.id, history, context)
        val raw=role.isRaw()
        val coreText = if (raw || coreSnapshot == null) "" else coreSnapshot.prompt(scope, chat.id, memoryTokenBudget)
        // 宏解析上下文：角色人设、开场白、世界书注入与用户输入在进入提示前统一替换；残缺或未知宏保持原样。
        val macros={value:String->Macros.resolve(value,role.name,role.selfName(),now,deviceZone,chat.id,random)}
        val greeting=if(raw||chat.openingMessage.isEmpty()) emptyList() else listOf(PromptTurn("assistant",macros(chat.openingMessage)))
        val relations=Relationships.select(scope,chat,relationships,raw)
        if(environmentProfile!=null&&environmentProfile.scope()!=scope)throw ChatFailure("ACCESS")
        val environment=Environments.select(environmentProfile,raw,now,deviceZone)
        val environmentInstruction=environment.instruction.takeIf {it.isNotEmpty()}?.let {"\n\n环境信息（由用户明确开启，只描述请求冻结时的本机时间或已保存天气）：\n$it"}.orEmpty()
        val planner=PlannerRecords.select(scope,plannerEntries,cycleRecords,raw,now)
        // 世界书「前于角色」段放在角色提示之前，「后于角色」段紧随其后，其余指令顺序不变。
        // 预设提示词：前于角色段整体位于世界书前于角色段之前；原味模式与关闭条目不注入；内容过宏解析。
        val presetBlocks=presets.filter {it.enabled&&!raw}.sortedWith(compareBy<PresetEntry>{it.sort}.thenBy{it.id})
        val presetBefore=presetBlocks.filter {it.position=="before"}.joinToString(""){"\n\n【${it.title}】\n${macros(it.content)}"}
        val presetAfter=presetBlocks.filter {it.position=="after"}.joinToString(""){"\n\n【${it.title}】\n${macros(it.content)}"}
        val rolePrompt = macros(systemPrompt(role))
        val current = PromptTurn("user", listOf(quotePrefix + macros(text), currentSticker?.label().orEmpty())
            .filter { it.isNotEmpty() }.joinToString("\n\n"),
            listOfNotNull(currentImage, currentSticker?.takeIf { includeVisuals }?.promptImage()), listOfNotNull(currentMaterial))
        val stickerByMessage = stickers.associateBy { it.messageId }
        val imageByMessage = attachments.associateBy { it.messageId }
        val materialByMessage = materials.associateBy { it.messageId }
        val users = timeline.window.mapNotNull { it.user?.id }
        val visualIds = if (includeVisuals) users.filter { it in imageByMessage || it in stickerByMessage }
            .takeLast(StickerAssets.HISTORY_VISUALS).toSet() else emptySet()
        val materialIds = users.filter { it in materialByMessage }.takeLast(TextMaterials.HISTORY_MATERIALS).toSet()
        fun historyTurn(message: MessageEntity): PromptTurn {
            val sticker = stickerByMessage[message.id]?.promptSticker()
            val image = imageByMessage[message.id]?.takeIf { message.id in visualIds }?.promptImage()
            val material = materialByMessage[message.id]?.takeIf { message.id in materialIds }?.promptMaterial()
            val omitted = buildList {
                if (message.id in imageByMessage && image == null) add("[较早图片未再次上传]")
                materialByMessage[message.id]?.takeIf { material == null }?.let { add("[较早资料未再次上传：${it.displayName}]") }
            }
            val content = listOf(message.content, sticker?.label().orEmpty(), omitted.joinToString("\n"))
                .filter { it.isNotEmpty() }.joinToString("\n\n")
            return PromptTurn(message.kind, content, listOfNotNull(image, sticker?.takeIf { message.id in visualIds }?.promptImage()),
                listOfNotNull(material))
        }

        // 预算按整轮结算。当前输入、开场白及受保护轮次不可拆开，附件与其所属消息一同进出窗口。
        val rounds = timeline.window.map { it.messages.map(::historyTurn) }
        val timeInstruction = com.ai.assistance.operit.proactive.PrivateTimeAwareness.instruction(
            timeAware, role, chat, history, now, deviceZone)
        val costs = rounds.map { round -> round.sumOf { it.modelText().length.toLong() } }
        var historyCost = costs.sum()
        var first = 0
        var retained = users.size
        val loreSeed = random.nextLong()
        while (true) {
            // 历史窗口变化时重新判定召回和世界书，避免已移出的关键词仍然触发注入。
            val visible = timeline.window.subList(first, rounds.size).flatMap { it.messages }
            val loreRandom = java.util.Random(loreSeed)
            val worldbook = Worldbook.select(scope, chat, visible, recallText.takeLast(12000), entries, raw, random = loreRandom)
            fun lore(value: String) = Macros.resolve(value, role.name, role.selfName(), now, deviceZone, chat.id, loreRandom)
            val query = (visible.takeLast(6).map { it.content } + recallText).joinToString("\n").takeLast(Memories.RECALL_QUERY_LIMIT)
            val selected = Memories.select(scope, memories, raw, query = query, now = now, recall = context.settings.memoryRecall,
                core = coreText, tokenBudget = memoryTokenBudget)
            val instructions = buildString {
                append(presetBefore)
                append(lore(worldbook.beforeInstruction))
                if (isNotEmpty() && rolePrompt.isNotEmpty()) append("\n\n")
                append(rolePrompt)
                append(lore(worldbook.afterInstruction))
                append(presetAfter)
                append(relations.instruction)
                append(selected.instruction)
                append(environmentInstruction)
                append(timeInstruction)
                append(planner.instruction)
            }
            val depthTurns = worldbook.depthTurns.sortedByDescending { it.depth }
                .map { it.depth to PromptTurn(it.role, lore(it.content)) }
            val available = TEXT_LIMIT - instructions.length - greeting.sumOf { it.content.length } -
                current.modelText().length - depthTurns.sumOf { it.second.content.length }
            if (historyCost > available) {
                // 接近召回扫描范围时，每移走一轮就重算注入预算。旧关键词失效后，保护区可能恰好放得下。
                do {
                    if (first == rounds.size) throw ChatFailure("CONTEXT_LIMIT")
                    if (timeline.window[first].user != null) {
                        if (retained == timeline.protectedRounds) throw ChatFailure("CONTEXT_LIMIT")
                        retained--
                    }
                    historyCost -= costs[first++]
                } while (historyCost > available && first < rounds.size - 6 &&
                    (timeline.window[first].user == null || retained > maxOf(Worldbook.DEFAULT_SCAN_DEPTH, timeline.protectedRounds)))
                continue
            }
            val turns = buildList {
                if (instructions.isNotEmpty()) add(PromptTurn("system", instructions))
                addAll(greeting)
                for (index in first until rounds.size) addAll(rounds[index])
                add(current)
                for ((depth, turn) in depthTurns) add((size - depth).coerceIn(1, size), turn)
            }
            if (turns.sumOf { turn -> turn.images.sumOf { it.data.size } } >
                (MessageImages.HISTORY_IMAGES + 1) * MessageImages.MAX_STORED) throw ChatFailure("CONTEXT_LIMIT")
            return Resolved(turns, worldbook, relations, selected, environment, planner, retained)
        }
    }
}
