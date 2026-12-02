package io.github.luna.autosinin.server.engine

import kotlin.random.Random

import io.github.luna.autosinin.protocol.AddFriendTask
import io.github.luna.autosinin.protocol.DailySignCards
import io.github.luna.autosinin.protocol.DramaSso
import io.github.luna.autosinin.protocol.FarmGateway
import io.github.luna.autosinin.protocol.FeedReadTask
import io.github.luna.autosinin.protocol.MiniAppCode
import io.github.luna.autosinin.protocol.MiniGameAdFetcher
import io.github.luna.autosinin.protocol.MiniGameArena
import io.github.luna.autosinin.protocol.MiniGameProtocolSession
import io.github.luna.autosinin.protocol.MiniGameStatus
import io.github.luna.autosinin.protocol.NovelSession
import io.github.luna.autosinin.protocol.PublishTask
import io.github.luna.autosinin.protocol.QqMusicAuth
import io.github.luna.autosinin.protocol.SongExchangeTask
import io.github.luna.autosinin.protocol.TaskPageAction
import io.github.luna.autosinin.protocol.VideoAdTask
import io.github.luna.autosinin.protocol.VipSign
import io.github.luna.autosinin.protocol.VisitReport
import io.github.luna.autosinin.protocol.WelfareClaim
import io.github.luna.autosinin.protocol.YuanbaoAttributionTask
import io.github.luna.autosinin.protocol.YuanbaoAuthClient
import io.github.luna.autosinin.protocol.YuanbaoChatTask
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.DeviceInfo
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TaskRunRecord
import io.github.luna.autosinin.server.core.TaskState
import io.github.luna.autosinin.server.core.TicketProvider
import kotlinx.serialization.Serializable

@Serializable
data class TaskExecutionResult(
    val uin: String,
    val taskKey: String,
    val ok: Boolean,
    val skipped: Boolean = false,
    val pending: Boolean = false,
    val detail: String,
    val durationMs: Long = 0,
)

