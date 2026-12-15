package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.R

private val starInk = Color(0xFF20163D)
private val starViolet = Color(0xFF402966)
private val starCream = Color(0xFFFFF2DA)
private val starGold = Color(0xFFFFDEA4)

@Composable
internal fun StarBanner(
    title: String,
    modifier: Modifier = Modifier,
    onMoments: (() -> Unit)? = null,
    subtitle: String? = null
) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 120.dp).clip(RoundedCornerShape(28.dp))
            .background(Brush.horizontalGradient(listOf(starInk, starViolet)))
    ) {
        Box(Modifier.matchParentSize()) {
            Image(
                painterResource(R.drawable.ic_xingyu_art), null,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.55f).fillMaxHeight(),
                contentScale = ContentScale.Crop
            )
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to starInk,
                0.48f to starInk,
                0.64f to starInk.copy(alpha = 0.9f),
                0.85f to starInk.copy(alpha = 0.12f),
                1f to Color.Transparent
            )))
        }
        Column(
            Modifier.align(Alignment.CenterStart).fillMaxWidth(0.67f).padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, color = starCream, style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = starGold, style = MaterialTheme.typography.bodyMedium)
            if (onMoments != null) {
                Button(
                    onClick = onMoments,
                    colors = ButtonDefaults.buttonColors(containerColor = starGold, contentColor = starInk),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) { Text("角色动态", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
