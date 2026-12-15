package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ai.assistance.operit.data.model.*

@Composable private fun RegexSurface(title:String,subtitle:String,leave:()->Unit,error:String?=null,content:@Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=leave,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        // 独立窗口的页面必须不透明，否则会透出主界面的背景图。
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick=leave){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
                    Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.titleLarge);Text(subtitle,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)}
                }
                if(error!=null)Text(error,Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=8.dp),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                content()
            }
        }
    }
}

@Composable internal fun RegexDialog(role:RoleEntity,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    val scope=role.scope()
    val data by remember(scope){vm.regex(scope)}.collectAsStateWithLifecycle<RegexData?>(null)
    var editing by remember(scope){mutableStateOf<RegexScript?>(null)}
    var creating by remember(scope){mutableStateOf(false)}
    var deleting by remember(scope){mutableStateOf<RegexScript?>(null)}
    RegexSurface("正则脚本",role.name,{if(!state.working)onDismiss()},state.regexError) {
        val loaded=data
        when {
            loaded==null->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
            loaded.error!=null->Text(loaded.error,Modifier.padding(24.dp),color=MaterialTheme.colorScheme.error)
            else->LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=24.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                item {
                    Text("用查找替换改写文本",style=MaterialTheme.typography.titleMedium)
                    Text("脚本按顺序作用于这个角色发送的输入与收到的回复；替换串支持 \$1 组引用。",style=MaterialTheme.typography.bodyMedium,modifier=Modifier.padding(top=6.dp))
                }
                item {Button(onClick={creating=true},enabled=!state.working&&loaded.scripts.size<RegexScripts.MAX_ENTRIES){Text("新建脚本")}}
                if(loaded.scripts.isEmpty())item {Text("还没有脚本。可以把口头禅统一改成固定写法，或把术语替换成译名。",Modifier.padding(vertical=20.dp))}
                items(loaded.scripts,key={it.id}) {script->
                    Column {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(enabled=!state.working){editing=script}.padding(vertical=8.dp)) {
                                Text(script.name,style=MaterialTheme.typography.titleMedium)
                                Text(if(script.placement=="user_input")"发送的输入 · 顺序 ${script.sort}"else"收到的回复 · 顺序 ${script.sort}",style=MaterialTheme.typography.bodySmall)
                                Text(if(script.chatId==null)"此角色的全部会话"else loaded.chats.firstOrNull {it.id==script.chatId}?.title?:"关联会话不可用",style=MaterialTheme.typography.bodySmall)
                            }
                            Switch(!script.disabled,{vm.saveRegex(scope,script,script.chatId,script.name,script.findRegex,script.replaceText,script.placement,!it,script.sort){}},
                                enabled=!state.working,modifier=Modifier.semantics {contentDescription="启用正则脚本 ${script.name}"})
                        }
                        Text("查找 ${script.findRegex}",maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                        Text("替换为 ${script.replaceText}",maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick={editing=script},enabled=!state.working){Text("编辑")}
                            TextButton(onClick={deleting=script},enabled=!state.working){Text("删除",color=MaterialTheme.colorScheme.error)}
                        }
                        HorizontalDivider()
                    }
                }
                item {Text("脚本只影响新请求与新回复，不会回溯历史消息。角色复制会带走脚本；个人加密备份会保留。",style=MaterialTheme.typography.bodySmall)}
            }
        }
    }
    val loaded=data
    if(loaded!=null&&loaded.error==null&&(creating||editing!=null))RegexEditor(role,editing,loaded.chats,state,vm){creating=false;editing=null}
    deleting?.let {script->AlertDialog(onDismissRequest={deleting=null},title={Text("删除“${script.name}”？")},
        text={Text("删除后，新请求与新回复不再应用这条脚本。已有聊天内容保持不变，此操作无法撤销。")},
        confirmButton={TextButton(onClick={vm.deleteRegex(role.scope(),script);deleting=null},enabled=!state.working){Text("删除")}},dismissButton={TextButton(onClick={deleting=null}){Text("取消")}})}
}

