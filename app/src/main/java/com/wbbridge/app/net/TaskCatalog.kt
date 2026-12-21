package com.wbbridge.app.net

/**
 * 国内版成长中心的任务目录（静态已知集）。
 *
 * 为什么要在本地存一份：`GET /v2/activity/growth/tasks` 只返回**这个账号这一轮**被下发的任务。
 * 云端任务池是按账号、按活动动态裁剪的——同一个时间，A 号拿到 25 条、B 号可能只有 8 条。
 * 目录的作用是把「上游确实存在、但这轮没下发给这个号」的任务也列出来，
 * 否则用户盯着 8 条任务，会以为整个成长计划就这些。
 *
 * 三条纪律：
 *  · code 为空表示还没拿到稳定代号，只用于展示；匹配按标题走。
 *  · 领奖永远用上游返回的 code，绝不拿目录里的字符串去拼请求。
 *  · mode 标的是 **App 能做到什么程度**，不是任务本身难不难：
 *      AUTO   —— 一键执行能真做完（签类、领养、单次对话）
 *      ACCEPT —— 只能替用户接取，具体操作要人来做（装技能、用模板、召唤专家）
 *      MANUAL —— 需要真人/特定端/限定时间，接取之外帮不上
 *
 * 目录最后核对：2026-12-05。云端池 23 项（收录 20 项）、链式 7 环、互动别名 10 个。
 * 上游改代号比改任务名勤，对不上时优先信接口返回的 code，别回来改匹配规则硬凑。
 */
object TaskCatalog {

    enum class Kind { CHAIN, CLOUD, MANUAL }

    enum class Mode {
        /** 一键执行能真做完。 */
        AUTO,
        /** 只能接取，操作本身要人来做。 */
        ACCEPT,
        /** 需要真人扫码、特定客户端或限定时间。 */
        MANUAL,
    }

    data class Entry(
        val code: String,
        val title: String,
        val kind: Kind,
        val mode: Mode,
        /** 同一任务在上游出现过的其它代号。 */
        val alts: List<String> = emptyList(),
        val note: String = "",
        /** 只在 23:00-08:00 可做。 */
        val nightOnly: Boolean = false,
        /** 只在 PC 客户端出现。 */
        val pcOnly: Boolean = false,
    )

    /** 云端任务池总量。目录收录不全时 UI 会把差额标出来，不假装齐了。 */
    const val CLOUD_POOL = 23
    const val CHAIN_POOL = 7

    // ---------------------------------------------------------------- //
    // 链式任务：逐日解锁，必须按顺序，第 7 环只在 PC 端
    // ---------------------------------------------------------------- //

    val CHAIN: List<Entry> = listOf(
        Entry("Tasks_1", "链式任务 1", Kind.CHAIN, Mode.ACCEPT, note = "逐日解锁，必须按顺序"),
        Entry("Tasks_2", "链式任务 2", Kind.CHAIN, Mode.ACCEPT, note = "逐日解锁，必须按顺序"),
        Entry("Tasks_3", "链式任务 3", Kind.CHAIN, Mode.ACCEPT, note = "逐日解锁，必须按顺序"),
        Entry("Tasks_4", "链式任务 4", Kind.CHAIN, Mode.ACCEPT, note = "逐日解锁，必须按顺序"),
        Entry(
            "Tasks_5",
            "链式任务 5 · GLM-5.2",
            Kind.CHAIN,
            Mode.ACCEPT,
            alts = listOf("Sequential_Tasks_5"),
            note = "用 1 次 GLM-5.2，逐日解锁",
        ),
        Entry("Tasks_6", "链式任务 6", Kind.CHAIN, Mode.ACCEPT, note = "逐日解锁，必须按顺序"),
        Entry("Tasks_7", "链式任务 7", Kind.CHAIN, Mode.MANUAL, note = "PC 客户端专属，手机端做不了", pcOnly = true),
    )

    // ---------------------------------------------------------------- //
    // 云端任务 23 项：已确认代号 + 名称的 20 项
    // ---------------------------------------------------------------- //

