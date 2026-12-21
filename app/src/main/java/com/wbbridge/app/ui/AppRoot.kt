@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.wbbridge.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wbbridge.app.BuildConfig
import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import com.wbbridge.app.server.CallLog
import com.wbbridge.app.server.CallRecord
import com.wbbridge.app.server.SERVER_BASE_URL
import com.wbbridge.app.server.ServerStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


@Composable
fun AppRoot(state: AppState) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val activity = context as? Activity
    val backScope = rememberCoroutineScope()
    var lastBackAt by remember { mutableLongStateOf(0L) }
    val overlayOpen = state.addOpen || state.importOpen || state.loginOpen ||
        state.report != null || state.pendingDelete != null
    // 协程里不能调 @Composable，先把文案取出来。
    val exitHint = tr("再按一次退出")

    // 返回键分三级：关设置 / 回第一个 Tab / 再按一次才退出，避免误触直接杀掉。
    BackHandler(enabled = !overlayOpen) {
        when {
            state.showSettings -> state.showSettings = false
            state.tab != 0 -> state.tab = 0
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackAt < 2000L) {
                    activity?.finish()
                } else {
                    lastBackAt = now
                    backScope.launch { snackbar.showSnackbar(exitHint) }
                }
            }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) }
        }.getOrNull()
        if (text == null) {
            state.openImport()
            state.importError = I18n.t("读取文件失败")
        } else {
            state.openImport()
            state.draft = text
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(state.exportText().toByteArray()) }
        }.isSuccess
        state.note = I18n.t(if (ok) "已导出（含明文 token，注意保管）" else "导出失败")
    }

    LaunchedEffect(state.note) {
        val message = state.note ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        state.note = null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Crossfade(
                        targetState = state.showSettings,
                        animationSpec = tween(240, easing = LinearOutSlowInEasing),
                        label = "title",
                    ) { settings ->
                        Text(
                            if (settings) tr("设置") else "WB Bridge",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                navigationIcon = {
                    AnimatedVisibility(
                        visible = state.showSettings,
                        enter = fadeIn(tween(220)) + expandHorizontally(tween(260, easing = LinearOutSlowInEasing)),
                        exit = fadeOut(tween(140)) + shrinkHorizontally(tween(200, easing = FastOutLinearInEasing)),
                    ) {
                        IconButton(onClick = { state.showSettings = false }) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = tr("返回"))
                        }
                    }
                },
                actions = {
                    AnimatedVisibility(
                        visible = !state.showSettings,
                        enter = fadeIn(tween(220)) + expandHorizontally(tween(260, easing = LinearOutSlowInEasing)),
                        exit = fadeOut(tween(140)) + shrinkHorizontally(tween(200, easing = FastOutLinearInEasing)),
                    ) {
                        IconButton(onClick = { state.showSettings = true }) {
                            Icon(Icons.Rounded.Settings, contentDescription = tr("设置"))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = {
            if (!state.showSettings) {
                // 自己画底栏：Material3 的 NavigationBarItem 指示器几乎看不出来，
                // 这里做成「点下去颜色从中间往左右铺开」。
                Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth()
                            .navigationBarsPadding()
                            .height(72.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BottomTab(0, Icons.Rounded.Dashboard, tr("概览"), state.tab) { state.tab = it }
                        BottomTab(1, Icons.Rounded.Person, tr("账号"), state.tab) { state.tab = it }
                        BottomTab(2, Icons.Rounded.Bolt, tr("任务"), state.tab) { state.tab = it }
                        BottomTab(3, Icons.Rounded.Dns, tr("接口"), state.tab) { state.tab = it }
                        BottomTab(4, Icons.Rounded.History, tr("记录"), state.tab) { state.tab = it }
                    }
                }
            }
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = state.tab == 1 && !state.showSettings,
                enter = scaleIn(tween(280, easing = LinearOutSlowInEasing), initialScale = 0.7f) + fadeIn(tween(220)),
                exit = scaleOut(tween(180, easing = FastOutLinearInEasing), targetScale = 0.8f) + fadeOut(tween(140)),
            ) {
                ExtendedFloatingActionButton(
                    onClick = { state.openAdd() },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text(tr("添加账号")) },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            AnimatedContent(
                targetState = state.showSettings,
                transitionSpec = {
                    if (targetState) {
                        (slideInHorizontally(tween(340, easing = LinearOutSlowInEasing)) { it / 4 } + fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(220, easing = FastOutLinearInEasing)) { -it / 8 } + fadeOut(tween(180)))
                    } else {
                        (slideInHorizontally(tween(340, easing = LinearOutSlowInEasing)) { -it / 4 } + fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(220, easing = FastOutLinearInEasing)) { it / 8 } + fadeOut(tween(180)))
                    }
                },
                label = "screen",
            ) { settings ->
                if (settings) {
                    SettingsScreen(state, onExport = { exporter.launch("wb-accounts.json") })
                } else {
                    Tabs(state)
                }
            }
        }
    }

    if (state.addOpen) {
        AddAccountDialog(state = state, onDismiss = { state.addOpen = false })
    }

    if (state.importOpen) {
        ImportSheet(
            state = state,
            onPickFile = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) },
            onDismiss = { state.importOpen = false },
        )
    }

    if (state.loginOpen) {
        LoginSheet(state, onDismiss = { state.closeLogin() })
    }

    state.report?.let { summary -> ReportDialog(summary) { state.report = null } }
    state.pendingDelete?.let { account ->
        DeleteDialog(
            account = account,
            onCancel = { state.pendingDelete = null },
            onConfirm = {
                state.delete(account)
                state.pendingDelete = null
            },
        )
    }
}

