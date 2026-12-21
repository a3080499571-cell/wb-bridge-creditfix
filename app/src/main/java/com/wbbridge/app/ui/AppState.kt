package com.wbbridge.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wbbridge.app.account.Account
import com.wbbridge.app.account.AccountJson
import com.wbbridge.app.account.AccountStore
import com.wbbridge.app.account.Region
import com.wbbridge.app.net.AccountKeeper
import com.wbbridge.app.net.AccountVerifier
import com.wbbridge.app.net.LoginClient
import com.wbbridge.app.net.TaskCenter
import com.wbbridge.app.server.CallLog
import com.wbbridge.app.server.ServerService
import com.wbbridge.app.server.ServerStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LoginPhase { IDLE, STARTING, WAITING }

/** UI 的唯一状态入口：账号、当前选中项、导入与登录流程。 */
class AppState(private val context: Context) {

    private val store = AccountStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var accountsState by mutableStateOf(store.all())
    val accounts: List<Account> get() = accountsState

    private var activeState by mutableStateOf(store.active())
    val active: Account? get() = activeState

    val apiKey: String = store.apiKey()

    var tab by mutableStateOf(0)
    var showSettings by mutableStateOf(false)

    /** 添加账号入口：先让用户选「授权登录」还是「JSON 导入」。 */
    var addOpen by mutableStateOf(false)

    var importOpen by mutableStateOf(false)
    var draft by mutableStateOf("")
    var importError by mutableStateOf<String?>(null)
    var report by mutableStateOf<ImportSummary?>(null)

    var loginOpen by mutableStateOf(false)
    var loginRegion by mutableStateOf(Region.CN)
    var loginPhase by mutableStateOf(LoginPhase.IDLE)
    var loginError by mutableStateOf<String?>(null)
    var loginUrl by mutableStateOf<String?>(null)

    /** 任务页：最近一次拉到的状态、执行日志、是否正在跑。 */
    var taskSnapshot by mutableStateOf<TaskCenter.Snapshot?>(null)
        private set
    var taskLog by mutableStateOf<List<String>>(emptyList())
        private set
    var taskRunning by mutableStateOf(false)
        private set

    /** 批量执行：当前跑到第几个 / 共几个 / 正在处理谁。 */
    var taskProgress by mutableStateOf<TaskProgress?>(null)
        private set

    /** 批量执行：每个账号跑完的结论，按顺序累积。 */
    var taskResults by mutableStateOf<List<AccountResult>>(emptyList())
        private set

    /** 只做签到时为 true（国内版单独的签到按钮用）。 */
    var checkinRunning by mutableStateOf(false)
        private set

    /** 设置项：「一键执行」对全部账号跑。默认开。 */
    var batchTasks by mutableStateOf(store.batchTasks())
        private set

    data class TaskProgress(val index: Int, val total: Int, val label: String)

    data class AccountResult(
        val id: String,
        val label: String,
        val region: Region,
        val result: TaskCenter.RunResult,
    )

    var note by mutableStateOf<String?>(null)
    var pendingDelete by mutableStateOf<Account?>(null)

    /** 设置项：进 App 就自动拉起本地端点。 */
    var autoStart by mutableStateOf(store.autoStart())
        private set

    /** 设置项：强调色。 */
    var accent by mutableStateOf(Accent.parse(store.accent()))
        private set

    /** 设置项：界面语言，默认中文。 */
    var lang by mutableStateOf(Lang.parse(store.lang()))
        private set

    // 所有属性初始化完之后再跑：enrich 是异步的，但 refresh() 要用到上面的状态。
    init {
        I18n.lang = lang
        CallLog.load(context)
        enrichAccounts()
        // 账号保活：App 活着的时候每半小时探一遍，掉线的能早点发现。
        AccountKeeper.onChanged = { scope.launch(Dispatchers.Main) { refresh() } }
        AccountKeeper.start(context)
        if (autoStart && store.active() != null && !ServerStatus.running) startServer()
    }

