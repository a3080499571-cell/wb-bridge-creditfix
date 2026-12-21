package com.wbbridge.app.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val RECORD_TIME = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
internal val RECORD_FULL_TIME = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
internal val DAY_FORMAT = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
internal val RESET_FORMAT = SimpleDateFormat("MM-dd", Locale.getDefault())

internal fun formatTime(at: Long): String = RECORD_TIME.format(Date(at))

internal fun formatFullTime(at: Long): String = RECORD_FULL_TIME.format(Date(at))

internal fun formatResetDate(at: Long): String = RESET_FORMAT.format(Date(at))

/** 精确值，详情页用：239,245。 */
internal fun formatTokens(value: Int): String = String.format(Locale.US, "%,d", value)

/**
 * 紧凑值，列表和统计用：1,234 → 1.2K，95,381,327 → 95.4M。
 *
 * 超过一万才缩写；四位数照原样写，读起来比 1.2K 准。
 */
internal fun formatTokensCompact(value: Long): String {
    val abs = if (value < 0) -value else value
    return when {
        abs < 10_000L -> String.format(Locale.US, "%,d", value)
        abs < 1_000_000L -> trimZero(String.format(Locale.US, "%.1f", value / 1_000.0)) + "K"
        abs < 1_000_000_000L -> trimZero(String.format(Locale.US, "%.1f", value / 1_000_000.0)) + "M"
        else -> trimZero(String.format(Locale.US, "%.1f", value / 1_000_000_000.0)) + "B"
    }
}

internal fun formatTokensCompact(value: Int): String = formatTokensCompact(value.toLong())

private fun trimZero(text: String): String =
    if (text.endsWith(".0")) text.dropLast(2) else text

internal fun formatDuration(ms: Long): String =
    if (ms < 1000) I18n.t("%d 毫秒", ms) else I18n.t("%.1f 秒", ms / 1000.0)

/** 0 就写 0，别写 0.00；有小数才保留两位。 */
internal fun formatCreditNumber(value: Double): String =
    if (value == 0.0) "0" else String.format(Locale.US, "%.2f", value)

/** 余额两位小数，但整数不拖 .00。 */
internal fun formatCreditBalance(value: Double): String {
    val rounded = Math.round(value * 100.0) / 100.0
    return if (rounded == Math.floor(rounded)) String.format(Locale.US, "%.0f", rounded)
    else String.format(Locale.US, "%.2f", rounded)
}

internal fun dayKey(at: Long): String = DAY_FORMAT.format(Date(at))

internal fun dayLabel(key: String): String {
    val today = DAY_FORMAT.format(Date())
    val yesterday = DAY_FORMAT.format(Date(System.currentTimeMillis() - 86_400_000L))
    return when (key) {
        today -> I18n.t("今天")
        yesterday -> I18n.t("昨天")
        else -> key.substring(5)
    }
}

/** 账号状态的中文 key；界面和详情页共用一份判断，别两处各写一套。 */
internal fun accountStatusKey(account: com.wbbridge.app.account.Account): String = when {
    account.expired -> "已过期"
    account.restricted || account.health == "restricted" -> "受限"
    account.health == "auth" -> "登录失效"
    account.health == "credit" -> "积分不足"
    // 「可用」只认真打通过一次对话；只拉过账单不算。
    account.health == "ok" -> "可用"
    else -> "未验证"
}

internal fun expiryText(account: com.wbbridge.app.account.Account): String = when {
    account.expiresAtMillis == 0L -> I18n.t("有效期未知")
    account.expired -> I18n.t("已过期")
    else -> {
        val days = (account.expiresAtMillis - System.currentTimeMillis()) / 86_400_000L
        if (days >= 1) I18n.t("%d 天后过期", days) else I18n.t("今天过期")
    }
}
