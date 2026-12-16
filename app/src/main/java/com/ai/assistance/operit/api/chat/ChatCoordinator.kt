package com.ai.assistance.operit.api.chat

import androidx.room.withTransaction
import com.ai.assistance.operit.api.chat.llmprovider.*
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.db.RoomToolInvocationStore
import com.ai.assistance.operit.data.db.ReadingRepository
import com.ai.assistance.operit.core.tools.ToolRequestOwner
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.data.security.Credentials
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.*

interface RequestStore {
    suspend fun prepare(scope: RoleAccessScope, chatId: String, text: String, requestId: String): RequestSnapshot
    suspend fun prepareFollowUp(scope: RoleAccessScope, chatId: String, text: String, requestId: String, previous: ModelConfigData): RequestSnapshot =
        throw ChatFailure("ACCESS")
    suspend fun prepareWithImage(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,requestId:String):RequestSnapshot {
        if(image!=null)throw ChatFailure("VISION_DISABLED")
        return prepare(scope,chatId,text,requestId)
    }
    suspend fun prepareWithContent(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,requestId:String):RequestSnapshot {
        if(material!=null)throw ChatFailure("MATERIAL_TYPE")
        return prepareWithImage(scope,chatId,text,image,requestId)
    }
    suspend fun prepareWithPayload(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,sticker:PromptSticker?,requestId:String):RequestSnapshot {
        if(sticker!=null)throw ChatFailure("STICKER_IMAGE")
        return prepareWithContent(scope,chatId,text,image,material,requestId)
    }
    suspend fun prepareWithQuote(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,sticker:PromptSticker?,quote:MessageQuoteSnapshot?,requestId:String):RequestSnapshot {
        if(quote!=null)throw ChatFailure("QUOTE_UNSUPPORTED")
        return prepareWithPayload(scope,chatId,text,image,material,sticker,requestId)
    }
    suspend fun prepareWithVoice(scope:RoleAccessScope,chatId:String,text:String,voice:PromptVoice?,quote:MessageQuoteSnapshot?,requestId:String):RequestSnapshot {
        if(voice!=null)throw ChatFailure("VOICE_UNSUPPORTED")
        return prepareWithQuote(scope,chatId,text,null,null,null,quote,requestId)
    }
    suspend fun update(snapshot: RequestSnapshot, text: String, state: MessageState, error: String, first: Long, elapsed: Long)
    suspend fun complete(snapshot:RequestSnapshot,text:String,state:MessageState,error:String,first:Long,elapsed:Long) {
        update(snapshot,text,state,error,first,elapsed)
    }
}

