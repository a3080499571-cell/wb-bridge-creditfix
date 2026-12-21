@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.wbbridge.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import com.wbbridge.app.server.CallRecord
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ //
// 导入
// ------------------------------------------------------------------ //

@Composable
fun ImportSheet(state: AppState, onPickFile: () -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 32.dp).imePadding(),
        ) {
            Text(tr("JSON 导入"), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                tr("粘贴 JSON 或从文件读取。不用改格式：任意层级、任意字段名，只要能找到 token 就能导入。"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = state.draft,
                onValueChange = {
                    state.draft = it
                    state.importError = null
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = MaterialTheme.shapes.medium,
                isError = state.importError != null,
                placeholder = { Text("{ … }", fontFamily = FontFamily.Monospace) },
            )

            AnimatedVisibility(
                visible = state.importError != null,
                enter = fadeIn(tween(160)) + expandVertically(tween(200)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
            ) {
                Column {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        state.importError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onPickFile) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("从文件读取"))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { scope.launch { sheetState.hide(); onDismiss() } }) {
                    Text(tr("取消"))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        if (state.submitImport()) {
                            scope.launch { sheetState.hide(); onDismiss() }
                        }
                    },
                    enabled = state.draft.isNotBlank(),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(tr("导入"))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ //
// 授权登录
// ------------------------------------------------------------------ //

@Composable
fun LoginSheet(state: AppState, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 32.dp).imePadding(),
        ) {
            Text(tr("授权登录"), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                tr("在官方页面登录，回到 App 会自动继续。"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.loginRegion == Region.CN,
                    onClick = { state.loginRegion = Region.CN },
                    label = { Text(tr("国内版")) },
                    enabled = !state.loginWaiting,
                )
                FilterChip(
                    selected = state.loginRegion == Region.GLOBAL,
                    onClick = { state.loginRegion = Region.GLOBAL },
                    label = { Text(tr("国际版")) },
                    enabled = !state.loginWaiting,
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                if (state.loginRegion == Region.CN) "copilot.tencent.com" else "workbuddy.ai",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.loginError?.let { message ->
                Spacer(Modifier.height(12.dp))
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (state.loginWaiting) {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(tr("等待浏览器授权"), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(8.dp))
                state.loginUrl?.let { url ->
                    Text(
                        url,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = { state.copy(I18n.t("授权链接"), url) }) { Text(tr("复制链接")) }
                        TextButton(onClick = { state.openBrowser(url) }) { Text(tr("重新打开")) }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { scope.launch { state.runLogin() } },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = !state.loginWaiting,
                shape = MaterialTheme.shapes.large,
            ) {
                Text(tr(if (state.loginWaiting) "等待授权" else "打开授权页"))
            }
        }
    }
}

// ------------------------------------------------------------------ //
// 调用详情
// ------------------------------------------------------------------ //

@Composable
fun RecordSheet(record: CallRecord, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.model.ifBlank { tr("未知模型") },
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (record.ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        tr(if (record.ok) "成功" else "失败"),
                        Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (record.ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                formatFullTime(record.at),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            RecordRow(tr("账号"), record.account.ifBlank { "—" })
            RecordRow(tr("耗时"), formatDuration(record.durationMs))
            RecordRow(tr("输入"), "${formatTokens(record.prompt)} tokens")
            RecordRow(tr("输出"), "${formatTokens(record.completion)} tokens")
            RecordRow(tr("合计"), "${formatTokens(record.prompt + record.completion)} tokens")
            RecordRow(tr("消耗"), record.credits?.let { tr("%s 积分", formatCreditNumber(it)) } ?: tr("上游没返回"))
            if (!record.ok && record.detail.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    tr("失败原因"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(record.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun RecordRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(64.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

// ------------------------------------------------------------------ //
// 对话框
// ------------------------------------------------------------------ //

@Composable
fun ReportDialog(summary: AppState.ImportSummary, onDismiss: () -> Unit) {
    val text = buildString {
        append(tr("新增 %d 个，更新 %d 个", summary.added, summary.updated))
        if (summary.skipped > 0) append(tr("，跳过 %d 个重复项", summary.skipped))
        append(tr("。"))
        when {
            summary.testing -> append("\n\n" + tr("正在测试这些账号能不能用…"))
            summary.ok + summary.bad + summary.unknown > 0 -> {
                append("\n\n" + tr("测试结果：%d 个可用", summary.ok))
                if (summary.bad > 0) append(tr("，%d 个不可用", summary.bad))
                if (summary.unknown > 0) append(tr("，%d 个没测通", summary.unknown))
                append(tr("。"))
                summary.switchedTo?.let { append("\n" + tr("当前账号不可用，已切到「%s」。", it)) }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("导入完成")) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("好")) } },
    )
}

@Composable
fun DeleteDialog(account: com.wbbridge.app.account.Account, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(tr("删除账号")) },
        text = { Text(tr("将从本机移除「%s」，需要时可以重新导入。", account.label)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(tr("删除"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(tr("取消")) } },
    )
}

// ------------------------------------------------------------------ //
// 账号详情
// ------------------------------------------------------------------ //

/**
 * 长按账号弹出的详情。
 *
 * 列表卡片只留一眼能看完的：名字、分区、状态、余额。
 * 完整 token、UID、套餐、重置时间这些不常看又占地方的，全放到这里。
 */
@Composable
fun AccountDetailSheet(
    account: Account,
    active: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var revealToken by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        account.label.take(1).uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        account.label,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        tr(if (account.region == Region.GLOBAL) "国际版 · %s" else "国内版 · %s", account.domain.ifBlank { "—" }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (active) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            tr("当前"),
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            // 余额块：数字 + 进度条，和卡片上一致，但这里给出总量和重置日期。
            if (account.creditKnown) {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                formatCreditBalance(account.creditRemain),
                                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                            )
                            Text(
                                " / ${formatCreditBalance(account.creditTotal)}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                tr("本期余额"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        val ratio = if (account.creditTotal > 0.0)
                            (account.creditRemain / account.creditTotal).toFloat().coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        if (account.creditBonus > 0.0 || account.creditResetAt > 0L) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                buildString {
                                    if (account.creditBonus > 0.0) {
                                        append(tr("赠送 %s", formatCreditBalance(account.creditBonus)))
                                    }
                                    if (account.creditResetAt > 0L) {
                                        if (isNotEmpty()) append(" · ")
                                        append(tr("%s 重置", formatResetDate(account.creditResetAt)))
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(6.dp))
            RecordRow(tr("状态"), tr(accountStatusKey(account)))
            RecordRow(tr("套餐"), account.plan.ifBlank { tr("未知") })
            RecordRow(tr("账号年龄"), if (account.ageDays >= 0) tr("%d 天", account.ageDays) else tr("未知"))
            RecordRow(tr("有效期"), expiryText(account))
            RecordRow(tr("UID"), account.uid.ifBlank { "—" })
            if (account.enterpriseId?.isNotEmpty() == true) {
                RecordRow(tr("企业 ID"), account.enterpriseId)
            }
            RecordRow(tr("来源"), if (account.source == "oauth") tr("授权登录") else tr("导入"))
            if (account.probedAt > 0L) RecordRow(tr("上次验证"), formatFullTime(account.probedAt))
            if (account.creditAt > 0L) RecordRow(tr("余额更新"), formatFullTime(account.creditAt))

            Spacer(Modifier.height(10.dp))
            // token 默认打码：截图分享时不会连凭证一起泄露。
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("访问令牌"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { revealToken = !revealToken },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text(tr(if (revealToken) "隐藏" else "显示"))
                        }
                        TextButton(
                            onClick = {
                                val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as android.content.ClipboardManager
                                manager.setPrimaryClip(
                                    android.content.ClipData.newPlainText("token", account.accessToken),
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text(tr("复制"))
                        }
                    }
                    Text(
                        if (revealToken) account.accessToken else maskedToken(account.accessToken),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDelete,
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f).height(50.dp),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("删除"))
                }
                Button(
                    onClick = onSelect,
                    enabled = !active,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.weight(1f).height(50.dp),
                ) {
                    Text(tr(if (active) "当前使用中" else "切换到该账号"))
                }
            }
        }
    }
}

/** 只留头尾，中间用省略号：`eyJhbGciOi…9fQ2w`。 */
private fun maskedToken(token: String): String {
    if (token.length <= 24) return "•".repeat(token.length.coerceAtMost(32))
    return token.take(12) + "…" + token.takeLast(8)
}
