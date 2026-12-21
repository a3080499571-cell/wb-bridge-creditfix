package com.wbbridge.app.account

import com.wbbridge.app.ui.I18n
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 账号 JSON 的读取与写出。
 *
 * 不要求固定 schema：整份文档递归扫一遍，任何层级出现 token 字段就收一个账号。
 * 认得的写法包括但不限于：
 *
 *     {"accessToken":"eyJ..."}
 *     {"data":{"accounts":[{"token":"...","region":"global"}]}}
 *     {"cn":[...],"global":[...]}
 *     {"10086":{"token":"..."}}                  // 数字 key 当 uid
 *     {"headers":{"Authorization":"Bearer eyJ..."}}
 *     {"payload":"{\"accessToken\":\"...\"}"}    // 被转义过一层的 JSON
 *     ["eyJ...","eyJ..."]                        // 纯 token 数组
 *
 * 分区从 region / domain / baseUrl 或 cn / global 这类键推断，猜不出就用调用方给的。
 * 坏条目不会中断整次导入；重复项单独计数。
 */
object AccountJson {

    data class Result(val accounts: List<Account>, val skipped: Int = 0, val fatal: String? = null)

    /** 防止畸形文档无限递归；正常导出远到不了这个深度。 */
    private const val MAX_DEPTH = 24

    /** 连 JSON 都不是时（比如直接贴了一行 Authorization 头）的兜底。 */
    private val JWT_IN_TEXT = Regex("""eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{4,}\.[A-Za-z0-9_-]*""")

    fun parse(text: String, hint: Region? = null): Result {
        val cleaned = text.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) return Result(emptyList(), fatal = I18n.t("内容是空的"))

        // 一份文件里可能连着放多个 JSON（NDJSON / 拼接导出），逐个读完再一起扫。
        val roots = ArrayList<Any>()
        val tokener = JSONTokener(cleaned)
        var failure: String? = null
        while (true) {
            val value = try {
                tokener.nextValue()
            } catch (e: Exception) {
                if (roots.isEmpty()) failure = e.message ?: I18n.t("格式错误")
                break
            }
            roots.add(value)
        }

        val found = ArrayList<Account>()
        roots.forEach { scan(it, hint, null, 0, found) }

        // JSON 里没扫出东西，就退一步在原文里直接找 JWT
        if (found.isEmpty()) {
            val textHint = if (cleaned.contains("workbuddy.ai", ignoreCase = true)) Region.GLOBAL else hint
            JWT_IN_TEXT.findAll(cleaned).forEach { match ->
                tokenOf(match.value, textHint, null)?.let { found.add(it) }
            }
        }

        if (found.isEmpty()) {
            val message = if (roots.isEmpty()) {
                I18n.t("JSON 解析失败：%s", failure ?: I18n.t("格式错误"))
            } else {
                I18n.t("没有识别到账号：需要有 accessToken / token / authorization 字段，或 JWT 字符串")
            }
            return Result(emptyList(), fatal = message)
        }

        val unique = ArrayList<Account>(found.size)
        val seen = HashSet<String>()
        var skipped = 0
        for (account in found) {
            if (seen.add(account.id)) unique.add(account) else skipped++
        }
        return Result(unique, skipped)
    }

    private fun scan(value: Any?, hint: Region?, keyHint: String?, depth: Int, out: MutableList<Account>) {
        if (depth > MAX_DEPTH) return
        when (value) {
            is JSONObject -> scanObject(value, hint, keyHint, depth, out)
            is JSONArray -> for (index in 0 until value.length()) {
                scan(value.opt(index), hint, null, depth + 1, out)
            }
            is String -> scanString(value, hint, keyHint, depth, out)
        }
    }

    private fun scanObject(obj: JSONObject, hint: Region?, keyHint: String?, depth: Int, out: MutableList<Account>) {
        val account = Account.fromJson(obj, hint, keyHint)
        if (account != null) out.add(account)

        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            // 本层已经是一个账号时，同层的普通字符串只是它的字段，不再单独当 token
            if (account != null && value is String) continue
            scan(value, regionHint(key, hint), idHint(key), depth + 1, out)
        }
    }

    private fun scanString(raw: String, hint: Region?, keyHint: String?, depth: Int, out: MutableList<Account>) {
        val value = raw.trim()
        if (value.isEmpty()) return

        // 有的导出把整段 JSON 再字符串化一层，解开继续扫
        val wrapped = (value.startsWith("{") && value.endsWith("}")) ||
            (value.startsWith("[") && value.endsWith("]"))
        if (wrapped && value.length <= 200_000) {
            val nested = runCatching { JSONTokener(value).nextValue() }.getOrNull()
            if (nested != null) {
                scan(nested, hint, keyHint, depth + 1, out)
                return
            }
        }

        tokenOf(value, hint, keyHint)?.let { out.add(it) }
    }

    private fun tokenOf(raw: String, hint: Region?, keyHint: String?): Account? {
        val token = raw.stripBearer()
        if (!looksLikeJwt(token)) return null
        return Account.fromJson(JSONObject().put("accessToken", token), hint, keyHint)
    }

    /** `cn` / `global` 这类键把分区传给下层，所以 {"cn":[…]} 不用特别处理。 */
    private fun regionHint(key: String, hint: Region?): Region? =
        when (key.trim().lowercase()) {
            "cn", "china", "domestic", "mainland", "国内", "国内版" -> Region.CN
            "global", "intl", "international", "overseas", "国际", "国际版" -> Region.GLOBAL
            else -> hint
        }

    /** 形如 {"10086":{…}} / {"a@b.com":{…}} 的 map，把 key 当 uid 兜底。 */
    private fun idHint(key: String): String? {
        val value = key.trim()
        if (value.length !in 4..64) return null
        if (value.all { it.isDigit() }) return value
        if (value.count { it == '@' } == 1 && value.none { it.isWhitespace() }) return value
        return null
    }

    private fun looksLikeJwt(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 3 && parts[0].startsWith("eyJ") && value.length in 40..4096
    }

    fun export(accounts: List<Account>): String {
        val array = JSONArray()
        accounts.forEach { array.put(it.toJson()) }
        return JSONObject().apply {
            put("version", 1)
            put("exportedAt", java.time.Instant.now().toString())
            put("accounts", array)
        }.toString(2)
    }
}