@Composable
private fun Tabs(state: AppState) {
    AnimatedContent(
        targetState = state.tab,
        transitionSpec = {
            val forward = targetState > initialState
            val enter = slideInHorizontally(tween(320, easing = LinearOutSlowInEasing)) {
                if (forward) it / 6 else -it / 6
            } + fadeIn(tween(280))
            val exit = slideOutHorizontally(tween(220, easing = FastOutLinearInEasing)) {
                if (forward) -it / 8 else it / 8
            } + fadeOut(tween(180))
            enter togetherWith exit
        },
        label = "tab",
    ) { tab ->
        when (tab) {
            0 -> OverviewScreen(state)
            1 -> AccountsTab(state)
            2 -> {
                // 第一次进任务页自动拉一次状态，不用用户先点刷新。
                LaunchedEffect(Unit) { state.loadTaskSnapshot() }
                TaskScreen(state)
            }
            3 -> EndpointScreen(state)
            else -> RecordsTab(state)
        }
    }
}

/**
 * 底栏的一个按钮。
 *
 * 选中时不是整块变色，而是一枚圆角药丸从中心向左右展开（宽度 0 → 64dp），
 * 图标和文字的颜色随后跟上；切换 Tab 时旧的那枚同时反向收起。
 */
@Composable
private fun RowScope.BottomTab(
    index: Int,
    icon: ImageVector,
    label: String,
    selectedTab: Int,
    onSelect: (Int) -> Unit,
) {
    val selected = selectedTab == index
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        // 220ms：再慢就从「点击反馈」变成「等动画」了。
        animationSpec = tween(durationMillis = 220, easing = FastOutLinearInEasing),
        label = "tabPill",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 180, easing = FastOutLinearInEasing),
        label = "tabColor",
    )
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 1200f),
        label = "tabPress",
    )
    // 点下去的那一下先抖一个「高光」，再淡出：比单纯放大更有触感。
    val pop by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = FastOutLinearInEasing),
        label = "tabPop",
    )
    val pill = MaterialTheme.colorScheme.primaryContainer

    // 切到这一格时图标弹一下：spring 会过冲，比线性放大更像「按下去有回弹」。
    val selectPop by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 520f),
        label = "tabSelectPop",
    )

    Box(
        Modifier.weight(1f)
            .fillMaxHeight()
            .clip(MaterialTheme.shapes.large)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = { onSelect(index) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            },
        ) {
            // 药丸和图标同一个 Box，药丸从中心往两边长，图标始终居中不动。
            Box(
                Modifier.size(width = 64.dp, height = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.matchParentSize()) {
                    if (progress <= 0.001f) return@Canvas
                    // 药丸从中间往两边长：宽度按 progress 插值，圆角始终是半高。
                    val full = size.width * progress
                    drawRoundRect(
                        color = pill.copy(alpha = 0.55f + 0.45f * progress),
                        topLeft = Offset((size.width - full) / 2f, 0f),
                        size = Size(full, size.height),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                    )
                }
                Icon(
                    icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier
                        .size(23.dp)
                        .graphicsLayer {
                            val s = 1f + 0.12f * pop + 0.10f * selectPop
                            scaleX = s
                            scaleY = s
                        },
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

// ------------------------------------------------------------------ //
// 账号
// ------------------------------------------------------------------ //

@Composable
private fun AccountsTab(state: AppState) {
    var filter by remember { mutableStateOf(0) }
    var detail by remember { mutableStateOf<Account?>(null) }
    val all = state.accounts
    val visible = when (filter) {
        1 -> all.filter { it.region == Region.CN }
        2 -> all.filter { it.region == Region.GLOBAL }
        else -> all
    }

    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    // pointerInput 只在 id 变化时重启，所以顺序要从最新的这份读，不能捕获旧列表。
    val currentVisible by rememberUpdatedState(visible)
    // 拖动状态记的是账号 id 而不是下标：中途换位置时下标会变，id 不会。
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragged by remember { mutableStateOf(false) }
    // 长按/拖动结束后，clickable 还会补一次 onClick；记个时间点把它挡掉。
    var lastGrabAt by remember { mutableLongStateOf(0L) }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "conn") { ConnectionBar(state) }

        item(key = "filter") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = filter == 0, onClick = { filter = 0 }, label = { Text(tr("全部")) })
                FilterChip(selected = filter == 1, onClick = { filter = 1 }, label = { Text(tr("国内版")) })
                FilterChip(selected = filter == 2, onClick = { filter = 2 }, label = { Text(tr("国际版")) })
            }
        }

        item(key = "title") {
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("账号"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.width(6.dp))
                Text(
                    all.size.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { state.refreshNow() }) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = tr("刷新"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(2.dp))
                FilledTonalButton(
                    onClick = { state.openAdd() },
                    contentPadding = PaddingValues(start = 12.dp, end = 14.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("添加"), style = MaterialTheme.typography.labelLarge)
                }
            }
            if (all.isNotEmpty()) {
                Text(
                    tr("长按可查看详情，长按后上下拖动可以排序。"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
        }

        if (visible.isEmpty()) {
            item(key = "empty") {
                EmptyAccountsCard(filtered = filter != 0 && all.isNotEmpty())
            }
        } else {
            itemsIndexed(visible, key = { _, account -> account.id }) { index, account ->
                val dragging = dragId == account.id
                AccountCard(
                    account = account,
                    active = state.active?.id == account.id,
                    dragging = dragging,
                    enterIndex = index,
                    onClick = {
                        if (System.currentTimeMillis() - lastGrabAt > 350L) state.select(account)
                    },
                    modifier = Modifier
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragging) dragOffset else 0f
                            val scale = if (dragging) 1.02f else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        // 拖动中的卡片不能参与位置动画，否则 translationY 和它打架、看着发抖。
                        .then(
                            if (dragging) Modifier else Modifier.animateItem(
                                fadeInSpec = tween(320, easing = LinearOutSlowInEasing),
                                placementSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
                                fadeOutSpec = tween(200, easing = FastOutLinearInEasing),
                            ),
                        )
                        .pointerInput(account.id) {
                            val gap = 8.dp.toPx()
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    dragId = account.id
                                    dragOffset = 0f
                                    dragged = false
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val id = dragId ?: return@detectDragGesturesAfterLongPress
                                    dragOffset += amount.y
                                    if (kotlin.math.abs(dragOffset) > 10f) dragged = true
                                    // 这张卡片当前画在哪儿 + 拖动位移 = 手指中心线。
                                    // 只挪一格：跨过相邻卡片就交换，然后扣掉一格位移，手感连续。
                                    val self = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == id } ?: return@detectDragGesturesAfterLongPress
                                    val step = self.size + gap
                                    if (dragOffset > step * 0.55f) {
                                        if (state.moveAccountStep(currentVisible, id, 1)) dragOffset -= step
                                    } else if (dragOffset < -step * 0.55f) {
                                        if (state.moveAccountStep(currentVisible, id, -1)) dragOffset += step
                                    }
                                    // 手指越界时不再累积，免得松手前甩出去一大截。
                                    if (kotlin.math.abs(dragOffset) > step * 1.6f) {
                                        dragOffset = step * 1.6f * (if (dragOffset > 0) 1 else -1)
                                    }
                                },
                                onDragEnd = {
                                    val id = dragId
                                    lastGrabAt = System.currentTimeMillis()
                                    // 按住没动就是「长按」：弹详情。
                                    if (!dragged && id != null) detail = state.accounts.firstOrNull { it.id == id }
                                    dragId = null
                                    dragOffset = 0f
                                    dragged = false
                                },
                                onDragCancel = {
                                    lastGrabAt = System.currentTimeMillis()
                                    dragId = null
                                    dragOffset = 0f
                                    dragged = false
                                },
                            )
                        },
                )
            }
        }
    }

    detail?.let { account ->
        AccountDetailSheet(
            account = state.accounts.firstOrNull { it.id == account.id } ?: account,
            active = state.active?.id == account.id,
            onSelect = {
                state.select(account)
                detail = null
            },
            onDelete = {
                detail = null
                state.pendingDelete = account
            },
            onDismiss = { detail = null },
        )
    }
}

