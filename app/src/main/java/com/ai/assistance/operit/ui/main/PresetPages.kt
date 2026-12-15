package com.ai.assistance.operit.ui.main

import com.ai.assistance.operit.ui.main.ThemedIcon as Icon

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Notes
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

@Composable private fun PresetSurface(title:String,subtitle:String,leave:()->Unit,error:String?=null,content:@Composable ColumnScope.()->Unit) {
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

@Composable internal fun PresetDialog(role:RoleEntity,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    val scope=role.scope()
    val data by remember(scope){vm.preset(scope)}.collectAsStateWithLifecycle<PresetData?>(null)
    var editing by remember(scope){mutableStateOf<PresetEntry?>(null)}
    var creating by remember(scope){mutableStateOf(false)}
    var deleting by remember(scope){mutableStateOf<PresetEntry?>(null)}
    PresetSurface("预设提示词",role.name,{if(!state.working)onDismiss()},state.presetError) {
        val loaded=data
        when {
            loaded==null->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
            loaded.error!=null->Text(loaded.error,Modifier.padding(24.dp),color=MaterialTheme.colorScheme.error)
            else->LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=24.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                item {
                    Text("给对话固定一段开场设定",style=MaterialTheme.typography.titleMedium)
                    Text("预设条目按顺序注入到系统提示里，可以放文风要求、世界观常识或称呼约定；内容支持宏。",style=MaterialTheme.typography.bodyMedium,modifier=Modifier.padding(top=6.dp))
                }
                item {Button(onClick={creating=true},enabled=!state.working&&loaded.entries.size<PresetEntries.MAX_ENTRIES){Text("新建条目")}}
                if(loaded.entries.isEmpty())item {Text("还没有预设条目。",Modifier.padding(vertical=20.dp))}
                items(loaded.entries,key={it.id}) {entry->
                    Column {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(enabled=!state.working){editing=entry}.padding(vertical=8.dp)) {
                                Text(entry.title,style=MaterialTheme.typography.titleMedium)
                                Text(if(entry.position=="before")"前于角色 · 顺序 ${entry.sort}"else"后于角色 · 顺序 ${entry.sort}",style=MaterialTheme.typography.bodySmall)
                            }
                            Switch(entry.enabled,{vm.savePreset(scope,entry,entry.title,entry.content,entry.position,entry.sort,!it){}},
                                enabled=!state.working,modifier=Modifier.semantics {contentDescription="启用预设条目 ${entry.title}"})
                        }
                        Text(entry.content,maxLines=3,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick={editing=entry},enabled=!state.working){Text("编辑")}
                            TextButton(onClick={deleting=entry},enabled=!state.working){Text("删除",color=MaterialTheme.colorScheme.error)}
                        }
                        HorizontalDivider()
                    }
                }
                item {Text("脚本只影响新请求，不会回溯历史消息；内容支持宏，会在每次请求时按当时状态解析。角色复制会带走条目；个人加密备份会保留。",style=MaterialTheme.typography.bodySmall)}
            }
        }
    }
    val loaded=data
    if(loaded!=null&&loaded.error==null&&(creating||editing!=null))PresetEditor(role,editing,state,vm){creating=false;editing=null}
    deleting?.let {entry->AlertDialog(onDismissRequest={deleting=null},title={Text("删除“${entry.title}”？")},
        text={Text("删除后，新请求不再注入这条预设。已有聊天内容保持不变，此操作无法撤销。")},
        confirmButton={TextButton(onClick={vm.deletePreset(role.scope(),entry);deleting=null},enabled=!state.working){Text("删除")}},dismissButton={TextButton(onClick={deleting=null}){Text("取消")}})}
}

@Composable private fun PresetEditor(role:RoleEntity,initial:PresetEntry?,state:CompanionState,vm:CompanionViewModel,onDismiss:()->Unit) {
    var title by remember {mutableStateOf(initial?.title?:"")}
    var body by remember {mutableStateOf(initial?.content?:"")}
    var position by remember {mutableStateOf(initial?.position?:"after")}
    var sort by remember {mutableIntStateOf(initial?.sort?:0)}
    var enabled by remember {mutableStateOf(initial?.enabled?:true)}
    var discard by remember {mutableStateOf(false)}
    val changed=title!=(initial?.title?:"")||body!=(initial?.content?:"")||position!=(initial?.position?:"after")||sort!=(initial?.sort?:0)||enabled!=(initial?.enabled?:true)
    val valid=runCatching {PresetEntries.validate(title,body,position,sort)}.isSuccess
    val leave={if(!state.working){if(changed)discard=true else onDismiss()}}
    PresetSurface(if(initial==null)"新建预设条目"else"编辑预设条目",role.name,leave,state.presetError) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(title,{if(it.length<=PresetEntries.TITLE_LIMIT)title=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("条目标题")},enabled=!state.working)
            OutlinedTextField(body,{if(it.length<=PresetEntries.CONTENT_LIMIT)body=it},Modifier.fillMaxWidth(),minLines=5,maxLines=12,label={Text("提示词内容")},supportingText={Text("${body.length}/${PresetEntries.CONTENT_LIMIT} 字符 · 支持 {{char}}、{{user}} 等宏")},enabled=!state.working)
            Text("注入位置",style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(position=="before",{position="before"},label={Text("前于角色")},enabled=!state.working)
                FilterChip(position=="after",{position="after"},label={Text("后于角色")},enabled=!state.working)
            }
            Text("顺序：$sort",style=MaterialTheme.typography.titleSmall)
            Slider(sort.toFloat(),{sort=it.toInt()},valueRange=0f..100f,steps=99,enabled=!state.working,modifier=Modifier.semantics {contentDescription="预设条目顺序"})
            Text("数字越小越靠前；同侧条目按顺序依次拼接。",style=MaterialTheme.typography.bodySmall)
            Row(verticalAlignment=Alignment.CenterVertically){Text("保存后启用",Modifier.weight(1f));Switch(enabled,{enabled=it},enabled=!state.working,modifier=Modifier.semantics {contentDescription="保存后启用条目"})}
            if(!valid)Text("请填写标题和内容，并检查字数。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
        Button(onClick={vm.savePreset(role.scope(),initial,title,body,position,sort,enabled,onDismiss)},enabled=valid&&!state.working,modifier=Modifier.fillMaxWidth().padding(20.dp).heightIn(min=48.dp)){Icon(Icons.Default.Notes,null);Spacer(Modifier.width(8.dp));Text("保存条目")}
    }
    if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("放弃未保存的修改？")},confirmButton={TextButton(onClick=onDismiss){Text("放弃修改")}},dismissButton={TextButton(onClick={discard=false}){Text("继续编辑")}})
}
