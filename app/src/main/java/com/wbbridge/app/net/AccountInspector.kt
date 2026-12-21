package com.wbbridge.app.net

import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import com.wbbridge.app.ui.I18n
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

/**
 * 用账单接口补账号信息。
 *
 * 官方客户端 5.8.3 起积分改查三个新接口（路径不带 /v2，字段都是 *Precise 字符串）：
 *   POST {base}/billing/meter/get-user-resource-summary        {}                  各档汇总
 *   POST {base}/billing/meter/get-user-resource-paid-packages 付费包列表
 *   POST {base}/billing/meter/get-user-resource-free-packages 免费包列表（带当天切片时段）
 * 其中 {base}：国内版 https://www.workbuddy.cn ，国际版 https://www.workbuddy.ai 。
 * 旧接口 `/v2/billing/meter/get-user-resource` 已不在官方客户端里，仅作最后兜底。
 *
 * 余额以汇总为准；汇总没查到时用逐包合计（同时有几个订阅档只算排最前的一个）。
 * 对话响应里的 `usage.credit` 只代表**这一次**扣了多少，拿它当余额会一直是 0。
 */
object AccountInspector {

    data class Info(
        val since: Long,
        val health: String,
        val message: String = "",
        val plan: String = "",
        val creditKnown: Boolean = false,
        val creditRemain: Double = 0.0,
        val creditTotal: Double = 0.0,
        val creditBonus: Double = 0.0,
        val creditResetAt: Long = 0L,
    )

    private data class Pack(
        val resourceId: String,
        val name: String,
        val code: String,
        val capacityType: Int,
        val total: Double,
        val remain: Double,
        val cycleEndAt: Long,
        val deductionEndAt: Long,
        val expiredAt: Long,
        val createAt: Long,
        val status: Int,
    )

    private data class Summary(
        val total: Double,
        val remain: Double,
        val subscription: String,
        val paidUser: Boolean,
        val codes: List<String>,
    )

    private data class HttpResult(val status: Int, val text: String)

    private data class Fetched(
        val packs: List<Pack>?,
        val auth: Boolean = false,
        val restricted: Boolean = false,
        val error: String = "",
    )

    private val FREE_CODES = listOf(
        "TCACA_code_001_PqouKr6QWV", // free
        "TCACA_code_008_cfWoLwvjU4", // freeMon
        "TCACA_code_035_ArVxJcGDsm", // freeMonIntl
        "TCACA_code_006_DbXS0lrypC", // gift
        "TCACA_code_039_KRcQj7wUat", // proTrialMon
        "TCACA_code_040_mi9rCYg46x", // proTrialYear
        "TCACA_code_007_nzdH5h4Nl0", // activity
        "TCACA_code_028_NtpWi0jzXs", // bonus28
        "TCACA_code_037_WxOD3MpI2o", // bonusIntl
        "TCACA_code_029_6wCGEWquYy", // bonus29
        "TCACA_code_030_BjSt89qTvr", // bonus30
        "TCACA_code_053_E7ena9i4Ov", // checkinBonusIntl
    )

    private val PAID_CODES = listOf(
        "TCACA_code_002_AkiJS3ZHF5", // proMon
        "TCACA_code_005_maRGyrHhw1", // proMonPlus
        "TCACA_code_003_FAnt7lcmRT", // proYear
        "TCACA_code_023_4xbGhMrE6q", // youth
        "TCACA_code_026_BaESVICNoi", // advanced
        "TCACA_code_027_0FCGVA6vSa", // flagship
        "TCACA_code_043_6oIkxT7Z0S", // buddyOneVip
        "TCACA_code_009_0XmEQc2xOf", // extra
        "TCACA_code_038_OhvqZtiPKr", // extra38
        "TCACA_code_036_lupO5WgNdG", // extraIntl
    )

