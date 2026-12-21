package com.wbbridge.app.account

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** 两套独立的账号体系，各有各的 host 和 token。 */
enum class Region(val label: String, val slug: String) {
    CN("国内版", "cn"),
    GLOBAL("国际版", "global");

    companion object {
        fun parse(raw: String?, fallback: Region = CN): Region =
            when (raw?.trim()?.lowercase().orEmpty()) {
                "global", "intl", "international", "overseas" -> GLOBAL
                "cn", "china", "domestic", "mainland" -> CN
                else -> fallback
            }

        /** 传 URL、host 或路径都行，只看里面有没有国际版域名。 */
        fun ofDomain(domain: String?): Region {
            val value = domain?.trim()?.lowercase().orEmpty()
            return if (value.contains("workbuddy.ai")) GLOBAL else CN
        }
    }
}

/**
 * 一份账号。id 由 region + uid 决定，所以重复导入是更新而不是新增；没有 uid 时退化到
 * token 摘要，保证同一条 token 仍然落到同一个 id 上。
 *
 * since 是账号最早可见的时间（首个套餐创建时间，或导入包里带的 addedAt），用来分
 * 老号/新号；health 是最近一次上游检查的结果（ok / restricted / auth）。
 */
data class Account(
    val id: String,
    val region: Region,
    val accessToken: String,
    val refreshToken: String = "",
    val expiresAt: Long = 0L,
    val uid: String = "",
    val nickname: String = "",
    val domain: String = "",
    val enterpriseId: String? = null,
    val source: String = "import",
    val since: Long = 0L,
    val health: String = "",
    val restricted: Boolean = false,
    val lastChecked: Long = 0L,
    /** 上游账单里的主套餐名，例如 Free Plan Subscription / Pro Plan。 */
    val plan: String = "",
    /** 最近一次真实对话探测的时间；0 表示从没验过，「可用」只认这个。 */
    val probedAt: Long = 0L,
    /** 账单里的本期积分；creditKnown=false 表示还没拉到过，界面显示「—」。 */
    val creditKnown: Boolean = false,
    val creditRemain: Double = 0.0,
    val creditTotal: Double = 0.0,
    /** Bonus Pack 之类赠送额度的剩余，单独算，不混进套餐。 */
    val creditBonus: Double = 0.0,
    /** 本期额度重置时间；0 表示未知。 */
    val creditResetAt: Long = 0L,
    val creditAt: Long = 0L,
) {
    val label: String
        get() = nickname.ifBlank { uid.take(8) }.ifBlank { id.take(12) }

    /** 上游有的字段是秒、有的是毫秒，这里统一成毫秒。 */
    val expiresAtMillis: Long
        get() = when {
            expiresAt <= 0L -> 0L
            expiresAt > 100_000_000_000L -> expiresAt
            else -> expiresAt * 1000L
        }

    val expired: Boolean
        get() = expiresAtMillis > 0L && expiresAtMillis <= System.currentTimeMillis()

    /** 账号年龄（天）；未知返回 -1。 */
    val ageDays: Long
        get() = if (since <= 0L) -1L else (System.currentTimeMillis() - since) / 86_400_000L

    val isOld: Boolean get() = ageDays >= 30L

    /** 付费套餐才解锁 Pro 模型；判断不了就当免费版（少列模型，不会多列）。 */
    val isPro: Boolean
        get() {
            val value = plan.lowercase()
            if (value.isBlank()) return false
            return listOf("pro", "plus", "team", "enterprise", "business", "ultra").any { value.contains(it) }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("region", region.slug)
        put("accessToken", accessToken)
        put("refreshToken", refreshToken)
        put("expiresAt", expiresAt)
        put("uid", uid)
        put("nickname", nickname)
        put("domain", domain)
        put("enterpriseId", enterpriseId.orEmpty())
        put("source", source)
        put("since", since)
        put("health", health)
        put("restricted", restricted)
        put("lastChecked", lastChecked)
        put("plan", plan)
        put("probedAt", probedAt)
        put("creditKnown", creditKnown)
        put("creditRemain", creditRemain)
        put("creditTotal", creditTotal)
        put("creditBonus", creditBonus)
        put("creditResetAt", creditResetAt)
        put("creditAt", creditAt)
    }

    companion object {
        /** 可能装 token 的键；大小写、下划线、连字符写法都认。 */
        private val TOKEN_KEYS = arrayOf(
            "accessToken", "access_token", "access-token",
            "token", "authorization", "auth", "credential",
        )

        private val DOMAIN_KEYS = arrayOf(
            "domain", "host", "baseUrl", "base_url", "apiBase", "api_base", "endpoint",
        )

        private val UID_KEYS = arrayOf(
            "uid", "userId", "user_id", "sub", "accountId", "account_id",
            "uin", "openId", "open_id",
        )

        /** 可能表示“账号最早时间”的键。 */
        private val TIME_KEYS = setOf(
            "addedAt", "create_time", "createTime", "CreateTime",
            "createdAt", "created_at", "registerTime", "registrationTime",
        )

        private const val MIN_TIME = 1_577_836_800_000L // 2020-01-01

        /**
         * 从任意形状的对象里抠一个账号出来。字段名不区分大小写，token 允许带
         * `Bearer ` 前缀；uid / 过期时间缺了就翻 JWT payload。
         */
        fun fromJson(obj: JSONObject, hint: Region? = null, keyHint: String? = null): Account? {
            val token = obj.firstString(*TOKEN_KEYS).stripBearer()
            // 泛解析会碰到很多普通字段，太短的值不当成 token，避免把计数、名字之类收进来。
            if (token.length < 20) return null

            val domain = hostOf(obj.firstString(*DOMAIN_KEYS))
            val region = when {
                obj.has("region") -> Region.parse(obj.optString("region"), hint ?: Region.ofDomain(domain))
                domain.isNotBlank() -> Region.ofDomain(domain)
                else -> hint ?: Region.CN
            }

            val claims = Jwt.claims(token)
            val uid = obj.firstString(*UID_KEYS)
                .ifBlank { claims?.optString("sub").orEmpty() }
                .ifBlank { keyHint.orEmpty() }
            val expiresAt = obj.firstLong(
                "expiresAt", "expires_at", "expireAt", "expire_at",
                "expiry", "expireTime", "expire_time", "expires",
            ).takeIf { it > 0L } ?: (claims?.optLong("exp", 0L) ?: 0L)
            val nickname = obj.firstString(
                "nickname", "nickName", "name", "displayName", "display_name",
                "userName", "user_name", "email",
            )
            val enterprise = obj.firstString("enterpriseId", "enterprise_id", "entId", "tenantId", "tenant_id")
            val id = obj.firstString("id", "accountId", "account_id").ifBlank {
                if (uid.isNotBlank()) "${region.name}:${uid.take(8)}" else "${region.name}:${token.hashCode()}"
            }

            val health = obj.optString("health").trim()
            val storedSince = obj.optLong("since", 0L)
            val since = if (storedSince > 0L) storedSince else earliestTime(obj)
            val parsedRestricted = obj.optBoolean("restricted", false) ||
                obj.optBoolean("accountBanned", false) ||
                restrictedUntil(obj) > System.currentTimeMillis()
            val restricted = when (health) {
                "ok" -> false
                "restricted" -> true
                else -> parsedRestricted
            }

            return Account(
                id = id,
                region = region,
                accessToken = token,
                refreshToken = obj.firstString("refreshToken", "refresh_token").stripBearer(),
                expiresAt = expiresAt,
                uid = uid,
                nickname = nickname,
                domain = domain,
                enterpriseId = enterprise.ifBlank { null },
                source = obj.optString("source").ifBlank { "import" },
                since = since,
                health = health,
                restricted = restricted,
                lastChecked = obj.optLong("lastChecked", 0L),
                plan = obj.optString("plan"),
                probedAt = obj.optLong("probedAt", 0L),
                creditKnown = obj.optBoolean("creditKnown", false),
                creditRemain = obj.optDouble("creditRemain", 0.0),
                creditTotal = obj.optDouble("creditTotal", 0.0),
                creditBonus = obj.optDouble("creditBonus", 0.0),
                creditResetAt = obj.optLong("creditResetAt", 0L),
                creditAt = obj.optLong("creditAt", 0L),
            )
        }

        /** 授权登录拿到的 token 是 JWT，uid 和过期时间直接从 payload 里读。 */
        fun uidFromToken(token: String): String = Jwt.claims(token)?.optString("sub").orEmpty()

        fun expiryFromToken(token: String): Long = Jwt.claims(token)?.optLong("exp", 0L) ?: 0L

        private fun restrictedUntil(obj: JSONObject): Long {
            val raw = obj.optLong("restrictedUntil", 0L)
            if (raw <= 0L) return 0L
            return if (raw > 1_000_000_000_000L) raw else raw * 1000L
        }

        /**
         * 递归找账号对象里最早的时间：套餐的 create_time / CreateTime，或 addedAt。
         * 这些值就是上游能拿到的“账号起点”，比导入时间更接近注册时间。
         */
        private fun earliestTime(root: JSONObject): Long {
            var best = Long.MAX_VALUE
            val limit = System.currentTimeMillis() + 86_400_000L

            fun visit(value: Any?) {
                when (value) {
                    is JSONObject -> {
                        val keys = value.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val child = value.opt(key)
                            if (key in TIME_KEYS) {
                                parseTime(child)?.let { if (it in MIN_TIME..limit) best = minOf(best, it) }
                            }
                            visit(child)
                        }
                    }
                    is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i))
                }
            }

            visit(root)
            return if (best == Long.MAX_VALUE) 0L else best
        }

        private fun parseTime(value: Any?): Long? = when (value) {
            is Number -> normalizeEpoch(value.toLong())
            is String -> {
                val text = value.trim()
                if (text.isEmpty()) null
                else normalizeEpoch(text.toLongOrNull() ?: -1L) ?: parseTimeText(text)
            }
            else -> null
        }

        private fun normalizeEpoch(raw: Long): Long? = when {
            raw > 1_000_000_000_000L -> raw
            raw > 1_000_000_000L -> raw * 1000L
            else -> null
        }

        private fun parseTimeText(text: String): Long? = runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(text)?.time
        }.getOrNull()

        private fun hostOf(raw: String): String {
            var value = raw.trim()
            if (value.isEmpty()) return ""
            val scheme = value.indexOf("://")
            if (scheme >= 0) value = value.substring(scheme + 3)
            return value.substringBefore('/').substringBefore('?').substringBefore('#').trim()
        }

        /** 先按给定名字取，取不到再忽略大小写扫一遍。 */
        private fun JSONObject.firstString(vararg keys: String): String {
            for (key in keys) {
                val value = optString(key).trim()
                if (value.isNotEmpty()) return value
            }
            val wanted = keys.mapTo(HashSet()) { it.lowercase() }
            val names = keys()
            while (names.hasNext()) {
                val name = names.next()
                if (name.trim().lowercase() !in wanted) continue
                val value = optString(name).trim()
                if (value.isNotEmpty()) return value
            }
            return ""
        }

        private fun JSONObject.firstLong(vararg keys: String): Long {
            for (key in keys) {
                val value = optLong(key, 0L)
                if (value > 0L) return value
            }
            return 0L
        }
    }
}

/** `Authorization: Bearer xxx` 里的值只留 token 本身。 */
internal fun String.stripBearer(): String {
    val value = trim()
    return if (value.startsWith("Bearer ", ignoreCase = true)) value.substring(7).trim() else value
}

/** 从 JWT 里补 uid / 过期时间；解不开就当没有。 */
private object Jwt {
    fun claims(token: String): JSONObject? {
        val parts = token.split('.')
        if (parts.size < 2) return null
        return runCatching {
            val payload = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            JSONObject(String(payload, Charsets.UTF_8))
        }.getOrNull()
    }
}
