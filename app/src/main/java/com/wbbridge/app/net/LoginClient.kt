package com.wbbridge.app.net

import com.wbbridge.app.account.Account
import com.wbbridge.app.account.Region
import kotlinx.coroutines.CancellationException
import com.wbbridge.app.ui.I18n
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 浏览器授权登录。
 *
 * 走的是官方 CLI 的 OAuth 流程：先要一个 state 和 authUrl，用户去浏览器完成登录，
 * 然后拿 state 轮询 token。拿到的是 API token，不是浏览器 cookie。
 */
object LoginClient {

    data class Session(val region: Region, val state: String, val url: String)

    data class Credential(
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Long,
        val uid: String,
        val nickname: String,
        val domain: String,
    )

    sealed interface Poll {
        data object Pending : Poll
        data class Done(val credential: Credential) : Poll
        data class Failed(val message: String) : Poll
    }

    private const val CN_BASE = "https://copilot.tencent.com"
    private const val GLOBAL_BASE = "https://www.workbuddy.ai"
    private const val CN_ORIGIN = "https://www.codebuddy.cn"

    private fun base(region: Region) = if (region == Region.GLOBAL) GLOBAL_BASE else CN_BASE
    private fun origin(region: Region) = if (region == Region.GLOBAL) GLOBAL_BASE else CN_ORIGIN
    private fun userAgent(region: Region) = if (region == Region.GLOBAL) "WorkBuddy/5.5.2" else "WorkBuddy/5.5.6"

    fun start(region: Region): Session {
        val url = "${base(region)}/v2/plugin/auth/state?platform=CLI"
        val body = request(
            url = url,
            method = "POST",
            region = region,
            headers = mapOf("Content-Type" to "application/json"),
            body = "{}",
        )
        val data = JSONObject(body).optJSONObject("data")
            ?: throw IllegalStateException(I18n.t("授权接口返回异常"))
        val state = data.optString("state")
        val authUrl = data.optString("authUrl")
        if (state.isBlank() || authUrl.isBlank()) throw IllegalStateException(I18n.t("缺少 state / authUrl"))
        return Session(region, state, authUrl)
    }

    fun poll(session: Session): Poll {
        val url = "${base(session.region)}/v2/plugin/auth/token?state=" +
            URLEncoder.encode(session.state, "UTF-8")
        val body = try {
            request(url, "GET", session.region, emptyMap(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 网络抖动不算失败，超时由调用方兜底。
            return Poll.Pending
        }

        val root = runCatching { JSONObject(body) }.getOrNull() ?: return Poll.Pending
        val code = root.optInt("code", -1)
        if (code == 11217) return Poll.Pending
        if (code != 0) return Poll.Failed(root.optString("msg").ifBlank { "code=$code" })

        val data = root.optJSONObject("data") ?: return Poll.Pending
        val token = data.optString("accessToken")
        if (token.isBlank()) return Poll.Pending
        val domain = data.optString("domain").ifBlank { defaultDomain(session.region) }
        return Poll.Done(
            Credential(
                accessToken = token,
                refreshToken = data.optString("refreshToken"),
                expiresAt = data.optLong("expiresAt", Account.expiryFromToken(token)),
                uid = Account.uidFromToken(token),
                nickname = nickname(session, token),
                domain = domain,
            ),
        )
    }

    private fun nickname(session: Session, token: String): String {
        return try {
            val url = "${base(session.region)}/v2/plugin/login/account?state=" +
                URLEncoder.encode(session.state, "UTF-8")
            val body = request(
                url = url,
                method = "GET",
                region = session.region,
                headers = mapOf("Authorization" to "Bearer $token"),
                body = null,
            )
            JSONObject(body).optJSONObject("data")?.optString("nickname").orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
    }

    private fun defaultDomain(region: Region) =
        if (region == Region.GLOBAL) "www.workbuddy.ai" else CN_BASE

    private fun request(
        url: String,
        method: String,
        region: Region,
        headers: Map<String, String>,
        body: String?,
    ): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = method
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("User-Agent", userAgent(region))
            setRequestProperty("Origin", origin(region))
            setRequestProperty("Referer", "${origin(region)}/")
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        return try {
            if (body != null) {
                connection.doOutput = true
                OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
            }
            val stream = if (connection.responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            } ?: return ""
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
