package com.ai.assistance.operit.ui.main

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val heartColors = listOf(
    "莓红" to "#BD305C", "海蓝" to "#285EB7", "松绿" to "#087260",
    "藤紫" to "#7742B0", "暖黄" to "#FFD579"
)

internal fun heartTextAction(enabled: Boolean, onClick: () -> Unit) =
    ChatComposerAction("心形彩字", Icons.Default.FavoriteBorder, enabled, onClick)

@Composable
internal fun HeartTextDialog(
    onDismiss: () -> Unit,
    onConfirm: (HeartTextImage) -> Unit
) {
    var text by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(heartColors.first().second) }
    val picture = remember(text, color) { HeartTextImage.create(text, color) }
    val validColor = HeartTextImage.colorPattern.matches(color)
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("心形彩字") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 208.dp)
                        .fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                        .background(colors.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (picture != null) {
                        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "心形彩字预览，$text" }) {
                            picture.draw(drawContext.canvas.nativeCanvas, size.minDimension)
                        }
                    } else {
                        Text(
                            when {
                                !validColor -> "请填写六位十六进制色值，例如 #BD305C"
                                text.isBlank() -> "写下想说的话\n这里会显示心形预览"
                                else -> "请输入一行文字，最多 ${HeartTextImage.MAX_LETTERS} 个字"
                            },
                            Modifier.padding(16.dp), textAlign = TextAlign.Center
                        )
                    }
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("文字（最多 ${HeartTextImage.MAX_LETTERS} 个字）") },
                    singleLine = true, isError = text.isNotBlank() && validColor && picture == null
                )
                OutlinedTextField(
                    value = color, onValueChange = { color = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("文字颜色（#RRGGBB）") }, singleLine = true, isError = !validColor
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
                    for ((name, hex) in heartColors) {
                        val selected = hex.drop(1).equals(color.removePrefix("#"), ignoreCase = true)
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = name }
                                .selectable(selected, role = Role.RadioButton, onClick = { color = hex }),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) Box(Modifier.size(38.dp).border(2.dp, colors.onSurface, CircleShape))
                            Box(Modifier.size(28.dp).background(Color(AndroidColor.parseColor(hex)), CircleShape))
                        }
                    }
                }
                Text("图片在本机生成。回到聊天点「发送」后，图片才会发给当前模型。",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = picture != null, onClick = { onConfirm(requireNotNull(picture)) }) {
                Text("加入待发送")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