class RoomRequestStore(
    private val db: AppDatabase,
    private val timeAwareness: (RoleAccessScope) -> Boolean = { false },
    internal val notes: CoreNotes? = null
) : RequestStore {
    val contexts = PrivateChatContexts(db)
    private suspend fun withNotes(scope: RoleAccessScope, chatId: String, prepare: suspend (CoreSnapshot?) -> RequestSnapshot): RequestSnapshot {
        val role = db.dao().role(scope.roleId) ?: throw ChatFailure("ACCESS")
        if (role.scope() != scope || db.dao().chat(scope.roleId, scope.spaceId, chatId) == null) throw ChatFailure("ACCESS")
        val frozen = if (role.isRaw()) null else withContext(Dispatchers.IO) { notes?.snapshot(scope, chatId) }
        return db.withTransaction { prepare(frozen) }
    }
    override suspend fun prepare(scope:RoleAccessScope,chatId:String,text:String,requestId:String)=prepareWithImage(scope,chatId,text,null,requestId)
    override suspend fun prepareFollowUp(scope: RoleAccessScope, chatId: String, text: String, requestId: String, previous: ModelConfigData): RequestSnapshot = withNotes(scope,chatId) { frozen ->
        val chat = db.dao().chat(scope.roleId, scope.spaceId, chatId) ?: throw ChatFailure("ACCESS")
        val config = db.dao().config(chat.configId) ?: throw ChatFailure("MODEL_CONFIG_CHANGED")
        // The queued text was approved for the previous reply's model service. Check before inserting messages.
        if (config.id != previous.id || config.version != previous.version) throw ChatFailure("MODEL_CONFIG_CHANGED")
        preparePayload(scope, chatId, text, null, null, null, null, null, requestId, frozen)
    }
    override suspend fun prepareWithImage(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,requestId:String)=prepareWithContent(scope,chatId,text,image,null,requestId)
    override suspend fun prepareWithContent(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,requestId:String)=prepareWithPayload(scope,chatId,text,image,material,null,requestId)
    override suspend fun prepareWithPayload(scope: RoleAccessScope, chatId: String, text: String, image:PromptImage?,material:PromptMaterial?,sticker:PromptSticker?, requestId: String): RequestSnapshot = withNotes(scope,chatId) {
        preparePayload(scope,chatId,text,image,material,sticker,null,null,requestId,it)
    }
    override suspend fun prepareWithQuote(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,sticker:PromptSticker?,quote:MessageQuoteSnapshot?,requestId:String):RequestSnapshot = withNotes(scope,chatId) {
        preparePayload(scope,chatId,text,image,material,sticker,null,quote,requestId,it)
    }
    override suspend fun prepareWithVoice(scope:RoleAccessScope,chatId:String,text:String,voice:PromptVoice?,quote:MessageQuoteSnapshot?,requestId:String):RequestSnapshot = withNotes(scope,chatId) {
        preparePayload(scope,chatId,text,null,null,null,voice,quote,requestId,it)
    }
    private suspend fun preparePayload(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,sticker:PromptSticker?,voice:PromptVoice?,quote:MessageQuoteSnapshot?,requestId:String,core:CoreSnapshot?):RequestSnapshot {
        require((text.isNotBlank()||image!=null||material!=null||sticker!=null||voice!=null) && text.length <= 12000)
        // 酒馆正则脚本：用户输入先经脚本替换再入库，存储/展示/提示三者一致；替换后超长拒绝不截断。
        val text=RegexScripts.apply(text,db.regex().read(scope.roleId,scope.spaceId),"user_input")
        require(text.length<=12000)
        require(listOfNotNull(image,material,sticker,voice).size<=1)
        val frozenImage=image?.let {PromptImage(it.mimeType,it.width,it.height,it.sha256,it.data.copyOf()).also(PromptImage::validate)}
        val frozenMaterial=material?.copy()?.also(PromptMaterial::validate)
        val dao = db.dao()
        val chat = dao.chat(scope.roleId,scope.spaceId,chatId) ?: throw ChatFailure("ACCESS")
        val role = dao.role(scope.roleId) ?: throw ChatFailure("ACCESS")
        frozenMaterial?.let {ReadingRepository(db).verifyPassage(scope,it)}
        val config = requireNotNull(dao.config(chat.configId))
        if(frozenImage!=null&&!config.visionEnabled)throw ChatFailure("VISION_DISABLED")
        val candidateSticker=sticker?.copy(data=sticker.data.copyOf())?.also(PromptSticker::validate)
        val frozenSticker=candidateSticker?.let {candidate->
            candidate.sourceAssetId?.let {id->
                val stored=dao.stickerAsset(scope.roleId,scope.spaceId,id)?.promptSticker()?:throw ChatFailure("ACCESS")
                if(stored.displayName!=candidate.displayName||stored.mimeType!=candidate.mimeType||stored.width!=candidate.width||stored.height!=candidate.height||stored.sha256!=candidate.sha256||!stored.data.contentEquals(candidate.data))throw ChatFailure("ACCESS")
            }
            candidate.copy(sourceAssetId=null,data=candidate.data.copyOf())
        }
        val frozenVoice=voice?.let {PromptVoice(it.sampleRate,it.durationMs,it.waveform.copyOf(),it.sha256,it.data.copyOf()).also(PromptVoice::validate)}
        val history = dao.history(scope.roleId,scope.spaceId,chatId)
        val historyAttachments=dao.historyAttachments(scope.roleId,scope.spaceId,chatId)
        val historyMaterials=dao.historyMaterials(scope.roleId,scope.spaceId,chatId)
        val historyStickers=dao.historyStickers(scope.roleId,scope.spaceId,chatId)
        val frozenQuote=quote?.let {candidate->
            val original=history.firstOrNull {it.id==candidate.messageId&&it.state==MessageState.COMPLETE&&it.content.isNotBlank()}?:throw ChatFailure("QUOTE_SOURCE")
            val speaker=if(original.kind=="user")role.selfName() else role.name
            MessageQuoteSnapshot(original.id,speaker,original.content.take(12000))
        }
        val now = maxOf(System.currentTimeMillis(),(history.maxOfOrNull { it.createdAt } ?: 0L)+1)
        // A voice-only turn still needs text for history and the model; the UI renders the bubble instead.
        val storedText=if(text.isBlank()&&frozenVoice!=null)frozenVoice.label() else text
        val resolved = RequestContext.resolve(scope,db.chatIdentity(role),chat,history,storedText,db.worldbook().read(scope.roleId,scope.spaceId),db.relationships().read(scope.roleId,scope.spaceId),historyAttachments,frozenImage,historyMaterials,frozenMaterial,historyStickers,frozenSticker,config.visionEnabled,
            db.memories().read(scope.roleId,scope.spaceId),db.environment().profile(scope.roleId,scope.spaceId),now,plannerEntries=db.planner().readPlanner(scope.roleId,scope.spaceId),cycleRecords=db.planner().readCycles(scope.roleId,scope.spaceId),presets=db.preset().read(scope.roleId,scope.spaceId),
            currentQuote=frozenQuote, timeAware=timeAwareness(scope), coreSnapshot=core)
        val reply = UUID.randomUUID().toString()
        val userId=UUID.randomUUID().toString()
        dao.insertMessages(listOf(
            MessageEntity(userId,chatId,requestId,"user",storedText,MessageState.COMPLETE,now,
                quotedMessageId=frozenQuote?.messageId,quotedSpeaker=frozenQuote?.speaker.orEmpty(),quotedPreview=frozenQuote?.preview.orEmpty()),
            MessageEntity(reply,chatId,requestId,"assistant","",MessageState.QUEUED,now+1,bubbleStyle=role.effectiveReplyStyle())))
        frozenImage?.let {dao.insertAttachment(MessageAttachment(userId,chatId,requestId,it.mimeType,it.width,it.height,it.sha256,it.data.copyOf()))}
        frozenMaterial?.let {dao.insertMaterial(MessageMaterial(userId,chatId,requestId,it.kind,it.displayName,it.sourceUrl,it.mimeType,it.text,it.originalChars,it.truncated,it.sha256))}
        frozenSticker?.let {dao.insertMessageSticker(MessageSticker(userId,chatId,requestId,it.displayName,it.mimeType,it.width,it.height,it.sha256,it.data.copyOf()))}
        frozenVoice?.let {dao.insertMessageVoice(MessageVoice(userId,chatId,requestId,it.sampleRate,it.durationMs,it.waveform.copyOf(),it.sha256,it.data.copyOf()))}
        val tools=if(role.isRaw())emptyList()else RoomToolInvocationStore(db).freeze(ToolRequestOwner(scope,chatId,requestId,reply))
        val snapshot=RequestSnapshot(requestId,chatId,reply,role.copy(),config.copy(),resolved.turns.toList(),scope,tools,resolved.worldbook,resolved.relationships,resolved.memories,resolved.environment,resolved.planner)
        return snapshot
    }
    override suspend fun update(snapshot: RequestSnapshot, text: String, state: MessageState, error: String, first: Long, elapsed: Long) {
        GroupConversations.requirePrivate(snapshot)
        db.dao().updateActive(snapshot.scope.roleId,snapshot.scope.spaceId,snapshot.chatId,snapshot.requestId,snapshot.assistantId,text,state,error,first,elapsed)
    }
    override suspend fun complete(snapshot:RequestSnapshot,text:String,state:MessageState,error:String,first:Long,elapsed:Long)=db.withTransaction {
        GroupConversations.requirePrivate(snapshot)
        // 酒馆正则脚本：AI 输出在入库前替换，气泡展示与后续提示保持一致。
        val text=RegexScripts.apply(text,db.regex().read(snapshot.scope.roleId,snapshot.scope.spaceId),"ai_output")
        // Store the same paragraph boundaries shown by chat bubbles so selection and actions target one visible message.
        val paragraphs=if(state==MessageState.COMPLETE&&snapshot.role.effectiveReplyStyle()=="short")MessageParagraphs.split(text) else emptyList()
        val storedText=paragraphs.firstOrNull()?:text
        val changed=db.dao().updateActive(snapshot.scope.roleId,snapshot.scope.spaceId,snapshot.chatId,snapshot.requestId,snapshot.assistantId,storedText,state,error,first,elapsed)
        // An ownership/terminal-state rejection is not a persisted reply for an awaiting caller.
        if(changed!=1)throw ChatFailure("ACCESS")
        if(changed==1) {
            if(paragraphs.size>1) {
                val baseCreatedAt=System.currentTimeMillis()
                db.dao().insertMessages(paragraphs.drop(1).mapIndexed { index, paragraph ->
                    MessageEntity(UUID.randomUUID().toString(),snapshot.chatId,snapshot.requestId,"assistant",paragraph,MessageState.COMPLETE,baseCreatedAt+index,
                        firstTokenMs=first,elapsedMs=elapsed,bubbleStyle=snapshot.role.effectiveReplyStyle())
                })
            }
            // A completed reply gets one stable reaction; the choice depends only on the message id.
            if(state==MessageState.COMPLETE&&storedText.isNotBlank()) {
                db.dao().saveReaction(MessageReaction(snapshot.assistantId,Reactions.ROLE,Reactions.roleReactionFor(snapshot.assistantId),snapshot.chatId,System.currentTimeMillis()))
            }
        }
    }
}

