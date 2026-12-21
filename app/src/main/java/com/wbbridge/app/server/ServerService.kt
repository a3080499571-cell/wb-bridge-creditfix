package com.wbbridge.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.wbbridge.app.MainActivity
import com.wbbridge.app.R
import com.wbbridge.app.account.AccountStore
import com.wbbridge.app.net.AccountKeeper
import com.wbbridge.app.ui.I18n
import com.wbbridge.app.ui.Lang
import com.wbbridge.app.net.AccountInspector
import com.wbbridge.app.net.ModelCatalog

/**
 * 把本地端点放进前台服务，避免 App 退到后台后进程被冻结。
 *
 * Android 15 对 dataSync 类型有 6 小时/天的上限，本地转发是长期在线的，
 * 所以新系统用 specialUse；旧系统没有这个类型，回退到 dataSync。
 */
class ServerService : Service() {

    private var server: LocalServer? = null
    @Volatile
    private var lastCreditRefresh = 0L
    private lateinit var store: AccountStore

    override fun onCreate() {
        super.onCreate()
        store = AccountStore(this)
        // 服务可能被系统单独拉起，这时 AppState 还没建，语言得自己读一次。
        I18n.lang = Lang.parse(store.lang())
        CallLog.load(this)
        ensureChannel()
        // 端点常驻时顺手保活：定时探一遍账号，掉线的能早点发现。
        AccountKeeper.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServer()
            stopSelf()
            return START_NOT_STICKY
        }
        startServer()
        return START_STICKY
    }

    private fun startServer() {
        if (server != null) return
        startForegroundCompat(I18n.t("正在启动…"))

        val instance = LocalServer(
            port = SERVER_PORT,
            apiKey = { store.apiKey() },
            account = { store.active() },
            onCall = { record ->
                CallLog.add(applicationContext, record)
                // 余额只能从账单接口拿：每次调用后顺手拉一次（不花积分），
                // 免得界面上一直停在上次打开 App 时的数字。
                refreshCreditAsync()
            },
            onAccountIssue = { health -> handleAccountIssue(health) },
        )
        if (!instance.start()) {
            ServerStatus.markStopped(ServerStatus.lastError ?: I18n.t("端口 %d 被占用", SERVER_PORT))
            stopSelf()
            return
        }

        server = instance
        ServerStatus.markRunning(SERVER_PORT)
        ServerStatus.clearRequests()
        notify("127.0.0.1:$SERVER_PORT/v1")

        // 预热目录：客户端第一次拉 /v1/models 时不用等上游。
        Thread {
            store.active()?.let { account -> runCatching { ModelCatalog.list(account) } }
        }.apply { isDaemon = true }.start()
    }

    /** 拉一次账单更新当前账号的余额；失败就算了，不打扰请求。 */
    private fun refreshCreditAsync() {
        // 客户端可能连着发十几条，别每条都去打账单接口。
        val now = System.currentTimeMillis()
        if (now - lastCreditRefresh < CREDIT_REFRESH_GAP_MS) return
        lastCreditRefresh = now
        Thread {
            val current = store.active() ?: return@Thread
            val info = runCatching { AccountInspector.inspect(current) }.getOrNull() ?: return@Thread
            if (!info.creditKnown) return@Thread
            store.update(
                current.copy(
                    creditKnown = true,
                    creditRemain = info.creditRemain,
                    creditTotal = info.creditTotal,
                    creditBonus = info.creditBonus,
                    creditResetAt = info.creditResetAt.takeIf { it > 0L } ?: current.creditResetAt,
                    creditAt = System.currentTimeMillis(),
                    plan = info.plan.ifBlank { current.plan },
                ),
            )
            AccountKeeper.onChanged?.invoke()
        }.apply { isDaemon = true }.start()
    }

    /**
     * 上游说这个号不能用了：记下来，然后换一个能用的号接着服务。
     * 换号只换「没有明确问题」的，别的号也可能一样被封。
     */
    private fun handleAccountIssue(health: String) {
        val current = store.active() ?: return
        store.update(
            current.copy(
                health = health,
                restricted = health == "restricted",
                lastChecked = System.currentTimeMillis(),
            ),
        )
        val candidate = store.all().firstOrNull {
            it.id != current.id && !it.expired &&
                it.health != "auth" && it.health != "restricted" && it.health != "credit"
        }
        if (candidate != null) store.setActive(candidate)
        AccountKeeper.onChanged?.invoke()
    }

    private fun stopServer() {
        server?.stop()
        server = null
        ServerStatus.markStopped()
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        if (ServerStatus.running) ServerStatus.markStopped()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(text: String) {
        val notification = buildNotification(text)
        when {
            Build.VERSION.SDK_INT >= 34 ->
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            Build.VERSION.SDK_INT >= 29 ->
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notify(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle(I18n.t("WB Bridge 本地端点"))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    I18n.t("停止"),
                    stop,
                ).build(),
            )
            .build()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, I18n.t("本地端点"), NotificationManager.IMPORTANCE_LOW).apply {
                description = I18n.t("保持本地转发端点在后台运行")
                setShowBadge(false)
            },
        )
    }

    companion object {
        const val ACTION_STOP = "com.wbbridge.app.server.STOP"
        private const val CHANNEL = "wb-server"
        private const val NOTIFICATION_ID = 1
        private const val CREDIT_REFRESH_GAP_MS = 20_000L
    }
}
