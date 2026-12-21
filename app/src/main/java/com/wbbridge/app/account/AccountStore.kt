package com.wbbridge.app.account

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * 账号按分区落到两个文件里，选中项单独记在 prefs。
 *
 * 文件本身是裸数组，因此导出即备份，也仍然能被原版 App 的导入逻辑读懂。
 */
class AccountStore(context: Context) {

    private val dir = File(context.filesDir, "accounts").apply { mkdirs() }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Report(val added: Int, val updated: Int)

    fun all(): List<Account> = Region.entries.flatMap { read(it) }

    fun active(): Account? {
        val id = prefs.getString(KEY_ACTIVE, null) ?: return null
        return all().firstOrNull { it.id == id }
    }

    fun setActive(account: Account) {
        prefs.edit()
            .putString(KEY_REGION, account.region.slug)
            .putString(KEY_ACTIVE, account.id)
            .apply()
    }

    fun merge(incoming: List<Account>): Report {
        var added = 0
        var updated = 0
        Region.entries.forEach { region ->
            val batch = incoming.filter { it.region == region }
            if (batch.isEmpty()) return@forEach
            val current = read(region).toMutableList()
            batch.forEach { account ->
                val index = current.indexOfFirst { it.id == account.id }
                if (index >= 0) {
                    current[index] = account
                    updated++
                } else {
                    current.add(account)
                    added++
                }
            }
            write(region, current)
        }
        if (active() == null) incoming.firstOrNull()?.let { setActive(it) }
        return Report(added, updated)
    }

    /**
     * 按给定的 id 顺序重排。界面里长按拖动就是这么落盘的：
     * 只认传进来的顺序，没提到的（比如按分区过滤时另一个区的）保持原样排在后面。
     */
    fun reorder(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        val rank = HashMap<String, Int>(orderedIds.size)
        orderedIds.forEachIndexed { index, id -> rank[id] = index }
        Region.entries.forEach { region ->
            val current = read(region)
            if (current.isEmpty()) return@forEach
            val sorted = current.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
            if (sorted != current) write(region, sorted)
        }
    }

    /** 原地更新一个账号（补 since / health 时用）。 */
    fun update(account: Account) {
        val current = read(account.region).toMutableList()
        val index = current.indexOfFirst { it.id == account.id }
        if (index < 0) return
        current[index] = account
        write(account.region, current)
    }

    fun delete(account: Account) {
        val remaining = read(account.region).filterNot { it.id == account.id }
        write(account.region, remaining)
        if (prefs.getString(KEY_ACTIVE, null) == account.id) {
            prefs.edit().remove(KEY_ACTIVE).apply()
            remaining.firstOrNull()?.let { setActive(it) }
        }
    }

    /** 界面语言，存 en / zh / ja，默认中文。 */
    fun lang(): String = prefs.getString(KEY_LANG, "zh").orEmpty()

    fun setLang(value: String) {
        prefs.edit().putString(KEY_LANG, value).apply()
    }

    /** 强调色，存名字（GREEN / BLUE …），默认绿。 */
    fun accent(): String = prefs.getString(KEY_ACCENT, "GREEN").orEmpty()

    fun setAccent(value: String) {
        prefs.edit().putString(KEY_ACCENT, value).apply()
    }

    /** 进 App 就自动拉起本地端点。默认关，用户自己在设置里开。 */
    fun autoStart(): Boolean = prefs.getBoolean(KEY_AUTO_START, false)

    fun setAutoStart(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_START, value).apply()
    }

    /** 「一键执行」是否对全部账号跑。默认开——多数人养号就是图这个。 */
    fun batchTasks(): Boolean = prefs.getBoolean(KEY_BATCH_TASKS, true)

    fun setBatchTasks(value: Boolean) {
        prefs.edit().putBoolean(KEY_BATCH_TASKS, value).apply()
    }

    /** 端点密钥一次生成、长期不变，写进客户端配置后不用再改。 */
    fun apiKey(): String {
        prefs.getString(KEY_API, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val alphabet = "0123456789abcdef"
        val key = buildString {
            append("wb-")
            repeat(24) { append(alphabet[kotlin.random.Random.nextInt(alphabet.length)]) }
        }
        prefs.edit().putString(KEY_API, key).apply()
        return key
    }

    private fun file(region: Region): File = File(dir, "accounts-${region.slug}.json")

    private fun read(region: Region): List<Account> {
        val file = file(region)
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        return AccountJson.parse(text, region).accounts
    }

    private fun write(region: Region, accounts: List<Account>) {
        val array = JSONArray()
        accounts.forEach { array.put(it.toJson()) }
        val target = file(region)
        // 保活线程会隔一会儿就改一次账号，写一半被读到就会当成空文件。
        // 先写临时文件再改名，读的人要么看到旧的，要么看到新的。
        runCatching {
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(array.toString())
            if (!temp.renameTo(target)) {
                target.writeText(array.toString())
                temp.delete()
            }
        }
    }

    companion object {
        const val PREFS = "wb-bridge"
        const val KEY_API = "api-key"
        private const val KEY_REGION = "active-region"
        private const val KEY_ACTIVE = "active-account"
        private const val KEY_AUTO_START = "auto-start"
        private const val KEY_BATCH_TASKS = "batch-tasks"
        private const val KEY_ACCENT = "accent"
        private const val KEY_LANG = "lang"
    }
}
