package com.ai.assistance.operit.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.data.model.DiagnosticReport

@Composable
internal fun DiagnosticPreviewDialog(report: DiagnosticReport, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val preview = remember(report) { report.render() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("脱敏诊断") },
        text = {
            Text(
                preview,
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall
            )
        },
        confirmButton = {
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("星语脱敏诊断", preview))
            }) { Text("复制诊断") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
