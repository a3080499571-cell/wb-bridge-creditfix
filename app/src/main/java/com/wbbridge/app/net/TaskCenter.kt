package com.wbbridge.app.net

import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import com.wbbridge.app.ui.I18n
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 任务中心：签到 + 成长任务（点亮 / 领奖）。
 *
 * 端点都按上游客户端的实测口径来，不是猜的：
 *
 *  · 签到状态 `POST {billing}/billing/meter/checkin-activity-status`
 *    （旧路径 `/v2/billing/meter/checkin-activity-status` 兜底）
 *  · 每日签到 `POST {billing}/v2/billing/meter/daily-checkin`
 *  · 任务列表 `GET {chat}/v2/activity/growth/tasks`
 *    （国际版另有一份「等级族」在 `{base}/activity/growth/tasks`，两份合并）
 *  · 接取 `POST {chat}/v2/activity/growth/tasks/accept`，body `{"task_codes":[…]}`（复数）
 *  · 领奖 `POST {chat}/activity/growth/tasks/{code}/claim`，路径带 code、无 body
 *  · 活跃上报 `POST {billing}/v2/report`，`chat_request_send` 事件，
 *    **userId 必填**，缺了服务端会 200 但静默丢弃
 *  · 领养 Buddy `POST {chat}/activity/growth/buddy/agreement` + `/buddy/first`
 *  · 国际版一次性加油包 `POST {billing}/billing/ide/trial`
 *
 * 所有写动作之间留间隔，别把一串请求拍在同一毫秒里——那是最像脚本的形态。
 *
 * ------------------------------------------------------------------
 * 两版任务体系对照（维护前先看这段，别把两版混着用）
 * ------------------------------------------------------------------
 *
 * **国内版**是一套重度游戏化运营生态，任务总量约 45 项，分四族：
 *
 *  · 成长计划 15 项 = 新手 1 + 进阶 5 + 限时 9
 *      新手：领养 Buddy（新建任务并发对话），300 分 + 8 能量
 *      进阶：聊 5 次 / 装 1 个技能 / 召唤 5 位不同专家 / 用 5 个不同模板 / 配 1 个自动化，各 100 分
 *      限时：设计创意、公益专家、灵感、桌面端对话、资料库、轻量云、GLM-5.2、专家团 x3、夜猫子
 *  · 云端任务 23 项（云电脑模式创建，跨设备同步）
 *  · 小程序链式 6 项（Task_1..Task_6，逐日解锁，必须按顺序）
 *  · PC 灵感 1 项
 *
 *  互动玩法：每日签到（Buddy 加油站，100/天）、连登 7/14/28 档位、补签卡、
 *  连登抽奖、Buddy 盲盒（10 能量/次，只出形象不产积分）、Buddy 旅行（每日一轮，5~10 分）。
 *
 * **国际版**刻意做成极简，只有一条常规激励：
 *
 *  · 每日活跃：当天必须在**客户端**发起过至少一次有效对话/任务，次日发 30（Free）/50（Pro）分。
 *    **网页端发起的对话不计入**，只登录不对话也不算。所以活跃探测必须走 chat API，不能走网页域。
 *  · 等级任务只读（growth:false），没有结算协议，别去执行它。
 *  · 签到活动只在官方限时开放时才有入口，不是常驻。
 *
 * ------------------------------------------------------------------
 * App 能做什么、不能做什么（这条边界不要越）
 * ------------------------------------------------------------------
 *
 * 能做：接取（「去完成」，上游从接取后才开始计数）、领奖、签到、开盲盒、派旅行、
 *      上报活跃、用真实对话点亮「聊一次」类任务。
 *
 * 不能做：需要真实操作的（召唤具体专家、装技能、传文件、用模板、读指定文档、分享链接）、
 *        需要网页手动兑换的（连登档位、抽奖）、需要真实支付的（Pro 试用）。
 *        这些只接取 + 提示，不伪造——伪造的进度上游不认，白刷还可能触发风控。
 */
// 连登活跃地图的三档奖励。放文件级而不是 object 里：嵌套的 data class 访问外层
// object 的私有成员在 Kotlin 里不保险，编译容易炸。
private val TASK_MILESTONES = listOf(
    TaskCenter.Milestone(days = 7, credit = 0, energy = 2, repair = 1, draw = 1),
    TaskCenter.Milestone(days = 14, credit = 50, energy = 3, repair = 1, draw = 1),
    TaskCenter.Milestone(days = 28, credit = 150, energy = 5, repair = 1, draw = 1),
)

object TaskCenter {

    data class Task(
        val code: String,
        val title: String,
        val status: String,
        val current: Int,
        val target: Int,
        val claimed: Boolean,
        val locked: Boolean,
        val credit: String,
        /** 进度已满或上游明说完成；claimed 表示奖励已经领走。 */
        val completed: Boolean = false,
    ) {
        val done: Boolean get() = claimed || completed
        val claimable: Boolean get() = done && !claimed
        /** 已接取（上游开始计数）。没接取的任务做了也不算数。 */
        val accepted: Boolean
            get() = status == "accepted" || status == "in_progress" || status == "processing"
        /** 还没接取：现在该做的是「去完成」，不是等它自己完成。 */
        val needsAccept: Boolean
            get() = !claimed && !locked && !accepted && !done
        val ratio: Float
            get() = when {
                target > 0 -> (current.toFloat() / target).coerceIn(0f, 1f)
                done -> 1f
                else -> 0f
            }
    }