    /** 订阅档的先后（官方 planBaseRank）；不在表里的按非订阅包算。 */
    private val PLAN_RANK = mapOf(
        "TCACA_code_043_6oIkxT7Z0S" to 6,
        "TCACA_code_027_0FCGVA6vSa" to 5,
        "TCACA_code_026_BaESVICNoi" to 4,
        "TCACA_code_002_AkiJS3ZHF5" to 3,
        "TCACA_code_005_maRGyrHhw1" to 3,
        "TCACA_code_003_FAnt7lcmRT" to 3,
        "TCACA_code_023_4xbGhMrE6q" to 2,
        "TCACA_code_039_KRcQj7wUat" to 1,
        "TCACA_code_040_mi9rCYg46x" to 1,
        "TCACA_code_035_ArVxJcGDsm" to 0,
        "TCACA_code_008_cfWoLwvjU4" to 0,
    )

    /** 一次性发放、不按周期刷新的包（官方 getPersonalUsage 里不显示刷新时间的那组）。 */
    private val ONE_OFF_CODES = setOf(
        "TCACA_code_007_nzdH5h4Nl0", "TCACA_code_009_0XmEQc2xOf", "TCACA_code_038_OhvqZtiPKr",
        "TCACA_code_029_6wCGEWquYy", "TCACA_code_030_BjSt89qTvr", "TCACA_code_036_lupO5WgNdG",
        "TCACA_code_053_E7ena9i4Ov",
    )

    /** 国际版另算一次性的包。 */
    private val GLOBAL_ONE_OFF_CODES = setOf(
        "TCACA_code_008_cfWoLwvjU4", "TCACA_code_006_DbXS0lrypC",
    )

    private fun isPlanBase(code: String) = PLAN_RANK.containsKey(code)

    private fun isOneOff(code: String, region: Region) =
        ONE_OFF_CODES.contains(code) || (region == Region.GLOBAL && GLOBAL_ONE_OFF_CODES.contains(code))

    fun inspect(account: Account): Info {
        val region = account.region
        val base = if (region == Region.GLOBAL) Wire.GLOBAL_BASE else "https://www.workbuddy.cn"
        val dayFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }
        val today = dayFormatter.format(Date())

        // 1) 各档汇总
        val summaryRes = post(account, "$base/billing/meter/get-user-resource-summary", "{}")
        if (authDead(summaryRes)) return Info(0, "auth", I18n.t("登录失效"))
        if (limited(summaryRes)) return Info(0, "restricted", I18n.t("受限"))
        val summary = envelope(summaryRes)
            ?.takeIf { it.has("Packages") || it.has("SubscriptionPackageCode") || it.has("IsPaidUser") }
            ?.let { data -> runCatching { parseSummary(data) }.getOrNull() }

        // 2) 免费包列表（带当天的按天切片时段）
        val freeExtra = JSONObject().apply {
            put("SlicePeriodStartTime", "$today 00:00:00")
            put("SlicePeriodEndTime", "$today 23:59:59")
        }
        val free = fetchPacks(
            account,
            "$base/billing/meter/get-user-resource-free-packages",
            FREE_CODES,
            freeExtra,
        )
        if (free.auth) return Info(0, "auth", I18n.t("登录失效"))
        if (free.restricted) return Info(0, "restricted", I18n.t("受限"))

        // 3) 付费包列表。国内版纯免费号官方不查付费包；查不到也不影响余额（汇总为准）。
        val freeOnly = summary != null && !summary.paidUser &&
            (summary.subscription.isEmpty() || FREE_CODES.contains(summary.subscription)) &&
            summary.codes.isNotEmpty() && summary.codes.all { FREE_CODES.contains(it) }
        val paid = if (freeOnly) {
            Fetched(emptyList())
        } else {
            fetchPacks(
                account,
                "$base/billing/meter/get-user-resource-paid-packages",
                PAID_CODES,
                JSONObject().put("NeedRenewInfo", true),
            )
        }
        if (paid.auth) return Info(0, "auth", I18n.t("登录失效"))
        if (paid.restricted) return Info(0, "restricted", I18n.t("受限"))

        val packs = ArrayList<Pack>()
        val seen = HashSet<String>()
        for (p in free.packs.orEmpty() + paid.packs.orEmpty()) {
            val key = p.resourceId.ifEmpty { "${p.code}|${p.createAt}|${p.cycleEndAt}" }
            if (seen.add(key)) packs.add(p)
        }