    data class ImportSummary(
        val added: Int,
        val updated: Int,
        val skipped: Int,
        /** 导入后是否还在测试账号。 */
        val testing: Boolean = false,
        val ok: Int = 0,
        val bad: Int = 0,
        val unknown: Int = 0,
        /** 当前账号不能用时，自动切到了谁。 */
        val switchedTo: String? = null,
    )

    val loginWaiting: Boolean get() = loginPhase == LoginPhase.WAITING

    fun refresh() {
        accountsState = store.all()
        activeState = store.active()
    }

    /**
     * 补账号状态、套餐和年龄。
     *
     * 账单能补年龄和套餐，但证明不了「能用」——被封的号账单照样返回 200。
     * 所以这里顺带打一次最小对话，12 小时内验过的跳过。
     * 顺序执行 + 间隔 300ms，避免一次导入几十个号时把上游打爆。
     */
    private fun enrichAccounts() {
        if (enriching) return
        enriching = true
        scope.launch {
            try {
                val now = System.currentTimeMillis()
                val activeId = store.active()?.id
                store.all().forEach { account ->
                    // 账单每 2 分钟就可以重拉一次（不花积分），余额靠它刷新；
                    // 真打对话很贵，12 小时内验过的跳过。
                    val probeFresh = account.probedAt > 0L && now - account.probedAt < 12 * 3600_000L
                    val creditFresh = account.creditKnown && now - account.creditAt < 2 * 60_000L
                    if (probeFresh && creditFresh) return@forEach
                    // 打开 App 只验当前号和从没验过的；其余交给保活线程慢慢验，别一次打一堆对话。
                    val probe = !probeFresh && (account.probedAt == 0L || account.id == activeId)
                    val updated = AccountVerifier.verify(account, probe = probe)
                    if (updated != account) {
                        store.update(updated)
                        withContext(Dispatchers.Main) { refresh() }
                    }
                    delay(300)
                }
                // 打开 App 时如果当前号已经不能用了，直接换一个，别等用户发请求才发现。
                val activeNow = store.active()
                if (activeNow != null && isDead(activeNow)) {
                    val candidate = store.all().firstOrNull { it.id != activeNow.id && !it.expired && !isDead(it) }
                    if (candidate != null) {
                        store.setActive(candidate)
                        withContext(Dispatchers.Main) {
                            refresh()
                            note = I18n.t("当前账号不可用，已切到「%s」", candidate.label)
                        }
                    }
                }
            } finally {
                enriching = false
            }
        }
    }

    /** 手动刷新：清掉「刚验过」的标记，重拉账单和一次最小对话。 */
    fun refreshNow() {
        scope.launch {
            store.all().forEach { account ->
                val updated = AccountVerifier.verify(account, probe = true)
                if (updated != account) store.update(updated)
                withContext(Dispatchers.Main) { refresh() }
                delay(250)
            }
            withContext(Dispatchers.Main) { note = I18n.t("已刷新") }
        }
    }

    /** 拉一次任务状态（签到状态 + 任务列表），失败把原因写进日志。 */
    fun loadTaskSnapshot() {
        val account = store.active() ?: return
        scope.launch {
            val snapshot = runCatching { TaskCenter.snapshot(account) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (snapshot != null) {
                    taskSnapshot = snapshot
                    if (snapshot.message.isNotBlank()) appendTaskLog(snapshot.message)
                }
            }
        }
    }

