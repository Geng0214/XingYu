package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource

/** 整屏背景图：带背景图的外观插件同时启用玻璃表面，让卡片浮在照片之上。 */
internal data class CompanionBackdrop(val id:String,val day:Int,val night:Int) {
    fun image(isDark:Boolean):Int=if(isDark) night else day
}

/** 当前外观是否处于玻璃模式；组件据此切换胶囊导航、胶囊输入框等专属造型。 */
internal val LocalCompanionGlass=staticCompositionLocalOf { false }

/** 玻璃边缘的高光细线：浅色模式贴近白色，深色模式只留一点反光。 */
internal fun glassHairline(dark:Boolean):Color=if(dark) Color.White.copy(alpha=0.16f) else Color.White.copy(alpha=0.62f)

/**
 * 把卡片与面板令牌换成半透明玻璃。容器级令牌保持不透明：
 * 对话框、菜单与底部面板是独立窗口，半透明会透出后面的页面。
 */
internal fun ColorScheme.withGlassSurfaces(isDark:Boolean):ColorScheme {
    val glass=if(isDark) Color(0xFF10161A) else Color.White
    fun tint(alpha:Float)=glass.copy(alpha=alpha)
    return copy(
        surface=tint(if(isDark) 0.56f else 0.60f),
        surfaceVariant=tint(if(isDark) 0.42f else 0.46f),
        surfaceContainerLowest=tint(if(isDark) 0.50f else 0.52f),
        surfaceContainerLow=tint(if(isDark) 0.60f else 0.66f),
        surfaceContainer=background,
        surfaceContainerHigh=background,
        surfaceContainerHighest=background,
        surfaceDim=background,
        surfaceBright=background
    )
}

@Composable
internal fun CompanionGlassBackdrop(backdrop:CompanionBackdrop,isDark:Boolean,modifier:Modifier=Modifier) {
    Box(modifier.fillMaxSize()) {
        Image(painterResource(backdrop.image(isDark)),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        // 压一层同色系薄雾，让照片退到文字后面；背景图本身已在打包前模糊过。
        Box(Modifier.fillMaxSize().background((if(isDark) Color(0xFF0A0F12) else Color(0xFFF4F6F7)).copy(alpha=if(isDark) 0.38f else 0.30f)))
    }
}
