package com.wbbridge.app.net

import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import com.wbbridge.app.ui.I18n
import java.net.URL

/**
 * 拉取并缓存上游的模型目录。
 *
 * 上游 `/v3/config` 同时返回 models 和 agents；真正能用的是 `cli` agent
 * 声明的那份清单与可服务行的交集，直接罗列 models 会混进客户端用不了的 id。
 *
 * 缓存按账号而不是按分区：同是国内版，不同账号的可用模型也可能不同。
 */
object ModelCatalog {

    private const val TTL_MS = 10 * 60_000L

    private var cached: List<String> = emptyList()
    private var cachedAt = 0L
    private var cachedKey: String? = null

    @Synchronized
    fun list(account: Account): List<String> {
        val now = System.currentTimeMillis()
        // 套餐决定能看到哪些模型，所以缓存键要带上 plan。
        val key = account.id + "|" + account.plan
        if (cached.isNotEmpty() && cachedKey == key && now - cachedAt < TTL_MS) {
            return cached
        }
        return try {
            val fetched = fetch(account)
            cached = fetched
            cachedAt = now
            cachedKey = key
            fetched
        } catch (e: Exception) {
            // 上游抖一下不该让客户端看不到模型：同一账号有旧缓存就先给旧的。
            if (cached.isNotEmpty() && cachedKey == key) cached else throw e
        }
    }

    private fun fetch(account: Account): List<String> {
        val region = account.region
        val connection = (URL("${Wire.chatBase(region)}/v3/config").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer ${account.accessToken}")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Origin", Wire.origin(region))
            setRequestProperty("Referer", Wire.origin(region) + "/")
            if (region == Region.GLOBAL) {
                setRequestProperty("User-Agent", Wire.GLOBAL_APP_UA)
                setRequestProperty("X-Requested-With", "XMLHttpRequest")
                setRequestProperty("X-Product", "SaaS")
            } else {
                setRequestProperty("User-Agent", Wire.CLI_UA)
            }
        }

        var status = 0
        var text = ""
        try {
            status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }

        if (status == 401 || text.contains("12153") || text.contains("Offline user session")) {
            throw IllegalStateException(I18n.t("账号登录已失效，请重新授权"))
        }
        if (status !in 200..299) {
            throw IllegalStateException("HTTP $status ${text.take(120)}".trim())
        }
        return parse(text, account.isPro)
    }

    fun parse(text: String, isPro: Boolean = true): List<String> {
        val root = JSONObject(text)
        if (root.has("code") && root.optInt("code") != 0) {
            throw IllegalStateException(root.optString("msg").ifBlank { "上游 code=${root.optInt("code")}" })
        }
        val data = root.optJSONObject("data") ?: root
        val rows = data.optJSONArray("models") ?: JSONArray()
        val agents = data.optJSONArray("agents") ?: JSONArray()

        var cli: List<String>? = null
        for (i in 0 until agents.length()) {
            val agent = agents.optJSONObject(i) ?: continue
            if (agent.optString("name") != "cli") continue
            val list = agent.optJSONArray("models") ?: continue
            cli = (0 until list.length()).map { list.optString(it) }.filter { it.isNotEmpty() }
            break
        }
        if (cli.isNullOrEmpty()) throw IllegalStateException(I18n.t("目录里没有 cli 模型列表"))

        val usable = HashSet<String>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("id")
            if (id.isEmpty() || row.optBoolean("disabled")) continue
            if (row.optInt("maxInputTokens", 0) <= 0 || row.optInt("maxOutputTokens", 0) <= 0) continue
            usable.add(id)
        }
        // 付费墙里的模型，免费号调了也是 402，干脆不列给客户端。
        val paywalled = HashSet<String>()
        if (!isPro) {
            val tiers = data.optJSONArray("modelTiers") ?: JSONArray()
            for (i in 0 until tiers.length()) {
                val tier = tiers.optJSONObject(i) ?: continue
                if (!tier.optBoolean("enabled", true)) continue
                if (tier.optString("accessMode") != "paywall") continue
                val ids = tier.optJSONArray("modelIds") ?: continue
                for (j in 0 until ids.length()) paywalled.add(ids.optString(j))
            }
        }
        val result = cli.filter { it in usable && it !in paywalled }.distinct()
        if (result.isEmpty()) throw IllegalStateException(I18n.t("模型目录为空"))
        return result
    }
}
