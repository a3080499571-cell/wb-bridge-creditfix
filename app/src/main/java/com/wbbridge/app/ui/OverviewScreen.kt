@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.wbbridge.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import com.wbbridge.app.server.CallLog
import com.wbbridge.app.server.CallRecord
import com.wbbridge.app.server.SERVER_BASE_URL
import com.wbbridge.app.server.ServerStatus

/**
 * 概览页：把「端点是否在跑、有几个号能用、今天用了多少」压进一屏。
 *
 * 原来的信息架构里，这三件事散在三个 Tab：端点在「接口」、可用性要逐张账号卡扫、
 * 用量在「记录」。用户每次想知道「现在能不能用」都得点三下。
 * 这一页只回答一个问题——**现在一切正常吗**——其余页面继续管细节。
 */
@Composable
fun OverviewScreen(state: AppState) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // 通知被拒也照常启动：前台服务仍然会跑，只是通知栏不显示。
        state.startServer()
    }
    val enableServer = {
        val needs = Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needs) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else state.startServer()
    }

    val accounts = state.accounts
    val records = CallLog.records
    val active = state.active
    val today = remember(records) { dayKey(System.currentTimeMillis()) }

    val todayRecords = remember(records, today) { records.filter { dayKey(it.at) == today } }
    val week = remember(records) { weekBuckets(records) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hero") {
            StaggerIn(index = 0) {
                EndpointHero(
                    state = state,
                    onEnable = enableServer,
                    onDisable = state::stopServer,
                )
            }
        }

        item(key = "metrics") {
            StaggerIn(index = 1) {
                MetricsRow(
                    accounts = accounts,
                    todayRecords = todayRecords,
                    active = active,
                )
            }
        }

        item(key = "health") {
            StaggerIn(index = 2) {
                HealthCard(accounts = accounts, onOpen = { state.tab = 1 })
            }
        }

        val shift = if (active != null) 1 else 0
        if (active != null) {
            item(key = "active") {
                StaggerIn(index = 3) {
                    ActiveAccountCard(account = active, onOpen = { state.tab = 1 })
                }
            }
        }

        item(key = "trend") {
            StaggerIn(index = 3 + shift) {
                TrendCard(week = week, onOpen = { state.tab = 4 })
            }
        }

        item(key = "actions") {
            StaggerIn(index = 4 + shift) {
                QuickActions(
                    onAdd = { state.openAdd() },
                    onTasks = {
                        // 只跳转不直接执行：批量默认开着，从概览页误触会把全部账号跑一遍。
                        state.tab = 2
                    },
                    onRecords = { state.tab = 4 },
                    onRefresh = { state.refreshNow() },
                    taskRunning = state.taskRunning,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ //
// 端点主卡
// ------------------------------------------------------------------ //

/**
 * 整个 App 最该被看到的东西：端点开关。
 *
 * 运行中整张卡铺主色容器并带一条极缓的呼吸光晕，停止时退回中性色——
 * 不用读文字就知道状态。地址和密钥点一下就复制。
 */
@Composable
private fun EndpointHero(state: AppState, onEnable: () -> Unit, onDisable: () -> Unit) {
    val running = ServerStatus.running
    val container by animateColorAsState(
        targetValue = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        animationSpec = tween(360, easing = LinearOutSlowInEasing),
        label = "heroContainer",
    )
    val onContainer = if (running) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val dot by animateColorAsState(
        targetValue = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(300),
        label = "heroDot",
    )
    val breathe = rememberInfiniteTransition(label = "heroBreathe")
    val ring by breathe.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearOutSlowInEasing), RepeatMode.Restart),
        label = "heroRing",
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
                        else tr("打开开关，客户端就能连上"),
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
                val hint = state.active?.let { null }
                    ?: tr("还没有选中账号，先到「账号」页选一个")
                val error = ServerStatus.lastError
                if (hint != null || error != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        error ?: hint!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 两个要填进客户端的值，直接做成可点的行。
            CopyField(
                label = tr("端点"),
                value = SERVER_BASE_URL,
                onCopy = { state.copy(I18n.t("端点"), SERVER_BASE_URL) },
            )
            Spacer(Modifier.height(8.dp))
            CopyField(
                label = tr("密钥"),
                value = state.apiKey,
                onCopy = { state.copy(I18n.t("密钥"), state.apiKey) },
            )
        }
    }
}

@Composable
private fun CopyField(label: String, value: String, onCopy: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onCopy),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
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
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.ContentCopy,
                contentDescription = tr("复制%s", label),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ------------------------------------------------------------------ //
// 关键指标
// ------------------------------------------------------------------ //