@Composable
private fun ConnectionBar(state: AppState) {
    val running = ServerStatus.running
    val dot by animateColorAsState(
        targetValue = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(280, easing = LinearOutSlowInEasing),
        label = "connectionDot",
    )

    // 运行中那颗点带一圈缓慢扩散的光环：不用文字也能看出「在线」。
    val breathe = rememberInfiniteTransition(label = "breathe")
    val ring by breathe.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring",
    )

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().height(46.dp).clickable { state.copy(I18n.t("端点"), SERVER_BASE_URL) },
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                if (running) {
                    Box(
                        Modifier.size(8.dp + 6.dp * ring).clip(CircleShape)
                            .background(dot.copy(alpha = (1f - ring) * 0.45f)),
                    )
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                SERVER_BASE_URL.removePrefix("http://"),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                Icons.Rounded.ContentCopy,
                contentDescription = tr("复制端点"),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyAccountsCard(filtered: Boolean) {
    // 空状态不是「死」的：卡片浮上来，图标慢慢上下飘，让人知道这里还能操作。
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val appear by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(300),
        label = "emptyAlpha",
    )
    val rise by animateDpAsState(
        targetValue = if (shown) 0.dp else 18.dp,
        animationSpec = tween(380, easing = LinearOutSlowInEasing),
        label = "emptyRise",
    )
    val float = rememberInfiniteTransition(label = "emptyFloat")
    val dy by float.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2300, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "emptyDy",
    )

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = rise)
            .graphicsLayer { alpha = appear },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(64.dp).offset(y = dy.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)),
                )
                Icon(
                    Icons.Rounded.Person,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(tr(if (filtered) "这个版本没有账号" else "还没有账号"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(
                    if (filtered) "切回「全部」看看。"
                    else "点下方「添加账号」，选授权登录或粘贴 JSON。"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
private fun AccountCard(
    account: Account,
    active: Boolean,
    dragging: Boolean,
    enterIndex: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    // 状态色条、状态文字、头像三处共用同一份判断。
    val status = statusOf(account)

    // 首屏按顺序一张张浮上来（前 7 张错开 42ms，再往后直接显示）。
    // 列表滚动时新出现的卡片也会淡进来，但不会拖慢手势。
    var entered by remember(account.id) { mutableStateOf(enterIndex >= 7) }
    LaunchedEffect(account.id) {
        if (enterIndex < 7) {
            delay(enterIndex * 42L)
            entered = true
        }
    }
    val enterAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(300, easing = LinearOutSlowInEasing),
        label = "cardEnterAlpha",
    )
    val enterRise by animateDpAsState(
        targetValue = if (entered) 0.dp else 18.dp,
        animationSpec = tween(380, easing = LinearOutSlowInEasing),
        label = "cardEnterRise",
    )
    val enterScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.96f,
        animationSpec = tween(380, easing = LinearOutSlowInEasing),
        label = "cardEnterScale",
    )

    // 拖动时整张卡片抬起来一点，阴影加深，手指下那张和别的不一样。
    val elevation by animateDpAsState(
        targetValue = if (dragging) 8.dp else 1.dp,
        animationSpec = tween(180, easing = LinearOutSlowInEasing),
        label = "dragElevation",
    )

    val borderColor by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(280, easing = LinearOutSlowInEasing),
        label = "borderColor",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (active) 1.5.dp else 0.dp,
        animationSpec = tween(280, easing = LinearOutSlowInEasing),
        label = "borderWidth",
    )
    val checkScale by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f),
        label = "checkScale",
    )
    val checkAlpha by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = tween(220),
        label = "checkAlpha",
    )

    Card(
        modifier = modifier.fillMaxWidth()
            .graphicsLayer {
                alpha = enterAlpha
                translationY = enterRise.toPx()
                scaleX = enterScale
                scaleY = enterScale
            }
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.large)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = elevation),
        border = if (borderWidth > 0.dp) BorderStroke(borderWidth, borderColor) else null,
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(
                        if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    account.label.take(1).uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                // 第一行：名字 + 徽章。名字能省略，徽章永远排在后面。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        account.label,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AnimatedVisibility(
                        visible = active,
                        enter = fadeIn(tween(220)) + scaleIn(tween(240, easing = LinearOutSlowInEasing), initialScale = 0.8f),
                        exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.8f),
                    ) {
                        Row {
                            Spacer(Modifier.width(5.dp))
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    tr("当前"),
                                    Modifier.padding(horizontal = 5.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    AgeChip(account)
                }
                // 第二行：状态 + 平台 + 到期 + uid，一行说完；放不下省略尾部。
                val platform = tr(if (account.region == Region.GLOBAL) "国际版" else "国内版")
                val expiry = if (account.expiresAtMillis > 0L) " · " + expiryText(account) else ""
                val meta = platform + expiry + if (account.uid.isNotBlank()) " · " + account.uid else ""
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(status.second))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        status.first,
                        style = MaterialTheme.typography.labelSmall,
                        color = status.second,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        " · $meta",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                CreditLine(account)
            }
            Icon(
                Icons.Rounded.CheckCircle,
                contentDescription = if (active) tr("当前账号") else null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp).scale(checkScale).alpha(checkAlpha),
            )
        }
    }
}

