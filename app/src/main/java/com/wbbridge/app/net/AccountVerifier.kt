package com.wbbridge.app.net

import com.wbbridge.app.account.Account

/**
 * 把「拉账单」和「打一次对话」拼起来，得到账号的真实状态。
 *
 * 账单负责：套餐、账号年龄、本期积分余额、token 是否过期。
 * 对话负责：到底能不能用（受限 / 登录失效 / 积分不足只有它看得出来）。
 */
object AccountVerifier {

    /** 有定论的结果才记时间；网络错误留着下次重试。 */
    private val DEFINITIVE = setOf("ok", "auth", "restricted", "credit")

    fun verify(account: Account, probe: Boolean): Account {
        var next = account

        val info = runCatching { AccountInspector.inspect(account) }.getOrNull()
        if (info != null) {
            next = next.copy(
                since = info.since.takeIf { it > 0L } ?: next.since,
                // 账单只能补空状态：它说 ok 不代表没被封，别把「受限」冲掉。
                health = if (next.health.isBlank()) info.health else next.health,
                plan = info.plan.ifBlank { next.plan },
                lastChecked = if (info.health.isNotEmpty()) System.currentTimeMillis() else next.lastChecked,
                // 账单是唯一能拿到余额的地方：对话里的 usage.credit 是单次扣费，不是余额。
                creditKnown = info.creditKnown || next.creditKnown,
                creditRemain = if (info.creditKnown) info.creditRemain else next.creditRemain,
                creditTotal = if (info.creditKnown) info.creditTotal else next.creditTotal,
                creditBonus = if (info.creditKnown) info.creditBonus else next.creditBonus,
                creditResetAt = if (info.creditResetAt > 0L) info.creditResetAt else next.creditResetAt,
                creditAt = if (info.creditKnown) System.currentTimeMillis() else next.creditAt,
            )
        }

        if (probe) {
            val result = AccountProbe.probe(next)
            // 网络错误 / 限流不算定论，别把上一次的「可用」冲掉。
            if (result.health in DEFINITIVE) {
                next = next.copy(
                    health = result.health,
                    restricted = result.health == "restricted",
                    probedAt = System.currentTimeMillis(),
                )
            }
        }
        return next
    }
}