    data class Snapshot(
        val checkinActive: Boolean = false,
        val checkedIn: Boolean = false,
        val streak: Int = 0,
        val tasks: List<Task> = emptyList(),
        val message: String = "",
        val growth: Growth = Growth(),
    ) {
        /** 下一个连登档位；已经满 28 天就是 null。 */
        val nextMilestone: Milestone?
            get() = TASK_MILESTONES.firstOrNull { it.days > streak }

        /** 还差几天到下一档。 */
        val daysToMilestone: Int
            get() = nextMilestone?.let { (it.days - streak).coerceAtLeast(0) } ?: 0
    }

    /**
     * 连登档位（国内版成长中心的「活跃地图」）。
     *
     * 7 / 14 / 28 天各一档，达标后**要在网页端点「兑换」才算领到**，不会自动到账——
     * 这套兑换动作没有稳定的客户端接口，所以 App 只负责算「还差几天、达标能拿多少」，
     * 到点了提示你去网页领，不伪造一个领取请求。
     */
    data class Milestone(
        val days: Int,
        val credit: Int,
        val energy: Int,
        val repair: Int,
        val draw: Int,
    )

    /**
     * 成长计划的附属资源。
     *
     * 国内版「成长计划」除了任务，还有三件每天能做的事：签到、派 Buddy 旅行、开盲盒。
     * 前两件给积分，盲盒给的是形象（不产积分，但消耗攒下来的能量，放着也是浪费）。
     *
     * 这几个端点是网页版成长中心在用的，查不到时返回空对象，不影响主流程——
     * 国际版没有这套玩法，请求会 404，那是正常的。
     */
    data class Growth(
        /** 当前能量；-1 表示没查到。 */
        val energy: Int = -1,
        /** 开一次盲盒要多少能量，默认 10。 */
        val boxCost: Int = 10,
        /** Buddy 状态：idle 可派出 / traveling 在路上。 */
        val buddyState: String = "",
        /** 最近一次开出来的形象名，空表示这次没开。 */
        val lastBox: String = "",
    ) {
        val boxes: Int get() = if (energy < 0 || boxCost <= 0) 0 else energy / boxCost
        val travelReady: Boolean get() = buddyState == "idle" || buddyState == "arrived"
    }

    data class RunResult(
        val ok: Boolean,
        val checkedIn: Boolean = false,
        val claimed: Int = 0,
        val done: Int = 0,
        val message: String = "",
        /** 签到的真实结论：成功 / 已签过 / 活动没开 / 失败。 */
        val checkin: CheckinState = CheckinState.UNKNOWN,
        /** 活跃上报成功次数。 */
        val reported: Int = 0,
        /** 这次接取的任务数。 */
        val accepted: Int = 0,
        /** 任务总数（done 是其中已完成数）。 */
        val total: Int = 0,
        /** 明确失败的步骤数；0 才算「一切正常」。 */
        val failed: Int = 0,
        /** 这次开了几个盲盒。 */
        val boxes: Int = 0,
        /** Buddy 是否派出旅行。 */
        val traveled: Boolean = false,
    )

    /** 签到结论。ALREADY 与 INACTIVE 必须分开：上游都用 10001 打发，但意思完全不同。 */
    enum class CheckinState { SUCCESS, ALREADY, INACTIVE, FAILED, UNKNOWN }

    data class CheckinOutcome(val state: CheckinState, val detail: String = "") {
        val ok: Boolean get() = state == CheckinState.SUCCESS || state == CheckinState.ALREADY
    }

    private data class CheckinStatus(
        val active: Boolean = false,
        val checkedIn: Boolean = false,
        val error: String = "",
    )

    // ---------------------------------------------------------------- //
    // 端点
    // ---------------------------------------------------------------- //

    private fun billingBase(region: Region): String =
        if (region == Region.GLOBAL) Wire.GLOBAL_BASE else "https://www.codebuddy.cn"

    private fun chatBase(region: Region): String =
        if (region == Region.GLOBAL) Wire.GLOBAL_BASE else Wire.CN_CHAT_BASE

    private fun headers(account: Account, platform: String? = null): Map<String, String> {
        val region = account.region
        val identity = Wire.identity(region)
        // web 域的请求要带 web 的 Origin/Referer。
        // 领奖接口会看来源：拿 codebuddy.cn 的 Origin 去打 workbuddy.cn，
        // 头里又写着 x-client-platform: web，自相矛盾，容易被判成跨域脚本。
        val origin = if (platform == "web" && region != Region.GLOBAL) {
            "https://www.workbuddy.cn"
        } else {
            Wire.origin(region)
        }
        val map = mutableMapOf(
            "Authorization" to "Bearer ${account.accessToken}",
            "Accept" to "application/json, text/plain, */*",
            "Content-Type" to "application/json",
            "Origin" to origin,
            "Referer" to "$origin/",
            "User-Agent" to identity.userAgent,
            "X-Product" to "SaaS",
            "X-IDE-Type" to "WorkBuddy",
            "X-IDE-Name" to "WorkBuddy",
            "X-IDE-Version" to identity.clientVersion,
        )
        if (account.uid.isNotEmpty()) map["X-User-Id"] = account.uid
        if (account.domain.isNotEmpty()) map["X-Domain"] = account.domain
        if (platform != null) map["X-Client-Platform"] = platform
        return map
    }