    val CLOUD: List<Entry> = listOf(
        Entry("chat_5", "和 AI 聊天 5 次", Kind.CLOUD, Mode.AUTO, note = "一键执行会打 1 次真实对话，其余 4 次自己聊"),
        Entry("expert_5", "召唤 5 次专家", Kind.CLOUD, Mode.ACCEPT, note = "要选 5 位不同专家各聊一次"),
        Entry(
            "black_cat",
            "夜猫子活动",
            Kind.CLOUD,
            Mode.AUTO,
            note = "23:00-08:00，每日 1 次 × 累计 3 天",
            nightOnly = true,
        ),
        Entry(
            "Sequential_Tasks_5",
            "使用 1 次 GLM-5.2（链式）",
            Kind.CLOUD,
            Mode.ACCEPT,
            alts = listOf("Tasks_5"),
            note = "链式第 5 环，前面几环没过做不了",
        ),
        Entry("first_buddy", "领取 Buddy", Kind.CLOUD, Mode.AUTO, note = "同意协议 + 领养，一键执行会做"),
        Entry("", "设计创意模式", Kind.CLOUD, Mode.ACCEPT, note = "客户端里开一次创意模式"),
        Entry("", "探索优秀灵感", Kind.CLOUD, Mode.ACCEPT, note = "灵感页逛一次"),
        Entry("", "桌面端对话", Kind.CLOUD, Mode.MANUAL, note = "必须在桌面客户端发对话"),
        Entry("", "尝鲜热门技能", Kind.CLOUD, Mode.ACCEPT, note = "装并用 1 个技能"),
        Entry("", "体验资料库", Kind.CLOUD, Mode.ACCEPT, note = "上传或引用一次资料"),
        Entry("", "腾讯轻量云专家", Kind.CLOUD, Mode.ACCEPT, note = "指定专家对话"),
        Entry("", "和平精英主题", Kind.CLOUD, Mode.ACCEPT, note = "指定主题活动"),
        Entry("", "发现应用", Kind.CLOUD, Mode.ACCEPT, note = "应用市场逛一次"),
        Entry("", "企鹅教师助手", Kind.CLOUD, Mode.ACCEPT, note = "指定专家对话"),
        Entry("", "GLM-5.2 模型对话", Kind.CLOUD, Mode.ACCEPT, note = "切到 GLM-5.2 发一次"),
        Entry("", "召唤 3 次专家团", Kind.CLOUD, Mode.ACCEPT, note = "专家团模式 ×3"),
        Entry("", "使用 5 个模板", Kind.CLOUD, Mode.ACCEPT, note = "模板中心挑 5 个"),
        Entry("", "设置自动化任务", Kind.CLOUD, Mode.ACCEPT, note = "建 1 条自动化"),
        Entry(
            "WorkBuddy_Valorant",
            "WorkBuddy Valorant（无畏契约）",
            Kind.CLOUD,
            Mode.ACCEPT,
            alts = listOf("Valorant", "valorant_task"),
            note = "指定主题活动",
        ),
        Entry(
            "expert_use_maidehao",
            "expert_use_maidehao（卖得好）",
            Kind.CLOUD,
            Mode.ACCEPT,
            note = "指定专家对话",
        ),
    )

    // ---------------------------------------------------------------- //
    // 人工任务：只能人去扫，App 不碰
    // ---------------------------------------------------------------- //

    val MANUAL: List<Entry> = listOf(
        Entry(
            "wb_wechat_oa_subscribe_task",
            "关注公众号",
            Kind.MANUAL,
            Mode.MANUAL,
            note = "需真人扫码，关注满 24h 才结算",
        ),
    )

    /** 目录全集：链式在前——它有顺序依赖，最容易被忽略。 */
    val entries: List<Entry> = CHAIN + CLOUD + MANUAL

    /**
     * 互动玩法的别名。这些不是「任务」，是成长中心里可以单独触发的入口：
     * 上游脚本按别名过滤，网页端按别名路由。这里标出 App 已经覆盖了哪几个。
     */
    data class Shortcut(val alias: String, val title: String, val inApp: Boolean, val note: String = "")

    val SHORTCUTS: List<Shortcut> = listOf(
        Shortcut("checkin", "每日签到", true, "100 分/天"),
        Shortcut("travel", "Buddy 旅行", true, "每日一轮，5~10 分"),
        Shortcut("blindbox", "盲盒", true, "10 能量/次，只出形象"),
        Shortcut("buddy_info", "Buddy 状态", true, "只读"),
        Shortcut("lottery", "连登抽奖", false, "要网页端手动抽"),
        Shortcut("redeem", "连登档位兑换", false, "要网页端手动兑换"),
        Shortcut("makeup", "补签卡", false, "要网页端使用"),
        Shortcut("gift", "礼物", false, "网页端活动页"),
        Shortcut("badges", "徽章", false, "只读展示"),
        Shortcut("desktop", "桌面端任务", false, "仅 PC 客户端"),
    )

    // ---------------------------------------------------------------- //
    // 匹配
    // ---------------------------------------------------------------- //

    /** 去掉空格、下划线、连字符再比，上游同一个任务在不同端写法不一致。 */
    private fun norm(raw: String): String = raw.lowercase()
        .replace(" ", "")
        .replace("\u3000", "")
        .replace("_", "")
        .replace("-", "")
        .replace("（", "(")
        .replace("）", ")")

    /**
     * 目录条目和上游任务的匹配。
     *
     * 先比 code（含历史别名），再比标题。标题只做「相等 / 包含」两种，且要求目录标题至少 4 个字，
     * 免得「签到」这种短词把一堆任务全匹配上。
     */
    fun matches(entry: Entry, code: String, title: String): Boolean {
        if (entry.code.isNotBlank() && code.equals(entry.code, ignoreCase = true)) return true
        if (entry.alts.any { it.equals(code, ignoreCase = true) }) return true
        val a = norm(entry.title)
        val b = norm(title)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        return a.length >= 4 && (b.contains(a) || a.contains(b))
    }

    /** 现在是不是夜猫子窗口（23:00-08:00）。 */
    fun nightNow(): Boolean {
        val hour = runCatching { java.time.LocalTime.now().hour }.getOrDefault(12)
        return hour >= 23 || hour < 8
    }
}
