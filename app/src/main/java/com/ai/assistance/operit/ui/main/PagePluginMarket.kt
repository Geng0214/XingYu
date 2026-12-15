package com.ai.assistance.operit.ui.main

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.errorText
import kotlinx.coroutines.CancellationException

private const val ALL_CATEGORIES="全部"

internal data class PagePluginCatalogState(
    val specs:List<PagePluginSpec> = emptyList(),
    val error:String? = null,
    val loading:Boolean = true
)

@Composable
internal fun rememberPagePluginCatalog():PagePluginCatalogState {
    val context=LocalContext.current
    var catalog by remember { mutableStateOf(PagePluginCatalogState()) }
    LaunchedEffect(context) {
        catalog=try { PagePluginCatalogState(PagePluginCatalog.load(context.assets),null,false) }
        catch(e:CancellationException){throw e}
        catch(e:Exception) {
            Log.e(TAG,"读取页面插件目录失败",e)
            PagePluginCatalogState(emptyList(),"页面插件目录读取失败，请更新应用后重试。",false)
        }
    }
    return catalog
}

private data class PagePluginSnapshotState(val json:String?=null, val error:String?=null)

@Composable
private fun rememberPagePluginSnapshot(state:CompanionState,vm:CompanionViewModel):PagePluginSnapshotState =
    produceState(PagePluginSnapshotState(),state.roles,state.inbox,state.messages,state.scope,state.chatId) {
        value=try { PagePluginSnapshotState(vm.pagePluginSnapshot()) }
        catch(e:CancellationException){throw e}
        catch(e:Exception) {
            Log.e(TAG,"生成页面插件快照失败",e)
            PagePluginSnapshotState(error=errorText(if(e is ChatFailure) e.code else "STORAGE"))
        }
    }.value