    private data class Resp(val status: Int, val body: JSONObject?)

    private fun call(
        method: String,
        url: String,
        account: Account,
        body: String? = null,
        platform: String? = null,
        timeout: Int = 20_000,
    ): Resp {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = timeout
                headers(account, platform).forEach { (key, value) -> setRequestProperty(key, value) }
                if (body != null) {
                    doOutput = true
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    setFixedLengthStreamingMode(bytes.size)
                    outputStream.use { it.write(bytes) }
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            Resp(status, runCatching { JSONObject(text) }.getOrNull())
        } catch (e: Exception) {
            Resp(0, null)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun JSONObject.codeOk(): Boolean {
        if (!has("code")) return true
        val code = optInt("code", 0)
        return code == 0 || code == 200
    }

    private fun JSONObject.data(): JSONObject = optJSONObject("data") ?: JSONObject()

    // ---------------------------------------------------------------- //
    // 读状态
    // ---------------------------------------------------------------- //

    fun snapshot(account: Account): Snapshot {
        val status = checkinStatus(account)

        // 连登天数：只读，失败不影响别的。
        //
        // 路径有代际差异：网页成长中心用 `/v2/activity/growth/buddy/streak`，
        // 老客户端用 `/activity/growth/streak`。只打一条的话，另一边永远是 0，
        // 连登提示就会一直说「还差 7 天」。
        var streak = 0
        runCatching {
            val chat = chatBase(account.region)
            val paths = listOf(
                "/v2/activity/growth/buddy/streak",
                "/activity/growth/buddy/streak",
                "/activity/growth/streak",
            )
            for (path in paths) {
                val resp = call("GET", chat + path, account)
                if (resp.status !in 200..299) continue
                val data = resp.body?.data() ?: continue
                // days 可能挂在 streak 对象里，也可能直接平铺。
                val days = data.optJSONObject("streak")?.optInt("days", 0)
                    ?: data.optInt("days", 0)
                    ?: data.optInt("streak", 0)
                    ?: 0
                if (days > 0) {
                    streak = days
                    break
                }
            }
        }

        val tasks = runCatching { listTasks(account) }.getOrElse { emptyList() }
        val growthInfo = runCatching { growth(account) }.getOrDefault(Growth())
        return Snapshot(status.active, status.checkedIn, streak, tasks, status.error, growthInfo)
    }

    /** 签到活动状态：新路径优先，旧路径兜底。 */
    private fun checkinStatus(account: Account): CheckinStatus {
        val base = billingBase(account.region)
        val statusPaths = listOf(
            "/billing/meter/checkin-activity-status",
            "/v2/billing/meter/checkin-activity-status",
        )
        var error = ""
        for (path in statusPaths) {
            val resp = call("POST", base + path, account, "{}")
            if (resp.status in 200..299 && resp.body != null) {
                val data = resp.body.data()
                return CheckinStatus(
                    active = data.optBoolean("active", data.optBoolean("Active", false)),
                    checkedIn = data.optBoolean("today_checked_in", data.optBoolean("todayCheckedIn", false)),
                )
            }
            if (resp.status != 404 && resp.status != 0) error = errorText(resp)
        }
        return CheckinStatus(error = error)
    }

    /**
     * 单独签到。
     *
     * 上游对「今天已经签过」和「活动没开」都回 10001，光看 code 分不出来——所以先拉一次
     * 活动状态再判定：活动开着才叫「今日已签到」，没开就是「签到未开放」，不再谎报。
     *
     * 国内版签到入口在客户端叫「Buddy 加油站」，但网页端个人中心也有一份；
     * 主域签不动时换网页域再试一次，别因为一个域没开活动就断定签不了。
     */
    fun checkin(account: Account): CheckinOutcome {
        val status = checkinStatus(account)
        val bases = buildList {
            add(billingBase(account.region))
            val web = if (account.region == Region.GLOBAL) Wire.GLOBAL_BASE else "https://www.workbuddy.cn"
            if (web != billingBase(account.region)) add(web)
        }
        var last = CheckinOutcome(CheckinState.FAILED, I18n.t("连接失败"))
        for ((index, base) in bases.withIndex()) {
            val resp = call("POST", "$base/v2/billing/meter/daily-checkin", account, "{}")
            val code = resp.body?.optInt("code", -1) ?: -1
            val text = errorText(resp)
            last = when {
                resp.status in 200..299 && code == 0 -> CheckinOutcome(CheckinState.SUCCESS)
                code == 10001 || text.contains("10001") -> when {
                    // 活动明确开着：10001 就是「今天签过了」。
                    status.active || status.checkedIn ->
                        CheckinOutcome(CheckinState.ALREADY)
                    // 活动没开：不能签，也不该说成已签。
                    else -> CheckinOutcome(CheckinState.INACTIVE, text)
                }
                else -> CheckinOutcome(CheckinState.FAILED, text)
            }
            // 成功 / 已签 / 明确失败都不再换域重试；只有「未开放」才可能是这个域没活动。
            if (last.state != CheckinState.INACTIVE || index == bases.lastIndex) break
            sleep(600)
        }
        return last
    }

    // ---------------------------------------------------------------- //
    // 成长计划：能量 / 盲盒 / Buddy 旅行
    // ---------------------------------------------------------------- //

    /**
     * 查能量和 Buddy 状态。
     *
     * 字段名上游没公开文档，只能按几种可能的键逐个试：energy / energy_value / balance。
     * 全miss就当没查到（energy = -1），UI 不显示这一块，不误导。
     */
    fun growth(account: Account): Growth {
        val chat = chatBase(account.region)
        // 同样有代际差异：新路径在 buddy 下面，老路径直接挂 growth 上。
        val data = sequenceOf(
            "/v2/activity/growth/buddy/energy",
            "/activity/growth/buddy/energy",
            "/activity/growth/energy",
        ).map { path -> call("GET", chat + path, account) }
            .firstOrNull { it.status in 200..299 && it.body != null }
            ?.body?.data()
            ?: return Growth()

        val energy = listOf("energy", "energy_value", "energyValue", "balance", "value")
            .firstNotNullOfOrNull { key -> if (data.has(key)) data.optInt(key, -1) else null }
            ?: -1
        val cost = listOf("box_cost", "boxCost", "open_cost", "openCost", "cost")
            .firstNotNullOfOrNull { key -> if (data.has(key)) data.optInt(key, 0) else null }
            ?.takeIf { it > 0 } ?: 10
        val buddy = data.optJSONObject("buddy")
        val state = buddy?.optString("state")
            .orEmpty()
            .ifBlank { buddy?.optString("status").orEmpty() }
            .ifBlank { data.optString("buddy_state") }
            .lowercase()
        return Growth(energy = energy, boxCost = cost, buddyState = state)
    }

    /**
     * 开盲盒，能量够几次开几次。
     *
     * 每次 10 能量，产出的是 Buddy 形象不是积分——所以日志里只报开出了什么，
     * 不把它算进「领到多少奖励」，免得又变成另一种数字虚高。
     */
    private fun openBoxes(account: Account, log: (String) -> Unit): Int {
        val chat = chatBase(account.region)
        val before = growth(account)
        if (before.energy < 0) return 0
        if (before.boxes <= 0) {
            log(I18n.t("能量 %d，不够开一次盲盒", before.energy))
            return 0
        }
        var opened = 0
        // 一次最多开 10 个：能量攒再多也别在一次执行里刷太久，中途失败就停。
        val times = before.boxes.coerceAtMost(10)
        while (opened < times) {
            val resp = call("POST", "$chat/activity/growth/buddy/open", account, "{}")
            val data = resp.body?.data()
            val ok = resp.status in 200..299 && (resp.body?.codeOk() ?: false)
            if (!ok) break
            opened++
            // 开出来的形象名可能挂在 buddy.name / name / reward.name 上。
            val name = data?.optJSONObject("buddy")?.optString("name").orEmpty()
                .ifBlank { data?.optString("name").orEmpty() }
                .ifBlank { data?.optJSONObject("reward")?.optString("name").orEmpty() }
            log(I18n.t("开箱成功，剩余能量 %d：%s", (before.energy - opened * before.boxCost).coerceAtLeast(0), name.ifBlank { I18n.t("新形象") }))
            sleep(700)
        }
        if (opened == 0) log(I18n.t("盲盒没开成"))
        return opened
    }

    /**
     * 派 Buddy 旅行：先领上一次的到达奖励，再派出去。
     *
     * 到达奖励一直挂着不会过期，所以先 claim 再 depart 是安全的；重复调用不会重复扣。
     * 旅行带回的是真积分（R 级几十、UR 稳定 8~9/次），比盲盒有价值。
     */
    private fun travel(account: Account, log: (String) -> Unit): Boolean {
        val chat = chatBase(account.region)
        val claim = call("POST", "$chat/activity/growth/buddy/travel/claim", account, "{}")
        if (claim.status in 200..299 && (claim.body?.codeOk() ?: false)) {
            val data = claim.body?.data()
            val credit = data?.optJSONObject("reward")?.let {
                it.optString("credit").ifBlank { it.optString("credits") }
            }.orEmpty().ifBlank { data?.optString("credit").orEmpty() }
            log(if (credit.isNotBlank()) I18n.t("旅行带回 %s 积分", credit) else I18n.t("已领取旅行奖励"))
            sleep(700)
        }
        val depart = call("POST", "$chat/activity/growth/buddy/travel/depart", account, "{}")
        val ok = depart.status in 200..299 && (depart.body?.codeOk() ?: false)
        val text = errorText(depart)
        when {
            ok -> log(I18n.t("Buddy 已出发旅行"))
            text.contains("already", true) || text.contains("traveling", true) || text.contains("已派") ->
                log(I18n.t("Buddy 已在旅行中"))
            text.contains("次数", true) || text.contains("limit", true) ->
                log(I18n.t("今日派遣次数已用完"))
            else -> { /* 没领养 / 没这个玩法，静默跳过——不是失败 */ }
        }
        return ok
    }


    /**
     * 任务列表。
     *
     * 任务族不是只有一份，得把下面这些全拉回来按 code 合并（同 code 取状态更靠后的那份）：
     *
     *  · `{chat}/v2/activity/growth/tasks`        客户端主清单
     *  · `{billing}/v2/activity/growth/tasks`     计费域同一接口的另一份（国内 www.codebuddy.cn）
     *  · 同上 + `X-Client-Platform: miniprogram`  小程序侧清单，比客户端多几项
     *  · `{chat}/activity/growth/tasks`           老路径兜底
     *  · `{web}/activity/growth/tasks`            网页域，连登/盲盒这类入口只在这里出现
     *  · `{web}/portal/activity/tasks?activity_code=` 活动任务（campaign_*），
     *     **不会**出现在成长中心清单里，只能按活动码单独拉
     *
     * 少拉任何一路，用户看到的都会是「怎么比手机上的任务少几条」。
     */
    private fun listTasks(account: Account): List<Task> {
        val merged = LinkedHashMap<String, Task>()
        val chat = chatBase(account.region)
        val billing = billingBase(account.region)
        val web = if (account.region == Region.GLOBAL) Wire.GLOBAL_BASE else "https://www.workbuddy.cn"

        fun absorb(rows: JSONArray?) {
            if (rows == null) return
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val task = parseTask(row)
                // 没 code 的条目领不了奖，混进列表只会让人点空。
                if (task.code.isBlank()) continue
                val old = merged[task.code]
                if (old == null || rank(task) > rank(old)) merged[task.code] = task
            }
        }

        val sources = mutableListOf<Pair<String, String?>>()
        sources.add(chat + "/v2/activity/growth/tasks" to null)
        if (account.region != Region.GLOBAL) sources.add(billing + "/v2/activity/growth/tasks" to null)
        // 同一个 URL，换平台头就是另一份清单；不加这一路会少掉小程序独有的任务。
        sources.add(chat + "/v2/activity/growth/tasks" to "miniprogram")
        sources.add(chat + "/activity/growth/tasks" to null)
        sources.add(web + "/activity/growth/tasks" to "web")

        for ((url, platform) in sources) {
            val resp = call("GET", url, account, platform = platform)
            if (resp.status !in 200..299) continue
            val data = resp.body?.data() ?: continue
            // 任务数组可能挂在 tasks / list / items 上，字段名上游改过几次。
            absorb(data.optJSONArray("tasks") ?: data.optJSONArray("list") ?: data.optJSONArray("items"))
        }

        // 活动任务单独走一路：campaign_* 不在成长中心清单里，不拉就永远看不见。
        if (account.region != Region.GLOBAL) {
            runCatching {
                for (campaign in campaignCodes(account, web)) {
                    val url = web + "/portal/activity/tasks?activity_code=" +
                        java.net.URLEncoder.encode(campaign, "UTF-8")
                    val resp = call("GET", url, account, platform = "web")
                    if (resp.status !in 200..299) continue
                    val data = resp.body?.data() ?: continue
                    absorb(data.optJSONArray("tasks") ?: data.optJSONArray("list") ?: data.optJSONArray("items"))
                }
            }
        }

        return merged.values.sortedWith(compareBy({ it.claimed }, { it.done }, { it.code }))
    }

    /**
     * 先问一次门户有哪些活动，再按活动码拉任务。
     *
     * 门户不返回活动码就放弃——宁可少拉，也不拿猜的活动码去打接口：猜错就是 400，
     * 一串 400 比少几条活动任务更像异常流量。
     */
    private fun campaignCodes(account: Account, web: String): List<String> {
        val resp = call("GET", "$web/portal/activity/tasks", account, platform = "web")
        if (resp.status !in 200..299) return emptyList()
        val data = resp.body?.data() ?: return emptyList()
        val rows = data.optJSONArray("activities")
            ?: data.optJSONArray("list")
            ?: data.optJSONArray("campaigns")
            ?: return emptyList()
        val codes = mutableListOf<String>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val code = row.optString("activity_code").ifBlank { row.optString("code") }
            if (code.isNotBlank() && !codes.contains(code)) codes.add(code)
            if (codes.size >= 3) break
        }
        return codes
    }

