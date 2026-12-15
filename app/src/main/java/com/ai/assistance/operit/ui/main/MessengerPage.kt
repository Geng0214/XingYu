package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import android.animation.ValueAnimator
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ai.assistance.operit.data.model.*
import com.ai.assistance.operit.api.image.PublicImageSource
import com.ai.assistance.operit.api.audio.MessageVoicePlayer
import com.ai.assistance.operit.data.db.GroupInboxRow
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Shared with the page-plugin snapshot so a role keeps the same avatar colour and initial in every surface.
internal val roleAvatarPalette=listOf(0xFF95566F.toInt(),0xFF487366.toInt(),0xFF4F7398.toInt(),0xFF756195.toInt())
internal fun roleAvatarArgb(id:String):Int {
    val hash=id.hashCode().toLong().let { if(it<0)-it else it }
    return roleAvatarPalette[(hash%roleAvatarPalette.size).toInt()]
}
internal fun roleInitial(name:String)=if(name.isEmpty())"AI" else name.substring(0,name.offsetByCodePoints(0,1))

@Composable internal fun RoleAvatar(name: String, id: String, size: Dp=48.dp) {
    val tint=Color(roleAvatarArgb(id))
    val initial=roleInitial(name)
    Box(Modifier.size(size).clip(RoundedCornerShape(size*0.32f)).background(Brush.linearGradient(listOf(tint,lerp(tint,Color.Black,0.12f)))),contentAlignment=Alignment.Center) {
        Text(initial,color=Color.White,fontSize=(size.value*0.40).sp,fontWeight=FontWeight.Medium)
    }
}