data class RunningRequest(val scope: RoleAccessScope, val chatId: String, val group:GroupRequestIdentity?=null,
    val thinking:Boolean=false, val followUpAnchor:String?=null)
data class CompletedRequest(val requestId:String,val assistantId:String,val scope:RoleAccessScope,
    val chatId:String,val text:String,val state:MessageState,val errorCode:String)
data class QueuedFollowUp(val id: String, val scope: RoleAccessScope, val chatId: String, val text: String,
    val waiting: Boolean = true)
data class RunningChatSummary internal constructor(
    val scope: RoleAccessScope, val chatId: String, val foreground: Boolean, internal val job: Job
)
private data class RequestHandle(val job:Job,val result:Deferred<CompletedRequest>,val config:ModelConfigData,val accessVersion:Long)

class ChatCoordinator(private val store: RequestStore, private val service: AIService,
    private val credentials: Credentials, private val coroutineScope: CoroutineScope,
    private val accessAllowed:()->Boolean={true},private val accessVersion:()->Long={0},private val clock: () -> Long = { System.nanoTime()/1_000_000 }) {
    private val mutex = Mutex()
    private var active: RequestHandle? = null
    private var activeScope: RoleAccessScope? = null
    private val _running=MutableStateFlow<RunningRequest?>(null)
    val running: StateFlow<RunningRequest?> = _running.asStateFlow()
    private val _busyChat = MutableStateFlow<String?>(null)
    val busyChat: StateFlow<String?> = _busyChat.asStateFlow()
    private val _followUps = MutableStateFlow<Map<String,QueuedFollowUp>>(emptyMap())
    val followUps = _followUps.asStateFlow()
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private val summary = MutableStateFlow<RunningChatSummary?>(null)
    val summarizing = summary.asStateFlow()

    private fun contexts(): PrivateChatContexts {
        if (store !is RoomRequestStore) throw ChatFailure("ACCESS")
        return store.contexts
    }

    private fun requireAccess(epoch: Long) {
        if (!accessAllowed() || accessVersion() != epoch) throw ChatFailure("LOCKED")
    }

    suspend fun chatContext(scope: RoleAccessScope, chatId: String): ChatContextView {
        val epoch = accessVersion()
        requireAccess(epoch)
        return contexts().view(scope, chatId).also { requireAccess(epoch) }
    }

    suspend fun saveChatContext(expected: ChatContextView, settings: ChatContextSettings, retained: List<PendingChatMemory>): ChatContextView =
        mutex.withLock {
            val epoch = accessVersion()
            requireAccess(epoch)
            if (_busyChat.value == expected.chatId || summary.value?.chatId == expected.chatId) {
                throw ChatFailure("MODEL_GENERATION_BUSY")
            }
            contexts().save(expected, settings, retained) { requireAccess(epoch) }
        }

    private suspend fun summarize(work: SummaryWork, epoch: Long): Int {
        val contexts = contexts()
        val check = { requireAccess(epoch) }
        val generated = withContext(Dispatchers.IO) {
            ChatSummary.generate(work, service, credentials, check) { contexts.verify(work) }
        }
        currentCoroutineContext().ensureActive()
        check()
        val count = contexts.commit(work, generated, check)
        if (work.plan.trigger != SummaryTrigger.MANUAL && store is RoomRequestStore) {
            withContext(NonCancellable + Dispatchers.IO) { store.notes?.reset(work.view.role.scope(), work.view.chatId) }
        }
        return count
    }

    suspend fun summarizeNow(expected: ChatContextView): Int = kotlinx.coroutines.coroutineScope {
        val epoch = accessVersion()
        val owner = UUID.randomUUID().toString()
        val task = RunningChatSummary(expected.role.scope(), expected.chatId, true, currentCoroutineContext().job)
        mutex.withLock {
            requireAccess(epoch)
            if (_followUps.value.values.any { it.waiting } || !ModelGenerationGate.acquire(owner)) {
                throw ChatFailure("MODEL_GENERATION_BUSY")
            }
            summary.value = task
        }
        try {
            summarize(contexts().manual(expected), epoch)
        } catch (_: TimeoutCancellationException) {
            throw ChatFailure("TIMEOUT")
        } finally {
            summary.compareAndSet(task, null)
            ModelGenerationGate.release(owner)
        }
    }

    private suspend fun reportSummaryErrors(block: suspend () -> Unit) {
        try { block() }
        catch (_: TimeoutCancellationException) { errors.tryEmit("TIMEOUT") }
        catch (e: CancellationException) { throw e }
        catch (e: ChatFailure) { errors.tryEmit(e.code) }
        catch (_: Exception) { errors.tryEmit("STORAGE") }
    }

    // 回复已提交。总结有独立的失败与取消边界，不能把已完成的回复改成失败或重复入库。
    private suspend fun afterReply(snapshot: RequestSnapshot, epoch: Long): Boolean {
        var transferred = false
        reportSummaryErrors {
            currentCoroutineContext().ensureActive()
            requireAccess(epoch)
            val work = contexts().automatic(snapshot) ?: return@reportSummaryErrors
            currentCoroutineContext().ensureActive()
            requireAccess(epoch)
            if (work.plan.foreground) {
                val task = RunningChatSummary(snapshot.scope, snapshot.chatId, true, currentCoroutineContext().job)
                summary.value = task
                try { summarize(work, epoch) } finally { summary.compareAndSet(task, null) }
            } else if (_followUps.value[snapshot.chatId]?.waiting != true) {
                // 后台任务沿用本轮的生成锁。新发送可以停止它，未提交的轮次仍在下次总结范围内。
                val job = coroutineScope.launch(start = CoroutineStart.LAZY) {
                    reportSummaryErrors { summarize(work, epoch) }
                }
                val task = RunningChatSummary(snapshot.scope, snapshot.chatId, false, job)
                summary.value = task
                job.invokeOnCompletion {
                    summary.compareAndSet(task, null)
                    ModelGenerationGate.release(snapshot.requestId)
                }
                transferred = true
                job.start()
            }
        }
        return transferred
    }

    private suspend fun stopSummary(matches: (RunningChatSummary) -> Boolean) {
        val task = summary.value ?: return
        if (matches(task)) task.job.cancelAndJoin()
    }

    suspend fun send(scope: RoleAccessScope, chatId: String, text: String, image:PromptImage?=null,material:PromptMaterial?=null,sticker:PromptSticker?=null,quote:MessageQuoteSnapshot?=null,voice:PromptVoice?=null): Boolean =
        start(scope,chatId,text,image,material,sticker,quote=quote,voice=voice,allowsFollowUp=true)!=null

    // A frozen store belongs to this request; group and private sends share one lock and job.
    suspend fun sendGroup(groupStore:RequestStore, scope:RoleAccessScope, group:GroupAccessScope, text:String):Boolean =
        start(scope,group.groupId,text,null,null,null,groupStore,group)!=null

    // Keep the exact job handle: a later request in the same chat must never be cancelled or read.
    suspend fun sendAndAwait(scope:RoleAccessScope,chatId:String,text:String):CompletedRequest {
        val handle=start(scope,chatId,text,null,null,null)?:throw ChatFailure("MODEL_GENERATION_BUSY")
        try {
            handle.job.join()
            return handle.result.await()
        } finally {
            withContext(NonCancellable){handle.job.cancelAndJoin()}
        }
    }

    suspend fun queueFollowUp(scope: RoleAccessScope, chatId: String, afterRequestId: String, text: String): Boolean = mutex.withLock {
        require(text.isNotBlank() && text.length <= 12000)
        if (!accessAllowed()) throw ChatFailure("LOCKED")
        val running = _running.value
        val predecessor = active
        if (running == null || running.followUpAnchor != afterRequestId || running.scope != scope || running.chatId != chatId ||
            predecessor == null || !predecessor.job.isActive || predecessor.accessVersion != accessVersion() ||
            _followUps.value.containsKey(chatId)) return@withLock false
        val followUp = QueuedFollowUp(UUID.randomUUID().toString(), scope, chatId, text)
        _followUps.value += chatId to followUp
        coroutineScope.launch { dispatchFollowUp(followUp, predecessor) }
        true
    }

    suspend fun withdrawFollowUp(followUp: QueuedFollowUp): Boolean = mutex.withLock {
        if (!accessAllowed()) throw ChatFailure("LOCKED")
        if (_followUps.value[followUp.chatId]?.id != followUp.id) return@withLock false
        _followUps.value -= followUp.chatId
        true
    }

    suspend fun discardFollowUps(scope: RoleAccessScope, chatId: String? = null) = mutex.withLock {
        _followUps.value = _followUps.value.filterValues { it.scope != scope || (chatId != null && it.chatId != chatId) }
    }

    private suspend fun dispatchFollowUp(followUp: QueuedFollowUp, predecessor: RequestHandle) {
        // Join outside the send lock. Stop and data mutations can hold it while joining this same reply.
        predecessor.job.join()
        val completed = try { predecessor.result.await().state == MessageState.COMPLETE }
        catch (_: Exception) { currentCoroutineContext().ensureActive(); false }
        mutex.withLock {
            val chatId = followUp.chatId
            if (_followUps.value[chatId] != followUp) return@withLock
            if (!accessAllowed() || accessVersion() != predecessor.accessVersion) {
                _followUps.value -= chatId
                return@withLock
            }
            if (!completed) {
                _followUps.value += chatId to followUp.copy(waiting = false)
                return@withLock
            }
            val handle = try {
                startLocked(chatId, store, null, allowsFollowUp = true, permissionVersion = predecessor.accessVersion) { requestId ->
                    store.prepareFollowUp(followUp.scope, chatId, followUp.text, requestId, predecessor.config)
                } ?: throw ChatFailure("MODEL_GENERATION_BUSY")
            } catch (e: CancellationException) { throw e }
              catch (e: ChatFailure) { errors.tryEmit(e.code); null }
              catch (_: IllegalArgumentException) { errors.tryEmit("INPUT"); null }
              catch (_: Exception) { errors.tryEmit("STORAGE"); null }
            if (handle == null) _followUps.value += chatId to followUp.copy(waiting = false)
            else _followUps.value -= chatId
        }
    }

    private suspend fun start(scope:RoleAccessScope,chatId:String,text:String,image:PromptImage?,material:PromptMaterial?,sticker:PromptSticker?, requestStore:RequestStore=store, expectedGroup:GroupAccessScope?=null,quote:MessageQuoteSnapshot?=null,voice:PromptVoice?=null,allowsFollowUp:Boolean=false):RequestHandle? = mutex.withLock {
        if (_followUps.value.values.any { it.waiting }) return@withLock null
        startLocked(chatId, requestStore, expectedGroup, allowsFollowUp) { requestId ->
            if(voice!=null)requestStore.prepareWithVoice(scope,chatId,text,voice,quote,requestId)
            else if(quote!=null)requestStore.prepareWithQuote(scope,chatId,text,image,material,sticker,quote,requestId)
            else when {sticker!=null->requestStore.prepareWithPayload(scope,chatId,text,image,material,sticker,requestId);material!=null->requestStore.prepareWithContent(scope,chatId,text,image,material,requestId);image!=null->requestStore.prepareWithImage(scope,chatId,text,image,requestId);else->requestStore.prepare(scope,chatId,text,requestId)}
        }
    }

    private suspend fun startLocked(chatId: String, requestStore: RequestStore, expectedGroup: GroupAccessScope?, allowsFollowUp: Boolean,
        permissionVersion: Long = accessVersion(), prepare: suspend (String) -> RequestSnapshot): RequestHandle? {
        currentCoroutineContext().ensureActive()
        fun allowed()=accessAllowed()&&accessVersion()==permissionVersion
        if(!allowed())throw ChatFailure("LOCKED")
        if (active?.job?.isActive == true) return null
        stopSummary { !it.foreground }
        if (!allowed()) throw ChatFailure("LOCKED")
        val requestId=UUID.randomUUID().toString()
        if(!ModelGenerationGate.acquire(requestId))return null
        val snapshot = try {
            prepare(requestId).also {if(it.group?.group!=expectedGroup)throw ChatFailure("ACCESS")}
        }
            catch(e:Exception){ModelGenerationGate.release(requestId);throw e}
        if(!allowed()||!currentCoroutineContext().isActive) {
            try {withContext(NonCancellable){requestStore.complete(snapshot,"",MessageState.CANCELLED,"",-1,0)}}
            finally {ModelGenerationGate.release(requestId)}
            currentCoroutineContext().ensureActive()
            throw ChatFailure("LOCKED")
        }
        activeScope = snapshot.scope
        _running.value=RunningRequest(snapshot.scope,chatId,snapshot.group,followUpAnchor=requestId.takeIf { allowsFollowUp })
        _busyChat.value = chatId
        val result=CompletableDeferred<CompletedRequest>()
        val created = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val started = clock()
            var first = -1L
            var persisted = started
            val content = StringBuilder()
            var replied = false
            suspend fun update(state: MessageState, error: String = "") = requestStore.update(snapshot,content.toString(),state,error,first,clock()-started)
            suspend fun complete(state:MessageState,error:String="") {
                requestStore.complete(snapshot,content.toString(),state,error,first,clock()-started)
                result.complete(CompletedRequest(snapshot.requestId,snapshot.assistantId,snapshot.scope,snapshot.chatId,content.toString(),state,error))
            }
            try {
                update(MessageState.WAITING)
                if(!allowed())throw CancellationException("LOCKED")
                val key = credentials.read(snapshot.config.credentialRef,snapshot.config.endpoint)
                // A tool chain can start several HTTP calls; bound the entire reply, including reasoning and tools.
                withTimeout(snapshot.config.timeoutSeconds*1000L) {
                service.sendEvents(snapshot,key).collect { event ->
                    currentCoroutineContext().ensureActive()
                    if(!allowed())throw CancellationException("LOCKED")
                    when(event) {
                        is ChatStreamEvent.Text->{
                            _running.value=_running.value?.copy(thinking=false)
                            content.append(event.value)
                            val firstChunk = first < 0
                            if(firstChunk) first = clock()-started
                            // Persist the first chunk immediately and bounded intervals thereafter, not only at EOF.
                            if(firstChunk || clock()-persisted >= 80) { update(MessageState.GENERATING); persisted=clock() }
                        }
                        is ChatStreamEvent.Reasoning->_running.value=_running.value?.copy(thinking=true)
                        is ChatStreamEvent.RoundEnd->Unit
                    }
                }
                }
                currentCoroutineContext().ensureActive()
                if(!allowed())throw CancellationException("LOCKED")
                complete(MessageState.COMPLETE)
                replied = true
            } catch (e: TimeoutCancellationException) {
                try {withContext(NonCancellable){complete(MessageState.FAILED,"TIMEOUT")}}
                catch (_: Exception) {result.completeExceptionally(ChatFailure("STORAGE"));errors.tryEmit("STORAGE")}
                errors.tryEmit("TIMEOUT")
            } catch (e: CancellationException) {
                try {withContext(NonCancellable) { complete(MessageState.CANCELLED) }}
                catch (_: Exception) {result.completeExceptionally(ChatFailure("STORAGE"));errors.tryEmit("STORAGE")}
                throw e
            } catch (e: Exception) {
                val code = when(e) {is ChatFailure->e.code;is com.ai.assistance.operit.core.tools.ToolFailure->e.code;else->"STORAGE"}
                try { complete(MessageState.FAILED,code) } catch (_: Exception) {result.completeExceptionally(ChatFailure("STORAGE"));errors.tryEmit("STORAGE")}
                errors.tryEmit(code)
            } finally {
                var transferred = false
                try {
                    if (replied && requestStore === store && store is RoomRequestStore && snapshot.group == null && !snapshot.role.isRaw()) {
                        _running.value = _running.value?.copy(thinking = false, followUpAnchor = null)
                        transferred = afterReply(snapshot, permissionVersion)
                    }
                } finally {
                    _busyChat.value = null
                    _running.value = null
                    if (!transferred) ModelGenerationGate.release(requestId)
                }
            }
        }
        created.invokeOnCompletion {failure->if(!result.isCompleted)result.completeExceptionally(failure?:ChatFailure("STORAGE"))}
        val handle = RequestHandle(created, result, snapshot.config, permissionVersion)
        active = handle
        return handle
    }

    private fun pauseFollowUps(matches: (QueuedFollowUp) -> Boolean) {
        _followUps.value = _followUps.value.mapValues { (_, followUp) ->
            if (followUp.waiting && matches(followUp)) followUp.copy(waiting = false) else followUp
        }
    }

    suspend fun cancel(discardFollowUps: Boolean = false) = mutex.withLock {
        if (discardFollowUps) _followUps.value = emptyMap()
        else pauseFollowUps { true }
        active?.job?.cancelAndJoin()
        stopSummary { true }
    }
    suspend fun mutateAll(block:suspend ()->Unit)=mutex.withLock {
        pauseFollowUps { true }
        active?.job?.cancelAndJoin()
        stopSummary { true }
        block()
    }

    suspend fun mutateGroup(scope:GroupAccessScope, block:suspend ()->Unit)=mutex.withLock {
        if(_running.value?.group?.group==scope)active?.job?.cancelAndJoin()
        block()
    }
    suspend fun mutateRoleAndGroups(scope:RoleAccessScope, belongs:suspend (GroupAccessScope)->Boolean, block:suspend ()->Unit)=mutex.withLock {
        val running=_running.value
        pauseFollowUps { it.scope == scope }
        if(running!=null && (running.scope==scope || running.group?.let {belongs(it.group)}==true))active?.job?.cancelAndJoin()
        stopSummary { it.scope == scope }
        block()
    }

    // Hold the same lock used by send until deletion commits; no new request can race into it.
    suspend fun mutate(scope: RoleAccessScope, chatId: String? = null, block: suspend () -> Unit) = mutex.withLock {
        pauseFollowUps { it.scope == scope && (chatId == null || it.chatId == chatId) }
        if(activeScope==scope && (chatId==null || _busyChat.value==chatId)) active?.job?.cancelAndJoin()
        stopSummary { it.scope == scope && (chatId == null || it.chatId == chatId) }
        block()
    }
}