    private fun rank(task: Task): Int = when {
        task.claimed -> 50
        task.done -> 40
        task.accepted -> 30
        task.locked -> 5
        else -> 20
    }

    private fun parseTask(row: JSONObject): Task {
        val progress = row.optJSONObject("progress") ?: row.optJSONObject("task_progress")
        val code = row.optString("task_code")
            .ifBlank { row.optString("code") }
            .ifBlank { row.optString("taskCode") }
        val title = row.optString("title")
            .ifBlank { row.optString("name") }
            .ifBlank { row.optString("task_name") }
            .ifBlank { code }
        // 状态字段名上游改过：accept_status / status / task_status / state 都可能出现。
        val status = row.optString("accept_status")
            .ifBlank { row.optString("status") }
            .ifBlank { row.optString("task_status") }
            .ifBlank { row.optString("state") }
            .trim()
            .lowercase()
        val claimed = row.optBoolean("claimed", false) ||
            row.optBoolean("is_claimed", false) ||
            status == "claimed" ||
            status == "reward_claimed"
        val current = progress?.optInt("current", 0) ?: 0
        val target = progress?.optInt("target", 0) ?: 0
        val locked = row.optBoolean("locked", false) ||
            row.optBoolean("is_locked", false) ||
            status == "locked"
        // 完成判定不能只认字符串：进度满了也算完成，否则奖励永远领不到。
        val completed = status == "completed" ||
            status == "finished" ||
            status == "done" ||
            (target > 0 && current >= target)
        val credit = row.optJSONObject("reward")?.let {
            it.optString("credit").ifBlank { it.optString("credits") }
        }.orEmpty()
        return Task(
            code = code,
            title = title,
            status = status,
            current = current,
            target = target,
            claimed = claimed,
            locked = locked,
            credit = credit,
            completed = completed,
        )
    }

