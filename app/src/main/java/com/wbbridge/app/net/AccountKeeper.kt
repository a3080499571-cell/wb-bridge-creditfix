package com.wbbridge.app.net

import android.content.Context
import com.wbbridge.app.account.AccountStore

/**
 * 账号保活。
 *
 * 上游的登录态闲置久了会掉，掉线之后再回来就得重新授权。这里每隔半小时用账单
 * 接口挨个探一遍：能通就顺手刷新 health / 套餐 / 账号年龄，401 就标成登录失效。
 * 账单查询不消耗积分，代价只有一个很轻的请求。
 *
 * 进程活着就够用：App 在前台由 AppState 启动，端点常驻时由 ServerService 启动，
 * 单例保证只有一个线程在跑。
 */
object AccountKeeper {

    private const val INTERVAL_MS = 30 * 60_000L
    private const val GAP_MS = 400L

    /** 启动后先等一会儿：刚打开 App 时 AppState 自己会补一轮，别重复打。 */
    private const val WARMUP_MS = 5 * 60_000L

    /** 真实对话探测最多 12 小时一次：够发现被封，又不至于把号打得太频繁。 */
    private const val PROBE_EVERY_MS = 12 * 3600_000L

    @Volatile
    private var running = false

    private var thread: Thread? = null

    /** 后台改完账号后通知界面刷新；回调发生在保活线程上。 */
    @Volatile
    var onChanged: (() -> Unit)? = null

    fun start(context: Context) {
        synchronized(this) {
            if (running) return
            running = true
        }
        val app = context.applicationContext
        thread = Thread {
            val store = AccountStore(app)
            runCatching { Thread.sleep(WARMUP_MS) }
            while (running) {
                var changed = false
                val accounts = runCatching { store.all() }.getOrDefault(emptyList())
                for (account in accounts) {
                    if (!running) break
                    val stale = account.probedAt == 0L ||
                        System.currentTimeMillis() - account.probedAt > PROBE_EVERY_MS
                    val updated = AccountVerifier.verify(account, probe = stale)
                    if (updated != account) {
                        runCatching { store.update(updated) }
                        changed = true
                    }
                    runCatching { Thread.sleep(GAP_MS) }
                }
                if (changed) onChanged?.invoke()
                runCatching { Thread.sleep(INTERVAL_MS) }
            }
        }.apply {
            isDaemon = true
            name = "wb-keeper"
            start()
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }
}