/** The market: browse by category, preview a page live, then install and enable it. */
@Composable
internal fun PagePluginMarket(state:CompanionState,vm:CompanionViewModel,onOpenPage:(String)->Unit,onBack:()->Unit) {
    val catalog=rememberPagePluginCatalog()
    val installed=state.pagePlugins.installed
    val enabled=state.pagePlugins.enabled
    var category by rememberSaveable { mutableStateOf(ALL_CATEGORIES) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(catalog.specs) {
        // A plugin that no longer ships with the app must not stay in the saved selection.
        if(catalog.specs.isNotEmpty())vm.reconcilePagePlugins(catalog.specs.map {it.id}.toSet())
    }
    BackHandler { if(detailId!=null)detailId=null else onBack() }
    val detail=catalog.specs.firstOrNull { it.id==detailId }
    Column(Modifier.fillMaxSize()) {
        if(detail!=null) EditorHeader(detail.name){detailId=null}
        else Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onBack){ThemedIcon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
            Text("页面插件",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                catalog.loading -> LoadingBox()
                catalog.error!=null -> MessageBox(catalog.error)
                detail!=null -> PagePluginDetail(detail,state,vm,detail.id in installed,detail.id in enabled,onOpenPage=onOpenPage)
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Text("页面插件用网页排版展示今天的日程、角色和宠物。安装并启用后，可以随时从这里打开。",
                        style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    val categories=listOf(ALL_CATEGORIES)+catalog.specs.map {it.category}.distinct()
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        categories.forEach { name ->
                            FilterChip(category==name,{category=name},label={Text(name)})
                        }
                    }
                    val enabledSpecs=catalog.specs.filter { it.id in enabled }
                    if(enabledSpecs.isNotEmpty()) {
                        Text("已启用",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                        enabledSpecs.forEach { spec ->
                            Surface(shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(start=16.dp,end=12.dp,top=10.dp,bottom=10.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                    Text(spec.name,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                                    Button(onClick={onOpenPage(spec.id)}){Text("打开")}
                                }
                            }
                        }
                    }
                    catalog.specs.filter { category==ALL_CATEGORIES||it.category==category }.forEach { spec ->
                        PagePluginCard(spec,spec.id in installed,spec.id in enabled,
                            onDetail={detailId=spec.id},
                            onInstall={vm.installPagePlugin(spec.id)},
                            onUninstall={vm.uninstallPagePlugin(spec.id)},
                            onToggle={vm.setPagePluginEnabled(spec.id,it)})
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun PagePluginCard(spec:PagePluginSpec,installed:Boolean,enabled:Boolean,
                            onDetail:()->Unit,onInstall:()->Unit,onUninstall:()->Unit,onToggle:(Boolean)->Unit) {
    Card(shape=RoundedCornerShape(22.dp),modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(spec.accent))))
                Text(spec.name,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                if(enabled) ThemedIcon(Icons.Default.CheckCircle,"已启用",Modifier.size(20.dp),tint=MaterialTheme.colorScheme.primary)
            }
            Text(spec.tagline,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            Text(spec.description,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                PagePluginBadge(spec.category)
                PagePluginBadge(if(spec.mode=="night")"夜间" else "白天")
                Text("版本 ${spec.version}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.End),verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick=onDetail){Text("详情与预览")}
                if(installed) {
                    OutlinedButton(onClick=onUninstall){Text("卸载")}
                    Button(onClick={onToggle(!enabled)}){Text(if(enabled)"停用" else "启用")}
                } else Button(onClick=onInstall){Text("安装")}
            }
        }
    }
}

@Composable
private fun PagePluginDetail(spec:PagePluginSpec,state:CompanionState,vm:CompanionViewModel,installed:Boolean,enabled:Boolean,
                             onOpenPage:(String)->Unit) {
    val snapshot=rememberPagePluginSnapshot(state,vm)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp),
        verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Card(shape=RoundedCornerShape(22.dp),modifier=Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(420.dp)) {
                when {
                    snapshot.error!=null -> MessageBox(snapshot.error)
                    snapshot.json==null -> LoadingBox()
                    // The preview renders the real page but refuses navigation, so trying an entry cannot leave the market.
                    else -> PagePluginView(spec.id,snapshot.json,state.inbox.map {it.roleId}.toSet(),false,{},Modifier.fillMaxSize())
                }
            }
        }
        Text(spec.tagline,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
        Text(spec.description,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("内容：${spec.highlights.joinToString("、")}",style=MaterialTheme.typography.bodyMedium)
        Text("版本 ${spec.version}，作者 ${spec.author}，${spec.license}。",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.End),verticalAlignment=Alignment.CenterVertically) {
            if(installed) {
                OutlinedButton(onClick={vm.uninstallPagePlugin(spec.id)}){Text("卸载")}
                Button(onClick={vm.setPagePluginEnabled(spec.id,!enabled)}){Text(if(enabled)"停用" else "启用")}
                if(enabled) Button(onClick={onOpenPage(spec.id)}){Text("打开页面")}
            } else Button(onClick={vm.installPagePlugin(spec.id)}){Text("安装")}
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** The full page view of one enabled page plugin. */
@Composable
internal fun PagePluginScreen(pluginId:String,state:CompanionState,vm:CompanionViewModel,onOpenTarget:(String)->Unit,onBack:()->Unit) {
    val catalog=rememberPagePluginCatalog()
    val snapshot=rememberPagePluginSnapshot(state,vm)
    val spec=catalog.specs.firstOrNull { it.id==pluginId }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onBack){ThemedIcon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
            Text(if(spec!=null)spec.name else "页面插件",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                catalog.error!=null -> MessageBox(catalog.error)
                catalog.loading -> LoadingBox()
                spec==null -> MessageBox("这个页面插件已不在目录中，请在插件市场里重新选择。")
                snapshot.error!=null -> MessageBox(snapshot.error)
                snapshot.json==null -> LoadingBox()
                else -> PagePluginView(spec.id,snapshot.json,state.inbox.map {it.roleId}.toSet(),true,onOpenTarget,Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun PagePluginBadge(text:String) {
    Surface(shape=RoundedCornerShape(8.dp),color=MaterialTheme.colorScheme.secondaryContainer) {
        Text(text,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSecondaryContainer,
            modifier=Modifier.padding(horizontal=8.dp,vertical=3.dp))
    }
}

@Composable
private fun LoadingBox() {
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}
}

@Composable
private fun MessageBox(text:String) {
    Box(Modifier.fillMaxSize().padding(24.dp),contentAlignment=Alignment.Center) {
        Text(text,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
    }
}