    // ---------------------------------------------------------------- //
    // 目录核对
    // ---------------------------------------------------------------- //

    data class CatalogRow(val entry: TaskCatalog.Entry, val task: Task?) {
        val delivered: Boolean get() = task != null
        val done: Boolean get() = task?.done == true
    }

    /**
     * 目录核对结果。
     *
     * `missed` 不是错误：云端任务池按账号裁剪，没下发就是这轮没有。
     * 它的价值是让用户知道「不是只有这 8 条」，而不是让 App 去补做。
     */
    data class CatalogView(
        val rows: List<CatalogRow> = emptyList(),
        val delivered: Int = 0,
        val known: Int = 0,
        val cloudKnown: Int = 0,
        val chainNext: String = "",
        val nightNow: Boolean = false,
        val missed: List<CatalogRow> = emptyList(),
    )

    /**
     * 把上游下发的任务和静态目录对齐。
     *
     * 纯函数，不发请求——UI 每次重组都能直接算，不用等网络。
     */
    fun catalog(tasks: List<Task>): CatalogView {
        val rows = TaskCatalog.entries.map { entry ->
            CatalogRow(entry, tasks.firstOrNull { TaskCatalog.matches(entry, it.code, it.title) })
        }
        // 链式有顺序依赖：下一环 = 第一个还没完成的。没下发也算没完成。
        val next = TaskCatalog.CHAIN.firstOrNull { entry ->
            rows.firstOrNull { it.entry.code == entry.code }?.done != true
        }
        return CatalogView(
            rows = rows,
            delivered = rows.count { it.delivered },
            known = rows.size,
            cloudKnown = TaskCatalog.CLOUD.size,
            chainNext = next?.code.orEmpty(),
            nightNow = TaskCatalog.nightNow(),
            missed = rows.filter { !it.delivered },
        )
    }

