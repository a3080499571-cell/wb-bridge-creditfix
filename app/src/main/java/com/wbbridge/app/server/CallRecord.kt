package com.wbbridge.app.server

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一次对话调用的结果。
 *
 * [credits] 为 null 表示上游这次没返回积分字段——不是「0」，更不是「免费」。
 * 注意它是**这一次的扣费**，不是账号余额；余额只能从账单接口拿。
 */
data class CallRecord(
    val at: Long,
    val model: String,
    val account: String,
    val prompt: Int,
    val completion: Int,
    val credits: Double?,
    val durationMs: Long,
    val ok: Boolean,
    val detail: String = "",
) {
    val totalTokens: Int get() = prompt + completion

    fun toJson(): JSONObject = JSONObject().apply {
        put("at", at)
        put("model", model)
        put("account", account)
        put("prompt", prompt)
        put("completion", completion)
        put("credits", credits ?: JSONObject.NULL)
        put("durationMs", durationMs)
        put("ok", ok)
        put("detail", detail)
    }

    companion object {
        fun fromJson(obj: JSONObject) = CallRecord(
            at = obj.optLong("at"),
            model = obj.optString("model"),
            account = obj.optString("account"),
            prompt = obj.optInt("prompt"),
            completion = obj.optInt("completion"),
            credits = if (obj.isNull("credits")) null else obj.optDouble("credits").takeUnless { it.isNaN() },
            durationMs = obj.optLong("durationMs"),
            ok = obj.optBoolean("ok", true),
            detail = obj.optString("detail"),
        )
    }
}

/**
 * 调用记录：内存里给界面看，磁盘上留最近 5000 条。
 *
 * 磁盘格式是 NDJSON（一行一条）：每来一次调用只追加一行，不用把整份历史重写一遍。
 * 条数超过上限的 1.2 倍才压缩一次，避免每 5000 条就 O(n) 写盘。
 *
 * 只记对话请求，不记 /v1/models 和健康检查——那些不是“调用”。
 */
object CallLog {

    private const val FILE = "records.ndjson"
    private const val LEGACY_FILE = "records.json"
    private const val LIMIT = 5000
    private const val COMPACT_AT = 6000

    private val lock = Any()
    private var loaded = false
    private var lines = 0

    var records by mutableStateOf<List<CallRecord>>(emptyList())
        private set

    fun load(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(context.filesDir, FILE)
            val list = ArrayList<CallRecord>()
            if (file.exists()) {
                runCatching {
                    file.forEachLine { line ->
                        if (line.isBlank()) return@forEachLine
                        runCatching { JSONObject(line) }.getOrNull()?.let { list.add(CallRecord.fromJson(it)) }
                    }
                }
            } else {
                // 旧版本存的是整份 JSON 数组，读一次转成 NDJSON。
                val legacy = File(context.filesDir, LEGACY_FILE)
                if (legacy.exists()) {
                    runCatching {
                        val array = JSONArray(legacy.readText())
                        for (i in 0 until array.length()) {
                            array.optJSONObject(i)?.let { list.add(CallRecord.fromJson(it)) }
                        }
                    }
                    legacy.delete()
                }
            }
            val trimmed = list.take(LIMIT)
            records = trimmed
            lines = trimmed.size
            if (file.exists() || trimmed.isNotEmpty()) persist(context, trimmed)
        }
    }

    fun add(context: Context, record: CallRecord) {
        synchronized(lock) {
            val next = (listOf(record) + records).take(LIMIT)
            records = next
            lines++
            if (lines > COMPACT_AT) {
                persist(context, next)
            } else {
                append(context, record)
            }
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            records = emptyList()
            lines = 0
            persist(context, emptyList())
        }
    }

    private fun append(context: Context, record: CallRecord) {
        runCatching {
            File(context.filesDir, FILE).appendText(record.toJson().toString() + "\n")
        }
    }

    private fun persist(context: Context, list: List<CallRecord>) {
        runCatching {
            val file = File(context.filesDir, FILE)
            val temp = File(file.parentFile, "$FILE.tmp")
            temp.bufferedWriter().use { writer ->
                list.forEach { writer.write(it.toJson().toString()); writer.newLine() }
            }
            if (!temp.renameTo(file)) {
                file.writeText(list.joinToString("\n") { it.toJson().toString() })
                temp.delete()
            }
            lines = list.size
        }
    }
}
