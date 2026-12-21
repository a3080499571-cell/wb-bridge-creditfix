@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.wbbridge.app.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

/**
 * 添加账号的统一入口。
 *
 * 之前「导入 JSON」和「授权登录」是两条各自独立的路径，散在 FAB、标题栏、
 * 概览快捷卡三处，用户得先知道有这两种方式才能选。现在只留一个「添加账号」，
 * 点开先问一句「你想怎么加」，两条路都从这里分出去。
 */
@Composable
fun AddAccountDialog(state: AppState, onDismiss: () -> Unit) {
    // 整个弹窗一起入场：Dialog 系统窗口本身没有可用的过渡，自己补一层。
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }

    // 选中后先让弹窗收一下再切页，避免「啪」地直接跳走。
    var picked by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(picked) {
        val action = picked ?: return@LaunchedEffect
        delay(150)
        action()
    }

    val closing = picked != null
    val scale by animateFloatAsState(
        targetValue = when {
            closing -> 0.94f
            shown -> 1f
            else -> 0.90f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "addScale",
    )
    val panelAlpha by animateFloatAsState(
        targetValue = if (closing) 0f else if (shown) 1f else 0f,
        animationSpec = tween(if (closing) 130 else 200),
        label = "addAlpha",
    )

    Dialog(
        onDismissRequest = { if (!closing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 26.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 3.dp,
                shadowElevation = 10.dp,
                modifier = Modifier.fillMaxWidth().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = panelAlpha
                },
            ) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr("添加账号"),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                tr("选一种方式把账号接进来。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onDismiss, enabled = !closing) {
                            Icon(Icons.Rounded.Close, contentDescription = tr("取消"), modifier = Modifier.size(20.dp))
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    OptionCard(
                        index = 0,
                        icon = Icons.Rounded.Login,
                        tint = MaterialTheme.colorScheme.primary,
                        title = tr("授权账号"),
                        desc = tr("在官方页面登录，回到 App 会自动继续。"),
                        enabled = !closing,
                        onClick = {
                            if (picked == null) picked = { state.addByLogin() }
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                    OptionCard(
                        index = 1,
                        icon = Icons.Rounded.ContentPaste,
                        tint = MaterialTheme.colorScheme.tertiary,
                        title = tr("JSON 导入"),
                        desc = tr("粘贴一段 JSON，或从文件里读。"),
                        enabled = !closing,
                        onClick = {
                            if (picked == null) picked = { state.addByImport() }
                        },
                    )

                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = onDismiss,
                        enabled = !closing,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text(tr("取消"))
                    }
                }
            }
        }
    }
}

/**
 * 一个方式卡片。
 *
 * 两张卡错开 80ms 入场：先出现「授权」，紧跟着「导入」从下方浮上来，
 * 眼睛自然会先读标题再读第二张，不会两张糊在一起。
 */
@Composable
private fun OptionCard(
    index: Int,
    icon: ImageVector,
    tint: Color,
    title: String,
    desc: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(70L + index * 80L)
        shown = true
    }
    val appear by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(260, easing = LinearOutSlowInEasing),
        label = "optAlpha$index",
    )
    val rise by animateDpAsState(
        targetValue = if (shown) 0.dp else 22.dp,
        animationSpec = tween(340, easing = LinearOutSlowInEasing),
        label = "optRise$index",
    )

    // 图标慢慢上下浮：静态弹窗里唯一会动的东西，用来把视线拉过来。
    val drift = rememberInfiniteTransition(label = "optDrift$index")
    val floatY by drift.animateFloat(
        initialValue = -1.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2100 + index * 420, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "optFloat$index",
    )

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(
        targetValue = if (pressed) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "optPress$index",
    )

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = appear
                translationY = rise.toPx()
                scaleX = press
                scaleY = press
            }
            .clip(MaterialTheme.shapes.large)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick,
            ),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(tint.copy(alpha = 0.22f), tint.copy(alpha = 0.08f)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(19.dp).offset(y = floatY.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}