        // 4) 汇总和两个列表全部失败：退回旧接口，尽量保持旧版行为
        if (summary == null && free.packs == null && paid.packs == null) {
            val legacy = legacyInspect(account)
            if (legacy != null) return legacy
            val message = free.error.ifBlank { "HTTP ${summaryRes.status}" }
            return Info(0, "", message)
        }

        val active = packs.filter { it.status == 0 || it.status == 3 }

        // 最早创建时间 = 账号起点
        var earliest = Long.MAX_VALUE
        for (p in active) {
            val create = msOf(p.createAt)
            if (create in MIN_TIME..(System.currentTimeMillis() + 86_400_000L)) {
                earliest = min(earliest, create)
            }
        }

        // 主套餐：多个订阅档时只认排最前的（同分先用完没？官方：未用完的优先，再比额度大小）
        val chosenPlan = active.filter { isPlanBase(it.code) }.maxWithOrNull(
            compareBy<Pack> { PLAN_RANK[it.code] ?: 0 }
                .thenBy { if (it.total > 0 && it.remain <= 0) 0 else 1 }
                .thenBy { it.total }
                .thenBy { -it.deductionEndAt },
        )

        // 逐包合计（汇总失败时兜底）：非订阅包照算，订阅包只算 chosenPlan
        var packTotal = 0.0
        var packRemain = 0.0
        var bonus = 0.0
        for (p in active) {
            if (isPlanBase(p.code) && chosenPlan != null && p !== chosenPlan) continue
            packTotal += p.total
            packRemain += p.remain
            if (!isPlanBase(p.code)) bonus += p.remain
        }
        val total = summary?.total ?: packTotal
        val remain = if (summary != null) min(summary.remain, summary.total) else min(packRemain, packTotal)

        val resetAt = chosenPlan?.let { resetOf(it, region) } ?: 0L
        val planName = chosenPlan?.name?.takeIf { it.isNotBlank() }
            ?: active.map { it.name }.firstOrNull { it.contains("plan", true) && it.isNotBlank() }
            ?: active.firstOrNull { it.name.isNotBlank() }?.name.orEmpty()

