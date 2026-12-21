package com.wbbridge.app.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * 首屏错峰入场：第 index 块延迟 index*55ms 浮上来。
 *
 * 只对前 [maxStaggered] 块生效。列表滚回去时被回收的 item 会重新组合，
 * 若无限错峰，长列表每滑一下都在重播动画，反而晕。后半段直接显示。
 */
@Composable
fun StaggerIn(
    index: Int,
    modifier: Modifier = Modifier,
    maxStaggered: Int = 6,
    content: @Composable () -> Unit,
) {
    var shown by remember(index) { mutableStateOf(index >= maxStaggered) }
    LaunchedEffect(index) {
        if (index < maxStaggered) {
            delay(index * 55L)
            shown = true
        }
    }
    val fade by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(300),
        label = "staggerAlpha",
    )
    val rise by animateDpAsState(
        targetValue = if (shown) 0.dp else 20.dp,
        animationSpec = tween(400, easing = LinearOutSlowInEasing),
        label = "staggerRise",
    )
    Box(
        modifier.fillMaxWidth().graphicsLayer {
            this.alpha = fade
            translationY = rise.toPx()
        },
    ) {
        content()
    }
}
