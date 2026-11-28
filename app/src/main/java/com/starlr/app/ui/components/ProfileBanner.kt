package com.starlr.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.starlr.app.ui.theme.SlBrand

@Composable
fun ProfileBanner(
    backgroundUrl: String?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(SlBrand.copy(alpha = 0.75f), MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)),
            ),
        ),
    ) {
        if (backgroundUrl != null) {
            val request = ImageRequest.Builder(LocalContext.current)
                .data(backgroundUrl)
                .crossfade(true)
                .build()
            // 底层：裁切铺满，作为两侧留白的氛围底色（不参与内容展示）
            AsyncImage(
                model = request,
                contentDescription = null,
                modifier = Modifier.matchParentSize().blur(18.dp).graphicsLayer { alpha = 0.35f },
                contentScale = ContentScale.Crop,
            )
            // 上层：完整显示上传的原图，不裁切（背景图上传保持原图，不预先裁剪）
            AsyncImage(
                model = request,
                contentDescription = "主页背景图",
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Fit,
            )
            // 轻微压暗，保证返回/设置按钮在浅色图片上也清晰
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.15f)))
        }
        content()
    }
}