        return Info(
            since = if (earliest == Long.MAX_VALUE) 0L else earliest,
            health = "ok",
            plan = planName,
            creditKnown = summary != null || active.isNotEmpty(),
            creditRemain = max(0.0, remain),
            creditTotal = max(0.0, total),
            creditBonus = max(0.0, bonus),
            creditResetAt = resetAt,
        )
    }

    private fun parseSummary(data: JSONObject): Summary {
        val packages = data.optJSONArray("Packages") ?: JSONArray()
        var total = 0.0
        var remain = 0.0
        val codes = ArrayList<String>()
        for (i in 0 until packages.length()) {
            val p = packages.optJSONObject(i) ?: continue
            total += num(p, "CycleTotalCapacity")
            remain += num(p, "CycleRemainCapacity")
            val code = p.optString("PackageCode")
            if (code.isNotEmpty()) codes.add(code)
        }
        val paid = when (val v = data.opt("IsPaidUser")) {
            is Boolean -> v
            is Number -> v.toDouble() != 0.0
            is String -> v.isNotEmpty() && v != "false" && v != "0"
            else -> false
        }
        return Summary(
            total = total,
            remain = min(remain, total),
            subscription = data.optString("SubscriptionPackageCode"),
            paidUser = paid,
            codes = codes,
        )
    }

    private fun fetchPacks(
        account: Account,
        url: String,
        codes: List<String>,
        extra: JSONObject,
    ): Fetched {
        val all = ArrayList<Pack>()
        var page = 1
        while (page <= MAX_PAGES) {
            val body = JSONObject().apply {
                put("PageNumber", page)
                put("PageSize", PAGE_SIZE)
                put("PackageCodes", JSONArray(codes))
                put("Status", JSONArray().put(0).put(3))
                extra.keys().forEach { key -> put(key, extra.get(key)) }
            }
            val res = post(account, url, body.toString())
            if (authDead(res)) return Fetched(null, auth = true)
            if (limited(res)) return Fetched(null, restricted = true)
            val data = envelope(res) ?: return Fetched(if (page == 1) null else all, error = "HTTP ${res.status}")
            val rows = data.optJSONArray("Accounts") ?: break
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                runCatching { all.add(parsePack(row)) }
            }
            val totalCount = data.optInt("TotalCount", 0)
            if (rows.length() < PAGE_SIZE || (totalCount > 0 && all.size >= totalCount)) break
            page++
        }
        return Fetched(all)
    }

    private fun parsePack(row: JSONObject): Pack {
        val capacityType = row.optInt("CapacityType", 0)
        val slices = row.optJSONArray("SlicePeriodUsageDetails")
        val firstSlice = if (slices != null && slices.length() > 0) slices.optJSONObject(0) else null
        val total: Double
        val remain: Double
        if (capacityType == 4 && firstSlice != null) {
            total = num(firstSlice, "SlicePeriodCapacitySizePrecise")
            remain = num(firstSlice, "SlicePeriodCapacityRemainPrecise")
        } else {
            total = num(row, "CycleCapacitySizePrecise")
            remain = num(row, "CycleCapacityRemainPrecise")
        }
        return Pack(
            resourceId = row.optString("ResourceId"),
            name = row.optString("PackageName").trim(),
            code = row.optString("PackageCode").trim(),
            capacityType = capacityType,
            total = total,
            remain = min(remain, total),
            cycleEndAt = parseTime(row.optString("CycleEndTime")),
            deductionEndAt = msOf(row.optLong("DeductionEndTime", 0L)),
            expiredAt = parseTime(row.optString("ExpiredTime")),
            createAt = msOf(row.optLong("CreateTime", 0L)),
            status = row.optInt("Status", 0),
        )
    }

    /** 包里剩下的积分什么时候作废：一次性包看 DeductionEndTime，其余看 CycleEndTime（官方口径）。 */
    private fun resetOf(p: Pack, region: Region): Long {
        if (p.code == "TCACA_code_001_PqouKr6QWV") return p.cycleEndAt
        if (!isOneOff(p.code, region) && p.cycleEndAt > 0L) return p.cycleEndAt
        return when {
            p.deductionEndAt > 0L -> p.deductionEndAt
            p.expiredAt > 0L -> p.expiredAt
            else -> p.cycleEndAt
        }
    }

    /** 旧接口 `/v2/billing/meter/get-user-resource`，只在新接口全挂时兜底。 */
    private fun legacyInspect(account: Account): Info? {
        val region = account.region
        val base = if (region == Region.GLOBAL) Wire.GLOBAL_BASE else "https://www.codebuddy.cn"
        val body = JSONObject().apply {
            put("PageNumber", 1)
            put("PageSize", 100)
            put("ProductCode", "p_tcaca")
            put("Status", JSONArray().put(0).put(3))
            put("PackageEndTimeRangeBegin", utcFormat(Date()))
            put("PackageEndTimeRangeEnd", utcFormat(Date(System.currentTimeMillis() + 101L * 365 * 24 * 3600 * 1000)))
        }
        val res = post(account, "$base/v2/billing/meter/get-user-resource", body.toString())
        if (authDead(res)) return Info(0, "auth", I18n.t("登录失效"))
        if (limited(res)) return Info(0, "restricted", I18n.t("受限"))
        if (res.status !in 200..299) return null
        val root = runCatching { JSONObject(res.text) }.getOrNull() ?: return null
        if (root.optInt("code", 0) != 0) return null
        val data = root.optJSONObject("data")?.optJSONObject("Response")?.optJSONObject("Data") ?: return null
        val accounts = data.optJSONArray("Accounts") ?: return null
        var earliest = Long.MAX_VALUE
        var plan = ""
        var mainRemain = 0.0
        var mainTotal = 0.0
        var mainReset = 0L
        var mainFound = false
        var bonus = 0.0
        for (i in 0 until accounts.length()) {
            val row = accounts.optJSONObject(i) ?: continue
            val create = row.optLong("CreateTime", 0L)
            if (create in MIN_TIME..(System.currentTimeMillis() + 86_400_000L)) {
                earliest = min(earliest, create)
            }
            val name = row.optString("PackageName").trim()
            if (name.isNotEmpty()) {
                if (plan.isEmpty()) plan = name
                else if (!plan.contains("plan", true) && name.contains("plan", true)) plan = name
            }
            val remain = row.optString("CycleCapacityRemainPrecise").toDoubleOrNull()
                ?: row.optDouble("CycleCapacityRemainPrecise", 0.0)
            val total = row.optString("CycleCapacitySizePrecise").toDoubleOrNull()
                ?: row.optDouble("CycleCapacitySizePrecise", 0.0)
            val active = row.optInt("Status", 0) == 0
            if (name.contains("plan", true)) {
                if (!mainFound || (active && mainRemain <= 0.0)) {
                    mainFound = true
                    mainRemain = remain
                    mainTotal = total
                    mainReset = parseTime(row.optString("CycleEndTime"))
                }
            } else if (active) {
                bonus += remain
            }
        }
        return Info(
            since = if (earliest == Long.MAX_VALUE) 0L else earliest,
            health = "ok",
            plan = plan,
            creditKnown = mainFound,
            creditRemain = mainRemain,
            creditTotal = mainTotal,
            creditBonus = bonus,
            creditResetAt = mainReset,
        )
    }

    private fun post(account: Account, url: String, body: String): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 12_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer ${account.accessToken}")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept-Language", "zh")
                setRequestProperty("User-Agent", "axios/1.16.1")
                if (account.uid.isNotEmpty()) setRequestProperty("X-User-Id", account.uid)
                account.enterpriseId?.takeIf { it.isNotEmpty() }?.let {
                    setRequestProperty("X-Enterprise-Id", it)
                    setRequestProperty("X-Tenant-Id", it)
                }
                if (account.domain.isNotEmpty()) setRequestProperty("X-Domain", account.domain)
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            val text = try {
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } finally {
                connection.disconnect()
            }
            HttpResult(status, text)
        } catch (e: Exception) {
            connection?.disconnect()
            HttpResult(0, "")
        }
    }

    /** 取出信封里的 data；兼容 Response.Data 包装。 */
    private fun envelope(res: HttpResult): JSONObject? {
        if (res.status !in 200..299) return null
        val root = runCatching { JSONObject(res.text) }.getOrNull() ?: return null
        if (root.optInt("code", 0) != 0) return null
        val data = root.optJSONObject("data") ?: return null
        val inner = data.optJSONObject("Response")?.optJSONObject("Data")
        return if (inner != null && !data.has("Accounts") && !data.has("Packages")) inner else data
    }

    private fun authDead(res: HttpResult): Boolean =
        res.status == 401 || res.text.contains("12153") || res.text.contains("Offline user session")

    private fun limited(res: HttpResult): Boolean =
        res.text.contains("11140") || res.text.contains("restricted")

    private fun num(o: JSONObject, key: String): Double {
        if (!o.has(key) || o.isNull(key)) return 0.0
        val v = o.optString(key).trim().toDoubleOrNull() ?: return 0.0
        return if (v.isFinite() && v > 0.0) v else 0.0
    }

    /** 秒 / 毫秒统一成毫秒。 */
    private fun msOf(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw > 100_000_000_000L -> raw
        else -> raw * 1000L
    }

    private fun parseTime(text: String): Long {
        val value = text.trim()
        if (value.isEmpty()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy/MM/dd HH:mm:ss",
        )
        for (p in patterns) {
            val at = runCatching {
                SimpleDateFormat(p, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("Asia/Shanghai")
                }.parse(value)?.time ?: 0L
            }.getOrDefault(0L)
            if (at > 0L) return at
        }
        // 纯数字（秒或毫秒）
        val n = value.toLongOrNull() ?: return 0L
        return msOf(n)
    }

    private fun utcFormat(date: Date): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(date)

    private const val MIN_TIME = 1_577_836_800_000L // 2020-01-01
    private const val PAGE_SIZE = 200
    private const val MAX_PAGES = 10
}
