package io.github.luna.autosinin.server.routes

import io.github.luna.autosinin.qqclient.AndroidAppInfo
import io.github.luna.autosinin.server.AccountDto
import io.github.luna.autosinin.server.AccountUpsertRequest
import io.github.luna.autosinin.server.AndroidLoginRequest
import io.github.luna.autosinin.server.AndroidVerifyRequest
import io.github.luna.autosinin.server.DeleteAccountResponse
import io.github.luna.autosinin.server.ErrorResponse
import io.github.luna.autosinin.server.LedgerEntryDto
import io.github.luna.autosinin.server.PresenceChangeDto
import io.github.luna.autosinin.server.ProfileRefreshResponse
import io.github.luna.autosinin.server.QrStartRequest
import io.github.luna.autosinin.server.RunAcceptedResponse
import io.github.luna.autosinin.server.RunTasksRequest
import io.github.luna.autosinin.server.SetTaskAllowlistRequest
import io.github.luna.autosinin.server.SimpleOkResponse
import io.github.luna.autosinin.server.StatusTaskDto
import io.github.luna.autosinin.server.TaskAllowlistDto
import io.github.luna.autosinin.server.TicketDto
import io.github.luna.autosinin.server.TicketUpsertRequest
import io.github.luna.autosinin.server.ToggleTasksRequest
import io.github.luna.autosinin.server.ToggleTasksResponse
import io.github.luna.autosinin.server.acidify.AcidifySessionManager
import io.github.luna.autosinin.server.acidify.SignHealthDto
import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.PresenceMode
import io.github.luna.autosinin.server.core.PresenceStore
import io.github.luna.autosinin.server.core.TaskState
import io.github.luna.autosinin.server.core.TicketRecord
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.github.luna.autosinin.server.pet.PetRuntime
import io.github.luna.autosinin.server.pet.PetService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private suspend fun ApplicationCall.requireSessionManager(
    sessionManager: AcidifySessionManager?,
    msg: String = "session manager disabled",
): AcidifySessionManager? {
    if (sessionManager == null) {
        respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(msg))
        return null
    }
    return sessionManager
}

