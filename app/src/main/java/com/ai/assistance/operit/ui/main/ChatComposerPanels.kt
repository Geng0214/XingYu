package com.ai.assistance.operit.ui.main

import android.graphics.BitmapFactory
import android.icu.text.BreakIterator
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.data.model.StickerAsset
import com.ai.assistance.operit.data.model.StickerAssets

internal enum class ChatComposerPanel { EMOJI, MORE }

internal fun TextFieldValue.insertChatEmoji(emoji: String): TextFieldValue {
    val start = selection.min
    val end = selection.max
    if (text.length - (end - start) + emoji.length > 12000) return this
    return TextFieldValue(text.replaceRange(start, end, emoji), TextRange(start + emoji.length))
}

internal fun TextFieldValue.eraseChatCharacter(): TextFieldValue {
    val end = selection.max
    if (end == 0) return this
    // 按字素删除，以免只删掉肤色、连接符或代理对的一半。
    val start = if (selection.collapsed) {
        BreakIterator.getCharacterInstance().apply { setText(this@eraseChatCharacter.text) }.preceding(end)
    } else selection.min
    return TextFieldValue(text.removeRange(start, end), TextRange(start))
}

internal data class ChatComposerAction(
    val title: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

@Composable
internal fun ChatMorePanel(actions: List<ChatComposerAction>, imagesEnabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(colors.surfaceVariant.copy(alpha = 0.48f))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val columns = when {
            // 平板竖屏可放九列时，十个入口要均分两行，避免最后一行只剩一个按钮。
            maxWidth >= 602.dp -> {
                val capacity = (maxWidth / 86.dp).toInt()
                val rows = (actions.size + capacity - 1) / capacity
                (actions.size + rows - 1) / rows
            }
            maxWidth >= 276.dp -> 4
            else -> 3
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.widthIn(max = (columns * 106).dp).fillMaxWidth()
                .heightIn(max = minOf(246.dp, LocalConfiguration.current.screenHeightDp.dp * 0.38f)),
            contentPadding = PaddingValues(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(actions, key = { it.title }) { action ->
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = action.enabled, role = Role.Button, onClick = action.onClick)
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.surface, modifier = Modifier.size(54.dp)) {
                        // 柔彩图标会自行设置前景和圆形底色。整体淡化，避免未开启图片输入时看起来仍可点。
                        ThemedIcon(action.icon, null, Modifier.padding(13.dp).alpha(if (action.enabled) 1f else 0.38f),
                            tint = colors.primary)
                    }
                    Text(action.title, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                        color = if (action.enabled) colors.onSurface else colors.onSurfaceVariant)
                }
            }
            if (!imagesEnabled) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("主模型未开启图片输入，可在「看图与视频」中另选辅助模型", textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ChatEmojiPanel(
    assets: List<StickerAsset>,
    working: Boolean,
    onEmoji: (String) -> Unit,
    canErase: Boolean,
    onErase: () -> Unit,
    onSticker: (StickerAsset) -> Unit,
    onStarCat: (StarCatSticker) -> Unit,
    onImport: () -> Unit,
    onManage: () -> Unit
) {
    var showStickers by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceVariant.copy(alpha = 0.48f)).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showStickers, onClick = { showStickers = false }, label = { Text("表情") })
                FilterChip(selected = showStickers, onClick = { showStickers = true }, label = { Text("表情包") })
            }
            if (showStickers) {
                TextButton(onClick = onManage) { Text("管理") }
            } else {
                IconButton(enabled = canErase, onClick = onErase, modifier = Modifier.alpha(if (canErase) 1f else 0.38f)) {
                    ThemedIcon(Icons.AutoMirrored.Filled.Backspace, "删除前一个字符或选中文字", tint = colors.onSurfaceVariant)
                }
            }
        }
        key(showStickers) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(if (showStickers) 78.dp else 48.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = minOf(204.dp, LocalConfiguration.current.screenHeightDp.dp * 0.33f)),
                contentPadding = PaddingValues(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showStickers) item {
                    Surface(
                        onClick = onImport, enabled = !working && assets.size < StickerAssets.MAX_PER_ROLE,
                        shape = RoundedCornerShape(12.dp), color = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer
                    ) {
                        Column(Modifier.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            ThemedIcon(Icons.Default.Add, null, Modifier.size(48.dp).padding(8.dp))
                            Text("导入图片", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                        }
                    }
                }
                if (showStickers) items(assets, key = { it.id }) { asset ->
                    val sizePx = with(LocalDensity.current) { 48.dp.roundToPx() }
                    // 平板一屏会同时露出多张表情。缩略图按控件尺寸采样，发送仍使用库中的原数据。
                    val picture = remember(asset.sha256, sizePx) {
                        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
                        val edge = maxOf(asset.width, asset.height)
                        while (edge / (options.inSampleSize * 2) >= sizePx) options.inSampleSize *= 2
                        BitmapFactory.decodeByteArray(asset.data, 0, asset.data.size, options)
                    }
                    Surface(onClick = { onSticker(asset) }, enabled = !working && picture != null, shape = RoundedCornerShape(12.dp),
                        color = colors.surface) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(5.dp)) {
                            if (picture != null) {
                                Image(picture.asImageBitmap(), null, Modifier.size(48.dp), contentScale = ContentScale.Fit)
                            } else {
                                ThemedIcon(Icons.Default.BrokenImage, "素材无法显示", Modifier.size(48.dp).padding(8.dp))
                            }
                            Text(asset.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (showStickers) items(StarCatSticker.entries, key = { "cat:${it.name}" }) { cat ->
                    val thumbnail = remember(cat) { cat.thumbnail().asImageBitmap() }
                    Surface(onClick = { onStarCat(cat) }, enabled = !working, shape = RoundedCornerShape(12.dp),
                        color = colors.surface) {
                        Column(Modifier.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(thumbnail, null, Modifier.size(48.dp))
                            Text(cat.label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                } else items(StickerAssets.EMOJI, key = { it }) { emoji ->
                    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { onEmoji(emoji) }, contentAlignment = Alignment.Center) {
                        Text(emoji, style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
    }
}