@Composable private fun RegexEditor(role:RoleEntity,initial:RegexScript?,chats:List<ChatEntity>,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    var name by remember {mutableStateOf(initial?.name?:"")}
    var find by remember {mutableStateOf(initial?.findRegex?:"")}
    var replace by remember {mutableStateOf(initial?.replaceText?:"")}
    var placement by remember {mutableStateOf(initial?.placement?:"user_input")}
    var sort by remember {mutableIntStateOf(initial?.sort?:0)}
    var enabled by remember {mutableStateOf(initial?.disabled?.not()?:true)}
    var chatId by remember {mutableStateOf(initial?.chatId)}
    var discard by remember {mutableStateOf(false)}
    val changed=name!=(initial?.name?:"")||find!=(initial?.findRegex?:"")||replace!=(initial?.replaceText?:"")||placement!=(initial?.placement?:"user_input")||sort!=(initial?.sort?:0)||enabled!=(initial?.disabled?.not()?:true)||chatId!=initial?.chatId
    val valid=runCatching {RegexScripts.validate(name,find,replace,placement,sort,chatId)}.isSuccess&&(chatId==null||chats.any {it.id==chatId})
    val leave={if(!state.working){if(changed)discard=true else onDismiss()}}
    RegexSurface(if(initial==null)"新建正则脚本"else"编辑正则脚本",role.name,leave,state.regexError) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(name,{if(it.length<=RegexScripts.NAME_LIMIT)name=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("脚本名称")},enabled=!state.working)
            Text("作用位置",style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(placement=="user_input",{placement="user_input"},label={Text("发送的输入")},enabled=!state.working)
                FilterChip(placement=="ai_output",{placement="ai_output"},label={Text("收到的回复")},enabled=!state.working)
            }
            OutlinedTextField(find,{if(it.length<=RegexScripts.FIND_LIMIT)find=it},Modifier.fillMaxWidth(),minLines=2,maxLines=5,label={Text("查找（正则表达式）")},supportingText={Text("最长 ${RegexScripts.FIND_LIMIT} 字符；保存时会先试编译，写错会被拦下。")},enabled=!state.working)
            OutlinedTextField(replace,{if(it.length<=RegexScripts.REPLACE_LIMIT)replace=it},Modifier.fillMaxWidth(),minLines=2,maxLines=6,label={Text("替换为")},supportingText={Text("最长 ${RegexScripts.REPLACE_LIMIT} 字符；支持 \$1、\${name} 组引用。")},enabled=!state.working)
            ChatScopePicker(chats,chatId,true,!state.working){chatId=it}
            Text("应用顺序：$sort",style=MaterialTheme.typography.titleSmall)
            Slider(sort.toFloat(),{sort=it.toInt()},valueRange=0f..100f,steps=99,enabled=!state.working,modifier=Modifier.semantics {contentDescription="正则脚本应用顺序"})
            Text("数字越小越先应用。多个脚本依次接力处理同一份文本。",style=MaterialTheme.typography.bodySmall)
            Row(verticalAlignment=Alignment.CenterVertically){Text("保存后启用",Modifier.weight(1f));Switch(enabled,{enabled=it},enabled=!state.working,modifier=Modifier.semantics {contentDescription="保存后启用脚本"})}
            if(!valid)Text("请填写名称和查找内容，并检查正则写法、字数及会话范围。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
        Button(onClick={vm.saveRegex(role.scope(),initial,chatId,name,find,replace,placement,!enabled,sort,onDismiss)},enabled=valid&&!state.working,modifier=Modifier.fillMaxWidth().padding(20.dp).heightIn(min=48.dp)){Icon(Icons.Default.FindReplace,null);Spacer(Modifier.width(8.dp));Text("保存脚本")}
    }
    if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("放弃未保存的修改？")},confirmButton={TextButton(onClick=onDismiss){Text("放弃修改")}},dismissButton={TextButton(onClick={discard=false}){Text("继续编辑")}})
}