class TaskEngine(
    private val ledger: AccountLedger,
    private val transport: ProtoTransport,
    private val tickets: TicketProvider,
    friendOperator: AddFriendTask.FriendOperator = AddFriendTask.FriendOperator.NOOP,
    private val beforeRun: ((String) -> Unit)? = null,
    private val gapRangeMs: LongRange = 3_000L..15_000L,
    private val accountReady: ((String) -> Boolean)? = null,
    private val deviceInfo: ((String) -> DeviceInfo?)? = null,
) {
    val miniGameStatus = MiniGameStatus(transport)
    val dramaSso = DramaSso(transport)
    val vipSign = VipSign(transport)
    val miniGameArena = MiniGameArena(transport, miniGameStatus)
    val visitReport = VisitReport(transport)
    val feedReadTask = FeedReadTask(transport, visitReport, miniGameStatus)
    val dailySignCards = DailySignCards(transport)
    val welfareClaim = WelfareClaim(tickets)
    val miniGameSession = MiniGameProtocolSession(transport)
    val miniGameAdFetcher = MiniGameAdFetcher(transport)
    val publishTask = PublishTask(transport)
    val novelSession = NovelSession(transport)
    val miniAppCode = MiniAppCode(transport)
    val farmGateway = FarmGateway()
    val videoAdTask = VideoAdTask(transport)
    val addFriendTask = AddFriendTask(transport, friendOperator)

    val qqMusicAuth = QqMusicAuth(transport, tickets, ledger)
    val songExchangeTask = SongExchangeTask(qqMusicAuth, miniGameStatus)

    val yuanbaoAuth = YuanbaoAuthClient(transport, ledger)
    val yuanbaoChatTask = YuanbaoChatTask(yuanbaoAuth, ledger) { uin -> deviceInfo?.invoke(uin) }
    val yuanbaoAttributionTask = YuanbaoAttributionTask(transport) { uin -> deviceInfo?.invoke(uin) }

    fun runAllEnabled(tasksFilter: Set<String>? = null, force: Boolean = false): List<TaskExecutionResult> {
        val accounts = ledger.listAccounts(onlyEnabled = true).filter { it.tasksEnabled }
        val results = ArrayList<TaskExecutionResult>()
        accounts.forEachIndexed { index, account ->
            if (accountReady?.invoke(account.uin) == false) {
                ServerLog.i(TAG, "uin=${account.uin} 离线或需人工验证，跳过本轮")
                return@forEachIndexed
            }
            if (index > 0) pause("account", account.uin)
            results += runAccount(account.uin, tasksFilter, force)
        }
        return results
    }

    private fun pause(kind: String, uin: String) {
        if (gapRangeMs.isEmpty() || gapRangeMs.last <= 0L) return
        val ms = Random.nextLong(gapRangeMs.first, gapRangeMs.last + 1)
        ServerLog.i(TAG, "uin=$uin $kind 间隔 ${ms}ms")
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * 单点 0x9172 异步核验：拉取一次全量任务状态，将当日处于 PENDING 的任务对账转正为 DONE。
     */
    fun reconcilePending(uin: String): List<TaskExecutionResult> {
        val day = AccountLedger.todayKey()
        val entries = ledger.listDayEntries(uin, day).filter { it.state == TaskState.PENDING }
        if (entries.isEmpty()) return emptyList()

        val remoteTasks = miniGameStatus.fetchAllTasks(uin) ?: return emptyList()
        val promoted = ArrayList<TaskExecutionResult>()
        for (entry in entries) {
            val taskId = TASK_ID_MAP[entry.taskKey] ?: continue
            val remote = miniGameStatus.findTask(remoteTasks, taskId)
            if (remote?.done == true) {
                val detail = "0x9172 异步核验通过（task=$taskId）"
                ledger.recordTaskState(uin, day, entry.taskKey, TaskState.DONE, detail, incrementAttempt = false)
                ServerLog.i(TAG, "uin=$uin reconciled ${entry.taskKey} -> DONE")
                promoted += TaskExecutionResult(uin, entry.taskKey, ok = true, detail = detail)
            }
        }
        return promoted
    }

    fun runAccount(
        uin: String,
        tasksFilter: Set<String>? = null,
        force: Boolean = false,
    ): List<TaskExecutionResult> {
        // 先确认账号存在且开关打开，避免给已关闭任务的账号白做一次票据刷新
        val account = ledger.getAccount(uin) ?: return listOf(
            TaskExecutionResult(uin, "account", ok = false, detail = "账号不存在"),
        )
        if (!force && !account.tasksEnabled) {
            ServerLog.i(TAG, "uin=$uin 已关闭每日任务，跳过（force 可强制执行）")
            return emptyList()
        }
        beforeRun?.invoke(uin)
        if (accountReady?.invoke(uin) == false) {
            return listOf(
                TaskExecutionResult(
                    uin = uin,
                    taskKey = "account",
                    ok = false,
                    skipped = true,
                    detail = "账号离线或需人工验证，已跳过",
                ),
            )
        }
        val day = AccountLedger.todayKey()
        // 任务级白名单：手动 /run 带 filter 时以 filter 为准，否则按 账号白名单 > 全局 AUTOSININ_TASKS > 默认（去掉手动任务）
        val selected = selectedTasks(uin, tasksFilter)
        val remoteSnapshot = if (!force) miniGameStatus.fetchAllTasks(uin) else null
        val results = ArrayList<TaskExecutionResult>(selected.size)
        var executed = 0

        for (taskKey in selected) {
            if (accountReady?.invoke(uin) == false) {
                results += TaskExecutionResult(
                    uin = uin,
                    taskKey = "account",
                    ok = false,
                    skipped = true,
                    detail = "会话失效且续期失败，终止本轮剩余任务",
                )
                break
            }
            val existing = ledger.getTaskEntry(uin, day, taskKey)
            if (!force && existing?.state == TaskState.DONE) {
                results += TaskExecutionResult(
                    uin = uin,
                    taskKey = taskKey,
                    ok = true,
                    skipped = true,
                    detail = "今日已完成（${existing.detail}）",
                )
                continue
            }

            val remoteId = TASK_ID_MAP[taskKey]
            val remoteDone = if (remoteSnapshot != null && remoteId != null) {
                miniGameStatus.findTask(remoteSnapshot, remoteId)?.done == true
            } else {
                false
            }
            if (!force && remoteDone) {
                val detail = "0x9172 已完成（task=$remoteId）"
                ledger.recordTaskState(uin, day, taskKey, TaskState.DONE, detail, incrementAttempt = false)
                results += TaskExecutionResult(
                    uin = uin,
                    taskKey = taskKey,
                    ok = true,
                    skipped = true,
                    detail = detail,
                )
                continue
            }

            if (executed > 0) pause("task", uin)
            val startMs = System.currentTimeMillis()
            val (ok, pending, detail) = runCatching {
                executeSingle(uin, account.qqVersion, taskKey)
            }.getOrElse {
                Triple(false, false, "异常: ${it.javaClass.simpleName}: ${it.message}")
            }
            val durationMs = System.currentTimeMillis() - startMs

            val nextState = when {
                ok -> TaskState.DONE
                pending -> TaskState.PENDING
                else -> TaskState.FAILED
            }
            ledger.recordTaskState(uin, day, taskKey, nextState, detail)
            ledger.appendRun(
                TaskRunRecord(
                    uin = uin,
                    day = day,
                    taskKey = taskKey,
                    ok = ok,
                    pending = pending,
                    detail = detail,
                    durationMs = durationMs,
                ),
            )
            ServerLog.i(TAG, "uin=$uin task=$taskKey state=$nextState duration=${durationMs}ms detail=$detail")
            results += TaskExecutionResult(
                uin = uin,
                taskKey = taskKey,
                ok = ok,
                pending = pending,
                detail = detail,
                durationMs = durationMs,
            )
            executed++
        }
        if (executed == 0 && results.isNotEmpty()) {
            ServerLog.i(TAG, "uin=$uin 本轮无任务需要执行（${results.size} 项今日已完成或 0x9172 已标记完成）")
        }
        return results
    }

    /** 本轮要跑的任务；跑法见 [allowedTaskKeys]。 */
    internal fun selectedTasks(uin: String, tasksFilter: Set<String>?): List<String> {
        val allow = allowedTaskKeys(uin)
        val requested = tasksFilter?.takeIf { it.isNotEmpty() } ?: allow
        return DEFAULT_TASKS.filter { it in requested }
    }

    /** kv_state `tasks.allow.<uin>`（逗号/空格分隔）优先，其次环境变量，最后默认白名单。 */
    private fun allowedTaskKeys(uin: String): Set<String> {
        val local = ledger.getState(allowKey(uin)).orEmpty()
        if (local.isNotBlank()) return parseTaskKeys(local)
        val global = System.getenv("AUTOSININ_TASKS").orEmpty()
        if (global.isNotBlank()) return parseTaskKeys(global)
        return DEFAULT_TASKS.toSet() - MANUAL_ONLY_TASKS
    }

    internal fun parseTaskKeys(raw: String): Set<String> =
        raw.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    internal fun allowKey(uin: String): String = "tasks.allow.$uin"

    private fun executeSingle(uin: String, qqVersion: String, taskKey: String): Triple<Boolean, Boolean, String> {
        return when (taskKey) {
            "vip_sign" -> {
                val q = vipSign.query(uin, qqVersion)
                val vip = q.state?.isVip
                if (q.ok && q.state?.status == 1) {
                    Triple(true, false, "今日已签到 day=${q.state.currentDay} vip=$vip")
                } else {
                    var s = vipSign.sign(uin, qqVersion)
                    if (s.result == 2) {
                        ServerLog.i(TAG, "uin=$uin vip_sign 断签 result=2 day=${s.currentDay}，尝试重新开始周期")
                        val r = vipSign.restart(uin, qqVersion)
                        s = if (r.result == 0 || r.result == 1) {
                            vipSign.sign(uin, qqVersion)
                        } else {
                            r
                        }
                    }
                    val ok = s.ok && (s.result == 0 || s.result == 1)
                    Triple(ok, false, "result=${s.result} day=${s.currentDay} vip=$vip ${s.detail}")
                }
            }
            "daily_cards" -> {
                val r = dailySignCards.run(uin)
                Triple(r.ok, false, r.detail)
            }
            "welfare_claim" -> {
                val r = welfareClaim.claim(uin)
                val desc = listOfNotNull(r.detail, r.benefitName, r.billNo?.takeIf { it.isNotBlank() }).joinToString(" | ")
                Triple(r.ok, false, desc)
            }
            "drama" -> {
                // 0x9d3a 回包的 f1 是配置常量（实测恒为 40250），不是观看时长，
                // 不能拿它判断完成；完成状态以 0x9172 任务列表为准。
                val dramaTaskId = TASK_ID_MAP["drama"] ?: 1043
                val before = miniGameStatus.fetchAllTasks(uin)
                if (before != null && miniGameStatus.findTask(before, dramaTaskId)?.done == true) {
                    Triple(true, false, "0x9172 漫剧任务已完成（task=$dramaTaskId）")
                } else {
                    val r = dramaSso.finish(uin)
                    val after = miniGameStatus.fetchAllTasks(uin)
                    val done = after != null && miniGameStatus.findTask(after, dramaTaskId)?.done == true
                    Triple(
                        done,
                        false,
                        if (done) "0x9172 漫剧任务已标记完成（task=$dramaTaskId）"
                        else "上报已发送但 0x9172 仍未完成：${r.detail}",
                    )
                }
            }
            "publish_mood" -> {
                val r = publishTask.publishMood(uin)
                Triple(r.ok, false, r.detail)
            }
            "publish_blind_box" -> {
                val r = publishTask.publishBlindBox(uin)
                Triple(r.ok, false, r.detail)
            }
            "farm_login" -> {
                val code = miniAppCode.fetch(uin, MiniAppCode.DEFAULT_FARM_APPID)
                if (code.isNullOrBlank()) {
                    Triple(false, false, "获取农场小程序 code 失败")
                } else {
                    val r = farmGateway.login(code)
                    Triple(r.ok, false, r.detail)
                }
            }
            "video_ad" -> {
                val r = videoAdTask.run(uin)
                Triple(r.ok, r.pending, r.detail)
            }
            "add_friend" -> {
                val r = addFriendTask.run(uin)
                Triple(r.ok, r.pending, r.detail)
            }
            "feed_read" -> {
                val r = feedReadTask.run(uin)
                Triple(r.ok, r.pending, r.detail)
            }
            "yuanbao_try" -> {
                val info = miniGameStatus.fetchTask(uin, 1052, "元宝")
                if (info?.done == true) {
                    Triple(true, false, "0x9172 已完成 1052")
                } else {
                    val attr = yuanbaoAttributionTask.run(uin, info?.jumpUrl.orEmpty(), qqVersion)
                    if (!attr.ok) {
                        Triple(false, false, "元宝归因失败: ${attr.detail}")
                    } else {
                        val chat = yuanbaoChatTask.run(uin)
                        val done = runCatching { miniGameStatus.fetchTask(uin, 1052, "元宝")?.done }.getOrNull() == true
                        val remoteNote = if (done) {
                            "0x9172 已确认 done"
                        } else {
                            "0x9172 异步核验中（待对账转正）"
                        }
                        Triple(chat.ok && done, chat.ok && !done, "归因 ok; ${chat.detail}; $remoteNote")
                    }
                }
            }
            "song_exchange" -> {
                val r = songExchangeTask.run(uin)
                Triple(r.ok, r.pending, r.detail)
            }
            "novel_read" -> {
                val r = novelSession.run(uin)
                Triple(r.ok, false, r.detail)
            }
            "minigame_arena" -> {
                val r = miniGameArena.run(uin)
                Triple(r.ok, false, r.detail)
            }
            "minigame_trial" -> {
                val appId = runCatching { miniGameAdFetcher.fetchGameAppId(uin) }.getOrNull() ?: MiniGameArena.DEFAULT_APPID
                val r = miniGameSession.run(uin, appId)
                Triple(r.anyAccepted, false, "appId=$appId launch=${r.launchReported} start=${r.judgeStartOk} end=${r.judgeEndOk}")
            }
            else -> Triple(false, false, "未知任务: $taskKey")
        }
    }

    companion object {
        private const val TAG = "ENGINE"
        val DEFAULT_TASKS = listOf(
            "vip_sign",
            "daily_cards",
            "welfare_claim",
            "drama",
            "publish_mood",
            "publish_blind_box",
            "feed_read",
            "novel_read",
            "minigame_arena",
            "minigame_trial",
            "farm_login",
            "video_ad",
            "add_friend",
            "song_exchange",
            "yuanbao_try",
        )
        /** 默认不跑、只能手动 /run 触发的任务（元宝会注册账号+发消息）。 */
        val MANUAL_ONLY_TASKS = setOf("yuanbao_try")

        internal val TASK_ID_MAP = mapOf(
            "welfare_claim" to 1024,
            "vip_sign" to 1048,
            "daily_cards" to 28,
            "drama" to 1043,
            "publish_mood" to 1010,
            "publish_blind_box" to 1013,
            "feed_read" to 1019,
            "novel_read" to 1029,
            "minigame_arena" to 1045,
            "minigame_trial" to 1036,
            "farm_login" to 1037,
            "video_ad" to 1021,
            "add_friend" to 23,
            "song_exchange" to 1020,
            "yuanbao_try" to 1052,
        )
    }
}