    /**
     * 一键做任务：签到 → 上报 → Buddy → 接取 → 领奖 → 加油包。
     *
     * [batchTasks] 为真时对全部账号逐个跑（默认），否则只跑当前账号。
     * 账号之间留间隔，别把一串请求拍在同一秒里。
     */
    fun runTasks() {
        if (taskRunning) return
        val targets = if (batchTasks) store.all() else listOfNotNull(store.active())
        if (targets.isEmpty()) {
            note = I18n.t("还没有选中账号，先到「账号」页选一个")
            return
        }
        taskRunning = true
        taskLog = emptyList()
        taskResults = emptyList()
        scope.launch {
            try {
                val collected = mutableListOf<AccountResult>()
                targets.forEachIndexed { index, account ->
                    withContext(Dispatchers.Main) {
                        taskProgress = TaskProgress(index + 1, targets.size, account.label)
                    }
                    if (targets.size > 1) {
                        appendTaskLog("── ${account.label} (${index + 1}/${targets.size}) ──")
                    }
                    val result = withContext(Dispatchers.IO) {
                        runCatching { TaskCenter.run(account) { line -> appendTaskLog(line) } }
                            .getOrElse { error ->
                                TaskCenter.RunResult(
                                    ok = false,
                                    failed = 1,
                                    message = I18n.t("执行出错：%s", error.message ?: error.javaClass.simpleName),
                                )
                            }
                    }
                    collected += AccountResult(account.id, account.label, account.region, result)
                    withContext(Dispatchers.Main) { taskResults = collected.toList() }
                    // 顺手把余额刷一遍，界面上不用手动点。
                    val verified = runCatching { AccountVerifier.verify(account, probe = false) }.getOrNull()
                    if (verified != null && verified != account) store.update(verified)
                    if (index < targets.lastIndex) delay(1200)
                }
                // 收尾：当前账号的任务状态重新拉一遍，界面直接是最新。
                val active = store.active()
                val fresh = active?.let { runCatching { TaskCenter.snapshot(it) }.getOrNull() }
                withContext(Dispatchers.Main) {
                    if (fresh != null) taskSnapshot = fresh
                    refresh()
                    val summary = summarize(collected)
                    appendTaskLog(summary)
                    note = summary
                }
            } finally {
                withContext(Dispatchers.Main) {
                    taskRunning = false
                    taskProgress = null
                }
            }
        }
    }

    /** 批量跑完的一句话结论：只报真实产出，不粉饰。 */
    private fun summarize(results: List<AccountResult>): String {
        if (results.size == 1) return results.first().result.message
        val claimed = results.sumOf { it.result.claimed }
        val checked = results.count { it.result.checkedIn }
        val failed = results.count { !it.result.ok }
        return when {
            claimed > 0 -> I18n.t(
                "%d 个账号：领取 %d 个奖励，%d 个已签到%s",
                results.size, claimed, checked,
                if (failed > 0) I18n.t("，%d 个有失败步骤", failed) else "",
            )
            failed > 0 -> I18n.t("%d 个账号：没有领到奖励，%d 个有失败步骤", results.size, failed)
            checked > 0 -> I18n.t("%d 个账号：%d 个已签到，没有可领的奖励", results.size, checked)
            else -> I18n.t("%d 个账号：这次都没有可做的任务", results.size)
        }
    }

