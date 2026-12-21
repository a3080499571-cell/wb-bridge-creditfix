package com.wbbridge.app.server

import android.util.Log
import com.wbbridge.app.account.Account
import com.wbbridge.app.net.AccountProbe
import com.wbbridge.app.net.ChatClient
import com.wbbridge.app.net.ModelCatalog
import com.wbbridge.app.ui.I18n
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 只监听回环地址的 OpenAI 兼容端点。
 *
 * `/v1/models` 直接转上游目录；`/v1/chat/completions` 流式透传，
 * 客户端要 `stream:false` 时在这里把 SSE 聚合成一个完整回复。
 * 每次对话结束后通过 [onCall] 记一条调用记录。
 */
class LocalServer(
    private val port: Int,
    private val apiKey: () -> String,
    private val account: () -> Account?,
    private val onCall: (CallRecord) -> Unit = {},
    /** 上游明确说这个号登录失效 / 被限制时回调，用来更新状态并换号。 */
    private val onAccountIssue: (String) -> Unit = {},
) {

    private val running = AtomicBoolean(false)
    private val pool = Executors.newCachedThreadPool()
    private var socket: ServerSocket? = null

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        val bound = try {
            ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))
        } catch (e: Exception) {
            running.set(false)
            ServerStatus.lastError = e.message ?: I18n.t("端口 %d 被占用", port)
            return false
        }
        socket = bound
        Thread {
            while (running.get()) {
                val client = try {
                    bound.accept()
                } catch (e: SocketException) {
                    break
                } catch (e: Exception) {
                    if (running.get()) Log.w(TAG, "accept failed", e)
                    continue
                }
                pool.submit { handle(client) }
            }
        }.apply {
            isDaemon = true
            name = "wb-accept"
            start()
        }
        Log.i(TAG, "listening on 127.0.0.1:$port")
        return true
    }

    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        client.use { conn ->
            runCatching {
                conn.soTimeout = 20_000
                val input = BufferedInputStream(conn.getInputStream())
                val output = BufferedOutputStream(conn.getOutputStream())

                val requestLine = readLine(input) ?: return@use
                val headers = HashMap<String, String>()
                while (true) {
                    val line = readLine(input) ?: return@use
                    if (line.isEmpty()) break
                    val index = line.indexOf(':')
                    if (index > 0) {
                        headers[line.substring(0, index).trim().lowercase()] =
                            line.substring(index + 1).trim()
                    }
                }

                val method = requestLine.substringBefore(' ')
                val path = requestLine.split(' ').getOrNull(1)?.substringBefore('?').orEmpty()

                val presented = headers["authorization"].orEmpty().trim()
                    .let { if (it.startsWith("Bearer ", ignoreCase = true)) it.substring(7).trim() else it }
                    .ifEmpty { headers["x-api-key"].orEmpty().trim() }
                    .ifEmpty { headers["api-key"].orEmpty().trim() }
                if (presented != apiKey()) {
                    send(output, 401, errorJson("invalid api key", "unauthorized"))
                    return@use
                }

                // 绑定回环不等于只能被本机访问：网页可以把域名解析到 127.0.0.1
                // 再发请求。要求 Host 是本机名，挡掉 DNS rebinding。
                if (!hostAllowed(headers["host"])) {
                    send(output, 403, errorJson("host not allowed", "host_not_allowed"))
                    return@use
                }

                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length > MAX_BODY) {
                    send(output, 413, errorJson("request too large", "payload_too_large"))
                    return@use
                }
                if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                    send(output, 411, errorJson("chunked request body not supported", "length_required"))
                    return@use
                }
                if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
                    output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    output.flush()
                }
                val body = readBody(input, length)

                ServerStatus.bump()

                when {
                    method == "GET" && path == "/v1/models" -> models(output)
                    method == "GET" && (path == "/health" || path == "/healthz") ->
                        send(output, 200, "{\"ok\":true,\"service\":\"wb-bridge\",\"port\":$port}")
                    method == "POST" && path == "/v1/chat/completions" -> {
                        val contentType = headers["content-type"].orEmpty().trim().lowercase()
                        if (!contentType.startsWith("application/json")) {
                            send(output, 415, errorJson("Content-Type must be application/json", "unsupported_media_type"))
                        } else {
                            chat(output, body)
                        }
                    }
                    else -> send(output, 404, errorJson("not found", "not_found"))
                }
            }.onFailure { Log.e(TAG, "request failed", it) }
        }
    }

    private fun models(output: OutputStream) {
        val current = account()
        if (current == null) {
            send(output, 401, errorJson("no account selected", "no_account"))
            return
        }
        val ids = try {
            ModelCatalog.list(current)
        } catch (e: Exception) {
            send(output, 502, errorJson("model catalog unavailable: ${e.message ?: "upstream error"}", "upstream_error"))
            return
        }
        val data = ids.joinToString(",") { id ->
            "{\"id\":\"${id.replace("\"", "")}\",\"object\":\"model\",\"owned_by\":\"workbuddy\"}"
        }
        send(output, 200, "{\"object\":\"list\",\"data\":[$data]}")
    }

    private fun chat(output: OutputStream, body: ByteArray) {
        val current = account()
        if (current == null) {
            send(output, 401, errorJson("no account selected", "no_account"))
            return
        }
        val request = runCatching { JSONObject(String(body, StandardCharsets.UTF_8)) }.getOrNull()
        if (request == null) {
            send(output, 400, errorJson("invalid json", "invalid_request"))
            return
        }
        // 先记下客户端要什么：prepareChatBody 会强制 stream:true。
        val wantsStream = request.optBoolean("stream", false)
        val model = request.optString("model")
        val started = System.currentTimeMillis()

        when (val result = ChatClient.open(current, request)) {
            is ChatClient.Result.Failed -> {
                onCall(
                    CallRecord(
                        at = started,
                        model = model,
                        account = current.label,
                        prompt = 0,
                        completion = 0,
                        credits = null,
                        durationMs = System.currentTimeMillis() - started,
                        ok = false,
                        detail = result.message.take(120),
                    ),
                )
                val health = AccountProbe.healthOf(result.status, result.message)
                if (health == "auth" || health == "restricted") onAccountIssue(health)
                // 上游的状态码原样透给客户端，别一律折成 502：客户端要能看出是被限制了。
                val code = when (result.status) {
                    401 -> 401
                    402 -> 402
                    403 -> 403
                    429 -> 429
                    else -> 502
                }
                send(output, code, errorJson(result.message, "upstream_error"))
            }
            is ChatClient.Result.Ok -> {
                try {
                    val usage = if (wantsStream) relay(output, result) else aggregate(output, result, model)
                    onCall(
                        CallRecord(
                            at = started,
                            model = model,
                            account = current.label,
                            prompt = usage.prompt,
                            completion = usage.completion,
                            credits = usage.credits,
                            durationMs = System.currentTimeMillis() - started,
                            ok = true,
                        ),
                    )
                } catch (e: Exception) {
                    onCall(
                        CallRecord(
                            at = started,
                            model = model,
                            account = current.label,
                            prompt = 0,
                            completion = 0,
                            credits = null,
                            durationMs = System.currentTimeMillis() - started,
                            ok = false,
                            detail = (e.message ?: I18n.t("连接中断")).take(120),
                        ),
                    )
                    Log.e(TAG, "chat interrupted", e)
                } finally {
                    runCatching { result.connection.disconnect() }
                }
            }
        }
    }

    /** 流式：上游给什么就转什么，每个分片立即 flush；顺便扫出用量。 */
    private fun relay(output: OutputStream, result: ChatClient.Result.Ok): Usage {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Connection: close\r\n\r\n"
        output.write(head.toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        val scanner = UsageScanner()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = result.stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            output.flush()
            scanner.feed(String(buffer, 0, read, Charsets.UTF_8))
        }
        return scanner.usage()
    }

    /** 非流式：上游只会流式，所以在这里把 SSE 收成一条完整回复。 */
    private fun aggregate(output: OutputStream, result: ChatClient.Result.Ok, model: String): Usage {
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val calls = JSONArray()
        var finishReason: String? = null
        var promptTokens = 0
        var completionTokens = 0
        var credits: Double? = null

        result.stream.bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) continue
                val payload = trimmed.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                val frame = runCatching { JSONObject(payload) }.getOrNull() ?: continue

                frame.optJSONObject("usage")?.let { usage ->
                    promptTokens = usage.optInt("prompt_tokens", promptTokens)
                    completionTokens = usage.optInt("completion_tokens", completionTokens)
                    credits = usage.creditValue() ?: credits
                }
                val choice = frame.optJSONArray("choices")?.optJSONObject(0) ?: continue
                choice.optString("finish_reason").takeIf { it.isNotEmpty() }?.let { finishReason = it }
                val delta = choice.optJSONObject("delta") ?: continue
                delta.optString("content").takeIf { it.isNotEmpty() }?.let { content.append(it) }
                delta.optString("reasoning_content").takeIf { it.isNotEmpty() }?.let { reasoning.append(it) }
                delta.optJSONArray("tool_calls")?.let { mergeToolCalls(calls, it) }
            }
        }

        val message = JSONObject().apply {
            put("role", "assistant")
            put("content", content.toString())
            if (reasoning.isNotEmpty()) put("reasoning_content", reasoning.toString())
            if (calls.length() > 0) put("tool_calls", calls)
        }
        val payload = JSONObject().apply {
            put("id", "chatcmpl-" + System.currentTimeMillis())
            put("object", "chat.completion")
            put("created", System.currentTimeMillis() / 1000)
            put("model", model)
            put("choices", JSONArray().put(JSONObject().apply {
                put("index", 0)
                put("message", message)
                put("finish_reason", finishReason ?: if (calls.length() > 0) "tool_calls" else "stop")
            }))
            put("usage", JSONObject().apply {
                put("prompt_tokens", promptTokens)
                put("completion_tokens", completionTokens)
                put("total_tokens", promptTokens + completionTokens)
            })
        }
        send(output, 200, payload.toString())
        return Usage(promptTokens, completionTokens, credits)
    }

    /** tool_calls 的参数是分片到达的，按 index 拼起来。 */
    private fun mergeToolCalls(sink: JSONArray, deltas: JSONArray) {
        for (i in 0 until deltas.length()) {
            val row = deltas.optJSONObject(i) ?: continue
            val index = row.optInt("index", i)
            while (sink.length() <= index) {
                sink.put(JSONObject().apply {
                    put("id", "")
                    put("type", "function")
                    put("function", JSONObject().apply {
                        put("name", "")
                        put("arguments", "")
                    })
                })
            }
            val target = sink.optJSONObject(index) ?: continue
            val function = target.optJSONObject("function") ?: continue
            row.optString("id").takeIf { it.isNotEmpty() }?.let { target.put("id", it) }
            val incoming = row.optJSONObject("function") ?: continue
            incoming.optString("name").takeIf { it.isNotEmpty() }?.let { function.put("name", it) }
            function.put("arguments", function.optString("arguments") + incoming.optString("arguments"))
        }
    }

    /** `Host` 必须是本机名字；没有 Host（HTTP/1.0）的请求放行。 */
    private fun hostAllowed(host: String?): Boolean {
        val value = host?.trim().orEmpty()
        if (value.isEmpty()) return true
        val name = if (value.startsWith("[")) {
            value.substringBefore(']') + "]"
        } else {
            value.substringBefore(':')
        }
        return name.equals("127.0.0.1", ignoreCase = true) ||
            name.equals("localhost", ignoreCase = true) ||
            name == "[::1]"
    }

    private fun readBody(input: InputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val buffer = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(buffer, read, length - read)
            if (count < 0) break
            read += count
        }
        return if (read == length) buffer else buffer.copyOf(read)
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (builder.isEmpty()) null else builder.toString()
            if (b == '\n'.code) return builder.toString().removeSuffix("\r")
            builder.append(b.toChar())
        }
    }

    private fun send(output: OutputStream, code: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            411 -> "Length Required"
            413 -> "Payload Too Large"
            415 -> "Unsupported Media Type"
            502 -> "Bad Gateway"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        output.write(head.toByteArray(StandardCharsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun errorJson(message: String, type: String): String =
        "{\"error\":{\"message\":\"${message.replace("\"", "'")}\",\"type\":\"$type\"}}"

    private data class Usage(
        val prompt: Int = 0,
        val completion: Int = 0,
        /** null = 上游没给积分字段；0.0 = 上游明确说这次 0 积分。 */
        val credits: Double? = null,
    )

    /** 从流末尾扫出最后一个 usage 对象。 */
    private class UsageScanner {
        private val tail = StringBuilder()

        fun feed(chunk: String) {
            tail.append(chunk)
            if (tail.length > 200_000) tail.delete(0, tail.length - 200_000)
        }

        fun usage(): Usage {
            val text = tail.toString()
            // 分片里前面那些帧的 "usage" 都是 null，从后往前找第一个真对象；
            // 只认带 tokens / credit 的，免得把 null 后面别的对象当成用量。
            var from = text.length
            while (from > 0) {
                val index = text.lastIndexOf("\"usage\"", from - 1)
                if (index < 0) return Usage()
                from = index
                val open = text.indexOf('{', index)
                if (open < 0) continue
                var depth = 0
                var end = -1
                for (i in open until text.length) {
                    when (text[i]) {
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                end = i
                                break
                            }
                        }
                    }
                }
                if (end < 0) continue
                val obj = runCatching { JSONObject(text.substring(open, end + 1)) }.getOrNull() ?: continue
                if (!obj.has("prompt_tokens") && !obj.has("completion_tokens") && !obj.has("credit")) continue
                return Usage(
                    prompt = obj.optInt("prompt_tokens", 0),
                    completion = obj.optInt("completion_tokens", 0),
                    credits = obj.creditValue(),
                )
            }
            return Usage()
        }
    }

    private companion object {
        const val TAG = "WBBridge"
        const val MAX_BODY = 32 * 1024 * 1024
    }
}

/** 上游的积分字段：有的版本叫 credit，有的叫 credits；没给就是 null，不能当 0。 */
private fun JSONObject.creditValue(): Double? {
    for (key in arrayOf("credit", "credits", "total_credit")) {
        if (!has(key) || isNull(key)) continue
        val value = optDouble(key, Double.NaN)
        if (!value.isNaN()) return value
    }
    return null
}