@Composable internal fun ColumnScope.MessengerPage(state: CompanionState,vm: CompanionViewModel,onService:(ServiceScreen)->Unit,onRoles:()->Unit,onMoments:()->Unit,onEditRole:(String)->Unit,inbox:InboxNavigation,onMessageRecovery:(String)->Unit,onMessageImagePick:(RoleAccessScope,String)->Unit,onMessageFilePick:(RoleAccessScope,String)->Unit,onReadingFilePick:(RoleAccessScope)->Unit,onStickerPick:(RoleAccessScope)->Unit,onWallpaperPick:(RoleAccessScope)->Unit,onPortraitPick:(RoleAccessScope,String)->Unit,openActivityChatId:String?=null,openActivityType:String?=null,openActivityId:String?=null,onActivityOpened:()->Unit={}) {
    var contactToStart by remember { mutableStateOf<RoleEntity?>(null) }
    var connectionRequired by remember { mutableStateOf(false) }
    var forwardingMessage by remember { mutableStateOf<String?>(null) }
    var pendingForwardDraft by remember { mutableStateOf<ForwardDraft?>(null) }
    // A contact row owns its private conversation; tapping it reopens that conversation.
    val openContact: (RoleEntity, ConversationCard?) -> Unit = { role, card ->
        when {
            card != null -> vm.selectChat(role.scope(), card.chatId)
            state.configs.isEmpty() -> connectionRequired = true
            role.defaultConfigId != null && state.configs.any { it.id == role.defaultConfigId } ->
                vm.createChat(role.scope(), role.defaultConfigId)
            else -> contactToStart = role
        }
    }
    if(state.groupEditor!=null){GroupEditorPage(state,vm,state.groupEditor.original,vm::closeGroupEditor);return}
    if(connectionRequired)AlertDialog(
        onDismissRequest={connectionRequired=false},
        title={Text("先添加模型服务")},
        text={Text("当前还没有已保存的模型服务。填好服务地址和 API Key 后，就可以和角色聊天。")},
        confirmButton={TextButton(onClick={connectionRequired=false;onService(ServiceScreen.MODELS)}){Text("添加模型服务")}},
        dismissButton={TextButton(onClick={connectionRequired=false}){Text("暂不")}}
    )
    if(state.group!=null)key(state.group.selectionId){GroupConversationPage(state,vm)}
    else if(state.chatId==null) InboxPage(state,vm,inbox,onRoles,onEditRole,{vm.beginGroupEditor(null)},openContact,onMoments) else key(state.chatId) { ConversationPage(state,vm,onService,onMessageRecovery,onMessageImagePick,onMessageFilePick,onReadingFilePick,onStickerPick,onWallpaperPick,onPortraitPick,openActivityChatId,openActivityType,openActivityId,onActivityOpened,pendingForwardDraft,{pendingForwardDraft=null},{forwardingMessage=it}) }
    forwardingMessage?.let {forwardedText->AlertDialog(
        onDismissRequest={forwardingMessage=null},
        title={Text("转发到聊天")},
        text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("选择目标聊天。转发内容会先放入输入框，由你确认后发送。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            state.inbox.forEach {card->TextButton(onClick={
                pendingForwardDraft=ForwardDraft(RoleAccessScope(card.roleId,card.spaceId),card.chatId,"转发消息：\n$forwardedText")
                forwardingMessage=null
                vm.selectChat(RoleAccessScope(card.roleId,card.spaceId),card.chatId)
            },modifier=Modifier.fillMaxWidth()) {Text("${card.roleName} · ${card.title}",maxLines=1,overflow=TextOverflow.Ellipsis)} }
            if(state.inbox.isEmpty())Text("还没有可转发到的聊天。",modifier=Modifier.padding(vertical=16.dp))
        }},confirmButton={TextButton(onClick={forwardingMessage=null}){Text("取消")}}
    )}
    contactToStart?.let { role -> NewConversationDialog(state,role,{contactToStart=null}) { config ->
        vm.createChat(role.scope(),config)
        contactToStart=null
    } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun InboxPage(state: CompanionState,vm: CompanionViewModel,inbox:InboxNavigation,onRoles:()->Unit,onEditRole:(String)->Unit,onCreateGroup:()->Unit,onOpenContact:(RoleEntity,ConversationCard?)->Unit,onMoments:()->Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChatDeleteRequest?>(null) }
    var deletingRole by remember { mutableStateOf<RoleDeleteRequest?>(null) }
    var menuRoleId by remember { mutableStateOf<String?>(null) }
    BackHandler(searching){search="";searching=false}
    val listState = rememberLazyListState()
    val allowSwipe = !searching && !addMenu && menuRoleId == null && deleting == null && deletingRole == null
    InboxPager(state, vm, inbox, allowSwipe) { openManagement ->
        val headerArtwork = LocalCompanionThemeArtwork.current
        Box(Modifier.fillMaxWidth().height(if(headerArtwork==null)56.dp else 68.dp)) {
            headerArtwork?.let { ThemeHeaderArtwork(it,Modifier.matchParentSize()) }
            Text("聊天", Modifier.align(Alignment.Center).semantics {
                if (allowSwipe) customActions = listOf(CustomAccessibilityAction("打开应用管理") { openManagement(); true })
            }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Row(Modifier.align(Alignment.CenterEnd).padding(end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={searching=!searching;if(!searching)search=""}){Icon(Icons.Default.Search,if(searching)"关闭搜索"else"搜索角色、群聊或最近消息")}
                Box {
                    IconButton(enabled=!state.working,onClick={addMenu=true}){Icon(Icons.Default.Add,"伙伴管理或创建群聊")}
                    DropdownMenu(expanded=addMenu,onDismissRequest={addMenu=false}) {
                        DropdownMenuItem(text={Text("伙伴管理")},leadingIcon={Icon(Icons.Default.PersonAdd,null)},onClick={addMenu=false;onRoles()})
                        DropdownMenuItem(text={Text("创建群聊")},leadingIcon={Icon(Icons.Default.Groups,null)},onClick={addMenu=false;onCreateGroup()})
                    }
                }
            }
        }
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.45f))
        if(searching) OutlinedTextField(search,{search=it},Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp),singleLine=true,
            label={Text("搜索角色、群聊或最近消息")},leadingIcon={Icon(Icons.Default.Search,null)},
            trailingIcon={IconButton(onClick={search="";searching=false}){Icon(Icons.Default.Close,"关闭搜索")}},shape=RoundedCornerShape(18.dp))
        ToolHistory(state.toolInvocations)
        val contacts=state.roles.map { role ->
            InboxEntry.Contact(role,state.inbox.firstOrNull { it.roleId==role.id && it.spaceId==role.spaceId })
        }.filter { entry -> search.isBlank() || entry.role.name.contains(search,true) ||
            entry.card?.preview?.contains(search,true)==true || entry.card?.title?.contains(search,true)==true }
        val groups=state.groupInbox.filter {search.isBlank()||it.title.contains(search,true)||it.preview?.contains(search,true)==true}
        val entries=buildList {
            contacts.forEach {add(it)}
            groups.forEach {add(InboxEntry.Group(it))}
        }.sortedWith(compareByDescending<InboxEntry>{it.pinned}.thenByDescending {it.updatedAt}.thenBy {it.sortName})
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 760.dp).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (!searching) item("star-banner") { StarBanner("星语", onMoments = onMoments) }
                if (entries.isEmpty()) item("empty-inbox") {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Surface(shape=CircleShape,color=MaterialTheme.colorScheme.secondaryContainer) {
                            Icon(Icons.Default.Forum, null, Modifier.padding(16.dp).size(28.dp), tint=MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        Text(if(search.isNotBlank())"没有找到匹配的角色或群聊"else"添加一位角色",
                            style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=12.dp,bottom=8.dp))
                        if(search.isBlank()) Button(onClick=onRoles) { Text("添加角色") }
                    }
                }
                items(entries,key={it.key}) { entry->
                    if(entry is InboxEntry.Group) {
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))) { GroupInboxItem(entry.row,state,vm) }
                    }
                    else {
                    val contact=entry as InboxEntry.Contact
                    val role=contact.role
                    val card=contact.card
                    // A role exists before its first chat; its edit/delete actions must not depend on a conversation card.
                    val cardShape = RoundedCornerShape(topStart = 22.dp, topEnd = 16.dp, bottomEnd = 22.dp, bottomStart = 16.dp)
                    Surface(
                        shape = cardShape,
                        color = if (card?.pinned == true) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.46f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier=Modifier.fillMaxWidth().clip(cardShape).combinedClickable(
                        enabled=!state.working,onClick={onOpenContact(role,card)},onLongClick={menuRoleId=role.id},onLongClickLabel="角色和对话操作"
                    )) {
                        Row(Modifier.padding(start=16.dp,end=4.dp,top=14.dp,bottom=14.dp),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.52f),
                                RoundedCornerShape(18.dp)).padding(3.dp)) {
                                PortraitAvatar(role.name,role.scope(),vm,50.dp)
                            }
                            Column(Modifier.weight(1f).padding(start=14.dp,end=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    if(card?.pinned==true)Icon(Icons.Default.PushPin,"已置顶",Modifier.size(16.dp),tint=MaterialTheme.colorScheme.primary)
                                    Text(role.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    card?.let { Text(timeLabel(it.updatedAt ?: it.createdAt),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                // 渐进暖化：无对话时不写「点击开始聊天」这种指令式文案，改用角色声音，让列表读起来像有人在等。
                                Text(if(card==null)"${role.name}在等你"else if(state.busyChat==card.chatId)if(state.thinking)"正在思考…"else"正在输入…"else card.preview?.replace('\n',' ') ?: "暂无消息",
                                    color=if(card!=null&&state.busyChat==card.chatId)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            Box {
                                IconButton(enabled=!state.working,onClick={menuRoleId=role.id}){Icon(Icons.Default.MoreVert,"${role.name}的角色和对话操作",Modifier.size(20.dp))}
                                DropdownMenu(expanded=menuRoleId==role.id,onDismissRequest={menuRoleId=null}) {
                                    DropdownMenuItem(text={Text("编辑角色")},leadingIcon={Icon(Icons.Default.Edit,null)},enabled=!state.working,
                                        onClick={menuRoleId=null;onEditRole(role.id)})
                                    if(card!=null) {
                                    DropdownMenuItem(
                                        text={Text(if(card.pinned)"取消置顶"else"置顶对话")},
                                        leadingIcon={Icon(Icons.Default.PushPin,null)},
                                        enabled=!state.working,
                                        onClick={menuRoleId=null;vm.setPinned(role.scope(),card.chatId,!card.pinned)}
                                    )
                                    DropdownMenuItem(
                                        text={Text("删除对话",color=MaterialTheme.colorScheme.error)},
                                        leadingIcon={Icon(Icons.Default.Delete,null,tint=MaterialTheme.colorScheme.error)},
                                        enabled=!state.working,
                                        onClick={menuRoleId=null;vm.chatMemorySourceCount(role.scope(),card.chatId){count->deleting=ChatDeleteRequest(card,count)}}
                                    )
                                    }
                                    DropdownMenuItem(text={Text("删除角色",color=MaterialTheme.colorScheme.error)},
                                        leadingIcon={Icon(Icons.Default.PersonRemove,null,tint=MaterialTheme.colorScheme.error)},enabled=!state.working,
                                        onClick={menuRoleId=null;vm.roleChatCount(role.scope()){count->deletingRole=RoleDeleteRequest(role,count)}})
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
    deletingRole?.let { request->RoleDeleteDialog(request,state.working,onDismiss={deletingRole=null},onConfirm={
        vm.deleteRole(request.role.scope()){deletingRole=null}
    }) }
    deleting?.let { request->
        val card=request.card
        AlertDialog(onDismissRequest={if(!state.working)deleting=null},title={Text("删除与${card.roleName}的这段对话？")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("本机消息和这段对话关联的共同活动将被删除，无法撤销。角色会保留，可重新开始聊天。")
            if(request.dependencies>0) {
                Text("这段对话是 ${request.dependencies} 条提炼记忆的来源，请选择如何处理。",fontWeight=FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().clickable {deleting=request.copy(disposition="detach")},verticalAlignment=Alignment.CenterVertically){RadioButton(request.disposition=="detach",{deleting=request.copy(disposition="detach")});Text("保留记忆，断开来源")}
                Row(Modifier.fillMaxWidth().clickable {deleting=request.copy(disposition="delete")},verticalAlignment=Alignment.CenterVertically){RadioButton(request.disposition=="delete",{deleting=request.copy(disposition="delete")});Text("同时删除 ${request.dependencies} 条提炼记忆")}
            }
        }},confirmButton={TextButton(enabled=!state.working&&(request.dependencies==0||request.disposition!=null),onClick={vm.deleteChat(RoleAccessScope(card.roleId,card.spaceId),card.chatId,request.disposition?:"reject");deleting=null}){Text("删除对话")}},dismissButton={TextButton(enabled=!state.working,onClick={deleting=null}){Text("取消")}})
    }
}

private data class ChatDeleteRequest(val card:ConversationCard,val dependencies:Int,val disposition:String?=null)
private sealed class InboxEntry(val key:String,val pinned:Boolean,val updatedAt:Long,val sortName:String) {
    class Contact(val role:RoleEntity,val card:ConversationCard?):InboxEntry("contact:${role.id}",card?.pinned==true,card?.updatedAt?:card?.createdAt?:0L,role.name)
    class Group(val row:GroupInboxRow):InboxEntry("group:${row.spaceId}:${row.groupId}",false,row.updatedAt?:0L,row.title)
}
private data class ForwardDraft(val scope:RoleAccessScope,val chatId:String,val text:String)
private data class TimelineBubble(val key:String,val text:String,val message:MessageEntity?,val last:Boolean,val attachment:MessageAttachment?=null,val material:MessageMaterial?=null,val sticker:MessageSticker?=null,val voice:MessageVoice?=null,val reactions:List<MessageReaction> = emptyList(),val generated:GeneratedImage?=null,val timeSeparator:String?=null,val toolRecords:List<ToolInvocationRecord> = emptyList())
private enum class MessageOperation { COPY,FORWARD,FAVORITE,DELETE,SELECT,QUOTE,TRANSLATE,SPEAK,EXPORT,EXTRACT,SELECT_UP,SELECT_DOWN,RECALL }

@Composable private fun ColumnScope.ConversationPage(state: CompanionState,vm: CompanionViewModel,onService:(ServiceScreen)->Unit,onMessageRecovery:(String)->Unit,onMessageImagePick:(RoleAccessScope,String)->Unit,onMessageFilePick:(RoleAccessScope,String)->Unit,onReadingFilePick:(RoleAccessScope)->Unit,onStickerPick:(RoleAccessScope)->Unit,onWallpaperPick:(RoleAccessScope)->Unit,onPortraitPick:(RoleAccessScope,String)->Unit,openActivityChatId:String?,openActivityType:String?,openActivityId:String?,onActivityOpened:()->Unit,pendingForwardDraft:ForwardDraft?,onForwardConsumed:()->Unit,onForwardMessage:(String)->Unit) {
    val role=state.roles.firstOrNull { it.scope()==state.scope }
    val chat=state.chats.firstOrNull { it.id==state.chatId }
    val config=state.configs.firstOrNull {it.id==chat?.configId}
    DisposableEffect(vm,chat?.id){onDispose {vm.endVoiceConversation()}}
    var draftValue by remember(role?.spaceId, chat?.id) { mutableStateOf(TextFieldValue()) }
    val draft = draftValue.text
    fun replaceDraft(text: String) {
        draftValue = TextFieldValue(text, selection = TextRange(text.length))
    }
    var pendingQuote by remember(chat?.id) { mutableStateOf<MessageQuoteSnapshot?>(null) }
    var pickingOpening by remember(chat?.id) { mutableStateOf(false) }
    val followUp = chat?.id?.let(state.followUps::get)?.takeIf { it.scope == role?.scope() }
    val queueAnchor = state.followUpAnchor?.takeIf { chat != null && state.busyChat == chat.id && state.busyScope == role?.scope() }
    val mayChooseOpening = chat != null && role != null && !role.isRaw() && state.messages.isEmpty() && state.chatOpenings.size > 1
    var options by remember { mutableStateOf(false) }
    var appearance by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<MessageEntity?>(null) }
    var portraits by remember { mutableStateOf(false) }
    var persona by remember {mutableStateOf(false)}
    var worldbook by remember {mutableStateOf(false)}
    var regex by remember {mutableStateOf(false)}
    var preset by remember {mutableStateOf(false)}
    var relationships by remember {mutableStateOf(false)}
    var memories by remember {mutableStateOf(false)}
    var library by remember { mutableStateOf(false) }
    var statisticsOpen by rememberSaveable(role?.id, role?.spaceId, chat?.id) { mutableStateOf(false) }
    var contactOpen by remember(role?.scope(), chat?.id) { mutableStateOf(false) }
    var contextOpen by remember(role?.spaceId, chat?.id) { mutableStateOf(false) }
    var messageMenuKey by remember { mutableStateOf<String?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedMessageIds by remember(chat?.id) { mutableStateOf<Set<String>>(emptySet()) }
    var recalling by remember(chat?.id) { mutableStateOf<MessageEntity?>(null) }
    var deleteTargets by remember { mutableStateOf<List<MessageEntity>?>(null) }
    var translationSource by remember { mutableStateOf<MessageEntity?>(null) }
    var translationRequest by remember { mutableStateOf<MessageEntity?>(null) }
    var translatedMessage by remember { mutableStateOf<Pair<MessageEntity,String>?>(null) }
    var translationObservedWorking by remember { mutableStateOf(false) }
    var highlighted by remember { mutableStateOf<String?>(null) }
    var composerPanel by remember { mutableStateOf<ChatComposerPanel?>(null) }
    var voiceDevices by remember { mutableStateOf<ChatVoiceDevices?>(null) }
    var linkDialog by remember { mutableStateOf(false) }
    var heartDialog by remember(role?.spaceId, chat?.id, config) { mutableStateOf(false) }
    var imageLinkDialog by remember(role?.spaceId, chat?.id, config) { mutableStateOf(false) }
    var stickerLibrary by remember {mutableStateOf(false)}
    var imageGeneration by remember {mutableStateOf(false)}
    var readingLibrary by remember {mutableStateOf(false)}
    var sharedActivities by rememberSaveable(role?.id,role?.spaceId,chat?.id) {mutableStateOf(false)}
    var selectedSharedActivityType by rememberSaveable(role?.id,role?.spaceId,chat?.id) {mutableStateOf<String?>(null)}
    var selectedSharedActivityId by rememberSaveable(role?.id,role?.spaceId,chat?.id) {mutableStateOf<String?>(null)}
    LaunchedEffect(openActivityChatId,openActivityType,openActivityId,chat?.id) {
        if(chat!=null && chat.id==openActivityChatId && openActivityType!=null) {
            selectedSharedActivityType=openActivityType
            selectedSharedActivityId=openActivityId
            sharedActivities=true
            onActivityOpened()
        }
    }
    LaunchedEffect(state.working,translationRequest) {
        if(state.working&&translationRequest!=null)translationObservedWorking=true
        if(!state.working&&translationObservedWorking){translationRequest=null;translationObservedWorking=false}
    }
    var readingReference by remember {mutableStateOf<MessageMaterial?>(null)}
    var speechMessages by remember {mutableStateOf<List<MessageEntity>?>(null)}
    var voiceConversationStart by remember {mutableStateOf(false)}
    var voiceCaptureStart by remember(role?.id,chat?.id) {mutableStateOf(false)}
    val context=LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFocus = remember { FocusRequester() }
    var requestTyping by remember { mutableStateOf(false) }
    LaunchedEffect(requestTyping, sharedActivities, chat?.id) {
        if (requestTyping && chat != null && !sharedActivities) {
            inputFocus.requestFocus()
            keyboard?.show()
            requestTyping = false
        }
    }
    fun hideInput() {
        focusManager.clearFocus()
        keyboard?.hide()
        composerPanel = null
    }
    BackHandler(!sharedActivities && (composerPanel != null || voiceDevices != null || state.voiceRecording)) {
        if (state.voiceRecording) vm.cancelVoiceCapture()
        else {
            composerPanel = null
            voiceDevices = null
        }
    }
    fun toggleComposerPanel(target: ChatComposerPanel) {
        val open = composerPanel != target
        hideInput()
        voiceDevices = null
        if (open) composerPanel = target
    }
    val microphonePermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)voiceCaptureStart=true else vm.microphonePermissionDenied()}
    val conversationMicrophonePermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)voiceConversationStart=true else vm.microphonePermissionDenied()}
    LaunchedEffect(vm,chat?.id) {
        vm.speechDrafts.collect { text ->
            val current = draftValue.text
            replaceDraft((if (current.isBlank()) text else current + "\n" + text).take(12000))
            voiceDevices = null
            requestTyping = true
        }
    }
    val opened=remember { System.currentTimeMillis() }
    val palette=chatPalette(state.appearance?.palette ?: LocalCompanionChatPalette.current,companionIsDark())
    val scroll=rememberLazyListState()
    val live=state.messages.lastOrNull { it.kind=="assistant" && it.bubbleStyle=="short" && it.createdAt>=opened }
    val available=remember(live) { live?.let { ChatBubbles.visible(it.content,true,it.state in activeStates) } ?: emptyList() }
    var revealed by remember(live?.id) { mutableIntStateOf(0) }
    val animate=remember { ValueAnimator.areAnimatorsEnabled() }
    LaunchedEffect(live?.id,available.size,live?.state) {
        if(live?.state==MessageState.CANCELLED || live?.state==MessageState.FAILED || !animate)revealed=available.size
        else while(revealed<available.size) { if(revealed>0)delay(450);revealed++ }
    }
    val toolsByReply = remember(state.toolInvocations) { state.toolInvocations.groupBy { it.assistantId } }
    val timeline=remember(state.messages,state.attachments,state.materials,state.messageStickers,state.messageVoices,state.messageReactions,state.generatedImages,chat?.openingMessage,chat?.createdAt,live?.id,revealed,toolsByReply) {
        buildList {
            val events=mutableListOf<Pair<Long,List<TimelineBubble>>>()
            val opening = chat?.takeIf { it.openingMessage.isNotEmpty() }?.let {
                it.createdAt to listOf(TimelineBubble("opening", it.openingMessage, null, true))
            }
            state.messages.forEach { message ->
                val attachment=state.attachments.firstOrNull {it.messageId==message.id}
                val material=state.materials.firstOrNull {it.messageId==message.id}
                val sticker=state.messageStickers.firstOrNull {it.messageId==message.id}
                val voice=state.messageVoices.firstOrNull {it.messageId==message.id}
                val reactions=state.messageReactions.filter {it.messageId==message.id}
                val parts=ChatBubbles.visible(message.content,message.kind=="assistant"&&message.bubbleStyle=="short",message.state in activeStates)
                val visible=if(message.id==live?.id)parts.take(revealed)else parts
                val bubbles=buildList {
                    val tools = toolsByReply[message.id]
                    // Use the persisted assistant ID once, even when one reply is displayed in several bubbles.
                    if (message.kind == "assistant" && tools != null) add(TimelineBubble("tools:${message.id}", "", null, true, toolRecords = tools))
                    if(visible.isEmpty()&&(attachment!=null||material!=null||sticker!=null||voice!=null))add(TimelineBubble(message.id+":content","",message,true,attachment,material,sticker,voice,reactions))
                    else visible.forEachIndexed { i,text->add(TimelineBubble(message.id+":"+i,text,message,i==visible.lastIndex,attachment.takeIf {i==0},material.takeIf {i==0},sticker.takeIf {i==0},voice.takeIf {i==0},reactions.takeIf {i==visible.lastIndex}.orEmpty())) }
                    if(message.state==MessageState.FAILED || message.state==MessageState.CANCELLED)add(TimelineBubble(message.id+":status","",message,true))
                }
                events+=message.createdAt to bubbles
            }
            state.generatedImages.forEach {image->events+=image.createdAt to listOf(TimelineBubble("generated:${image.id}","",null,true,generated=image))}
            var previousTime:Long?=null
            var previousDay:String?=null
            ChatBubbles.orderTimeline(events, opening)
            events.forEach {(createdAt,bubbles)->
                val day=SimpleDateFormat("yyyyMMdd",Locale.CHINA).format(Date(createdAt))
                // Group nearby messages under one time label so repeated per-bubble timestamps do not fragment the conversation.
                val needsTimeLabel=previousTime?.let {createdAt-it>=5*60*1000||day!=previousDay}?:true
                if(needsTimeLabel) {
                    add(TimelineBubble("time:$createdAt","",null,false,timeSeparator=timelineTimeLabel(createdAt)))
                }
                addAll(bubbles)
                previousTime=createdAt
                previousDay=day
            }
        }
    }
    val typing=state.busyChat==state.chatId || (live!=null && revealed<available.size)
    var following by remember { mutableStateOf(true) }
    val sendPreferences = remember(context) { context.getSharedPreferences("private-send", android.content.Context.MODE_PRIVATE) }
    val delayKey = "merge-seconds-${chat?.id}"
    var mergeSeconds by remember(delayKey) { mutableIntStateOf(sendPreferences.getInt(delayKey, 0)) }
    var selectingDelay by remember(chat?.id) { mutableStateOf(false) }
    var queuedText by remember(role?.spaceId, chat?.id) { mutableStateOf("") }
    var secondsLeft by remember(chat?.id) { mutableIntStateOf(0) }
    val privacyState by vm.privacy.state.collectAsState()
    val plainText = pendingQuote == null && state.pendingImage == null && state.pendingMaterial == null && state.pendingSticker == null
    val paused = draft.isNotEmpty() || !plainText || options || selectingDelay || !privacyState.foreground ||
        !privacyState.canAccess || state.working || state.busyChat != null || state.voiceRecording || state.recordedVoice != null ||
        state.voiceConversation != null || state.generatingImageId != null || voiceDevices != null || sharedActivities
    fun releaseText(sendNow: Boolean) {
        val text = if (draftValue.text.isEmpty()) queuedText else "$queuedText\n${draftValue.text}"
        queuedText = ""
        secondsLeft = 0
        replaceDraft(text)
        if (sendNow && chat != null && vm.state.value.chatId == chat.id && vm.state.value.scope == role?.scope() &&
            vm.privacy.state.value.foreground && vm.privacy.state.value.canAccess) {
            vm.send(text, pendingQuote) {
                if (draftValue.text == text) replaceDraft("")
                pendingQuote = null
            }
        }
    }
    LaunchedEffect(queuedText, paused, chat?.id) {
        if (queuedText.isNotEmpty() && !paused) {
            while (secondsLeft > 0) {
                delay(1000)
                secondsLeft--
            }
            // 倒计时结束时再次检查输入，防止组合更新前的一次键入被一并发出。
            if (draftValue.text.isEmpty() && pendingQuote == null && vm.state.value.let {
                    it.pendingImage == null && it.pendingMaterial == null && it.pendingSticker == null
                }) releaseText(true)
        }
    }
    LaunchedEffect(pendingForwardDraft,chat?.id,role?.id,role?.spaceId) {
        val forwarded=pendingForwardDraft
        if(forwarded!=null&&forwarded.chatId==chat?.id&&forwarded.scope==role?.scope()) {
            replaceDraft(forwarded.text.take(12000))
            voiceDevices = null
            onForwardConsumed()
        }
    }
    val dragging by scroll.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragging,scroll.canScrollForward) { if(!scroll.canScrollForward)following=true else if(dragging)following=false }
    LaunchedEffect(dragging) { if (dragging) hideInput() }
    LaunchedEffect(timeline.size,timeline.lastOrNull()?.text,typing,following,composerPanel) {
        if(following && state.focusMessageId==null) {
            withFrameNanos { }
            val last=scroll.layoutInfo.totalItemsCount-1
            if(last>=0)scroll.scrollToItem(last)
        }
    }
    LaunchedEffect(state.focusMessageId,timeline.size) {
        val target=state.focusMessageId
        val index=timeline.indexOfFirst { it.message?.id==target }
        if(target!=null && index>=0) {
            following=false;highlighted=target
            withFrameNanos { };scroll.scrollToItem(index)
            vm.clearMessageFocus()
        }
    }
    fun copyText(text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("消息", text))
        Toast.makeText(context,"已复制",Toast.LENGTH_SHORT).show()
    }
    fun copyMessages(messages:List<MessageEntity>) {
        val text=messages.map {it.content}.filter {it.isNotBlank()}.joinToString("\n\n")
        if(text.isBlank())Toast.makeText(context,"这条消息没有可复制的文字。",Toast.LENGTH_SHORT).show()
        else copyText(text)
    }
    fun quoteMessages(messages:List<MessageEntity>) {
        // Keep the source as separate send metadata so canceling or changing the quote never edits the reply draft.
        val item=messages.singleOrNull()?:return
        if(item.content.isNotBlank()&&item.state==MessageState.COMPLETE) {
            val speaker=if(item.kind=="user")role?.selfName()?:"我" else role?.name?:"AI"
            pendingQuote=MessageQuoteSnapshot(item.id,speaker,item.content.take(12000))
        }
    }
    fun onMessageOperation(message:MessageEntity,operation:MessageOperation) {
        messageMenuKey=null
        when(operation) {
            MessageOperation.COPY->copyMessages(listOf(message))
            MessageOperation.FORWARD->if(message.content.isBlank())Toast.makeText(context,"暂时只能转发文字消息。",Toast.LENGTH_SHORT).show() else onForwardMessage(message.content)
            MessageOperation.FAVORITE->role?.let {vm.setFavorite(it.scope(),message,!message.favorite)}
            MessageOperation.DELETE->deleteTargets=listOf(message)
            MessageOperation.RECALL -> {
                if (draft.isNotEmpty() || queuedText.isNotEmpty() || !plainText) {
                    Toast.makeText(context,"请先处理输入框和待发送内容。",Toast.LENGTH_SHORT).show()
                } else recalling = message
            }
            MessageOperation.SELECT_UP, MessageOperation.SELECT_DOWN -> {
                val index = state.messages.indexOfFirst { it.id == message.id }
                if (index < 0) return
                val range = if (operation == MessageOperation.SELECT_UP) state.messages.take(index + 1)
                    else state.messages.drop(index)
                selectedMessageIds = range.filter { it.state == MessageState.COMPLETE }.mapTo(linkedSetOf()) { it.id }
                selectionMode = selectedMessageIds.isNotEmpty()
            }
            MessageOperation.SELECT->{selectionMode=true;selectedMessageIds=setOf(message.id)}
            MessageOperation.QUOTE->quoteMessages(listOf(message))
            MessageOperation.TRANSLATE->translationSource=message
            MessageOperation.EXPORT->role?.let {vm.previewMessageExport(it.scope(),message)}
            MessageOperation.EXTRACT->role?.let {vm.previewMemoryExtraction(it.scope(),message)}
            MessageOperation.SPEAK->{
                if(state.speakingMessageId!=null)vm.stopSpeech()
                else {
                    val start=state.messages.indexOfFirst {it.id==message.id}
                    val queue=if(start>=0)state.messages.drop(start).filter {it.kind in setOf("assistant","user")&&it.state==MessageState.COMPLETE&&it.content.isNotBlank()}else emptyList()
                    if(state.speechServiceConfigs.none {it.kind==SpeechServices.SYNTHESIS})Toast.makeText(context,"请先设置文字转语音服务，再使用朗读。",Toast.LENGTH_LONG).show()
                    else if(queue.isNotEmpty())speechMessages=queue
                }
            }
        }
    }
    if(sharedActivities&&role!=null&&chat!=null) {
        SharedActivitiesPage(role,chat,state,vm,12000-draft.length-if(draft.isBlank())0 else 2,
            onImport={onReadingFilePick(role.scope())},onDraft={text->replaceDraft(if(draft.isBlank())text else draft+"\n\n"+text)},onClose={sharedActivities=false;selectedSharedActivityType=null;selectedSharedActivityId=null},
            initialActivityType=selectedSharedActivityType,initialActivityId=selectedSharedActivityId,
            onInitialActivityConsumed={selectedSharedActivityType=null;selectedSharedActivityId=null})
        return
    }
    val selectedMessages=state.messages.filter {it.id in selectedMessageIds}
    Surface(color=MaterialTheme.colorScheme.surface,shadowElevation=1.dp) {
        if(selectionMode)Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick={selectionMode=false;selectedMessageIds=emptySet()}){Icon(Icons.Default.Close,"退出多选")}
            Text("已选 ${selectedMessages.size} 条",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            IconButton(enabled=selectedMessages.isNotEmpty(),onClick={copyMessages(selectedMessages)}){Icon(Icons.Default.ContentCopy,"复制所选消息")}
            IconButton(enabled=selectedMessages.isNotEmpty()&&selectedMessages.all {it.content.isNotBlank()},onClick={onForwardMessage(selectedMessages.joinToString("\n\n") {it.content});selectionMode=false;selectedMessageIds=emptySet()}){Icon(Icons.AutoMirrored.Filled.Send,"转发所选消息")}
            IconButton(enabled=selectedMessages.size==1&&selectedMessages.single().content.isNotBlank()&&selectedMessages.single().state==MessageState.COMPLETE,onClick={quoteMessages(selectedMessages);selectionMode=false;selectedMessageIds=emptySet()}){Icon(Icons.Default.FormatQuote,"引用所选消息")}
            IconButton(enabled=selectedMessages.isNotEmpty()&&!state.working,onClick={
                if(selectedMessages.size > 100) Toast.makeText(context,"每次最多删除 100 条，请减少所选消息。",Toast.LENGTH_SHORT).show()
                else deleteTargets=selectedMessages
            }){Icon(Icons.Default.DeleteOutline,"删除所选消息",tint=MaterialTheme.colorScheme.error)}
        } else Column(Modifier.fillMaxWidth()) {
            // 为两侧导航按钮留出固定空间，长角色名也不能盖住返回和菜单。
            Box(Modifier.fillMaxWidth().heightIn(min=56.dp)) {
                IconButton(onClick={vm.closeChat()},modifier=Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回会话列表")
                }
                Column(Modifier.align(Alignment.Center).padding(horizontal = 60.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(role?.name ?: "聊天",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(typing)Text(if(state.thinking)"正在思考…"else"正在输入…",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick={options=true},modifier=Modifier.align(Alignment.CenterEnd).padding(end=4.dp)) {
                    Icon(Icons.Default.MoreHoriz,"聊天设置")
                }
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.45f))
        }
    }
    if (mayChooseOpening) TextButton(
        onClick = { pickingOpening = true }, enabled = !state.working && state.busyChat != chat?.id,
        modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)
    ) { Text("选择开场白") }
    Box(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
        detectTapGestures { hideInput() }
    }) {
        ChatBackdrop(state.wallpaper,state.appearance?.dimming ?: 0.18f,palette)
        LazyColumn(state=scroll,contentPadding=PaddingValues(horizontal=10.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.fillMaxSize()) {
            if(timeline.isEmpty()&&!typing)item("empty") { Column(Modifier.fillMaxWidth().padding(top=80.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                // 渐进暖化：空会话由「一句口号」变成角色出场的邀请，头像让第一句话有说话的人。
                if(role!=null)PortraitAvatar(role.name,role.scope(),vm,44.dp)
                Surface(shape=RoundedCornerShape(18.dp),color=palette.incoming.copy(alpha=0.96f),modifier=Modifier.padding(top=12.dp)) {
                    Text(if(role!=null)"${role.name}在等你说第一句话。"else"想说什么，就从这里开始。",Modifier.padding(20.dp),color=palette.ink)
                }
            } }
            items(timeline,key={it.key}) { bubble->
                if(bubble.timeSeparator!=null)TimeSeparator(bubble.timeSeparator,palette.ink)
                else if(bubble.generated!=null)GeneratedImageBubble(bubble.generated,role,state.generatingImageId==bubble.generated.id,vm)
                else if (bubble.toolRecords.isNotEmpty()) ReplyToolHistory(bubble.toolRecords)
                else if(bubble.text.isEmpty()&&bubble.attachment==null&&bubble.material==null&&bubble.sticker==null&&bubble.voice==null) {
                    val message=bubble.message!!
                    Row(Modifier.padding(start=48.dp),verticalAlignment=Alignment.CenterVertically) {
                        Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surface) {
                            Column(Modifier.padding(horizontal=12.dp,vertical=8.dp)) {
                                if(message.requestId in state.proactiveRequestIds)Text("主动消息",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
                                Text(if(message.state==MessageState.CANCELLED)"已停止，收到的内容已保留"else errorText(message.errorCode),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
                                Row {if(message.requestId !in state.proactiveRequestIds)TextButton(enabled=state.busyChat==null&&role!=null,onClick={role?.let { vm.retry(it.scope(),message) }}){Text("重新回复")}
                                    if(message.state==MessageState.FAILED)TextButton(onClick={onMessageRecovery(message.errorCode)}){Text(if(SupportDiagnostics.route(message.errorCode)==RecoveryRoute.CONNECTIONS)"检查设置"else"查看诊断")}}
                            }
                        }
                    }
                } else MessageBubble(
                    bubble,role,palette,vm,
                    // 开场白没有消息 ID，未从搜索定位消息时两个空值相等会让它一直带高亮边框。
                    highlighted != null && bubble.message?.id == highlighted,
                    bubble.message?.id in selectedMessageIds,selectionMode,messageMenuKey==bubble.key,state.speakingMessageId!=null,
                    onDismissMenu={messageMenuKey=null},
                    onTap={
                        if (!selectionMode) hideInput()
                        else bubble.message?.let { message ->
                            selectedMessageIds = if (message.id in selectedMessageIds) selectedMessageIds - message.id else selectedMessageIds + message.id
                        }
                    },
                    onLongPress={bubble.message?.let {message->if(selectionMode)selectedMessageIds=if(message.id in selectedMessageIds)selectedMessageIds-message.id else selectedMessageIds+message.id else messageMenuKey=bubble.key}},
                    onOperation={operation->bubble.message?.let {onMessageOperation(it,operation)}},
                    onReaction={emoji->bubble.message?.let {message->role?.let {vm.toggleReaction(it.scope(),message.chatId,message.id,Reactions.USER,emoji)}}}
                )
            }
            if(typing)item("typing") { Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                if(role!=null)PortraitAvatar(role.name,role.scope(),vm,36.dp)
                Surface(shape=themedMessageShape(false),color=palette.incoming) {
                    Row(Modifier.padding(horizontal=18.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        repeat(3) { Box(Modifier.size(6.dp).background(palette.ink.copy(alpha=0.55f),CircleShape)) }
                        Text(if(state.thinking)"正在思考"else"正在输入",fontSize=11.sp,color=palette.ink,modifier=Modifier.padding(start=4.dp))
                    }
                }
            } }
            item("bottom") { Spacer(Modifier.height(1.dp)) }
        }
        if(!following && scroll.canScrollForward)SmallFloatingActionButton(onClick={following=true},modifier=Modifier.align(Alignment.BottomEnd).padding(16.dp),containerColor=MaterialTheme.colorScheme.surface) {
            Icon(Icons.Default.KeyboardArrowDown,"回到最新消息")
        }
    }
    if(state.busyChat!=null&&state.busyChat!=state.chatId)TextButton(onClick={vm.selectChat(state.busyScope!!,state.busyChat)}){Text("另一段对话正在回复，点击查看")}
    // 玻璃外观下输入栏是一条悬浮胶囊：四周留出空隙、圆角收满，并描一道高光细线。
    val glass=LocalCompanionGlass.current
    Surface(
        modifier=if(glass) Modifier.padding(horizontal=12.dp).padding(bottom=10.dp) else Modifier,
        color=MaterialTheme.colorScheme.surface,
        tonalElevation=if(glass) 0.dp else 3.dp,
        shadowElevation=if(glass) 8.dp else 2.dp,
        border=if(glass) BorderStroke(1.dp,glassHairline(companionIsDark())) else null,
        shape=if(glass) RoundedCornerShape(30.dp) else RoundedCornerShape(topStart=22.dp,topEnd=22.dp)
    ) {
        Column {
            if (followUp != null) Surface(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
                shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp)) {
                    Text(if (followUp.waiting) "待发送 · 本轮回复结束后" else "未发送",
                        style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Text(followUp.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { copyText(followUp.text) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("复制文字") }
                        TextButton(onClick = { vm.withdrawFollowUp(followUp) }, enabled = !state.working,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("撤回") }
                    }
                }
            }
            state.pendingImage?.let {image->
                Row(Modifier.fillMaxWidth().padding(start=60.dp,end=12.dp,top=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Image(image.bitmap.asImageBitmap(),"待发送图片",Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Crop)
                    Column(Modifier.weight(1f)){Text("图片已准备",fontWeight=FontWeight.SemiBold);Text("发送后会保存到加密对话，并上传给当前模型。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    IconButton(onClick=vm::dismissMessageImage){Icon(Icons.Default.Close,"移除图片")}
                }
            }
            state.pendingMaterial?.let {material->
                Row(Modifier.fillMaxWidth().padding(start=60.dp,end=12.dp,top=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.primaryContainer) {
                        Icon(if(material.kind==TextMaterials.KIND_LINK)Icons.Default.Link else Icons.Default.Description,null,Modifier.padding(13.dp).size(26.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(material.displayName,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(buildString {append(when(material.kind){TextMaterials.KIND_LINK->"网页资料";TextMaterials.KIND_READING->"伴读引用";else->"本机文件"});append(" · ");append(material.text.length);append(" 字");if(material.truncated)append(" · 已截取")},style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick=vm::dismissMessageMaterial){Icon(Icons.Default.Close,"移除资料")}
                }
            }
            state.pendingSticker?.let {sticker->
                val bitmap=remember(sticker.sha256){BitmapFactory.decodeByteArray(sticker.data,0,sticker.data.size)}
                Row(Modifier.fillMaxWidth().padding(start=60.dp,end=12.dp,top=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    if(bitmap!=null)Image(bitmap.asImageBitmap(),sticker.displayName,Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)),contentScale=ContentScale.Crop)
                    else Icon(Icons.Default.BrokenImage,"素材无法显示",Modifier.size(48.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text(sticker.displayName,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(if(config?.visionEnabled==true)"名称和处理后的图片会发给模型"else"只把名称发给模型；本机仍显示图片",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick=vm::dismissPendingSticker){Icon(Icons.Default.Close,"移除表情素材")}
                }
            }
            // Keep the quote preview immediately above the composer so it cannot be mistaken for chat-header content.
            pendingQuote?.let { quote -> Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().padding(start=60.dp,end=12.dp,top=8.dp)) {
                Row(Modifier.padding(start=12.dp,end=4.dp,top=6.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("引用 ${quote.speaker}",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSecondaryContainer,fontWeight=FontWeight.SemiBold)
                        Text(quote.preview.replace('\n',' '),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSecondaryContainer,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    IconButton(onClick={pendingQuote=null}){Icon(Icons.Default.Close,"取消引用")}
                }
            } }
            SingleAudioStatus(state,vm)
            if (queuedText.isNotEmpty()) {
                Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (paused) "合并发送已暂停" else "$secondsLeft 秒后合并发送", style = MaterialTheme.typography.labelMedium)
                            Text(queuedText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton({ releaseText(false) }) { Text("撤回编辑") }
                        TextButton({ releaseText(true) }, enabled = !paused) { Text("立即发送") }
                    }
                }
            }
            if (queuedText.isEmpty() && voiceDevices == null && queueAnchor != null && followUp == null && draft.isNotBlank() && pendingQuote == null &&
                state.pendingImage == null && state.pendingMaterial == null && state.pendingSticker == null) {
                TextButton(onClick = {
                    val queuedText = draft
                    vm.queueFollowUp(queuedText, queueAnchor) { if (draftValue.text == queuedText) replaceDraft("") }
                }, enabled = !state.working, modifier = Modifier.align(Alignment.End).padding(end = 8.dp).heightIn(min = 48.dp)) {
                    Text("本轮回复后发送")
                }
            }
            val devices = voiceDevices
            val canCompose = role != null && chat != null && !state.voiceRecording
            val hasDraft = draft.isNotBlank() || state.pendingImage != null || state.pendingMaterial != null || state.pendingSticker != null
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(enabled = canCompose, onClick = {
                    hideInput()
                    if (devices != null) {
                        voiceDevices = null
                        requestTyping = true
                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        voiceCaptureStart = true
                    } else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    Icon(if (devices != null) Icons.Default.Keyboard else Icons.Default.Mic,
                        if (devices != null) "切换到文字输入" else "切换到语音输入", Modifier.size(27.dp))
                }
                if (devices != null && role != null && chat != null) {
                    ChatVoiceInput(role.scope(), chat.id, devices, state, vm, Modifier.weight(1f))
                } else {
                    OutlinedTextField(
                        draftValue, { if (it.text.length <= 12000) draftValue = it },
                        Modifier.weight(1f).focusRequester(inputFocus).onFocusChanged { if (it.isFocused) composerPanel = null },
                        enabled = chat != null, placeholder = { Text("发消息", maxLines = 1) },
                        shape = RoundedCornerShape(if(glass) 24.dp else 16.dp), maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    )
                }
                IconToggleButton(checked = composerPanel == ChatComposerPanel.EMOJI, enabled = canCompose,
                    onCheckedChange = { toggleComposerPanel(ChatComposerPanel.EMOJI) }) {
                    Icon(Icons.Default.EmojiEmotions, "表情与表情包", Modifier.size(27.dp))
                }
                IconToggleButton(checked = composerPanel == ChatComposerPanel.MORE, enabled = canCompose,
                    onCheckedChange = { toggleComposerPanel(ChatComposerPanel.MORE) }) {
                    Icon(Icons.Default.AddCircleOutline, "更多聊天功能", Modifier.size(28.dp))
                }
                if (state.busyChat != null) {
                    FilledIconButton(onClick = { vm.cancel() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Stop, "停止回复")
                    }
                } else if (hasDraft && devices == null && !state.voiceRecording) {
                    FilledIconButton(
                        enabled = chat != null && state.generatingImageId == null && !state.working,
                        modifier = Modifier.size(48.dp),
                        onClick = {
                            val sent = draft
                            val sentQuote = pendingQuote
                            composerPanel = null
                            following = true
                            if (queuedText.isNotEmpty() && !plainText) {
                                releaseText(true)
                            } else if (mergeSeconds > 0 && plainText) {
                                val combined = if (queuedText.isEmpty()) sent.trim() else "$queuedText\n${sent.trim()}"
                                if (combined.length > 12000) {
                                    Toast.makeText(context, "合并后超过 12000 字，请分开发送。", Toast.LENGTH_SHORT).show()
                                } else {
                                    queuedText = combined
                                    secondsLeft = mergeSeconds
                                    replaceDraft("")
                                }
                            } else vm.send(sent, sentQuote) {
                                if (draftValue.text == sent) replaceDraft("")
                                if (pendingQuote == sentQuote) pendingQuote = null
                            }
                        }
                    ) { Icon(Icons.AutoMirrored.Filled.Send, "发送") }
                }
            }
            if (role != null && chat != null) {
                when (composerPanel) {
                    ChatComposerPanel.EMOJI -> {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ChatEmojiPanel(
                            assets = state.stickerAssets,
                            working = state.working,
                            onEmoji = { emoji -> draftValue = draftValue.insertChatEmoji(emoji) },
                            canErase = draftValue.selection.max > 0,
                            onErase = { draftValue = draftValue.eraseChatCharacter() },
                            onSticker = { asset -> composerPanel = null; vm.chooseSticker(role.scope(), asset.id) },
                            onStarCat = { cat -> composerPanel = null; vm.chooseStarCat(role.scope(), chat.id, cat) },
                            onImport = { composerPanel = null; onStickerPick(role.scope()) },
                            onManage = { composerPanel = null; stickerLibrary = true }
                        )
                    }
                    ChatComposerPanel.MORE -> {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val canAdd = state.busyChat == null && state.generatingImageId == null && !state.working
                        val imagesEnabled = config?.visionEnabled == true
                        val freeAttachment = queuedText.isEmpty() && state.pendingImage == null &&
                            state.pendingMaterial == null && state.pendingSticker == null
                        ChatMorePanel(listOf(
                            ChatComposerAction("图片", Icons.Default.AddPhotoAlternate, canAdd && imagesEnabled) {
                                composerPanel = null; onMessageImagePick(role.scope(), chat.id)
                            },
                            ChatComposerAction("语音通话", Icons.Default.Call, canAdd && state.voiceConversation == null && state.speakingMessageId == null) {
                                composerPanel = null
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    voiceConversationStart = true
                                } else conversationMicrophonePermission.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            ChatComposerAction("文件", Icons.Default.Description, canAdd) {
                                composerPanel = null; onMessageFilePick(role.scope(), chat.id)
                            },
                            ChatComposerAction("链接", Icons.Default.Link, canAdd) { composerPanel = null; linkDialog = true },
                            ChatComposerAction("伴读", Icons.AutoMirrored.Filled.MenuBook, canAdd) {
                                composerPanel = null; readingReference = null; readingLibrary = true
                            },
                            ChatComposerAction("共同活动", Icons.Default.Forum, canAdd) {
                                composerPanel = null; vm.stopAudioForBackground(); sharedActivities = true
                            },
                            ChatComposerAction("生成图片", Icons.Default.AutoAwesome, canAdd) {
                                composerPanel = null; imageGeneration = true
                            },
                            ChatComposerAction("看图与视频", Icons.Default.Movie,
                                canAdd && config != null && freeAttachment && draft.isEmpty() && pendingQuote == null &&
                                    followUp == null && state.recordedVoice == null && state.materialPreview == null &&
                                    state.voiceConversation == null && !state.transcribingVoice && !state.voiceRecording) {
                                composerPanel = null
                                vm.chatVision.open(role.scope(), chat.id)
                            },
                            heartTextAction(canAdd && imagesEnabled && freeAttachment) {
                                composerPanel = null
                                heartDialog = true
                            },
                            ChatComposerAction("网络图片", Icons.Default.Image, canAdd && imagesEnabled && freeAttachment) {
                                composerPanel = null
                                imageLinkDialog = true
                            }
                        ), imagesEnabled = imagesEnabled)
                    }
                    null -> Unit
                }
            }
        }
        }
    if(options && role!=null)AlertDialog(onDismissRequest={options=false},title={Text("与${role.name}的聊天")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        OutlinedButton(
            onClick = { hideInput(); options = false; contactOpen = true },
            enabled = !state.working && chat?.roleId == role.id,
            modifier = Modifier.fillMaxWidth()
        ) { Text("主动消息 · 让${role.name}主动联系我") }
        ReplyStyleSelector(role.replyStyle,!state.working&&!role.isRaw()){vm.setReplyStyle(role.scope(),it)}
        OutlinedButton(onClick = { hideInput(); options = false; contextOpen = true },
            enabled = chat?.roleId == role.id, modifier = Modifier.fillMaxWidth()) { Text("上下文管理") }
        OutlinedButton(onClick = { options = false; selectingDelay = true }, enabled = chat != null && queuedText.isEmpty(),
            modifier = Modifier.fillMaxWidth()) {
            Text(if (mergeSeconds == 0) "合并发送 · 已关闭" else "合并发送 · $mergeSeconds 秒")
        }
        if(role.isRaw())Text("原味模型不会加入回复风格、人设、关系、记忆、世界书或工具；会话历史仍会发送。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(
            onClick = { hideInput(); options = false; statisticsOpen = true },
            enabled = chat?.roleId == role.id,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.GraphicEq, null)
            Spacer(Modifier.width(8.dp))
            Text("聊天统计")
        }
        OutlinedButton(onClick={options=false;appearance=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Wallpaper,null);Spacer(Modifier.width(8.dp));Text("背景与气泡颜色")}
        OutlinedButton(onClick={options=false;portraits=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.AccountCircle,null);Spacer(Modifier.width(8.dp));Text("角色与我的头像")}
        OutlinedButton(onClick={options=false;persona=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Person,null);Spacer(Modifier.width(8.dp));Text("用户面具")}
        OutlinedButton(onClick={options=false;worldbook=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.AutoMirrored.Filled.MenuBook,null);Spacer(Modifier.width(8.dp));Text("世界书与注入预览")}
        OutlinedButton(onClick={options=false;regex=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.FindReplace,null);Spacer(Modifier.width(8.dp));Text("正则脚本")}
        OutlinedButton(onClick={options=false;preset=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Notes,null);Spacer(Modifier.width(8.dp));Text("预设提示词")}
        OutlinedButton(onClick={options=false;relationships=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Hub,null);Spacer(Modifier.width(8.dp));Text("关系与原味模型")}
        OutlinedButton(onClick={options=false;memories=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Bookmarks,null);Spacer(Modifier.width(8.dp));Text("长期记忆")}
        OutlinedButton(onClick={options=false;library=true},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Search,null);Spacer(Modifier.width(8.dp));Text("查找历史与收藏")}
        state.messages.lastOrNull { it.kind=="assistant"&&it.elapsedMs>=0 }?.let { message->TextButton(onClick={options=false;details=message}){Text("最近回复信息")} }
        Text("回复风格从下一次请求生效。背景只保存在本机，不会发给 AI。",style=MaterialTheme.typography.bodySmall)
    }},confirmButton={TextButton(onClick={options=false}){Text("完成")}})
    if (selectingDelay && chat != null) {
        AlertDialog(onDismissRequest = { selectingDelay = false }, title = { Text("合并发送") }, text = {
            Column {
                Text("连续点发送的文字会按换行合为一条。输入框有内容时暂停，下一次点发送后重新计时。引用和附件直接发送。离开私聊会取消未发文字。")
                listOf(0, 2, 5, 10, 15, 30).forEach { seconds ->
                    Row(Modifier.fillMaxWidth().selectable(seconds == mergeSeconds) {
                        mergeSeconds = seconds
                        sendPreferences.edit().putInt(delayKey, seconds).apply()
                        selectingDelay = false
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(seconds == mergeSeconds, onClick = null)
                        Text(if (seconds == 0) "关闭，立即发送" else "$seconds 秒", Modifier.padding(start = 12.dp))
                    }
                }
            }
        }, confirmButton = { TextButton({ selectingDelay = false }) { Text("取消") } })
    }
    if(appearance&&role!=null)ChatAppearanceDialog(state,vm,role,onPick={onWallpaperPick(role.scope());appearance=false}){appearance=false}
    if (heartDialog && role != null && chat != null && config != null) {
        HeartTextDialog(onDismiss = { heartDialog = false }) { picture ->
            heartDialog = false
            vm.stageComposerImage(role.scope(), chat.id, config, picture::prepare)
        }
    }
    if (imageLinkDialog && role != null && chat != null && config != null) {
        ImageLinkDialog(onDismiss = { imageLinkDialog = false }) { url ->
            imageLinkDialog = false
            vm.stageComposerImage(role.scope(), chat.id, config) { PublicImageSource.prepare(url) }
        }
    }
    if(portraits&&role!=null)PortraitDialog(state,vm,role,onPick={kind->onPortraitPick(role.scope(),kind);portraits=false}){portraits=false}
    if(library&&role!=null)MessageLibrary(role,vm){library=false}
    if (contextOpen && role != null && chat != null && chat.roleId == role.id) {
        ChatContextDialog(role, chat.id, vm.chatCoordinator) { contextOpen = false }
    }
    if (contactOpen && role != null && chat?.roleId == role.id) {
        ProactiveDialog(role, state, vm) { contactOpen = false }
    }
    if (statisticsOpen && role != null && chat != null && chat.roleId == role.id) {
        key(role.scope(), chat.id) {
            ChatStatisticsPage(role, chat.id, vm, onBack = { statisticsOpen = false })
        }
    }
    recalling?.let { message ->
        AlertDialog(onDismissRequest = { recalling = null }, title = { Text("撤回到输入框？") },
            text = { Text("这会从本机删除这条文字并放回输入框。角色回复和已保存的记忆会保留。已送达模型服务的内容无法撤回。") },
            confirmButton = {
                TextButton(enabled = role != null && !state.working && state.busyChat == null && draft.isEmpty() && plainText,
                    onClick = {
                        vm.recallText(requireNotNull(role).scope(), message) { replaceDraft(it) }
                        recalling = null
                    }) { Text("撤回编辑") }
            }, dismissButton = { TextButton({ recalling = null }) { Text("取消") } })
    }
    deleteTargets?.let {targets->AlertDialog(
        onDismissRequest={deleteTargets=null},title={Text(if(targets.size==1)"删除这条消息？" else "删除所选 ${targets.size} 条消息？")},
        text={Text("删除后会从本机聊天记录中移除。已由这些消息提炼的记忆会保留，但解除与原消息的来源关联。")},
        confirmButton={TextButton(enabled=!state.working,onClick={
            val currentRole=role;val currentChat=chat
            if(currentRole!=null&&currentChat!=null)vm.deleteMessages(currentRole.scope(),currentChat.id,targets.map {it.id})
            deleteTargets=null;selectedMessageIds=emptySet();selectionMode=false
        }){Text("删除",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton(onClick={deleteTargets=null}){Text("取消")}}
    )}
    translationSource?.let {source->AlertDialog(
        onDismissRequest={translationSource=null},title={Text("翻译消息")},
        text={Text("将把这条消息发送到当前聊天模型进行翻译。译文只显示在本机，不会加入聊天记录。")},
        confirmButton={TextButton(enabled=!state.working&&chat!=null&&role!=null,onClick={
            val currentRole=role;val currentChat=chat
            translationSource=null
            if(currentRole!=null&&currentChat!=null) {
                translationRequest=source
                vm.translateMessage(currentRole.scope(),currentChat.id,source.id) {translated->translationRequest=null;translatedMessage=source to translated}
            }
        }){Text("翻译")}},dismissButton={TextButton(onClick={translationSource=null}){Text("取消")}}
    )}
    translatedMessage?.let {(source,translated)->AlertDialog(
        onDismissRequest={translatedMessage=null},title={Text("翻译结果")},
        text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("原文",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(source.content)
            HorizontalDivider();Text("译文",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(translated)
        }},confirmButton={TextButton(onClick={copyMessages(listOf(source.copy(content=translated)));translatedMessage=null}){Text("复制译文")}},dismissButton={TextButton(onClick={translatedMessage=null}){Text("关闭")}}
    )}
    if(translationRequest!=null&&state.working)AlertDialog(onDismissRequest={},title={Text("正在翻译")},text={Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {CircularProgressIndicator(Modifier.size(24.dp));Text("正在请求当前聊天模型…")}},confirmButton={})
    speechMessages?.let {messages->if(role!=null&&chat!=null)SpeechPlaybackDialog(role,messages,chat.id,state,vm){speechMessages=null}}
    if(persona&&role!=null)PersonaEditorDialog(role,state,vm){persona=false}
    if (pickingOpening && mayChooseOpening) ChatOpeningDialog(
        state.chatOpenings, chat.openingMessage, state.working, onDismiss = { pickingOpening = false }, onChoose = { opening ->
            vm.chooseChatOpening(role.scope(), chat.id, chat.openingMessage, opening) { pickingOpening = false }
        }
    )
    if(worldbook&&role!=null)WorldbookDialog(role,state,vm){worldbook=false}
    if(regex&&role!=null)RegexDialog(role,state,vm){regex=false}
    if(preset&&role!=null)PresetDialog(role,state,vm){preset=false}
    if(relationships&&role!=null)RelationshipDialog(role,state,vm){relationships=false}
    if(memories&&role!=null)MemoryDialog(role,state,vm){memories=false}
    if(linkDialog&&role!=null&&chat!=null)LinkMaterialDialog(onDismiss={linkDialog=false}) {url->linkDialog=false;vm.readMessageLink(role.scope(),chat.id,url)}
    if(stickerLibrary&&role!=null)StickerLibraryDialog(role,state,vm,onImport={stickerLibrary=false;onStickerPick(role.scope())},onDismiss={stickerLibrary=false})
    if(imageGeneration&&role!=null&&chat!=null)ImageGenerationDialog(role,chat,state,vm,onSettings={onService(ServiceScreen.IMAGES)},onDismiss={imageGeneration=false})
    val insertLocalSpeech: (String) -> Boolean = { text ->
        appendDeviceDraft(draftValue.text, text) { updated ->
            replaceDraft(updated)
            voiceCaptureStart = false
            voiceDevices = null
            requestTyping = true
        }
    }
    if(state.recordedVoice!=null)VoiceTranscriptionDialog(state,vm,{onService(ServiceScreen.SPEECH)},insertLocalSpeech)
    if (voiceCaptureStart && role != null && chat != null) VoiceCaptureStartDialog(
        role, chat, vm, onDismiss = { voiceCaptureStart = false },
        onSelect = { devices -> voiceDevices = devices; voiceCaptureStart = false },
        onLocalDraft = insertLocalSpeech
    )
    if(voiceConversationStart&&role!=null&&chat!=null)VoiceConversationStartDialog(role,chat,state,vm,onDismiss={voiceConversationStart=false}){transcription,synthesis,input,output,autoPause->
        voiceConversationStart=false;vm.startVoiceConversation(role.scope(),chat.id,transcription,synthesis,input,output,autoPause)
    }
    state.voiceConversation?.takeIf {it.scope==role?.scope()&&it.chatId==chat?.id}?.let {VoiceConversationDialog(it,vm)}
    if(readingLibrary&&role!=null&&chat!=null)ReadingLibraryDialog(role,chat,state,vm,readingReference,onImport={onReadingFilePick(role.scope())},onDismiss={readingLibrary=false;readingReference=null})
    details?.let { message->AlertDialog(onDismissRequest={details=null},title={Text("消息信息")},text={Text("发送时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.CHINA).format(Date(message.createdAt))}"+
        if(message.kind=="assistant"&&message.elapsedMs>=0)"\n回复用时：${message.elapsedMs/1000.0} 秒"else"")},confirmButton={TextButton(onClick={details=null}){Text("关闭")}}) }
}

@Composable private fun ChatOpeningDialog(
    choices: List<String>, current: String, working: Boolean, onDismiss: () -> Unit, onChoose: (String) -> Unit
) {
    var selected by remember(choices, current) { mutableStateOf(current) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("选择开场白") }, text = {
        LazyColumn(Modifier.heightIn(max = 360.dp).selectableGroup()) {
            items(choices) { opening ->
                val checked = selected == opening
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(checked, enabled = !working, role = Role.RadioButton, onClick = { selected = opening })
                    .padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioButton(selected = checked, onClick = null, enabled = !working)
                    Column(Modifier.weight(1f)) {
                        if (opening == current) Text("当前开场白", style = MaterialTheme.typography.labelMedium)
                        Text(if (opening.isBlank()) "直接开始聊天" else opening,
                            maxLines = if (checked) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { onChoose(selected) }, enabled = selected != current && !working) { Text("使用此开场白") }
    }, dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("取消") } })
}

@Composable private fun GeneratedImageBubble(image:GeneratedImage,role:RoleEntity?,active:Boolean,vm:CompanionViewModel) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Start,verticalAlignment=Alignment.Top) {
        if(role!=null)PortraitAvatar(role.name,role.scope(),vm,36.dp)
        Spacer(Modifier.width(10.dp))
        Surface(shape=themedMessageShape(false),color=MaterialTheme.colorScheme.surface,shadowElevation=0.5.dp,modifier=Modifier.widthIn(max=340.dp)) {
            Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                when(image.state) {
                    MessageState.COMPLETE-> {
                        val bytes=image.data
                        val bitmap=remember(image.sha256){bytes?.let {BitmapFactory.decodeByteArray(it,0,it.size)}}
                        if(bitmap!=null)Image(bitmap.asImageBitmap(),"AI 生成图片",Modifier.fillMaxWidth().aspectRatio(image.width.toFloat()/image.height).clip(RoundedCornerShape(14.dp)),contentScale=ContentScale.Fit)
                        else Text("生成图片无法显示",color=MaterialTheme.colorScheme.error)
                    }
                    MessageState.QUEUED,MessageState.WAITING,MessageState.GENERATING->Column(Modifier.fillMaxWidth().padding(18.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator();Text("正在生成 ${image.requestedSize} 图片…")
                        if(active)OutlinedButton(onClick=vm::cancelImageGeneration){Icon(Icons.Default.Stop,null);Spacer(Modifier.width(6.dp));Text("停止生图")}
                    }
                    MessageState.CANCELLED->Text("图片生成已取消，没有保存伪造结果。",Modifier.padding(10.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                    MessageState.FAILED->Text(errorText(image.errorCode),Modifier.padding(10.dp),color=MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
                Text(image.prompt,Modifier.padding(horizontal=6.dp),style=MaterialTheme.typography.bodyMedium,maxLines=5,overflow=TextOverflow.Ellipsis)
                Text("${image.model} · ${image.requestedSize}",Modifier.padding(start=6.dp,end=6.dp,bottom=4.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(46.dp))
    }
}

@Composable private fun TimeSeparator(label:String,ink:Color) {
    Box(Modifier.fillMaxWidth().padding(vertical=7.dp),contentAlignment=Alignment.Center) {
        Surface(color=ink.copy(alpha=0.08f),shape=RoundedCornerShape(8.dp)) {
            Text(label,Modifier.padding(horizontal=10.dp,vertical=4.dp),fontSize=12.sp,color=ink.copy(alpha=0.72f))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun MessageBubble(
    bubble:TimelineBubble,role:RoleEntity?,palette:ChatPalette,vm:CompanionViewModel,highlighted:Boolean,
    selected:Boolean,selectionMode:Boolean,menuExpanded:Boolean,speechPlaying:Boolean,onDismissMenu:()->Unit,onTap:()->Unit,onLongPress:()->Unit,onOperation:(MessageOperation)->Unit,onReaction:(String)->Unit
) {
    val user=bubble.message?.kind=="user"
    Row(Modifier.fillMaxWidth(),horizontalArrangement=if(user)Arrangement.End else Arrangement.Start,verticalAlignment=Alignment.Top) {
        if(!user) { if(role!=null)PortraitAvatar(role.name,role.scope(),vm,36.dp);Spacer(Modifier.width(10.dp)) } else Spacer(Modifier.width(46.dp))
        Column(Modifier.weight(1f,fill=false).widthIn(max=420.dp),horizontalAlignment=if(user)Alignment.End else Alignment.Start) {
            Box {
                // 轻点收起输入面板，消息操作留给长按菜单。
                Surface(modifier=if(bubble.message!=null)Modifier.heightIn(min=48.dp).combinedClickable(
                    enabled=true,onClickLabel=if(selectionMode)"选择消息" else null,onLongClickLabel="消息操作",onClick=onTap,onLongClick=onLongPress
                )else Modifier,
                    border=when {selected->BorderStroke(2.dp,MaterialTheme.colorScheme.primary);highlighted->BorderStroke(2.dp,MaterialTheme.colorScheme.primary);else->null},
                    color=if(user)palette.outgoing else palette.incoming,shape=themedMessageShape(user),shadowElevation=0.5.dp) {
                    Column(Modifier.padding(horizontal=if(bubble.attachment==null&&bubble.material==null&&bubble.sticker==null&&bubble.voice==null)14.dp else 6.dp,vertical=if(bubble.attachment==null&&bubble.material==null&&bubble.sticker==null&&bubble.voice==null)11.dp else 6.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        bubble.message?.takeIf {it.quotedPreview.isNotBlank()}?.let {message->QuotePreview(message,palette)}
                        bubble.attachment?.let {attachment->ImageContent(attachment)}
                        bubble.material?.let {material->MessageMaterialCard(material,palette.ink)}
                        bubble.sticker?.let {sticker->StickerContent(sticker)}
                        bubble.voice?.let {voice->VoiceBubbleContent(voice,palette)}
                        if(bubble.text.isNotEmpty()&&bubble.voice==null)Box(Modifier.padding(horizontal=if(bubble.attachment==null&&bubble.material==null&&bubble.sticker==null)0.dp else 8.dp,vertical=if(bubble.attachment==null&&bubble.material==null&&bubble.sticker==null)0.dp else 4.dp)){BasicMarkdown(bubble.text,palette.ink)}
                    }
                }
                bubble.message?.let {message->
                    val operations=listOf(
                        Triple(MessageOperation.COPY,"复制",Icons.Default.ContentCopy),
                        Triple(MessageOperation.FORWARD,"转发",Icons.AutoMirrored.Filled.Send),
                        Triple(MessageOperation.FAVORITE,if(message.favorite)"取消收藏" else "收藏",if(message.favorite)Icons.Default.Star else Icons.Default.StarBorder),
                        Triple(MessageOperation.DELETE,"删除",Icons.Default.DeleteOutline),
                        Triple(MessageOperation.SELECT,"多选",Icons.Default.CheckCircleOutline),
                        Triple(MessageOperation.QUOTE,"引用",Icons.Default.FormatQuote),
                        Triple(MessageOperation.TRANSLATE,"翻译",Icons.Default.Translate),
                        Triple(MessageOperation.SPEAK,if(speechPlaying)"停止朗读" else "连续朗读",if(speechPlaying)Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp),
                        Triple(MessageOperation.EXPORT,"保存回复",Icons.Default.SaveAlt),
                        Triple(MessageOperation.EXTRACT,"提炼记忆",Icons.Default.Bookmarks),
                        Triple(MessageOperation.SELECT_UP,"向上选",Icons.Default.CheckCircleOutline),
                        Triple(MessageOperation.SELECT_DOWN,"向下选",Icons.Default.CheckCircleOutline),
                        Triple(MessageOperation.RECALL,"撤回",Icons.AutoMirrored.Filled.ArrowBack)
                    ).filter { option -> option.first != MessageOperation.RECALL ||
                        (message.kind == "user" && message.content.isNotBlank() && message.content.length <= 12000 &&
                            message.state == MessageState.COMPLETE && bubble.attachment == null && bubble.material == null &&
                            bubble.sticker == null && bubble.voice == null) }
                    DropdownMenu(expanded=menuExpanded,onDismissRequest=onDismissMenu,modifier=Modifier.width(320.dp),shape=RoundedCornerShape(12.dp),containerColor=Color(0xFF3F3F3F),tonalElevation=0.dp,shadowElevation=10.dp) {
                        Column(Modifier.padding(horizontal=8.dp,vertical=6.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal=2.dp,vertical=2.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
                                Reactions.ROLE_EMOJI.forEach {emoji->
                                    val active=bubble.reactions.any {it.emoji==emoji&&it.side==Reactions.USER}
                                    Text(emoji,Modifier.clip(CircleShape).clickable{onReaction(emoji);onDismissMenu()}.padding(6.dp),fontSize=20.sp,color=if(active)Color.White else Color.White.copy(alpha=0.72f))
                                }
                            }
                            HorizontalDivider(color=Color.White.copy(alpha=0.14f))
                            val operationRows=operations.chunked(4)
                            operationRows.forEachIndexed {index,row->
                                Row(Modifier.fillMaxWidth()) {
                                row.forEach {(operation,label,icon)->
                                    val textAvailable=message.content.isNotBlank()
                                    val enabled=when(operation) {
                                        MessageOperation.COPY,MessageOperation.FORWARD,MessageOperation.QUOTE,MessageOperation.TRANSLATE->textAvailable&&message.state==MessageState.COMPLETE
                                        MessageOperation.FAVORITE->message.state !in activeStates
                                        MessageOperation.DELETE->message.state !in activeStates
                                        MessageOperation.SPEAK->speechPlaying||(textAvailable&&message.state==MessageState.COMPLETE)
                                        MessageOperation.EXPORT,MessageOperation.EXTRACT->message.kind=="assistant"&&textAvailable&&message.state==MessageState.COMPLETE
                                        else->true
                                    }
                                    Column(Modifier.weight(1f).height(66.dp).clickable(enabled=enabled,onClickLabel=label,onClick={onOperation(operation)}).padding(horizontal=2.dp,vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                                        Icon(icon,label,Modifier.size(22.dp),tint=if(enabled)Color.White else Color.White.copy(alpha=0.38f))
                                        Text(label,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=11.sp,color=if(enabled)Color.White else Color.White.copy(alpha=0.38f))
                                    }
                                }
                                }
                                if(index<operationRows.lastIndex)HorizontalDivider(color=Color.White.copy(alpha=0.14f))
                            }
                        }
                    }
                }
            }
            if(bubble.reactions.isNotEmpty()) {
                Row(Modifier.padding(top=4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    bubble.reactions.groupBy {it.emoji}.forEach {(emoji,list)->
                        Surface(shape=RoundedCornerShape(10.dp),color=palette.reaction,shadowElevation=1.dp) {
                            Text(emoji+(if(list.size>1)" ${list.size}" else ""),Modifier.padding(horizontal=6.dp,vertical=2.dp),fontSize=11.sp,color=palette.ink)
                        }
                    }
                }
            }
        }
        if(user) { Spacer(Modifier.width(10.dp));if(role!=null)PortraitAvatar(role.selfName(),role.scope(),vm,36.dp,"self") } else Spacer(Modifier.width(46.dp))
    }
}

@Composable private fun QuotePreview(message:MessageEntity,palette:ChatPalette) {
    Surface(color=palette.ink.copy(alpha=0.08f),shape=RoundedCornerShape(8.dp)) {
        Text("${message.quotedSpeaker}：${message.quotedPreview.replace('\n',' ')}",Modifier.padding(horizontal=9.dp,vertical=6.dp),maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=12.sp,fontWeight=FontWeight.Medium,color=palette.ink.copy(alpha=0.78f))
    }
}

@Composable private fun ImageContent(attachment:MessageAttachment) {
    val bitmap=remember(attachment.sha256){BitmapFactory.decodeByteArray(attachment.data,0,attachment.data.size)}
    if(bitmap!=null)Image(bitmap.asImageBitmap(),"用户发送的图片",Modifier.width(260.dp).aspectRatio(attachment.width.toFloat()/attachment.height).clip(RoundedCornerShape(14.dp)),contentScale=ContentScale.Crop)
    else Text("图片无法显示",Modifier.padding(8.dp),color=MaterialTheme.colorScheme.error)
}

@Composable private fun StickerContent(sticker:MessageSticker) {
    val bitmap=remember(sticker.sha256){BitmapFactory.decodeByteArray(sticker.data,0,sticker.data.size)}
    if(bitmap!=null)Image(bitmap.asImageBitmap(),sticker.displayName,Modifier.widthIn(max=190.dp).heightIn(max=190.dp).aspectRatio(sticker.width.toFloat()/sticker.height).clip(RoundedCornerShape(14.dp)),contentScale=ContentScale.Fit)
    else Text("表情素材无法显示",Modifier.padding(8.dp),color=MaterialTheme.colorScheme.error)
}

@Composable private fun VoiceBubbleContent(voice:MessageVoice,palette:ChatPalette) {
    var playing by remember(voice.messageId){mutableStateOf(false)}
    val player=remember(voice.messageId){MessageVoicePlayer()}
    DisposableEffect(voice.messageId){onDispose {player.stop()}}
    LaunchedEffect(playing){if(playing){delay(voice.durationMs);playing=false}}
    Row(Modifier.widthIn(min=170.dp,max=260.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        IconButton(onClick={if(playing){player.stop();playing=false}else{playing=true;player.play(voice.sampleRate,voice.data){}}},modifier=Modifier.size(36.dp)) {
            Icon(if(playing)Icons.Default.Pause else Icons.AutoMirrored.Filled.VolumeUp,"播放语音",Modifier.size(20.dp),tint=palette.ink)
        }
        Row(Modifier.weight(1f).height(26.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(2.dp)) {
            voice.waveform.forEach {level->
                val barHeight=(3+(level.toInt() and 0xFF)/255f*22).dp
                Box(Modifier.width(2.dp).height(barHeight).background(palette.waveform.copy(alpha=if(playing)0.9f else 0.45f),RoundedCornerShape(1.dp)))
            }
        }
        Text(MessageVoices.secondsText(voice.durationMs),fontSize=11.sp,color=palette.ink.copy(alpha=0.72f))
    }
}

@Composable private fun MessageMaterialCard(material:MessageMaterial,ink:Color) {
    Surface(shape=RoundedCornerShape(14.dp),color=ink.copy(alpha=0.075f),modifier=Modifier.widthIn(min=220.dp,max=280.dp)) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Icon(if(material.kind==TextMaterials.KIND_LINK)Icons.Default.Link else Icons.Default.Description,null,Modifier.size(28.dp),tint=ink.copy(alpha=0.8f))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(material.displayName,color=ink,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(buildString {append(when(material.kind){TextMaterials.KIND_LINK->"网页资料";TextMaterials.KIND_READING->"伴读引用";else->"文本文件"});append(" · ");append(material.text.length);append(" 字");if(material.kind==TextMaterials.KIND_READING)runCatching {ReadingDocuments.parseReference(requireNotNull(material.sourceUrl))}.getOrNull()?.let {append(" · 字符 ").append(it.start).append("–").append(it.end)};if(material.truncated)append(" · 已截取")},fontSize=12.sp,color=ink.copy(alpha=0.72f))
            }
        }
    }
}

@Composable private fun ImageLinkDialog(onDismiss: () -> Unit, load: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val url = remember(text) { PublicImageSource.parse(text.trim()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("网络图片") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(text, { if (it.length <= TextMaterials.MAX_URL) text = it },
                Modifier.fillMaxWidth(), label = { Text("HTTPS 图片直链") }, singleLine = true,
                isError = text.isNotBlank() && url == null)
            if (url != null) Text("将访问 ${url.host}", style = MaterialTheme.typography.titleSmall)
            Text("确认后会向该网站请求图片，网站能看到你的 IP 和链接参数。仅接受公开域名、标准端口和 20 MB 以内的 JPEG、PNG、WebP 直链，不跟随跳转。图片会放入输入框，点发送才会交给当前模型。",
                style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        TextButton(onClick = { load(text.trim()) }, enabled = url != null) { Text("读取并预览") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable private fun LinkMaterialDialog(onDismiss:()->Unit,onRead:(String)->Unit) {
    var value by remember {mutableStateOf("")}
    val valid=remember(value){runCatching {TextMaterials.normalizeHttpsUrl(value);true}.getOrDefault(false)}
    AlertDialog(onDismissRequest=onDismiss,title={Text("读取 HTTPS 链接")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(value,{if(it.length<=TextMaterials.MAX_URL)value=it},Modifier.fillMaxWidth(),label={Text("网页地址")},placeholder={Text("https://example.com/article")},singleLine=true)
        Text("应用会立即联网读取这个地址。不会携带 API Key 或 Cookie，不执行页面脚本，也不会跟随重定向。只接受 UTF-8 文本、Markdown 或 HTML；读取后仍需预览确认。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }},confirmButton={TextButton(enabled=valid,onClick={onRead(value.trim())}){Text("读取并预览")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ReplyStyleSelector(style: String,enabled: Boolean=true,onChange:(String)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("回复方式",style=MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilterChip(style=="short",{onChange("short")},enabled=enabled,label={Text("连续短消息")})
            FilterChip(style=="paragraph",{onChange("paragraph")},enabled=enabled,label={Text("整段回复")})
        }
    }
}

@Composable private fun NewConversationDialog(state: CompanionState,role:RoleEntity,onDismiss:()->Unit,onCreate:(String)->Unit) {
    var config by remember(role.id) { mutableStateOf(role.defaultConfigId) }
    AlertDialog(onDismissRequest=onDismiss,title={Text("与${role.name}聊天")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("选择聊天模型",style=MaterialTheme.typography.titleSmall)
        state.configs.forEach { item->Row(Modifier.fillMaxWidth().clickable { config=item.id },verticalAlignment=Alignment.CenterVertically) { RadioButton(config==item.id,{config=item.id});Text(item.name) } }
    }},confirmButton={TextButton(enabled=config!=null&&!state.working,onClick={onCreate(requireNotNull(config))}){Text("开始聊天")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

@Composable internal fun BasicMarkdown(text: String,ink: Color) {
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
        var code=false
        text.lines().forEach { line->
            if(line.startsWith("```")||line.startsWith("~~~"))code=!code else {
                val heading=!code&&Regex("^#{1,3} .*?").containsMatchIn(line)
                Text(if(heading)line.trimStart('#',' ')else line,fontSize=16.sp,lineHeight=24.sp,color=ink,
                    fontWeight=if(heading)FontWeight.SemiBold else FontWeight.Normal,fontFamily=if(code)FontFamily.Monospace else FontFamily.Default)
            }
        }
    }
}

internal fun timeLabel(time: Long)=SimpleDateFormat(if(System.currentTimeMillis()-time<86_400_000)"HH:mm"else"M/d",Locale.CHINA).format(Date(time))
private fun timelineTimeLabel(time:Long):String {
    val now=System.currentTimeMillis()
    val format=when {
        SimpleDateFormat("yyyy",Locale.CHINA).format(Date(time))!=SimpleDateFormat("yyyy",Locale.CHINA).format(Date(now))->"yyyy年M月d日 HH:mm"
        SimpleDateFormat("yyyyMMdd",Locale.CHINA).format(Date(time))!=SimpleDateFormat("yyyyMMdd",Locale.CHINA).format(Date(now))->"M月d日 HH:mm"
        else->"HH:mm"
    }
    return SimpleDateFormat(format,Locale.CHINA).format(Date(time))
}