internal fun Route.registerAccountRoutes(
    ledger: AccountLedger,
    engine: TaskEngine,
    scheduler: TaskScheduler,
    sessionManager: AcidifySessionManager?,
    petRuntime: PetRuntime?,
    petService: PetService? = null,
    backgroundScope: CoroutineScope,
) {
    val defaultAllowedTasks: Set<String> = TaskEngine.DEFAULT_TASKS.toSet() - TaskEngine.MANUAL_ONLY_TASKS

    fun currentAllowlist(uin: String): Set<String> {
        val custom = ledger.getState(engine.allowKey(uin)).orEmpty()
        return if (custom.isNotBlank()) {
            engine.parseTaskKeys(custom).intersect(TaskEngine.DEFAULT_TASKS.toSet())
        } else {
            defaultAllowedTasks
        }
    }

    fun allowlistDto(uin: String): TaskAllowlistDto = TaskAllowlistDto(
        uin = uin,
        allowed = currentAllowlist(uin).sorted(),
        customized = ledger.getState(engine.allowKey(uin)).orEmpty().isNotBlank(),
        defaultAllowed = defaultAllowedTasks.sorted(),
        manualOnly = TaskEngine.MANUAL_ONLY_TASKS.sorted(),
    )

    get("/api/accounts") {
        val today = AccountLedger.todayKey()
        val onlineSet = sessionManager?.listOnlineUins()?.toSet().orEmpty()
        val verifyReasons = sessionManager?.pendingVerifications().orEmpty()
        val presenceStore = PresenceStore(ledger)
        val entriesByUin = ledger.listDayEntriesForDay(today)
        val list = ledger.listAccounts().map { acc ->
            val entries = entriesByUin[acc.uin].orEmpty()
            val riskRestricted = entries.any {
                it.state == TaskState.FAILED &&
                    (it.detail.contains("-10201") || it.detail.contains("Ban state", ignoreCase = true))
            }
            val win = scheduler.windowStatus(acc.uin)
            AccountDto(
                uin = acc.uin,
                nickname = acc.nickname,
                enabled = acc.enabled,
                tasksEnabled = acc.tasksEnabled,
                qqVersion = acc.qqVersion,
                updatedAt = acc.updatedAt,
                online = acc.uin in onlineSet,
                doneCount = entries.count { it.state == TaskState.DONE },
                pendingCount = entries.count { it.state == TaskState.PENDING },
                failedCount = entries.count { it.state == TaskState.FAILED },
                totalCount = TaskEngine.DEFAULT_TASKS.size,
                riskRestricted = riskRestricted,
                verifyReason = verifyReasons[acc.uin].orEmpty(),
                windowStage = win.stage,
                dailyWindow = win.window,
                presenceMode = presenceStore.modeOf(acc.uin).name,
                windowStartAt = win.startAtMs,
                windowEndAt = win.endAtMs,
                windowRunAt = win.runAtMs,
            )
        }
        call.respond(list)
    }

    post("/api/accounts") {
        val req = call.receive<AccountUpsertRequest>()
        if (req.uin.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("uin is required"))
        }
        // 已有账号只更新请求里给的字段：每日任务开关和昵称不能被默认值冲掉
        val uin = req.uin.trim()
        val existing = ledger.getAccount(uin)
        val info = AccountInfo(
            uin = uin,
            nickname = req.nickname.trim().ifBlank { existing?.nickname.orEmpty() },
            enabled = req.enabled,
            tasksEnabled = existing?.tasksEnabled ?: true,
            qqVersion = req.qqVersion.ifBlank { AndroidAppInfo.DEFAULT_QQ_VERSION },
        )
        ledger.upsertAccount(info)
        call.respond(
            HttpStatusCode.OK,
            AccountDto(
                uin = info.uin,
                nickname = info.nickname,
                enabled = info.enabled,
                tasksEnabled = info.tasksEnabled,
                qqVersion = info.qqVersion,
                updatedAt = info.updatedAt,
            ),
        )
    }

    delete("/api/accounts/{uin}") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.deleteAccount(uin)) {
            // 只删数据库会让账号在后台继续挂机，重启后 restoreAllSessions 还会把它拉回来
            sessionManager?.forgetAccount(uin)
            PresenceStore(ledger).evict(uin)
            scheduler.evictAccount(uin)
            petService?.evict(uin)
            petRuntime?.evict(uin)
            call.respond(HttpStatusCode.OK, DeleteAccountResponse(deleted = true, uin = uin))
        } else {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("account not found"))
        }
    }

    get("/api/accounts/{uin}/tickets") {
        val uin = call.parameters["uin"].orEmpty()
        val list = ledger.listTickets(uin).map {
            val preview = if (it.pskey.length <= 6) "***" else it.pskey.take(3) + "***" + it.pskey.takeLast(3)
            TicketDto(it.uin, it.domain, preview, !it.skey.isNullOrBlank(), it.updatedAt)
        }
        call.respond(list)
    }

    post("/api/accounts/{uin}/tickets") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("account not found"))
        }
        val req = call.receive<TicketUpsertRequest>()
        if (req.domain.isBlank() || req.pskey.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("domain and pskey are required"))
        }
        val rec = TicketRecord(uin = uin, domain = req.domain.trim(), pskey = req.pskey.trim(), skey = req.skey?.trim())
        ledger.upsertTicket(rec)
        call.respond(HttpStatusCode.OK, SimpleOkResponse(ok = true, uin = uin, domain = rec.domain))
    }

    get("/api/accounts/{uin}/ledger") {
        val uin = call.parameters["uin"].orEmpty()
        val day = call.request.queryParameters["day"]?.takeIf { it.isNotBlank() } ?: AccountLedger.todayKey()
        val entries = ledger.listDayEntries(uin, day).map {
            LedgerEntryDto(it.uin, it.day, it.taskKey, it.state.name, it.detail, it.attempts, it.updatedAt)
        }
        call.respond(entries)
    }

    get("/api/accounts/{uin}/status") {
        val uin = call.parameters["uin"].orEmpty()
        val tasks = withContext(Dispatchers.IO) { engine.miniGameStatus.fetchAllTasks(uin) }
            ?: return@get call.respond(HttpStatusCode.BadGateway, ErrorResponse("0x9172 status fetch failed or gateway unconfigured"))
        call.respond(tasks.map { StatusTaskDto(it.id, it.title, it.status, it.done, it.isVipTask) })
    }

    post("/api/accounts/{uin}/run") {
        val uin = call.parameters["uin"].orEmpty()
        val req = runCatching { call.receive<RunTasksRequest>() }.getOrDefault(RunTasksRequest())
        val filter = req.tasks.map { it.trim() }.filter { it.isNotBlank() }.toSet().ifEmpty { null }
        backgroundScope.launch {
            // 手动执行允许按需临时拉起会话，窗外跑完再收起连接
            val mgr = sessionManager
            val wasOffline = mgr != null && !mgr.isOnline(uin)
            if (wasOffline) mgr.connectAsync(uin)
            try {
                engine.runAccount(uin, filter, req.force)
            } finally {
                if (wasOffline && !scheduler.isInsideWindow(uin)) {
                    mgr.disconnect(uin, "manual_run_done_outside_window")
                }
            }
        }
        call.respond(RunAcceptedResponse(true, "已开始执行，任务间有随机间隔，稍后刷新查看结果"))
    }

    patch("/api/accounts/{uin}/tasks-enabled") {
        val uin = call.parameters["uin"].orEmpty()
        val req = runCatching { call.receive<ToggleTasksRequest>() }.getOrElse {
            return@patch call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body"))
        }
        if (!ledger.setTasksEnabled(uin, req.enabled)) {
            return@patch call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(ToggleTasksResponse(true, uin, req.enabled))
    }

    get("/api/accounts/{uin}/task-allowlist") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(allowlistDto(uin))
    }

    put("/api/accounts/{uin}/task-allowlist") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@put call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        val req = runCatching { call.receive<SetTaskAllowlistRequest>() }.getOrElse {
            return@put call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body"))
        }
        val normalized = req.allowed
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
            .intersect(TaskEngine.DEFAULT_TASKS.toSet())
        val effective = if (normalized.isEmpty()) defaultAllowedTasks else normalized
        ledger.setState(
            engine.allowKey(uin),
            if (effective == defaultAllowedTasks) "" else effective.joinToString(","),
        )
        call.respond(allowlistDto(uin))
    }

    post("/api/accounts/{uin}/disconnect") {
        val mgr = call.requireSessionManager(sessionManager) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        petService?.stopAdSweep(uin)
        mgr.disconnect(uin, "manual_api")
        call.respond(RunAcceptedResponse(true, "已断开 $uin 的长连接"))
    }

    post("/api/sessions/disconnect-all") {
        val mgr = call.requireSessionManager(sessionManager) ?: return@post
        val online = mgr.listOnlineUins()
        online.forEach { mgr.disconnect(it, "manual_api_all") }
        call.respond(RunAcceptedResponse(true, "已断开 ${online.size} 个账号：${online.joinToString()}"))
    }

    post("/api/accounts/{uin}/online") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        PresenceStore(ledger).set(uin, PresenceMode.MANUAL_ONLINE)
        val online = sessionManager?.connectAsync(uin) == true
        val msg = if (online) "已切到手动上线并建连成功" else "已切到手动上线，但建连失败（可能需要人工登录）"
        call.respond(PresenceChangeDto(uin, PresenceMode.MANUAL_ONLINE.name, online, msg))
    }

    post("/api/accounts/{uin}/offline") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        PresenceStore(ledger).set(uin, PresenceMode.MANUAL_OFFLINE)
        petService?.stopAdSweep(uin)
        sessionManager?.disconnect(uin, "manual_offline")
        call.respond(PresenceChangeDto(uin, PresenceMode.MANUAL_OFFLINE.name, false, "已切到手动下线并断开连接"))
    }

    post("/api/accounts/{uin}/window-mode/auto") {
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        PresenceStore(ledger).set(uin, PresenceMode.AUTO)
        val online = sessionManager?.isOnline(uin) == true
        call.respond(PresenceChangeDto(uin, PresenceMode.AUTO.name, online, "已恢复自动窗口调度"))
    }

    post("/api/accounts/{uin}/renew") {
        val mgr = call.requireSessionManager(sessionManager) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val ok = mgr.renewNow(uin)
        call.respond(RunAcceptedResponse(ok, if (ok) "续期成功" else "续期失败，详见日志"))
    }

    post("/api/accounts/{uin}/profile") {
        val mgr = call.requireSessionManager(sessionManager) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val nickname = mgr.refreshProfile(uin)
            ?: return@post call.respond(
                HttpStatusCode.BadGateway,
                ProfileRefreshResponse(false, uin, "", "拉取昵称失败，详见服务端日志"),
            )
        call.respond(ProfileRefreshResponse(true, uin, nickname))
    }

    post("/api/accounts/{uin}/reconcile") {
        val uin = call.parameters["uin"].orEmpty()
        call.respond(withContext(Dispatchers.IO) { engine.reconcilePending(uin) })
    }

    get("/api/sign/health") {
        val status = withContext(Dispatchers.IO) {
            sessionManager?.checkSignServerHealth()
                ?: SignHealthDto(configured = false, url = "", healthy = false, detail = "AcidifySessionManager not enabled")
        }
        call.respond(status)
    }

    post("/api/accounts/qr/start") {
        val mgr = call.requireSessionManager(sessionManager, "AcidifySessionManager not enabled") ?: return@post
        val req = runCatching { call.receive<QrStartRequest>() }.getOrNull()
        call.respond(mgr.startQrLogin(targetUin = req?.uin))
    }

    post("/api/accounts/android/login") {
        val mgr = call.requireSessionManager(sessionManager, "AcidifySessionManager not enabled") ?: return@post
        val req = call.receive<AndroidLoginRequest>()
        val uinLong = req.uin.toLongOrNull()
        if (uinLong == null || uinLong <= 0L || req.password.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid uin or password"))
        }
        call.respond(mgr.startAndroidLogin(uinLong, req.password, req.signUrl))
    }

    post("/api/accounts/android/verify") {
        val mgr = call.requireSessionManager(sessionManager, "AcidifySessionManager not enabled") ?: return@post
        val req = call.receive<AndroidVerifyRequest>()
        if (req.loginId.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("loginId is required"))
        }
        val ok = mgr.submitVerification(req.loginId, req.code)
        if (!ok) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("no pending verification for loginId"))
        } else {
            call.respond(mapOf("ok" to true))
        }
    }

    get("/api/accounts/qr/{qrId}") {
        val qrId = call.parameters["qrId"].orEmpty()
        val state = sessionManager?.getQrState(qrId)
            ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("qr session not found"))
        call.respond(state)
    }
}
