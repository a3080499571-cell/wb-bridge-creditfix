package com.wbbridge.app.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 可视化基础件：环形图、柱状图、迷你趋势。
 *
 * 全部用 Canvas 手绘，不引第三方图表库——依赖越少，APK 越小，构建越快，
 * 也不会因为图表库升级 Material 版本跟着炸。
 */

/** 环形图的一段。value 只用来算占比，不要求加起来等于多少。 */
internal data class DonutSlice(val value: Float, val color: Color)

/**
 * 分段环形图。
 *
 * 段与段之间留 [gapDegrees] 的空隙，末段不到 1° 的不画（否则会变成一个点）。
 * 入场时从 12 点方向顺时针扫一圈；[progress] 变化会带动画，刷新数据时能看出「变了」。
 */
@Composable
internal fun DonutChart(
    slices: List<DonutSlice>,
    modifier: Modifier = Modifier,
    stroke: Dp = 10.dp,
    gapDegrees: Float = 4f,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    content: @Composable () -> Unit = {},
) {
    val total = slices.fold(0f) { acc, slice -> acc + slice.value }
    val sweep by animateFloatAsState(
        targetValue = if (total > 0f) 1f else 0f,
        animationSpec = tween(760, easing = LinearOutSlowInEasing),
        label = "donutSweep",
    )

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val width = stroke.toPx()
            val inset = width / 2f
            val arcSize = Size(size.width - width, size.height - width)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = width, cap = StrokeCap.Butt),
            )
            if (total <= 0f || sweep <= 0.001f) return@Canvas

            val gaps = gapDegrees * slices.size
            val usable = (360f - gaps).coerceAtLeast(1f)
            var start = -90f
            slices.forEach { slice ->
                val share = usable * (slice.value / total)
                val angle = share * sweep
                if (angle > 1f) {
                    drawArc(
                        color = slice.color,
                        startAngle = start + gapDegrees / 2f,
                        sweepAngle = angle,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = width, cap = StrokeCap.Round),
                    )
                }
                start += share + gapDegrees
            }
        }
        content()
    }
}

/**
 * 迷你柱状图。
 *
 * [values] 是从旧到新的序列，最后一个是「当前」。最高一根用主色，其余降透明度，
 * 这样一眼能看出「今天是不是异常」而不需要坐标轴。
 * [labels] 给了就在柱子下面写字；不给就纯柱子，省地方。
 */
@Composable
internal fun MiniBarChart(
    values: List<Float>,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    labels: List<String> = emptyList(),
    height: Dp = 56.dp,
) {
    val peak = values.maxOrNull() ?: 0f
    val appear by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(680, easing = LinearOutSlowInEasing),
        label = "barAppear",
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        values.forEachIndexed { index, value ->
            val isCurrent = index == values.lastIndex
            val ratio = if (peak > 0f) (value / peak).coerceIn(0f, 1f) else 0f
            // 最小留 4% 高度：0 值也要看得见一根底，否则「今天没调用」和「今天没数据」分不清。
            val fill = (0.04f + 0.96f * ratio) * appear
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.fillMaxWidth().height(height)) {
                    val radius = CornerRadius(size.width / 2f, size.width / 2f)
                    val barWidth = (size.width * 0.62f).coerceAtMost(size.height)
                    val left = (size.width - barWidth) / 2f
                    drawRoundRect(
                        color = trackColor.copy(alpha = 0.55f),
                        topLeft = Offset(left, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = radius,
                    )
                    val barHeight = size.height * fill
                    drawRoundRect(
                        color = if (isCurrent) barColor else barColor.copy(alpha = 0.38f),
                        topLeft = Offset(left, size.height - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = radius,
                    )
                }
                if (labels.size == values.size) {
                    Text(
                        labels[index],
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCurrent) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * 水平占比条：一条里塞多段，用来看分布（模型占比、状态占比）。
 *
 * 没有图例，图例交给调用方用文字排；这里只负责把比例画准。
 */
@Composable
internal fun StackedBar(
    slices: List<DonutSlice>,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
) {
    val total = slices.fold(0f) { acc, slice -> acc + slice.value }
    val grow by animateFloatAsState(
        targetValue = if (total > 0f) 1f else 0f,
        animationSpec = tween(640, easing = LinearOutSlowInEasing),
        label = "stackGrow",
    )
    Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = trackColor, cornerRadius = radius)
        if (total <= 0f || grow <= 0.001f) return@Canvas
        val gap = 2.dp.toPx()
        val usable = (size.width - gap * (slices.size - 1)).coerceAtLeast(0f)
        var x = 0f
        slices.forEach { slice ->
            val w = usable * (slice.value / total) * grow
            if (w > 0.5f) {
                drawRoundRect(
                    color = slice.color,
                    topLeft = Offset(x, 0f),
                    size = Size(w, size.height),
                    cornerRadius = radius,
                )
            }
            x += w + gap
        }
    }
}

/** 一天里的调用量。概览页和记录页共用。 */
internal data class DayBucket(val label: String, val calls: Int, val tokens: Int)

/**
 * 近 7 天按天聚合。
 *
 * 没有调用的日子也补 0：只 groupBy 已有记录的话，柱子会跳位，日期也对不上。
 */
internal fun weekBuckets(records: List<com.wbbridge.app.server.CallRecord>): List<DayBucket> {
    val format = java.text.SimpleDateFormat("MM-dd", java.util.Locale.getDefault())
    val byDay = records.groupBy { dayKey(it.at) }
    return (6 downTo 0).map { back ->
        val calendar = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -back) }
        val time = calendar.time
        // dayKey 要的是毫秒时间戳：Date 要取 .time，不能直接传。
        val rows = byDay[dayKey(time.time)] ?: emptyList()
        DayBucket(
            label = if (back == 0) I18n.t("今") else format.format(time),
            calls = rows.size,
            tokens = rows.sumOf { it.totalTokens },
        )
    }
}

/** 成功率：没有记录时返回 null，界面上显示 — 而不是 0%。 */
internal fun successRate(records: List<com.wbbridge.app.server.CallRecord>): Float? {
    if (records.isEmpty()) return null
    return records.count { it.ok }.toFloat() / records.size.toFloat()
}