    // ---------------------------------------------------------------- //
    // 一键执行
    // ---------------------------------------------------------------- //

    /**
     * 一键完成：签到 → 活跃上报 → 领养 Buddy → 接取任务 → 领奖 →（国际版）加油包。
     *
     * 每一步失败只记一行，不中断后面的：签到挂了不代表任务也做不了。
     * 但**结论必须按真实产出算**——一个奖励没领到就不能说「执行完成」。
     */
    fun run(account: Account, log: (String) -> Unit): RunResult {
        var claimed = 0
        var failed = 0
        var reported = 0
        var accepted = 0

        val base = billingBase(account.region)

        // 1) 签到
        //
        // 国内版：Buddy 加油站手动签到，每天 100 分，连签 7 天另有奖励。
        // 国际版：手动签到通道已经下线，改成「当天在客户端发起过至少一次对话，次日发 30/50 分」，
        //        所以这里直接跳过——硬打 daily-checkin 只会拿到 10001，白记一条失败日志。
        //        活跃在第 6 步用真实对话点亮，注意必须走 chat API：网页端发起的对话不计入。
        val outcome = if (account.region == Region.GLOBAL) {
            log(I18n.t("国际版无签到，按每日活跃结算"))
            CheckinOutcome(CheckinState.INACTIVE)
        } else {
            log(I18n.t("签到…"))
            val result = checkin(account)
            when (result.state) {
                CheckinState.SUCCESS -> log(I18n.t("签到成功"))
                CheckinState.ALREADY -> log(I18n.t("今日已签到"))
                CheckinState.INACTIVE -> log(I18n.t("签到未开放"))
                else -> {
                    failed++
                    log(I18n.t("签到失败：%s", result.detail))
                }
            }
            result
        }
        sleep(700)

        // 2) 活跃上报：点亮「完成一次对话」这类任务，userId 必填。
        log(I18n.t("上报活跃…"))
        repeat(3) { index ->
            val resp = call("POST", "$base/v2/report", account, JSONArray().put(chatEvent(account)).toString())
            if (resp.status in 200..299 && (resp.body?.codeOk() ?: false)) reported++
            if (index < 2) sleep(900)
        }
        log(I18n.t("活跃上报 %d 次", reported))
        if (reported == 0) failed++
        sleep(700)

        // 3) 领养第一只 Buddy：先同意协议，再 first（幂等，重复调用只会说已领养）。
        val chat = chatBase(account.region)
        call("POST", "$chat/activity/growth/buddy/agreement", account, "{\"agree\":true}")
        sleep(700)
        val buddy = call("POST", "$chat/activity/growth/buddy/first", account, "{}")
        if (buddy.status in 200..299 && (buddy.body?.codeOk() ?: false)) {
            log(I18n.t("Buddy 已就位"))
        }
        sleep(700)

        // 4) 接取 + 领奖
        //
        // 「去完成」这一步不能省：上游只在接取之后才开始计数，跳过它直接做操作等于白做。
        // 判定用 needsAccept（未领、未锁、未接取、未完成），不再精确匹配 "not_accepted"——
        // 上游状态字段改过名，精确匹配会把真实可接的任务全过滤掉。
        val tasks = runCatching { listTasks(account) }.getOrDefault(emptyList())
        val view = catalog(tasks)
        if (tasks.isEmpty()) {
            log(I18n.t("上游没有下发任务"))
            // 一条都没下发时，目录更有用：至少告诉用户池子里有什么。
            log(I18n.t("任务目录已知 %d 项，本轮一条都没下发", view.known))
        } else {
            // 把状态摊开打出来：任务在但接不了的时候，一眼能看出卡在哪。
            log(I18n.t(
                "任务 %d 个：可接 %d · 已接 %d · 可领 %d · 已领 %d · 未解锁 %d",
                tasks.size,
                tasks.count { it.needsAccept },
                tasks.count { it.accepted },
                tasks.count { it.claimable },
                tasks.count { it.claimed },
                tasks.count { it.locked },
            ))
            // 目录核对：下发的只是池子里这一轮的切片，差额要明说，别让人以为任务就这些。
            log(I18n.t("目录 %d 项，本轮下发 %d 项", view.known, view.delivered))
            if (view.chainNext.isNotBlank()) {
                log(I18n.t("链式任务下一环：%s（逐日解锁，前一环没过做不了下一环）", view.chainNext))
            }
            if (view.nightNow && tasks.any { it.code.equals("black_cat", true) && !it.done }) {
                log(I18n.t("夜猫子窗口开着，现在聊一次就能点亮"))
            }
        }
        val todo = tasks.filter { it.needsAccept }
        if (todo.isNotEmpty()) {
            log(I18n.t("接取 %d 个任务", todo.size))
            val codes = JSONArray()
            todo.forEach { codes.put(it.code) }
            val resp = call(
                "POST",
                "$chat/v2/activity/growth/tasks/accept",
                account,
                JSONObject().put("task_codes", codes).toString(),
            )
            if (resp.status in 200..299 && (resp.body?.codeOk() ?: false)) {
                accepted = todo.size
            } else {
                // 批量接取失败就逐个接：有的任务只在单条接口上能接。
                var single = 0
                for (task in todo) {
                    val one = call(
                        "POST",
                        "$chat/v2/activity/growth/tasks/accept",
                        account,
                        JSONObject().put("task_codes", JSONArray().put(task.code)).toString(),
                    )
                    if (one.status in 200..299 && (one.body?.codeOk() ?: false)) {
                        single++
                    } else {
                        log(I18n.t("接取「%s」失败：%s", task.title, errorText(one)))
                    }
                    sleep(600)
                }
                accepted = single
                if (single == 0) failed++
            }
            sleep(800)
        } else if (tasks.isNotEmpty()) {
            log(I18n.t("没有可接的任务"))
        }

        val after = runCatching { listTasks(account) }.getOrDefault(tasks)
        val ready = after.filter { it.claimable }
        if (ready.isEmpty()) log(I18n.t("没有可领的奖励"))
        for (task in ready) {
            val resp = claim(account, task.code)
            if (resp.status in 200..299 && (resp.body?.codeOk() ?: false)) {
                claimed++
                log(I18n.t("领取「%s」成功", task.title))
            } else {
                val text = errorText(resp)
                if (text.contains("already", true) || text.contains("已领")) {
                    claimed++
                    log(I18n.t("「%s」已领过", task.title))
                } else {
                    failed++
                    log(I18n.t("领取「%s」失败：%s", task.title, text))
                }
            }
            sleep(800)
        }
        val final = runCatching { listTasks(account) }.getOrDefault(after)
        val done = final.count { it.done }

        // 5) 成长计划的三件日常：开盲盒、派 Buddy 旅行。
        //
        // 这两个是网页版成长中心里的独立入口，跟任务列表不是一套：
        // 盲盒花能量出形象（不产积分），旅行带回真积分。国际版没有这套，404 静默跳过。
        val openedBoxes = runCatching { openBoxes(account, log) }.getOrDefault(0)
        val traveled = runCatching { travel(account, log) }.getOrDefault(false)
        sleep(600)

        // 5.5) 国内版：打一次真实对话
        //
        // 「和 AI 聊天 5 次」「夜猫子」这类只认 chat 接口的真实请求；
        // v2/report 的事件上报能点亮客户端活跃，但替代不了对话。
        // 打一次 max_tokens=1 的 ping 是最小成本，剩下 4 次留给人自己聊——
        // 连刷 5 条空对话既烧额度，也是最像脚本的行为。
        if (account.region != Region.GLOBAL) {
            val probe = runCatching { AccountProbe.probe(account) }.getOrNull()
            when (probe?.health) {
                "ok" -> log(I18n.t("已发 1 次真实对话（聊天类任务要 5 次，其余自己聊）"))
                "credit" -> log(I18n.t("积分不足，未发对话"))
                else -> { /* 探测失败不改任务结论：可能只是这个号没模型权限 */ }
            }
            sleep(700)
        }

        // 6) 国际版：一次性加油包 + 每日活跃奖励
        //
        // 国际版没有国内版那种「每日签到」，它是「当天在客户端发起过至少一次对话，
        // 次日发放 30/50 积分」。所以这里真打一次最小对话（max_tokens=1）把当天的活跃点亮，
        // 顺带把上面那些活跃上报也变成真实行为——只上报不上游不认。
        if (account.region == Region.GLOBAL) {            val trial = call("POST", "$base/billing/ide/trial", account, "{}")
            val text = errorText(trial)
            when {
                trial.status in 200..299 && (trial.body?.codeOk() ?: false) ->
                    log(I18n.t("加油包已领取"))
                text.contains("14051") -> log(I18n.t("加油包已领过"))
                else -> log(I18n.t("加油包：%s", text.ifBlank { I18n.t("暂不可领") }))
            }
            sleep(700)
            val active = runCatching { AccountProbe.probe(account) }.getOrNull()
            when (active?.health) {
                "ok" -> log(I18n.t("今日活跃已点亮，积分次日到账"))
                "credit" -> log(I18n.t("积分不足，活跃未点亮"))
                "auth", "restricted" -> log(I18n.t("账号不可用，活跃未点亮"))
                else -> log(I18n.t("活跃点亮失败：%s", active?.message?.ifBlank { I18n.t("未知错误") } ?: I18n.t("未知错误")))
            }
        }

        val checkedIn = outcome.state == CheckinState.SUCCESS || outcome.state == CheckinState.ALREADY
        return RunResult(
            ok = failed == 0,
            checkedIn = checkedIn,
            claimed = claimed,
            done = done,
            message = summarize(outcome.state, claimed, failed),
            checkin = outcome.state,
            reported = reported,
            accepted = accepted,
            total = final.size,
            failed = failed,
            boxes = openedBoxes,
            traveled = traveled,
        )
    }

