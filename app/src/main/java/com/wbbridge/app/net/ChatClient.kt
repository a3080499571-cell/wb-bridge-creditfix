package com.wbbridge.app.net

import com.wbbridge.app.account.Account
import com.wbbridge.app.ui.I18n
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 打开上游的流式对话。
 *
 * 上游只支持 `stream:true`，非流式客户端由本地端点聚合，不在这里处理。
 * 调用方拥有返回的连接，必须 disconnect。
 */
object ChatClient {

    sealed class Result {
        data class Ok(val connection: HttpURLConnection, val stream: InputStream) : Result()
        data class Failed(val status: Int, val message: String) : Result()
    }

    fun open(account: Account, body: JSONObject): Result {
        Wire.prepareChatBody(body, account.region)
        val conversationId = Wire.conversationIdFor(body)
        val bytes = body.toString().toByteArray(Charsets.UTF_8)

        val connection = try {
            (URL("${Wire.chatBase(account.region)}/v2/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                // 一次生成可能几分钟；给足够长的读超时，避免长回答被自己截断。
                readTimeout = 600_000
                doOutput = true
                setFixedLengthStreamingMode(bytes.size)
                Wire.chatHeaders(account, conversationId).forEach { (key, value) ->
                    setRequestProperty(key, value)
                }
            }
        } catch (e: Exception) {
            return Result.Failed(0, e.message ?: I18n.t("无法连接上游"))
        }

        try {
            connection.outputStream.use { it.write(bytes) }
        } catch (e: Exception) {
            connection.disconnect()
            return Result.Failed(0, e.message ?: I18n.t("发送请求失败"))
        }

        val status = try {
            connection.responseCode
        } catch (e: Exception) {
            connection.disconnect()
            return Result.Failed(0, e.message ?: I18n.t("读取响应失败"))
        }

        if (status in 200..299) {
            return Result.Ok(connection, connection.inputStream)
        }

        val text = runCatching {
            connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull().orEmpty()
        connection.disconnect()
        return Result.Failed(status, Wire.errorMessage(status, text))
    }
}
