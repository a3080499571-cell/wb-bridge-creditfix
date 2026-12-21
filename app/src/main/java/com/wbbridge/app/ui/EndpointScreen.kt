@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.wbbridge.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wbbridge.app.server.SERVER_BASE_URL
import com.wbbridge.app.server.SERVER_PORT
import com.wbbridge.app.server.ServerStatus

/**
 * 接口页：启停本地端点，给出客户端要填的值，附可直接复制的请求示例。
 *
 * 原来的版本只有「一个开关 + 三行信息」，用户装完客户端不知道下一步做什么，
 * 填错 baseUrl（漏掉 /v1）也看不出来。这里补上示例代码和客户端清单，
 * 让这一页能独立完成「配好一个客户端」这件事。
 */
@Composable
fun EndpointScreen(state: AppState) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // 通知被拒也照常启动：前台服务仍会运行，只是通知栏不显示。
        state.startServer()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "status") {
            EndpointStatusCard(
                state = state,
                onEnable = {
                    val needsPermission = Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    if (needsPermission) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else state.startServer()
                },
                onDisable = state::stopServer,
            )
        }

        item(key = "connection") { ConnectionCard(state) }

        item(key = "snippet") { SnippetCard(state) }

        item(key = "clients") { ClientGuideCard() }

        item(key = "note") {
            Text(
                tr("服务是前台进程，通知栏会常驻一条；如果系统仍然把它清掉，到电池设置里允许后台运行。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ //
// 状态主卡
// ------------------------------------------------------------------ //

@Composable
private fun EndpointStatusCard(state: AppState, onEnable: () -> Unit, onDisable: () -> Unit) {
    val running = ServerStatus.running
    val container by animateColorAsState(
        targetValue = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        animationSpec = tween(360, easing = LinearOutSlowInEasing),
        label = "endpointContainer",
    )
    val onContainer = if (running) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val dot by animateColorAsState(
        targetValue = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(300),
        label = "endpointDot",
    )
    val breathe = rememberInfiniteTransition(label = "endpointBreathe")
    val ring by breathe.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearOutSlowInEasing), RepeatMode.Restart),
        label = "endpointRing",
    )

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = container,
        shadowElevation = if (running) 2.dp else 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    if (running) {
                        Box(
                            Modifier.size(8.dp + 8.dp * ring).clip(CircleShape)
                                .background(dot.copy(alpha = (1f - ring) * 0.4f)),
                        )
                    }
                    Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (running) tr("运行中") else tr("已停止"),
                        style = MaterialTheme.typography.headlineSmall,
                        color = onContainer,
                    )
                    Text(
                        if (running) tr("已处理 %d 次请求", ServerStatus.requests)
                        else tr("打开开关后，客户端就能连上"),
                        style = MaterialTheme.typography.bodySmall,
                        color = onContainer.copy(alpha = 0.72f),
                    )
                }
                Switch(
                    checked = running,
                    onCheckedChange = { on -> if (on) onEnable() else onDisable() },
                )
            }

            if (!running) {
                val missing = state.active == null
                val error = ServerStatus.lastError
                if (missing || error != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        error ?: tr("还没有选中账号，先到「账号」页选一个"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FactTile(tr("端口"), SERVER_PORT.toString(), Modifier.weight(1f))
                FactTile(tr("请求"), ServerStatus.requests.toString(), Modifier.weight(1f))
                FactTile(
                    tr("监听"),
                    "127.0.0.1",
                    Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun FactTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ------------------------------------------------------------------ //
// 连接信息
// ------------------------------------------------------------------ //

@Composable
private fun ConnectionCard(state: AppState) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(
                tr("客户端要填的两项"),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 4.dp),
            )
            CopyRow(tr("端点"), SERVER_BASE_URL) { state.copy(I18n.t("端点"), SERVER_BASE_URL) }
            HorizontalDivider(Modifier.padding(horizontal = 18.dp))
            CopyRow(tr("密钥"), state.apiKey) { state.copy(I18n.t("密钥"), state.apiKey) }
            Text(
                tr("Base URL 必须带 /v1。部分客户端会自动补全，以实际请求路径为准。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun CopyRow(label: String, value: String, onCopy: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onCopy)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(44.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Rounded.ContentCopy,
            contentDescription = tr("复制%s", label),
            modifier = Modifier.size(17.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ------------------------------------------------------------------ //
// 请求示例
// ------------------------------------------------------------------ //

/** 示例代码：切到哪个语言就给哪个，带实际密钥，复制即可跑。 */
@Composable
private fun SnippetCard(state: AppState) {
    var mode by remember { mutableIntStateOf(0) }
    // SERVER_BASE_URL 本身就带 /v1，这里不能再拼一次。
    val base = SERVER_BASE_URL
    val key = state.apiKey
    val curl = remember(base, key) {
        """
        curl $base/chat/completions \
          -H "Authorization: Bearer $key" \
          -H "Content-Type: application/json" \
          -d '{
            "model": "从 /v1/models 里选一个",
            "messages": [{"role": "user", "content": "你好"}]
          }'
        """.trimIndent()
    }
    val python = remember(base, key) {
        """
        from openai import OpenAI

        client = OpenAI(base_url="$base", api_key="$key")
        resp = client.chat.completions.create(
            model="从 /v1/models 里选一个",
            messages=[{"role": "user", "content": "你好"}],
        )
        print(resp.choices[0].message.content)
        """.trimIndent()
    }
    val code = if (mode == 0) curl else python

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Terminal,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text(tr("请求示例"), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { state.copy(I18n.t("示例"), code) }) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = tr("复制示例"),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == 0,
                    onClick = { mode = 0 },
                    label = { Text("curl") },
                )
                FilterChip(
                    selected = mode == 1,
                    onClick = { mode = 1 },
                    label = { Text("Python") },
                )
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                AnimatedContent(
                    targetState = code,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "snippet",
                ) { text ->
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(14.dp),
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ //
// 客户端清单
// ------------------------------------------------------------------ //

@Composable
private fun ClientGuideCard() {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(tr("配置步骤"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            StepRow("1", tr("添加提供商，类型选 OpenAI"))
            StepRow("2", tr("Base URL 填上面的端点"))
            StepRow("3", tr("API Key 填上面的密钥"))
            StepRow("4", tr("刷新模型列表，挑一个模型"))
            StepRow("5", tr("发一条测试消息，看「记录」页有没有新条目"))
            Spacer(Modifier.height(10.dp))
            Text(
                tr("Cherry Studio、ChatBox、NextChat 等客户端的配置方式一致。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StepRow(index: String, text: String) {
    Row(
        Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                index,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