/**
 * 账号卡片上的本期积分。
 *
 * 余额只能从账单接口拿（`CycleCapacityRemainPrecise`）；对话返回的 `usage.credit`
 * 是这一次扣了多少，免费模型永远是 0——拿它当余额会显示成「0 积分」。
 * 还没拉到账单时显示 —，不写 0。
 */
@Composable
private fun CreditLine(account: Account) {
    if (!account.creditKnown) {
        Text(
            tr("积分 —"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val total = account.creditTotal
    val remain = account.creditRemain
    val ratio = if (total > 0.0) (remain / total).toFloat().coerceIn(0f, 1f) else 0f
    // 进度条从 0 长到实际值：刷新余额时能看出「变了」。
    val shown by animateFloatAsState(
        targetValue = ratio,
        animationSpec = tween(620, easing = LinearOutSlowInEasing),
        label = "creditFill",
    )
    val low = total > 0.0 && ratio <= 0.15f
    val color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

    // 一行解决：数字在左，进度条吃掉剩下的宽度。赠送和重置日期放详情页，卡片只留最要紧的。
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            tr("积分 %s / %s", formatCreditBalance(remain), formatCreditBalance(total)),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = color,
            maxLines = 1,
            softWrap = false,
        )
        if (account.creditBonus > 0.0) {
            Spacer(Modifier.width(4.dp))
            Text(
                tr("+%s", formatCreditBalance(account.creditBonus)),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (total > 0.0) {
            Spacer(Modifier.width(8.dp))
            LinearProgressIndicator(
                progress = { shown },
                modifier = Modifier.weight(1f).height(3.dp).clip(CircleShape),
                color = color,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

@Composable
private fun AgeChip(account: Account) {
    val days = account.ageDays
    val old = days >= 30L
    val label = when {
        days < 0L -> I18n.t("未知")
        old -> I18n.t("老号")
        else -> I18n.t("新号")
    }
    Spacer(Modifier.width(6.dp))
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (old) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (old) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun statusOf(account: Account): Pair<String, Color> {
    val key = accountStatusKey(account)
    val color = when (key) {
        "可用" -> MaterialTheme.colorScheme.primary
        "未验证" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.error
    }
    return tr(key) to color
}

// ------------------------------------------------------------------ //
// 记录
// ------------------------------------------------------------------ //

/** 记录列表一次铺多少条。 */
private const val PAGE = 100

@Composable
private fun RecordsTab(state: AppState) {
    val context = LocalContext.current
    val records = CallLog.records
    var selected by remember { mutableStateOf<CallRecord?>(null) }
    if (records.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Rounded.History,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Text(tr("还没有调用记录"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                tr("在客户端里发一次对话，这里就会记下模型、用量和耗时。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    // 记录最多留 5000 条，一次全铺出来滚动会发涩；先给 100 条，往下翻再放。
    var shown by remember { mutableStateOf(PAGE) }
    val visible = remember(records, shown) { records.take(shown) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { RecordsSummary(records, state.active) { CallLog.clear(context) } }
        visible.groupBy { dayKey(it.at) }.forEach { (day, rows) ->
            item(key = "day-$day") { DayHeader(dayLabel(day)) }
            itemsIndexed(rows) { index, record ->
                RecordCard(
                    record = record,
                    onClick = { selected = record },
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(260, easing = LinearOutSlowInEasing),
                        placementSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
                        fadeOutSpec = tween(200, easing = FastOutLinearInEasing),
                    ),
                )
            }
        }
        if (records.size > visible.size) {
            item(key = "more") {
                val rest = records.size - visible.size
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    OutlinedButton(onClick = { shown += PAGE }, shape = MaterialTheme.shapes.large) {
                        Text(tr("显示更多（还有 %d 条）", rest))
                    }
                }
            }
        }
    }

    selected?.let { record ->
        RecordSheet(record) { selected = null }
    }
}

@Composable
private fun RecordsSummary(records: List<CallRecord>, active: Account?, onClear: () -> Unit) {
    val tokens = records.sumOf { it.totalTokens }
    // 只统计上游真的返回了积分的调用；没返回的不当 0，也不猜。
    val credits = records.mapNotNull { it.credits }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("调用记录"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text(tr("清空"))
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth().padding(end = 8.dp)) {
                RecordStat(tr("调用"), formatTokensCompact(records.size.toLong()), Modifier.weight(1f))
                RecordStat("tokens", formatTokensCompact(tokens), Modifier.weight(1f))
                RecordStat(
                    tr("消耗"),
                    if (credits.isEmpty()) "—" else formatCreditNumber(credits.sum()),
                    Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(14.dp))
            RecordsCharts(records)
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(Modifier.padding(end = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))
            // 余额是账号当前的，不是历史累计：单独一行，带进度条和重置时间。
            if (active != null && active.creditKnown) {
                val total = active.creditTotal
                val remain = active.creditRemain
                val ratio = if (total > 0.0) (remain / total).toFloat().coerceIn(0f, 1f) else 0f
                val shown by animateFloatAsState(
                    targetValue = ratio,
                    animationSpec = tween(620, easing = LinearOutSlowInEasing),
                    label = "summaryFill",
                )
                val low = total > 0.0 && ratio <= 0.15f
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("本期余额"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        tr("%s / %s", formatCreditBalance(remain), formatCreditBalance(total)),
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                    if (active.creditBonus > 0.0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr("+ 赠送 %s", formatCreditBalance(active.creditBonus)),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        active.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { shown },
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp).height(4.dp).clip(CircleShape),
                    color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                if (active.creditResetAt > 0L) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr("%s 重置", formatResetDate(active.creditResetAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
            Text(
                tr("「消耗」按上游每次返回的扣费累加；余额来自账单接口，还没拉到就显示 —。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}

/**
 * 记录页的图表区：近 7 天调用量 + 模型用量分布 + 成功率。
 *
 * 原来这里只有三个累计数字——「一共调了 329 次」说明不了任何问题，
 * 看不到哪天突然翻倍、也看不到钱花在哪个模型上。柱子按天排，末根是今天。
 */
@Composable
private fun RecordsCharts(records: List<CallRecord>) {
    val week = remember(records) { weekBuckets(records) }
    val rate = remember(records) { successRate(records) }
    val byModel = remember(records) {
        records.groupBy { it.model.ifBlank { "—" } }
            .mapValues { entry -> entry.value.sumOf { it.totalTokens } }
            .entries.sortedByDescending { it.value }
    }
    val total = byModel.sumOf { it.value }
    // tr 是 @Composable，remember 的 lambda 里不能调，先在外面取出来。
    val otherLabel = tr("其他")
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.outline,
    )
    // palette 也要进 key：切换强调色时 list 内容变了，不带上就会一直用旧颜色。
    val slices = remember(byModel, total, palette) {
        if (total <= 0L) emptyList() else buildList {
            byModel.take(3).forEachIndexed { index, entry ->
                add(DonutSlice(entry.value.toFloat(), palette[index]))
            }
            val rest = byModel.drop(3).sumOf { it.value }
            if (rest > 0L) add(DonutSlice(rest.toFloat(), palette[3]))
        }
    }
    val legend = remember(byModel, total, otherLabel) {
        if (total <= 0L) emptyList() else buildList {
            byModel.take(3).forEach { add(it.key to it.value) }
            val rest = byModel.drop(3).sumOf { it.value }
            if (rest > 0L) add(otherLabel to rest)
        }
    }

    Column(Modifier.fillMaxWidth().padding(end = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("近 7 天"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                rate?.let { tr("成功率 %d%%", (it * 100).toInt()) } ?: tr("成功率 —"),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (rate != null && rate < 0.9f) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        MiniBarChart(
            values = week.map { it.calls.toFloat() },
            labels = week.map { it.label },
            height = 52.dp,
        )

        if (slices.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            Text(
                tr("模型用量"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            StackedBar(slices = slices)
            Spacer(Modifier.height(10.dp))
            legend.forEachIndexed { index, (name, tokens) ->
                Row(
                    Modifier.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(palette[index]))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        formatTokensCompact(tokens),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${(tokens * 100.0 / total).toInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(34.dp),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        AnimatedContent(
            targetState = value,
            transitionSpec = {
                (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(200))) togetherWith
                    (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(140)))
            },
            label = "stat",
        ) { text ->
            Text(
                text,
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(1.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DayHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun RecordCard(record: CallRecord, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Card(
        modifier = modifier.fillMaxWidth()
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.large)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            // 三行两列：左边是内容，右边是数字。行距固定，左右各自对齐，
            // 不靠空格和「·」去凑位置。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.model.ifBlank { tr("未知模型") },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    formatTime(record.at),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (record.ok) {
                        tr("输入 %s · 输出 %s tokens", formatTokensCompact(record.prompt), formatTokensCompact(record.completion))
                    } else {
                        tr("失败 · %s", record.detail.ifBlank { tr("上游错误") })
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (record.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (record.ok) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        record.credits?.let { tr("%s 积分", formatCreditNumber(it)) } ?: tr("积分 —"),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.account.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    formatDuration(record.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ //
// 设置
// ------------------------------------------------------------------ //

@Composable
private fun SettingsScreen(state: AppState, onExport: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text(tr("语言"), style = MaterialTheme.typography.titleSmall) },
                        supportingContent = {
                            Text(
                                Lang.entries.joinToString(" / ") { it.label },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                    )
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp)
                            .padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Lang.entries.forEach { lang ->
                            FilterChip(
                                selected = state.lang == lang,
                                onClick = { state.updateLang(lang) },
                                label = { Text(lang.label) },
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text(tr("强调色"), style = MaterialTheme.typography.titleSmall) },
                        supportingContent = { Text(tr("固定几套，不跟系统取色"), style = MaterialTheme.typography.bodySmall) },
                    )
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp)
                            .padding(bottom = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Accent.entries.forEach { accent ->
                            AccentDot(accent, state.accent == accent) { state.updateAccent(accent) }
                        }
                    }
                }
            }
        }
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column {
                    SettingSwitchRow(
                        title = tr("启动时自动开启"),
                        value = tr("打开 App 就启动本地端点"),
                        checked = state.autoStart,
                        onCheckedChange = state::updateAutoStart,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingRow(
                        title = tr("账号备份"),
                        value = tr("导出为 JSON（含明文 token）"),
                        icon = Icons.Rounded.FileDownload,
                        onAction = onExport,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingRow(tr("版本"), "${BuildConfig.VERSION_NAME} · dev")
                }
            }
        }
        item {
            Text(
                tr("只驱动自己的账号。依赖 WorkBuddy 客户端的私有接口，不是官方 API；使用可能违反服务条款，后果自负。与腾讯 / WorkBuddy 无关联。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp),
            )
        }
    }
}

@Composable
private fun AccentDot(accent: Accent, selected: Boolean, onClick: () -> Unit) {
    val dark = isSystemInDarkTheme()
    val color = Color(if (dark) accent.dark else accent.light)
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.82f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "accentDot",
    )
    Box(
        Modifier.size(32.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Rounded.Check,
                contentDescription = tr(accent.label),
                tint = if (dark) Color(0xFF101413) else Color.White,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    value: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
        supportingContent = { Text(value, style = MaterialTheme.typography.bodySmall) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
    )
}

@Composable
private fun SettingRow(
    title: String,
    value: String,
    mono: Boolean = false,
    icon: ImageVector = Icons.Rounded.ContentCopy,
    onAction: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
        supportingContent = {
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            )
        },
        trailingContent = {
            if (onAction != null) {
                IconButton(onClick = onAction) {
                    Icon(icon, contentDescription = title)
                }
            }
        },
    )
}


