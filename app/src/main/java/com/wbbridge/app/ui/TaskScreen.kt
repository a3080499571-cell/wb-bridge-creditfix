package com.wbbridge.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import com.wbbridge.app.net.TaskCatalog
import com.wbbridge.app.net.TaskCenter

/**
 * 任务页：签到、成长任务、一次性加油包，一键跑完。
 *
 * 只做**幂等**动作：签到（重复签到上游回「已签到」）、接取、领奖、领养 Buddy、
 * 领加油包。不做那些要伪造活跃行为的点亮（造画布、批量假对话之类）——
 * 那类操作风险最高，也不是这个 App 该替用户决定的事。
 *
 * 批量模式默认开：养号的人要的就是「所有号一起签到」，而不是挨个点。
 */
@Composable
fun TaskScreen(state: AppState) {
    val active = state.active
    val snapshot = state.taskSnapshot
    val running = state.taskRunning
    var expanded by remember { mutableStateOf<String?>(null) }
    // 目录对齐是纯计算，任务列表变了再重算；不要放进 LazyColumn 的 item 里反复算。
    val catalog = remember(snapshot?.tasks) {
        snapshot?.let { TaskCenter.catalog(it.tasks) }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "hero") {
            TaskHero(
                account = active,
                snapshot = snapshot,
                running = running,
                checkinRunning = state.checkinRunning,
                batch = state.batchTasks,
                accountCount = state.accounts.size,
                progress = state.taskProgress,
                onRun = { state.runTasks() },
                onCheckin = { state.runCheckin() },
                onRefresh = { state.loadTaskSnapshot() },
                onOpenGrowth = { state.openBrowser("https://www.workbuddy.cn/profile/growth-center") },
                onBatchChange = { state.updateBatchTasks(it) },
            )
        }

        if (catalog != null && active?.region != Region.GLOBAL) {
            item(key = "catalog") { CatalogCard(catalog) }
        }

        if (state.taskResults.isNotEmpty()) {
            item(key = "results-title") {
                Text(
                    tr("本次结果"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                )
            }
            item(key = "results") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // 每跑完一个账号冒一行，前几行错开淡入；后面直接出现，不拖慢批量结果。
                    state.taskResults.forEachIndexed { index, row ->
                        StaggerIn(index = index, maxStaggered = 4) { ResultRow(row) }
                    }
                }
            }
        }

        if (state.taskLog.isNotEmpty()) {
            item(key = "log-title") {
                Text(
                    tr("执行日志"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                )
            }
            item(key = "log") {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        state.taskLog.takeLast(24).forEach { line ->
                            Text(
                                line,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }

        if (snapshot != null && snapshot.tasks.isEmpty()) {
            item(key = "no-tasks") {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text(tr("这个账号没有可做的任务"), style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr("成长任务要看账号本身有没有下发；点上面的刷新再试一次。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (snapshot != null && snapshot.tasks.isNotEmpty()) {
            item(key = "tasks-title") {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp)) {
                    Text(tr("任务"), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${snapshot.tasks.count { it.done }}/${snapshot.tasks.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(snapshot.tasks, key = { it.code }) { task ->
                val open = expanded == task.code
                TaskRow(
                    task = task,
                    open = open,
                    onToggle = { expanded = if (open) null else task.code },
                )
            }
            item(key = "tasks-hint") {
                Text(
                    tr("「待接取」的任务点一键执行会自动接取，上游从接取后才开始计数。标着具体操作的任务（发对话、传文件之类）要你自己做一次，App 不会替你伪造。"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun TaskHero(
    account: Account?,
    snapshot: TaskCenter.Snapshot?,
    running: Boolean,
    checkinRunning: Boolean,
    batch: Boolean,
    accountCount: Int,
    progress: AppState.TaskProgress?,
    onRun: () -> Unit,
    onCheckin: () -> Unit,
    onRefresh: () -> Unit,
    onOpenGrowth: () -> Unit,
    onBatchChange: (Boolean) -> Unit,
) {
    // 运行中让按钮的光带一直动：这是唯一能表示「在干活」的地方。
    val glow by animateFloatAsState(
        targetValue = if (running) 1f else 0f,
        animationSpec = tween(320, easing = LinearOutSlowInEasing),
        label = "glow",
    )

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("一键做任务"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onRefresh, enabled = !running && !checkinRunning) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = tr("刷新"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                tr("签到、领奖、Buddy、加油包一起做。只做重复执行也安全的动作，不伪造活跃。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))

            if (account == null) {
                Text(
                    tr("还没有选中账号，先到「账号」页选一个"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }

            // 当前账号 + 签到状态
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        account.label.take(1).uppercase(),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        account.label,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        tr(if (account.region == Region.GLOBAL) "国际版 · %s" else "国内版 · %s", account.domain.ifBlank { "—" }),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (snapshot != null) {
                    CheckinBadge(snapshot)
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatPill(tr("连登"), if (snapshot != null) tr("%d 天", snapshot.streak) else "—")
                StatPill(
                    tr("已完成"),
                    snapshot?.let { "${it.tasks.count { task -> task.done }}/${it.tasks.size}" } ?: "—",
                )
                StatPill(
                    tr("可领"),
                    snapshot?.let { it.tasks.count { task -> task.claimable }.toString() } ?: "—",
                )
                // 能量和盲盒只有国内版成长计划有，查不到（-1）就不显示，不占位。
                val energy = snapshot?.growth?.energy ?: -1
                if (energy >= 0) {
                    StatPill(tr("能量"), energy.toString())
                }
            }

            // 连登档位只有国内版有；7/14/28 天达标后必须去网页点「兑换」才到账。
            if (account != null && account.region == Region.CN && snapshot != null && snapshot.streak > 0) {
                Spacer(Modifier.height(10.dp))
                MilestoneHint(
                    streak = snapshot.streak,
                    milestone = snapshot.nextMilestone,
                    daysLeft = snapshot.daysToMilestone,
                    onClick = onOpenGrowth,
                )
            }

            // 批量开关：默认开。养号场景里「所有号一起跑」才是常用动作。
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("批量执行全部账号"), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            tr(if (batch) "共 %d 个账号，逐个跑" else "只跑当前账号", accountCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = batch,
                        onCheckedChange = onBatchChange,
                        enabled = !running,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onRun,
                enabled = !running && !checkinRunning,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                if (running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (progress != null && progress.total > 1) {
                            tr("正在执行 %d/%d · %s", progress.index, progress.total, progress.label)
                        } else {
                            tr("正在执行…")
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (batch && accountCount > 1) tr("一键执行全部 %d 个账号", accountCount)
                        else tr("一键执行"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 国内版单独给一个签到按钮：签到是每天唯一必做的动作，不该被整套流程绑住。
            if (account.region == Region.CN) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onCheckin,
                    enabled = !running && !checkinRunning,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    if (checkinRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(tr("签到中…"))
                    } else {
                        Icon(
                            Icons.Rounded.EventAvailable,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                snapshot == null -> tr("签到")
                                snapshot.checkedIn -> tr("今日已签到")
                                !snapshot.checkinActive -> tr("签到（未开放）")
                                else -> tr("签到")
                            },
                        )
                    }
                }
            }

            // 批量进度：第几个 / 共几个，跑到哪一眼看清。
            if (running && progress != null && progress.total > 1) {
                Spacer(Modifier.height(12.dp))
                val ratio by animateFloatAsState(
                    targetValue = progress.index.toFloat() / progress.total.coerceAtLeast(1),
                    animationSpec = tween(420, easing = LinearOutSlowInEasing),
                    label = "batchRatio",
                )
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }

            // 运行中的一条细光带：比转圈更安静，但一眼能看出没卡住。
            AnimatedVisibility(
                visible = glow > 0.02f,
                enter = fadeIn(tween(200)) + slideInVertically(tween(240)) { -it / 3 },
                exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 3 },
            ) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 10.dp).height(3.dp).clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                ),
                            ),
                        ),
                )
            }
        }
    }
}

/** 批量跑完每个账号一行：做了什么、拿到什么，一眼看完不用翻日志。 */
@Composable
private fun ResultRow(row: AppState.AccountResult) {
    val result = row.result
    val accent = when {
        result.claimed > 0 -> MaterialTheme.colorScheme.primary
        result.failed > 0 -> MaterialTheme.colorScheme.error
        result.checkedIn -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(3.dp).height(30.dp).clip(CircleShape).background(accent),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.label,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(checkinText(result.checkin))
                        if (result.reported > 0) append(" · ").append(tr("上报 %d 次", result.reported))
                        if (result.accepted > 0) append(" · ").append(tr("接取 %d", result.accepted))
                        if (result.total > 0) append(" · ").append(tr("完成 %d/%d", result.done, result.total))
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (result.claimed > 0) tr("+%d 奖励", result.claimed) else tr("0 奖励"),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1,
            )
        }
    }
}

private fun checkinText(state: TaskCenter.CheckinState): String = when (state) {
    TaskCenter.CheckinState.SUCCESS -> I18n.t("签到成功")
    TaskCenter.CheckinState.ALREADY -> I18n.t("已签到")
    TaskCenter.CheckinState.INACTIVE -> I18n.t("签到未开放")
    TaskCenter.CheckinState.FAILED -> I18n.t("签到失败")
    TaskCenter.CheckinState.UNKNOWN -> I18n.t("签到未知")
}

@Composable
private fun CheckinBadge(snapshot: TaskCenter.Snapshot) {
    val (label, color) = when {
        !snapshot.checkinActive -> tr("签到未开放") to MaterialTheme.colorScheme.onSurfaceVariant
        snapshot.checkedIn -> tr("今日已签") to MaterialTheme.colorScheme.primary
        else -> tr("待签到") to MaterialTheme.colorScheme.tertiary
    }
    Surface(shape = MaterialTheme.shapes.small, color = color.copy(alpha = 0.12f)) {
        Text(
            label,
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 连登档位提示。
 *
 * 只做两件事：算出还差几天、达标能拿多少，点一下跳网页。
 * 兑换动作在网页端，没有稳定的客户端接口——这里不伪造领取请求。
 */
@Composable
private fun MilestoneHint(
    streak: Int,
    milestone: TaskCenter.Milestone?,
    daysLeft: Int,
    onClick: () -> Unit,
) {
    val reward = if (milestone == null) "" else listOf(
        if (milestone.credit > 0) tr("%d 积分", milestone.credit) else "",
        if (milestone.energy > 0) tr("%d 能量", milestone.energy) else "",
        if (milestone.draw > 0) tr("%d 次抽奖", milestone.draw) else "",
    ).filter { it.isNotBlank() }.joinToString(" + ")

    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.EventAvailable,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (milestone == null) tr("连登 %d 天，档位已满", streak)
                else tr("再签 %d 天到 %d 天档，可兑 %s", daysLeft, milestone.days, reward),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
                maxLines = 2,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                tr("去领取"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun StatPill(label: String, value: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                value,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TaskRow(task: TaskCenter.Task, open: Boolean, onToggle: () -> Unit) {
    val scale by animateFloatAsState(
        targetValue = if (open) 1f else 0.985f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "taskScale",
    )
    Card(
        modifier = Modifier.fillMaxWidth().scale(scale).clickable(onClick = onToggle),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = if (open) 3.dp else 1.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (task.done) Icons.Rounded.CheckCircle else Icons.Rounded.Bolt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (task.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    task.title,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = if (open) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 状态标签：一眼看出这任务是「还没接」还是「等着领」。
                val tag = when {
                    task.claimed -> tr("已领取") to MaterialTheme.colorScheme.onSurfaceVariant
                    task.claimable -> tr("可领取") to MaterialTheme.colorScheme.tertiary
                    task.locked -> tr("未解锁") to MaterialTheme.colorScheme.onSurfaceVariant
                    task.accepted -> tr("已接取") to MaterialTheme.colorScheme.primary
                    task.needsAccept -> tr("待接取") to MaterialTheme.colorScheme.error
                    else -> null
                }
                if (tag != null) {
                    Surface(shape = MaterialTheme.shapes.small, color = tag.second.copy(alpha = 0.12f)) {
                        Text(
                            tag.first,
                            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = tag.second,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
                if (task.credit.isNotBlank()) {
                    Text(
                        task.credit,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val fill by animateFloatAsState(
                targetValue = task.ratio,
                animationSpec = tween(560, easing = LinearOutSlowInEasing),
                label = "taskFill",
            )
            LinearProgressIndicator(
                progress = { fill },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = if (task.claimable) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            AnimatedVisibility(
                visible = open,
                enter = fadeIn(tween(180)) + scaleIn(tween(200, easing = FastOutLinearInEasing), initialScale = 0.97f),
                exit = fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.97f),
            ) {
                Column {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        buildString {
                            append(task.status.ifBlank { "unknown" })
                            if (task.target > 0) append(" · ${task.current}/${task.target}")
                            if (task.claimed) append(" · ").append(tr("已领取"))
                            else if (task.claimable) append(" · ").append(tr("可领取"))
                            if (task.locked) append(" · ").append(tr("未解锁"))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        task.code,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
}

/**
 * 任务目录：把「上游有、这轮没下发」的任务也列出来。
 *
 * 默认折叠——它是张对照表，不是待办清单。展开后每行只标两件事：
 * 这轮有没有下发、App 能替用户做到哪一步。
 * 这两条不写清楚，用户要么以为任务就这么几条，要么以为点一次「一键执行」全部都会自动完成。
 */
@Composable
private fun CatalogCard(view: TaskCenter.CatalogView) {
    var open by remember { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("任务目录"), style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tr("已知 %d 项 · 本轮下发 %d 项", view.known, view.delivered),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = { open = !open },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(if (open) tr("收起") else tr("展开"), style = MaterialTheme.typography.labelMedium)
                }
            }

            if (view.chainNext.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("链式下一环 %s，前面的没过做不了", view.chainNext),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (view.nightNow) {
                Spacer(Modifier.height(2.dp))
                Text(
                    tr("夜猫子窗口开着（23:00-08:00）"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }

            AnimatedVisibility(visible = open) {
                Column(Modifier.padding(top = 8.dp)) {
                    TaskCatalog.Kind.entries.forEach { kind ->
                        val rows = view.rows.filter { it.entry.kind == kind }
                        if (rows.isEmpty()) return@forEach
                        Text(
                            kindLabel(kind),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                        )
                        rows.forEach { row -> CatalogLine(row) }
                    }

                    Text(
                        tr("其他入口"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    TaskCatalog.SHORTCUTS.forEach { shortcut -> ShortcutLine(shortcut) }

                    Text(
                        tr("云端任务池共 23 项，按账号动态下发；目录收录已确认代号的 %d 项，其余以接口返回为准。", view.cloudKnown),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogLine(row: TaskCenter.CatalogRow) {
    val entry = row.entry
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 5.dp).size(5.dp).clip(CircleShape).background(
                when {
                    row.done -> MaterialTheme.colorScheme.primary
                    row.delivered -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
            ),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.title,
                style = MaterialTheme.typography.bodySmall,
                color = if (row.delivered) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                if (entry.code.isNotBlank()) add(entry.code)
                if (entry.note.isNotBlank()) add(entry.note)
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        ModePill(if (row.delivered) entry.mode else null)
    }
}

@Composable
private fun ModePill(mode: TaskCatalog.Mode?) {
    val label = when (mode) {
        TaskCatalog.Mode.AUTO -> tr("自动")
        TaskCatalog.Mode.ACCEPT -> tr("接取")
        TaskCatalog.Mode.MANUAL -> tr("手动")
        null -> tr("未下发")
    }
    val color = when (mode) {
        TaskCatalog.Mode.AUTO -> MaterialTheme.colorScheme.primary
        TaskCatalog.Mode.ACCEPT -> MaterialTheme.colorScheme.tertiary
        TaskCatalog.Mode.MANUAL -> MaterialTheme.colorScheme.onSurfaceVariant
        null -> MaterialTheme.colorScheme.outline
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.10f),
        contentColor = color,
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ShortcutLine(shortcut: TaskCatalog.Shortcut) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            shortcut.title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            shortcut.alias,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (shortcut.inApp) tr("已支持") else tr("需手动"),
            style = MaterialTheme.typography.labelSmall,
            color = if (shortcut.inApp) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline
            },
        )
    }
}

@Composable
private fun kindLabel(kind: TaskCatalog.Kind): String = when (kind) {
    TaskCatalog.Kind.CHAIN -> tr("链式任务（逐日解锁）")
    TaskCatalog.Kind.CLOUD -> tr("云端任务")
    TaskCatalog.Kind.MANUAL -> tr("人工任务")
}