    /** 结论按真实产出说：领到奖励 > 签到了 > 什么都没做成 > 有步骤失败。 */
    private fun summarize(checkin: CheckinState, claimed: Int, failed: Int): String = when {
        claimed > 0 && failed > 0 -> I18n.t("领取了 %d 个奖励，另有 %d 步失败", claimed, failed)
        claimed > 0 -> I18n.t("领取了 %d 个奖励", claimed)
        failed > 0 -> I18n.t("有 %d 步失败，没有领到奖励", failed)
        checkin == CheckinState.SUCCESS -> I18n.t("签到成功，没有可领的奖励")
        checkin == CheckinState.ALREADY -> I18n.t("今日已签到，没有可领的奖励")
        checkin == CheckinState.INACTIVE -> I18n.t("签到未开放，没有可领的奖励")
        else -> I18n.t("这次没有可做的任务")
    }

    /**
     * 领奖。
     *
     * 国内版**必须走 Web 域**：`www.workbuddy.cn/activity/growth/tasks/{code}/claim`
     * 且带 `x-client-platform: web`。CLI 域的 `/v2/activity/growth/tasks/reward/claim`
     * 是条死路，恒返回 400——早期版本先打 chat 域再降级，等于每个任务白吃一次 400，
     * 还把重试间隔拖长。现在顺序反过来：web 先打，chat 只做兜底。
     * 实测（2026-12）：web 域带 `x-client-platform: web` 直接 200；CLI 域那条
     * `/v2/.../reward/claim` 无论带什么头都是 400，别再回头试。
     * 国际版没有这套结算协议，仍走官方域。
     */
    private fun claim(account: Account, code: String): Resp {
        val path = "/activity/growth/tasks/$code/claim"
        if (account.region == Region.GLOBAL) {
            return call("POST", Wire.GLOBAL_BASE + path, account, platform = "web")
        }
        val web = call("POST", "https://www.workbuddy.cn" + path, account, platform = "web")
        if (web.status in 200..299) return web
        // 兜底：少数任务挂在 chat 域上，裸路径（不带 /v2）仍然有效。
        return call("POST", chatBase(account.region) + path, account)
    }