@Composable
private fun MetricsRow(accounts: List<Account>, todayRecords: List<CallRecord>, active: Account?) {
    val usable = accounts.count { accountStatusKey(it) == "可用" }
    val tokens = todayRecords.sumOf { it.totalTokens }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MetricTile(
            label = tr("可用账号"),
            value = "$usable/${accounts.size}",
            modifier = Modifier.weight(1f),
            emphasized = usable > 0 && usable == accounts.size,
        )
        MetricTile(
            label = tr("今日调用"),
            value = todayRecords.size.toString(),
            modifier = Modifier.weight(1f),
        )
        MetricTile(
            label = tr("今日 tokens"),
            value = formatTokensCompact(tokens),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
            // 数字变了就上下翻一格：刷新时能看出「这里刚更新过」。
            AnimatedContent(
                targetState = value,
                transitionSpec = {
                    (slideInVertically(tween(260, easing = LinearOutSlowInEasing)) { it / 2 } + fadeIn(tween(200))) togetherWith
                        (slideOutVertically(tween(180, easing = FastOutLinearInEasing)) { -it / 2 } + fadeOut(tween(140)))
                },
                label = "metricValue",
            ) { shown ->
                Text(
                    shown,
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

// ------------------------------------------------------------------ //
// 账号健康
// ------------------------------------------------------------------ //

@Composable
private fun HealthCard(accounts: List<Account>, onOpen: () -> Unit) {
    val grouped = remember(accounts) { accounts.groupBy { accountStatusKey(it) } }
    val order = listOf("可用", "未验证", "受限", "登录失效", "积分不足", "已过期")
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.outline,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.error,
        MaterialTheme.colorScheme.error,
    )
    val slices = order.mapIndexedNotNull { index, key ->
        val count = grouped[key]?.size ?: 0
        if (count == 0) null else DonutSlice(count.toFloat(), palette[index])
    }
    val usable = grouped["可用"]?.size ?: 0

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DonutChart(
                slices = slices,
                modifier = Modifier.size(76.dp),
                stroke = 11.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        usable.toString(),
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                    Text(
                        tr("可用"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("账号健康"), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (slices.isEmpty()) {
                    Text(
                        tr("还没有账号"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    order.forEachIndexed { index, key ->
                        val count = grouped[key]?.size ?: return@forEachIndexed
                        LegendRow(palette[index], tr(key), count)
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendRow(color: Color, label: String, count: Int) {
    Row(
        Modifier.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

// ------------------------------------------------------------------ //
// 当前账号
// ------------------------------------------------------------------ //

@Composable
private fun ActiveAccountCard(account: Account, onOpen: () -> Unit) {
    val total = account.creditTotal
    val remain = account.creditRemain
    val ratio = if (total > 0.0) (remain / total).toFloat().coerceIn(0f, 1f) else 0f
    val low = total > 0.0 && ratio <= 0.15f
    val color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val sweep by animateFloatAsState(
        targetValue = ratio,
        animationSpec = tween(720, easing = LinearOutSlowInEasing),
        label = "activeCredit",
    )

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            DonutChart(
                slices = if (account.creditKnown) {
                    listOf(
                        DonutSlice(sweep, color),
                        DonutSlice((1f - sweep).coerceAtLeast(0f), MaterialTheme.colorScheme.surfaceVariant),
                    )
                } else {
                    emptyList()
                },
                modifier = Modifier.size(64.dp),
                stroke = 9.dp,
                gapDegrees = 0f,
            ) {
                Text(
                    if (account.creditKnown) "${(ratio * 100).toInt()}%" else "—",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    account.label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    tr(if (account.region == Region.GLOBAL) "国际版 · %s" else "国内版 · %s", account.uid.ifBlank { "—" }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (account.creditKnown) {
                        tr("积分 %s / %s", formatCreditBalance(remain), formatCreditBalance(total))
                    } else {
                        tr("积分 —")
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = color,
                )
                if (account.creditResetAt > 0L) {
                    Text(
                        tr("%s 重置", formatResetDate(account.creditResetAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ //
// 近 7 天
// ------------------------------------------------------------------ //

@Composable
private fun TrendCard(week: List<DayBucket>, onOpen: () -> Unit) {
    val peak = week.maxOfOrNull { it.calls } ?: 0
    val totalTokens = week.sumOf { it.tokens }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("近 7 天"), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Text(
                    tr("%s tokens", formatTokensCompact(totalTokens)),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (peak == 0) tr("这 7 天还没有调用") else tr("最高一天 %d 次", peak),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            MiniBarChart(
                values = week.map { it.calls.toFloat() },
                labels = week.map { it.label },
                height = 64.dp,
            )
        }
    }
}

// ------------------------------------------------------------------ //
// 快捷操作
// ------------------------------------------------------------------ //

@Composable
private fun QuickActions(
    onAdd: () -> Unit,
    onTasks: () -> Unit,
    onRecords: () -> Unit,
    onRefresh: () -> Unit,
    taskRunning: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile(Icons.Rounded.PersonAdd, tr("添加账号"), Modifier.weight(1f), onAdd)
            ActionTile(Icons.Rounded.Bolt, tr("一键任务"), Modifier.weight(1f), onTasks, busy = taskRunning)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile(Icons.Rounded.Refresh, tr("刷新全部"), Modifier.weight(1f), onRefresh)
            ActionTile(Icons.Rounded.History, tr("任务记录"), Modifier.weight(1f), onRecords)
        }
    }
}

@Composable
private fun ActionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    busy: Boolean = false,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = modifier.clickable(enabled = !busy, onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}
