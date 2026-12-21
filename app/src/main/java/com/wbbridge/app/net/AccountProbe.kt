package com.wbbridge.app.net

import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import org.json.JSONArray
import org.json.JSONObject

/**
 * 用一次最小的真实对话验证账号到底能不能用。
 *
 * 账单接口只能证明 token 没过期：账号被上游限制之后，账单照样返回 200，
 * 只有对话接口会 403。所以「可用」必须真打一次对话才算数。
 * `max_tokens = 1`，尽量少花额度。
 */
object AccountProbe {

    data class Result(val health: String, val message: String = "")

    fun probe(account: Account): Result {
        val model = runCatching { ModelCatalog.list(account) }
            .getOrNull()
            ?.let { list -> list.firstOrNull { it.contains("free", true) } ?: list.firstOrNull() }
            .orEmpty()
            .ifBlank { defaultModel(account.region) }

        val body = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("max_tokens", 1)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", "ping")
            }))
        }

        return when (val result = ChatClient.open(account, body)) {
            is ChatClient.Result.Ok -> {
                runCatching { result.stream.close() }
                runCatching { result.connection.disconnect() }
                Result("ok")
            }
            is ChatClient.Result.Failed ->
                Result(healthOf(result.status, result.message), result.message.take(120))
        }
    }

    /** 403 有好几种原因，只有明说限制 / 异常才算封号，别把普通错误也标成受限。 */
    fun healthOf(status: Int, message: String): String {
        val text = message.lowercase()
        return when {
            status == 401 || text.contains("12153") || text.contains("offline user session") -> "auth"
            status == 403 && listOf("限制", "异常", "封禁", "restricted", "banned", "suspend").any { text.contains(it) } ->
                "restricted"
            status == 402 -> "credit"
            status == 429 -> "busy"
            status == 0 -> "unreachable"
            else -> "error"
        }
    }

    private fun defaultModel(region: Region): String =
        if (region == Region.GLOBAL) "deepseek-v4.1-flash" else "hy4flash-free"
}