    private fun chatEvent(account: Account): JSONObject {
        val now = System.currentTimeMillis()
        val conversation = "wb-" + java.util.UUID.randomUUID().toString().take(8)
        return JSONObject().apply {
            put("eventCode", "chat_request_send")
            put("timestamp", now)
            put("reportDelay", 0)
            put("mode", "craft")
            put("conversationId", conversation)
            put("requestId", conversation)
            put("inputLength", 12)
            put("requestModelId", "deepseek-v4.1-flash")
            put("requestModelName", "DeepSeek V4.1 Flash")
            put("isPlan", false)
            put("isAutoExecuteTerminal", false)
            put("isAutoModify", false)
            put("codebaseEnable", false)
            put("maxToken", 0)
            put("maxSteps", 0)
            put("temperature", 0)
            put("maxRetries", 0)
            put("mentionContexts", JSONArray())
            put("knowledgeId", JSONArray())
            put("knowledgeName", JSONArray())
            put("codebaseId", "")
            put("mentionContextCount", 0)
            put("command", "")
            put("expertId", "")
            put("recommendId", "")
            put("skillId", "")
            put("skillCount", 0)
            put("totalCount", 0)
            put("fileUri", "")
            put("presentAt", now)
            put("traceId", "")
            put("rootRequestId", conversation)
            put("parentConversationId", conversation)
            put("agentName", "default")
            put("agentType", "conversation")
            // 少了这个字段，服务端 200 但静默丢弃——任务永远点不亮。
            put("userId", account.uid)
        }
    }

    private fun errorText(resp: Resp): String {
        val body = resp.body ?: return if (resp.status == 0) I18n.t("连接失败") else "HTTP ${resp.status}"
        val display = body.optJSONObject("displayMsg")?.let {
            it.optString("zh").ifBlank { it.optString("en") }
        }.orEmpty()
        if (display.isNotBlank()) return display
        val msg = body.optString("msg").ifBlank { body.optString("message") }
        val code = if (body.has("code")) body.optInt("code", 0) else 0
        return when {
            msg.isNotBlank() -> msg
            code != 0 -> "code=$code"
            else -> "HTTP ${resp.status}"
        }
    }

    private fun sleep(ms: Long) {
        runCatching { Thread.sleep(ms) }
    }
}
