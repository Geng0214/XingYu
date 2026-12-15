package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.BuildConfig
import com.ai.assistance.operit.R
import com.ai.assistance.operit.api.AppUpdateCheck
import com.ai.assistance.operit.api.UpdateStatus
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AppTextPage(title: String, text: String, back: () -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        EditorHeader(title, back)
        if (text.isBlank()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("暂无内容", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            // 随包许可有数千行，分批排版以免窄屏大字号时生成超高的单个文本节点。
            val blocks = remember(text) { text.lines().chunked(32).map { it.joinToString("\n") } }
            LazyColumn(
                Modifier.widthIn(max = 680.dp).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
            ) {
                items(blocks) { block ->
                    SelectionContainer { Text(block, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}

@Composable
internal fun LicensePage(title: String, back: () -> Unit) {
    val assets = LocalContext.current.assets
    val text by produceState("正在读取开源声明…", assets) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("THIRD-PARTY-NOTICES.txt").bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                "无法读取随包开源声明。"
            }
        }
    }
    AppTextPage(title, text, back)
}

@Composable
internal fun VersionCheckPage(title: String, back: () -> Unit) {
    val endpoint = stringResource(R.string.xingyu_update_endpoint)
    var attempt by remember { mutableIntStateOf(0) }
    val checker = remember { AppUpdateCheck() }
    val status by produceState<UpdateStatus>(UpdateStatus.Checking, endpoint, attempt) {
        value = UpdateStatus.Checking
        value = checker.check(endpoint, BuildConfig.VERSION_CODE)
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        EditorHeader(title, back)
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            StarBanner("星语", subtitle = "当前版本 ${BuildConfig.VERSION_NAME}")
            Text(
                when (val result = status) {
                    UpdateStatus.Unconfigured -> "暂未配置更新地址"
                    UpdateStatus.Checking -> "正在检查新版本…"
                    UpdateStatus.Current -> "当前没有更新的版本"
                    is UpdateStatus.Available -> "发现新版本 ${result.name}"
                    UpdateStatus.Invalid -> "更新地址或版本信息格式有误"
                    UpdateStatus.Unreachable -> "暂时无法获取版本信息"
                },
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium
            )
            if (status == UpdateStatus.Checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status != UpdateStatus.Checking && status != UpdateStatus.Unconfigured) {
                OutlinedButton(onClick = { attempt++ }) { Text("重新检查") }
            }
        }
    }
}