    /** 只签到（国内版单独的签到按钮）。签完刷新任务状态。 */
    fun runCheckin() {
        if (checkinRunning || taskRunning) return
        val account = store.active()
        if (account == null) {
            note = I18n.t("还没有选中账号，先到「账号」页选一个")
            return
        }
        checkinRunning = true
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching { TaskCenter.checkin(account) }.getOrElse {
                        TaskCenter.CheckinOutcome(TaskCenter.CheckinState.FAILED, it.message.orEmpty())
                    }
                }
                val fresh = runCatching { TaskCenter.snapshot(account) }.getOrNull()
                val message = when (outcome.state) {
                    TaskCenter.CheckinState.SUCCESS -> I18n.t("签到成功")
                    TaskCenter.CheckinState.ALREADY -> I18n.t("今日已签到")
                    TaskCenter.CheckinState.INACTIVE -> I18n.t("签到未开放")
                    else -> I18n.t("签到失败：%s", outcome.detail.ifBlank { I18n.t("未知错误") })
                }
                withContext(Dispatchers.Main) {
                    if (fresh != null) taskSnapshot = fresh
                    appendTaskLog(message)
                    note = message
                }
            } finally {
                withContext(Dispatchers.Main) { checkinRunning = false }
            }
        }
    }

    fun updateBatchTasks(value: Boolean) {
        batchTasks = value
        store.setBatchTasks(value)
    }

    /** 可能在 IO 线程被调用；Compose 的状态写入是线程安全的，界面会自己重组。 */
    private fun appendTaskLog(line: String) {
        taskLog = (taskLog + line).takeLast(60)
    }

    fun openAdd() {
        addOpen = true
    }

    /**
     * 选择「JSON 导入」。
     *
     * 先把选择弹窗收掉再开粘贴页：两个 Dialog 同时挂在前台会互相遮，
     * 返回键也会先关错的那一个。
     */
    fun addByImport() {
        addOpen = false
        openImport()
    }

    fun addByLogin() {
        addOpen = false
        openLogin()
    }

    fun openImport() {
        importError = null
        importOpen = true
    }

    fun submitImport(): Boolean {
        val parsed = AccountJson.parse(draft)
        parsed.fatal?.let {
            importError = it
            return false
        }
        val merged = store.merge(parsed.accounts)
        refresh()
        report = ImportSummary(
            added = merged.added,
            updated = merged.updated,
            skipped = parsed.skipped,
            testing = parsed.accounts.isNotEmpty(),
        )
        draft = ""
        importError = null
        // 导入完立刻验一遍：能不能用、是免费还是 Pro，都在这时候定下来。
        if (parsed.accounts.isNotEmpty()) testAccounts(parsed.accounts)
        return true
    }

    /**
     * 导入后逐个测试账号：拉一次账单（不消耗积分），拿到 health / 套餐 / 账号年龄。
     * 全部测完再看当前账号还能不能用，不能用就换一个能用的。
     */
    private fun testAccounts(incoming: List<Account>) {
        scope.launch {
            var ok = 0
            var bad = 0
            var unknown = 0
            for (account in incoming) {
                val current = store.all().firstOrNull { it.id == account.id } ?: continue
                val updated = AccountVerifier.verify(current, probe = true)
                when (updated.health) {
                    "ok" -> ok++
                    "unreachable", "error", "busy", "" -> unknown++
                    else -> bad++
                }
                if (updated != current) store.update(updated)
                withContext(Dispatchers.Main) { refresh() }
                delay(300)
            }

            // 当前账号明确不能用（登录失效 / 被限制 / 积分不足）才换，网络抖动不算。
            var switched: String? = null
            val activeNow = store.active()
            val activeUsable = activeNow != null && !activeNow.expired && !isDead(activeNow)
            if (!activeUsable) {
                val candidate = store.all().firstOrNull { !it.expired && !isDead(it) }
                if (candidate != null) {
                    store.setActive(candidate)
                    switched = candidate.label
                }
            }

            withContext(Dispatchers.Main) {
                refresh()
                report = report?.copy(testing = false, ok = ok, bad = bad, unknown = unknown, switchedTo = switched)
                if (switched != null) note = I18n.t("当前账号不可用，已切到「%s」", switched)
            }
        }
    }

    /** 明确不能用的状态；空 / 网络错误都不算。 */
    private fun isDead(account: Account): Boolean =
        account.health == "auth" || account.health == "restricted" || account.health == "credit"

    fun updateLang(value: Lang) {
        lang = value
        I18n.lang = value
        store.setLang(value.code)
    }

    fun updateAccent(value: Accent) {
        accent = value
        store.setAccent(value.name)
    }

    fun updateAutoStart(value: Boolean) {
        autoStart = value
        store.setAutoStart(value)
    }

    fun exportText(): String = AccountJson.export(accounts)

    fun openLogin() {
        loginError = null
        loginUrl = null
        loginPhase = LoginPhase.IDLE
        loginOpen = true
    }

    fun closeLogin() {
        loginOpen = false
        loginPhase = LoginPhase.IDLE
        loginUrl = null
    }

    suspend fun runLogin() {
        if (loginPhase == LoginPhase.WAITING || loginPhase == LoginPhase.STARTING) return
        loginError = null
        loginPhase = LoginPhase.STARTING
        val region = loginRegion

        val session = try {
            withContext(Dispatchers.IO) { LoginClient.start(region) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loginError = e.message ?: I18n.t("无法发起授权")
            loginPhase = LoginPhase.IDLE
            return
        }

        loginUrl = session.url
        loginPhase = LoginPhase.WAITING
        openBrowser(session.url)

        val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val result = try {
                withContext(Dispatchers.IO) { LoginClient.poll(session) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LoginClient.Poll.Pending
            }
            when (result) {
                is LoginClient.Poll.Pending -> Unit
                is LoginClient.Poll.Failed -> {
                    loginError = result.message
                    loginPhase = LoginPhase.IDLE
                    return
                }
                is LoginClient.Poll.Done -> {
                    addLoggedIn(region, result.credential)
                    return
                }
            }
        }

        if (currentCoroutineContext().isActive) {
            loginError = I18n.t("授权超时，可以重试")
            loginPhase = LoginPhase.IDLE
        }
    }

    fun openBrowser(url: String?) {
        if (url.isNullOrBlank()) return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            loginError = I18n.t("打开浏览器失败，可以复制链接手动打开")
        }
    }

    private fun addLoggedIn(region: Region, credential: LoginClient.Credential) {
        val account = Account(
            id = "${region.name}:${credential.uid.take(8).ifBlank { credential.accessToken.hashCode().toString() }}",
            region = region,
            accessToken = credential.accessToken,
            refreshToken = credential.refreshToken,
            expiresAt = credential.expiresAt,
            uid = credential.uid,
            nickname = credential.nickname,
            domain = credential.domain.ifBlank {
                if (region == Region.GLOBAL) "www.workbuddy.ai" else "https://copilot.tencent.com"
            },
            source = "oauth",
        )
        store.merge(listOf(account))
        store.setActive(account)
        refresh()
        loginPhase = LoginPhase.IDLE
        loginUrl = null
        loginOpen = false
        note = I18n.t("已添加 %s", account.label)
        enrichAccounts()
    }

    fun select(account: Account) {
        store.setActive(account)
        refresh()
        note = I18n.t("已切换到 %s", account.label)
    }

    /**
     * 拖动排序：把 [id] 往前/往后挪一格。
     *
     * 按 id 找位置而不是按界面下标：拖动过程中列表已经变了，下标会失效。
     * 挪完立刻落盘，松手时不用再保存一次。
     */
    fun moveAccountStep(visible: List<Account>, id: String, delta: Int): Boolean {
        val shown = visible.map { it.id }
        val from = shown.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in shown.indices) return false
        shown.toMutableList().let { ids ->
            ids.add(to, ids.removeAt(from))
            // 过滤视图里只排这一组，其余账号排在后面保持原样。
            store.reorder(ids + store.all().map { it.id }.filterNot { other -> other in ids })
        }
        refresh()
        return true
    }

    fun delete(account: Account) {
        store.delete(account)
        refresh()
        note = I18n.t("已删除 %s", account.label)
    }

    fun copy(label: String, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        note = I18n.t("已复制%s", label)
    }

    fun startServer() {
        runCatching {
            context.startForegroundService(Intent(context, ServerService::class.java))
        }.onFailure {
            ServerStatus.lastError = it.message ?: I18n.t("无法启动服务")
        }
    }

    fun stopServer() {
        context.stopService(Intent(context, ServerService::class.java))
        ServerStatus.running = false
    }

    companion object {
        private const val POLL_INTERVAL_MS = 2_000L
        private const val LOGIN_TIMEOUT_MS = 5 * 60_000L

        @Volatile
        private var enriching = false
    }
}
