package io.github.luna.autosinin.server

import io.github.luna.autosinin.server.acidify.AcidifySessionManager
import io.github.luna.autosinin.server.acidify.SignHealthDto
import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TaskState
import io.github.luna.autosinin.server.core.TicketRecord
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskExecutionResult
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.github.luna.autosinin.server.core.PresenceMode
import io.github.luna.autosinin.server.core.PresenceStore
import io.github.luna.autosinin.server.pet.PetCatalogSnapshot
import io.github.luna.autosinin.server.pet.PetDayReport
import io.github.luna.autosinin.server.pet.PetFriendRef
import io.github.luna.autosinin.server.pet.PetAlert
import io.github.luna.autosinin.server.pet.PetPkRecord
import io.github.luna.autosinin.server.pet.PetRewardPoint
import io.github.luna.autosinin.server.pet.PetRewardSample
import io.github.luna.autosinin.server.pet.PetSparkDay
import io.github.luna.autosinin.server.pet.PetSparkFriendHistory
import io.github.luna.autosinin.server.pet.PetSparkSnapshot
import io.github.luna.autosinin.server.pet.PetPendingStory
import io.github.luna.autosinin.server.pet.PetPolicyConfig
import io.github.luna.autosinin.server.pet.PetRuntime
import io.github.luna.autosinin.server.pet.PetService
import io.github.luna.autosinin.server.pet.PetSchedulerStatus
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.http.content.staticFiles
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

@Serializable
data class AccountUpsertRequest(
    val uin: String,
    val nickname: String = "",
    val enabled: Boolean = true,
    val qqVersion: String = "9.3.85",
)

@Serializable
data class AccountDto(
    val uin: String,
    val nickname: String,
    val enabled: Boolean,
    val tasksEnabled: Boolean,
    val qqVersion: String,
    val updatedAt: Long,
    val online: Boolean = false,
    val doneCount: Int = 0,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val totalCount: Int = TaskEngine.DEFAULT_TASKS.size,
    val riskRestricted: Boolean = false,
    /** 非空表示该账号已熔断自动恢复，需要人工重新登录，内容是具体原因。 */
    val verifyReason: String = "",
    /** 当天随机在线窗口阶段：OFFLINE_WINDOW / ONLINE_WAITING_RUN / ONLINE_ACTIVE */
    val windowStage: String = "",
    val dailyWindow: String = "",
    /** AUTO / MANUAL_ONLINE / MANUAL_OFFLINE */
    val presenceMode: String = "AUTO",
    val windowStartAt: Long = 0,
    val windowEndAt: Long = 0,
    val windowRunAt: Long = 0,
)

@Serializable
data class TaskMetaDto(
    val key: String,
    val title: String,
    val category: String,
    val remoteTaskId: Int? = null,
)

@Serializable
data class TicketUpsertRequest(
    val domain: String,
    val pskey: String,
    val skey: String? = null,
)

@Serializable
data class TicketDto(
    val uin: String,
    val domain: String,
    val pskeyPreview: String,
    val hasSkey: Boolean,
    val updatedAt: Long,
)

@Serializable
data class ToggleTasksRequest(
    val enabled: Boolean,
)

@Serializable
data class ToggleTasksResponse(
    val ok: Boolean,
    val uin: String,
    val tasksEnabled: Boolean,
)

@Serializable
data class ProfileRefreshResponse(
    val ok: Boolean,
    val uin: String,
    val nickname: String = "",
    val detail: String = "",
)

@Serializable
data class SchedulerConfigRequest(
    val windowStart: String? = null,
    val windowEnd: String? = null,
)

@Serializable
data class QrStartRequest(
    val uin: String? = null,
)

@Serializable
data class RunTasksRequest(
    val tasks: List<String> = emptyList(),
    val force: Boolean = false,
)

@Serializable
data class PetPendingDto(
    val storyId: String,
    val kind: String,
    val kindCn: String,
    val name: String,
    val dispatchedAtMs: Long,
    val expectedEndAtMs: Long,
    val durationSec: Long,
    val external: Boolean,
    val narrative: String,
    /** 本趟是否带好友雇佣（工钱按雇佣账学习）。 */
    val hired: Boolean,
    val encouraged: Boolean,
)

@Serializable
data class PetSchedulerDto(
    val enabled: Boolean,
    val running: Boolean,
    val accountsInFlight: Int,
    val lastCycleUin: String,
    val lastCycleAtMs: Long,
    val lastCycleDetail: String,
)

@Serializable
data class PetTimelineDto(
    val atMs: Long,
    val kind: String,
    val name: String,
    val seconds: Long,
    val note: String,
)

@Serializable
data class PetOverviewDto(
    val uin: String,
    val nickname: String,
    val enabled: Boolean,
    val petId: String,
    val petName: String,
    val day: String,
    val feel: Double,
    val hunger: Double,
    val clean: Double,
    val total: Double,
    val gold: Double,
    val strength: Long,
    val intel: Long,
    val charm: Long,
    val todayWork: Int,
    val todayStudy: Int,
    val todayAdventure: Int,
    val goldStart: Long,
    val expToday: Long,
    val expCap: Long,
    val fatigueMinutes: Int,
    val minutes: Map<String, Int>,
    val timeline: List<PetTimelineDto>,
    val report: PetDayReport,
    val yesterday: PetDayReport?,
    val reports: List<PetDayReport>,
    val scheduleCursor: Int,
    val scheduleRound: Int,
    val scheduleFinished: Boolean,
    val scheduleStepCount: Map<String, Int>,
    val scheduleStepMinutes: Map<String, Int>,
    val pkExcludedUins: List<String>,
    val pkHistory: List<PetPkRecord>,
    val alerts: List<PetAlert>,
    val sparkRoster: List<PetSparkSnapshot>,
    val sparkRosterAtMs: Long,
    val sparkPokedToday: List<String>,
    val sparkHistory: List<PetSparkDay>,
    val sparkFriendHistory: List<PetSparkFriendHistory>,
    val learned: Map<String, PetRewardSample>,
    val pausedUntilMs: Long,
    val pauseReason: String,
    val friendRosterCount: Int,
    val friendRosterAtMs: Long,
    val rewardHistory: List<PetRewardPoint>,
    val advCapObserved: Int,
    val advEvLive: Double,
    val counters: Map<String, Int>,
    val rewards: Map<String, Long>,
    val pending: PetPendingDto?,
    val nextWakeAtMs: Long,
    val lastCycleAtMs: Long,
    val lastAction: String,
    val lastOutcome: String,
    val lastError: String,
    val online: Boolean,
    val windowStage: String,
    val dailyWindow: String,
    val windowEndAtMs: Long,
    val config: PetPolicyConfig,
    val catalog: PetCatalogSnapshot,
    val scheduler: PetSchedulerDto,
)

@Serializable
data class LedgerEntryDto(
    val uin: String,
    val day: String,
    val taskKey: String,
    val state: String,
    val detail: String,
    val attempts: Int,
    val updatedAt: Long,
)

@Serializable
data class TaskRunDto(
    val id: Long,
    val uin: String,
    val day: String,
    val taskKey: String,
    val ok: Boolean,
    val pending: Boolean,
    val detail: String,
    val durationMs: Long,
    val createdAt: Long,
)

@Serializable
data class HealthDto(
    val ok: Boolean,
    val day: String,
    val accounts: Int,
    val transportType: String,
)

@Serializable
data class StatusTaskDto(
    val id: Int,
    val title: String,
    val status: Int,
    val done: Boolean,
    val vipTask: Boolean,
)

@Serializable
data class SimpleOkResponse(
    val ok: Boolean = true,
    val uin: String = "",
    val domain: String = "",
)

@Serializable
data class DeleteAccountResponse(
    val deleted: Boolean,
    val uin: String,
)

@Serializable
data class ErrorResponse(
    val error: String,
)

@Serializable
data class AndroidLoginRequest(
    val uin: String,
    val password: String,
    val signUrl: String? = null,
)

@Serializable
data class AndroidVerifyRequest(
    val loginId: String,
    val code: String,
)

fun Application.configureAutoSininModule(
    ledger: AccountLedger,
    transport: ProtoTransport,
    engine: TaskEngine,
    scheduler: TaskScheduler,
    sessionManager: AcidifySessionManager? = null,
    petService: PetService? = null,
    petRuntime: PetRuntime? = null,
) {
    install(ContentNegotiation) {
        json(
            Json {
                prettyPrint = true
                ignoreUnknownKeys = true
                encodeDefaults = true
            },
        )
    }

    val staticDir = resolveStaticDir()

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

    routing {
        if (staticDir != null) {
            staticFiles("/assets", File(staticDir, "assets"))
            get("/") {
                call.respondFile(File(staticDir, "index.html"))
            }
        } else {
            get("/") {
                call.respondText(DASHBOARD_HTML, ContentType.Text.Html)
            }
        }

        get("/health") {
            call.respond(
                HealthDto(
                    ok = true,
                    day = AccountLedger.todayKey(),
                    accounts = ledger.listAccounts().size,
                    transportType = transport::class.simpleName ?: "Unknown",
                ),
            )
        }

        get("/api/tasks") {
            call.respond(TASK_CATALOG)
        }

        get("/api/accounts") {
            val today = AccountLedger.todayKey()
            val onlineSet = sessionManager?.listOnlineUins()?.toSet().orEmpty()
            val verifyReasons = sessionManager?.pendingVerifications().orEmpty()
            val list = ledger.listAccounts().map { acc ->
                val entries = ledger.listDayEntries(acc.uin, today)
                val doneCount = entries.count { it.state == TaskState.DONE }
                val pendingCount = entries.count { it.state == TaskState.PENDING }
                val failedCount = entries.count { it.state == TaskState.FAILED }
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
                    doneCount = doneCount,
                    pendingCount = pendingCount,
                    failedCount = failedCount,
                    totalCount = TaskEngine.DEFAULT_TASKS.size,
                    riskRestricted = riskRestricted,
                    verifyReason = verifyReasons[acc.uin].orEmpty(),
                    windowStage = win.stage,
                    dailyWindow = win.window,
                    presenceMode = PresenceStore(ledger).modeOf(acc.uin).name,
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
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("uin is required"))
                return@post
            }
            // 已有账号只更新请求里给的字段：每日任务开关和昵称不能被默认值冲掉
            val uin = req.uin.trim()
            val existing = ledger.getAccount(uin)
            val info = AccountInfo(
                uin = uin,
                nickname = req.nickname.trim().ifBlank { existing?.nickname.orEmpty() },
                enabled = req.enabled,
                tasksEnabled = existing?.tasksEnabled ?: true,
                qqVersion = req.qqVersion.ifBlank { "9.3.85" },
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
            val deleted = ledger.deleteAccount(uin)
            if (deleted) {
                // 只删数据库会让账号在后台继续挂机，重启后 restoreAllSessions 还会把它拉回来
                sessionManager?.forgetAccount(uin)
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
                call.respond(HttpStatusCode.NotFound, ErrorResponse("account not found"))
                return@post
            }
            val req = call.receive<TicketUpsertRequest>()
            if (req.domain.isBlank() || req.pskey.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("domain and pskey are required"))
                return@post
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
            val tasks = engine.miniGameStatus.fetchAllTasks(uin)
            if (tasks == null) {
                call.respond(HttpStatusCode.BadGateway, ErrorResponse("0x9172 status fetch failed or gateway unconfigured"))
                return@get
            }
            call.respond(tasks.map { StatusTaskDto(it.id, it.title, it.status, it.done, it.isVipTask) })
        }

        get("/api/accounts/{uin}/pet") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@get
            }
            val uin = call.parameters["uin"].orEmpty()
            val overview = svc.overview(uin)
            if (overview == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@get
            }
            call.respond(overview.toDto())
        }

        post("/api/accounts/{uin}/pet/run") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            val result = svc.runNowAsync(uin, "manual")
            call.respond(
                if (result.accepted) HttpStatusCode.Accepted else HttpStatusCode.Conflict,
                RunAcceptedResponse(result.accepted, result.message),
            )
        }

        post("/api/accounts/{uin}/pet/catalog/refresh") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val snap = svc.refreshCatalog(uin)
            if (snap == null) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse("账号离线或还没读到目录，请先上线/巡检一次"))
            } else {
                call.respond(snap)
            }
        }

        post("/api/accounts/{uin}/pet/pause") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val body = runCatching { Json.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
            val minutes = body?.get("minutes")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 60
            val reason = body?.get("reason")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (!svc.pause(uin, minutes, reason)) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            call.respond(svc.overview(uin)!!.toDto())
        }

        put("/api/accounts/{uin}/pet/friends/meta") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@put
            }
            val uin = call.parameters["uin"].orEmpty()
            val items = runCatching {
                Json.parseToJsonElement(call.receiveText()).jsonObject["friends"]!!.jsonArray.mapNotNull { e ->
                    val o = e.jsonObject
                    val u = o["uin"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (u.isBlank()) null else PetFriendRef(
                        uin = u,
                        nick = o["nick"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        petId = o["petId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        remark = o["remark"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        group = o["group"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
            }.getOrElse {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("好友备注 JSON 不合法：${it.message}"))
                return@put
            }
            if (!svc.updateFriendMeta(uin, items)) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@put
            }
            call.respond(svc.friendRoster(uin) ?: emptyList<PetFriendRef>())
        }

        get("/api/accounts/{uin}/pet/friends") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@get
            }
            val uin = call.parameters["uin"].orEmpty()
            val force = call.request.queryParameters["refresh"] == "1"
            val friends = svc.friendRoster(uin, force)
                ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
            call.respond(friends)
        }

        post("/api/accounts/{uin}/pet/spark/poke-batch") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val targets = runCatching {
                Json.parseToJsonElement(call.receiveText()).jsonObject["uins"]!!.jsonArray
                    .mapNotNull { it.jsonPrimitive.contentOrNull }
            }.getOrElse {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少 uins"))
                return@post
            }
            val count = svc.pokeSparkBatch(uin, targets)
                ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
            call.respond(mapOf("ok" to (count > 0), "count" to count))
        }

        post("/api/accounts/{uin}/pet/spark/poke") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val target = runCatching {
                Json.parseToJsonElement(call.receiveText()).jsonObject["uin"]?.jsonPrimitive?.contentOrNull
            }.getOrNull().orEmpty()
            if (target.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少好友 uin"))
                return@post
            }
            if (!svc.pokeSpark(uin, target)) {
                call.respond(HttpStatusCode.BadGateway, ErrorResponse("补踩失败（服务器拒绝或未就绪）"))
                return@post
            }
            call.respond(svc.overview(uin)!!.toDto())
        }

        post("/api/accounts/{uin}/pet/alerts/dismiss") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val id = runCatching {
                Json.parseToJsonElement(call.receiveText()).jsonObject["id"]?.jsonPrimitive?.contentOrNull
            }.getOrNull().orEmpty()
            if (id.isBlank() || !svc.dismissAlert(uin, id)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少提醒 id 或账号不存在"))
                return@post
            }
            call.respond(svc.overview(uin)!!.toDto())
        }

        post("/api/accounts/{uin}/pet/pk/unblock") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val target = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(call.receiveText())
                    .jsonObject["uin"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (!svc.unblockPk(uin, target)) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            call.respond(svc.overview(uin)!!.toDto())
        }

        get("/api/accounts/{uin}/pet/config") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@get
            }
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@get
            }
            call.respond(svc.overview(uin)?.config ?: PetPolicyConfig())
        }

        put("/api/accounts/{uin}/pet/config") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@put
            }
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@put
            }
            val body = call.receiveText()
            val updated = runCatching { svc.updateConfigJson(uin, body) }.getOrElse {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body: ${it.message}"))
                return@put
            }
            call.respond(updated)
        }

        get("/api/pet/scheduler") {
            val svc = petService
            if (svc == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
                return@get
            }
            call.respond(svc.schedulerStatus().toDto())
        }

        post("/api/accounts/{uin}/run") {
            val uin = call.parameters["uin"].orEmpty()
            val req = runCatching { call.receive<RunTasksRequest>() }.getOrDefault(RunTasksRequest())
            val filter = req.tasks.map { it.trim() }.filter { it.isNotBlank() }.toSet().ifEmpty { null }
            backgroundScope.launch {
                // 手动执行允许按需临时拉起会话，窗外跑完再收起连接
                val mgr = sessionManager
                val wasOffline = mgr != null && !mgr.isOnline(uin)
                if (wasOffline) mgr?.connect(uin)
                try {
                    engine.runAccount(uin, filter, req.force)
                } finally {
                    if (wasOffline && mgr != null && !scheduler.isInsideWindow(uin)) {
                        mgr.disconnect(uin, "manual_run_done_outside_window")
                    }
                }
            }
            call.respond(RunAcceptedResponse(true, "已开始执行，任务间有随机间隔，稍后刷新查看结果"))
        }

        patch("/api/accounts/{uin}/tasks-enabled") {
            val uin = call.parameters["uin"].orEmpty()
            val req = runCatching { call.receive<ToggleTasksRequest>() }.getOrElse {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body"))
                return@patch
            }
            if (!ledger.setTasksEnabled(uin, req.enabled)) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@patch
            }
            call.respond(ToggleTasksResponse(true, uin, req.enabled))
        }

        get("/api/accounts/{uin}/task-allowlist") {
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@get
            }
            call.respond(allowlistDto(uin))
        }

        put("/api/accounts/{uin}/task-allowlist") {
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@put
            }
            val req = runCatching { call.receive<SetTaskAllowlistRequest>() }.getOrElse {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body"))
                return@put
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
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("session manager disabled"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            mgr.disconnect(uin, "manual_api")
            call.respond(RunAcceptedResponse(true, "已断开 $uin 的长连接"))
        }

        post("/api/sessions/disconnect-all") {
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("session manager disabled"))
                return@post
            }
            val online = mgr.listOnlineUins()
            online.forEach { mgr.disconnect(it, "manual_api_all") }
            call.respond(RunAcceptedResponse(true, "已断开 ${online.size} 个账号：${online.joinToString()}"))
        }

        post("/api/accounts/{uin}/online") {
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            PresenceStore(ledger).set(uin, PresenceMode.MANUAL_ONLINE)
            val online = sessionManager?.connect(uin) == true
            val msg = if (online) "已切到手动上线并建连成功" else "已切到手动上线，但建连失败（可能需要人工登录）"
            call.respond(PresenceChangeDto(uin, PresenceMode.MANUAL_ONLINE.name, online, msg))
        }

        post("/api/accounts/{uin}/offline") {
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            PresenceStore(ledger).set(uin, PresenceMode.MANUAL_OFFLINE)
            sessionManager?.disconnect(uin, "manual_offline")
            call.respond(PresenceChangeDto(uin, PresenceMode.MANUAL_OFFLINE.name, false, "已切到手动下线并断开连接"))
        }

        post("/api/accounts/{uin}/window-mode/auto") {
            val uin = call.parameters["uin"].orEmpty()
            if (ledger.getAccount(uin) == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
                return@post
            }
            PresenceStore(ledger).set(uin, PresenceMode.AUTO)
            val online = sessionManager?.isOnline(uin) == true
            call.respond(PresenceChangeDto(uin, PresenceMode.AUTO.name, online, "已恢复自动窗口调度"))
        }

        post("/api/accounts/{uin}/renew") {
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("session manager disabled"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val ok = mgr.renewNow(uin)
            call.respond(RunAcceptedResponse(ok, if (ok) "续期成功" else "续期失败，详见日志"))
        }

        post("/api/accounts/{uin}/profile") {
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("session manager disabled"))
                return@post
            }
            val uin = call.parameters["uin"].orEmpty()
            val nickname = mgr.refreshProfile(uin)
            if (nickname == null) {
                call.respond(HttpStatusCode.BadGateway, ProfileRefreshResponse(false, uin, "", "拉取昵称失败，详见服务端日志"))
                return@post
            }
            call.respond(ProfileRefreshResponse(true, uin, nickname))
        }

        post("/api/accounts/{uin}/reconcile") {
            val uin = call.parameters["uin"].orEmpty()
            val promoted = engine.reconcilePending(uin)
            call.respond(promoted)
        }

        get("/api/sign/health") {
            val status = sessionManager?.checkSignServerHealth()
                ?: SignHealthDto(configured = false, url = "", healthy = false, detail = "AcidifySessionManager not enabled")
            call.respond(status)
        }

        post("/api/accounts/qr/start") {
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("AcidifySessionManager not enabled"))
                return@post
            }
            val req = runCatching { call.receive<QrStartRequest>() }.getOrNull()
            val state = mgr.startQrLogin(targetUin = req?.uin)
            call.respond(state)
        }

        post("/api/accounts/android/login") {
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("AcidifySessionManager not enabled"))
                return@post
            }
            val req = call.receive<AndroidLoginRequest>()
            val uinLong = req.uin.toLongOrNull()
            if (uinLong == null || uinLong <= 0L || req.password.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid uin or password"))
                return@post
            }
            call.respond(mgr.startAndroidLogin(uinLong, req.password, req.signUrl))
        }

        post("/api/accounts/android/verify") {
            val mgr = sessionManager
            if (mgr == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("AcidifySessionManager not enabled"))
                return@post
            }
            val req = call.receive<AndroidVerifyRequest>()
            if (req.loginId.isBlank() || req.code.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("loginId and code are required"))
                return@post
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
            if (state == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("qr session not found"))
            } else {
                call.respond(state)
            }
        }

        get("/api/scheduler") {
            call.respond(scheduler.status())
        }

        post("/api/scheduler/config") {
            val req = runCatching { call.receive<SchedulerConfigRequest>() }.getOrElse {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body"))
                return@post
            }
            val bad = listOfNotNull(req.windowStart, req.windowEnd)
                .filter { it.isNotBlank() }
                .firstOrNull { !TIME_PATTERN.matches(it.trim()) }
            if (bad != null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("时间格式应为 HH:mm：$bad"))
                return@post
            }
            call.respond(scheduler.setSchedule(req.windowStart, req.windowEnd))
        }

        post("/api/scheduler/run") {
            val force = call.request.queryParameters["force"]?.toBooleanStrictOrNull() ?: false
            if (scheduler.status().running) {
                call.respond(RunAcceptedResponse(false, "已在执行中，请稍后刷新查看结果"))
                return@post
            }
            backgroundScope.launch { scheduler.triggerNow(force = force) }
            call.respond(RunAcceptedResponse(true, "已开始执行全部账号，稍后刷新查看结果"))
        }

        get("/api/runs") {
            val uin = call.request.queryParameters["uin"]
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 50
            val runs = ledger.listRecentRuns(uin, limit).map {
                TaskRunDto(it.id, it.uin, it.day, it.taskKey, it.ok, it.pending, it.detail, it.durationMs, it.createdAt)
            }
            call.respond(runs)
        }

        get("/api/logs") {
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 300) ?: 100
            call.respond(ServerLog.recent(limit))
        }

        if (staticDir != null) {
            get("/{...}") {
                val tail = call.parameters.getAll("...").orEmpty().joinToString("/")
                if (tail.startsWith("api/") || tail == "api" || tail.startsWith("assets/")) {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("Not Found"))
                    return@get
                }
                val candidate = if (tail.isNotBlank()) File(staticDir, tail) else null
                if (candidate != null && candidate.canonicalPath.startsWith(staticDir.canonicalPath) && candidate.isFile) {
                    call.respondFile(candidate)
                } else {
                    val indexFile = File(staticDir, "index.html")
                    if (indexFile.exists()) {
                        call.respondFile(indexFile)
                    } else {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("Not Found"))
                    }
                }
            }
        }
    }
}

private fun resolveStaticDir(): File? {
    val candidates = listOf(
        File("/app/static"),
        File("web/dist"),
        File("../web/dist"),
    )
    return candidates.firstOrNull { File(it, "index.html").isFile }
}

@Serializable
data class TaskAllowlistDto(
    val uin: String,
    val allowed: List<String>,
    val customized: Boolean,
    val defaultAllowed: List<String>,
    val manualOnly: List<String>,
)

@Serializable
data class PresenceChangeDto(
    val uin: String,
    val presenceMode: String,
    val online: Boolean,
    val message: String,
)

@Serializable
data class SetTaskAllowlistRequest(val allowed: List<String> = emptyList())

private val TASK_CATALOG: List<TaskMetaDto> = listOf(
    TaskMetaDto("vip_sign", "会员官网连续签到奖励", "每日签到与权益", 1048),
    TaskMetaDto("daily_cards", "去日签卡打一次卡", "每日签到与权益", 28),
    TaskMetaDto("welfare_claim", "去QQ会员福利社领福利券", "每日签到与权益", 1024),
    TaskMetaDto("drama", "看10秒漫剧", "社区与内容互动", 1043),
    TaskMetaDto("publish_mood", "发布一条空间说说", "社区与内容互动", 1010),
    TaskMetaDto("publish_blind_box", "参与盲盒签并成功发布至空间", "社区与内容互动", 1013),
    TaskMetaDto("feed_read", "浏览十条空间好友动态", "社区与内容互动", 1019),
    TaskMetaDto("novel_read", "去看免费小说", "社区与内容互动", 1029),
    TaskMetaDto("minigame_arena", "创建小游戏擂台并取得成绩", "小游戏与广告", 1045),
    TaskMetaDto("minigame_trial", "体验任一款小游戏15s", "小游戏与广告", 1036),
    TaskMetaDto("farm_login", "每日登录QQ经典农场", "小游戏与广告", 1037),
    TaskMetaDto("video_ad", "完成视频任务获得加速时长", "小游戏与广告", 1021),
    TaskMetaDto("add_friend", "加一位好友", "社交关系", 23),
    TaskMetaDto("song_exchange", "听歌领金币兑换加速", "小游戏与广告", 1020),
    TaskMetaDto("yuanbao_try", "去元宝体验技能", "小游戏与广告", 1052),
)

private fun PetSchedulerStatus.toDto(): PetSchedulerDto = PetSchedulerDto(
    enabled = enabled,
    running = running,
    accountsInFlight = accountsInFlight,
    lastCycleUin = lastCycleUin,
    lastCycleAtMs = lastCycleAtMs,
    lastCycleDetail = lastCycleDetail,
)

private fun PetPendingStory.toDto(): PetPendingDto = PetPendingDto(
    storyId = storyId,
    kind = kind,
    kindCn = kindCn,
    name = name,
    dispatchedAtMs = dispatchedAtMs,
    expectedEndAtMs = expectedEndAtMs,
    durationSec = durationSec,
    external = external,
    narrative = narrative,
    hired = hired,
    encouraged = encouraged,
)

private fun io.github.luna.autosinin.server.pet.PetOverview.toDto(): PetOverviewDto = PetOverviewDto(
    uin = uin,
    nickname = nickname,
    enabled = config.enabled,
    petId = state.petId,
    petName = state.petName,
    day = state.day,
    feel = state.values.feel,
    hunger = state.values.hunger,
    clean = state.values.clean,
    total = state.values.total,
    gold = state.values.gold,
    strength = state.strength,
    intel = state.intel,
    charm = state.charm,
    todayWork = todayWork,
    todayStudy = todayStudy,
    todayAdventure = todayAdventure,
    goldStart = state.dayStartGold,
    expToday = state.dailyExpToday,
    expCap = state.dailyExpCap,
    fatigueMinutes = state.fatigueMinutes,
    minutes = state.minutesByKind,
    timeline = state.timeline.map {
        PetTimelineDto(it.atMs, it.kind, it.name, it.seconds, it.note)
    },
    report = state.report(),
    yesterday = state.yesterdayReport,
    reports = state.reportHistory,
    scheduleCursor = state.scheduleCursor,
    scheduleRound = state.scheduleRound,
    scheduleFinished = state.scheduleFinished,
    scheduleStepCount = state.scheduleStepCount,
    scheduleStepMinutes = state.scheduleStepMinutes,
    pkExcludedUins = state.pkExcludedUins,
    pkHistory = state.pkHistory,
    alerts = state.alerts,
    sparkRoster = state.sparkRoster,
    sparkRosterAtMs = state.sparkRosterAtMs,
    sparkPokedToday = state.sparkPokedToday,
    sparkHistory = state.sparkHistory,
    sparkFriendHistory = state.sparkFriendHistory,
    learned = state.rewardSamples,
    pausedUntilMs = state.pausedUntilMs,
    pauseReason = state.pauseReason,
    friendRosterCount = state.friendRoster.size,
    friendRosterAtMs = state.friendRosterAtMs,
    rewardHistory = state.rewardHistory,
    advCapObserved = state.advCapObserved,
    advEvLive = state.advEvLive,
    counters = state.counters,
    rewards = todayRewards,
    pending = state.pending?.toDto(),
    nextWakeAtMs = state.nextWakeAtMs,
    lastCycleAtMs = state.lastCycleAtMs,
    lastAction = state.lastAction,
    lastOutcome = state.lastOutcome,
    lastError = state.lastError,
    online = online,
    windowStage = windowStage,
    dailyWindow = dailyWindow,
    windowEndAtMs = windowEndAtMs,
    config = config,
    catalog = state.catalog,
    scheduler = scheduler.toDto(),
)

private val backgroundScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

@Serializable
data class RunAcceptedResponse(
    val accepted: Boolean,
    val message: String,
)

private val TIME_PATTERN = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$")

private val DASHBOARD_HTML = """
<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>autosinin-server 控制台</title>
  <style>
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; margin: 24px; background: #0f172a; color: #e2e8f0; }
    h1 { font-size: 20px; margin-bottom: 16px; }
    .card { background: #1e293b; border: 1px solid #334155; border-radius: 10px; padding: 16px; margin-bottom: 16px; }
    input, button { padding: 8px 12px; border-radius: 6px; border: 1px solid #475569; background: #0f172a; color: #e2e8f0; }
    button { background: #2563eb; border-color: #2563eb; cursor: pointer; font-weight: 600; }
    button.secondary { background: #334155; border-color: #475569; }
    table { width: 100%; border-collapse: collapse; margin-top: 10px; font-size: 13px; }
    th, td { text-align: left; padding: 8px; border-bottom: 1px solid #334155; }
    pre { background: #020617; padding: 12px; border-radius: 8px; overflow: auto; max-height: 280px; font-size: 12px; }
  </style>
</head>
<body>
  <h1>autosinin-server 控制台</h1>
  <div class="card">
    <div id="health">加载中...</div>
    <div style="margin-top:10px;display:flex;gap:8px;flex-wrap:wrap;">
      <input id="uin" placeholder="QQ号" />
      <input id="nick" placeholder="备注(可选)" />
      <button onclick="addAccount()">添加/更新账号</button>
      <button class="secondary" onclick="runAll()">全部执行</button>
      <button class="secondary" onclick="refreshAll()">刷新</button>
    </div>
  </div>
  <div class="card">
    <strong>Android 协议登录</strong> <span id="signHealth" style="font-size:12px;color:#94a3b8;margin-left:8px;">检查签名服务...</span>
    <div style="margin-top:10px;display:flex;gap:8px;flex-wrap:wrap;">
      <input id="loginUin" placeholder="QQ号" />
      <input id="loginPwd" type="password" placeholder="QQ密码" />
      <button onclick="startAndroidLogin()">登录</button>
    </div>
    <div id="loginStatus" style="margin-top:10px;font-size:13px;color:#cbd5e1;"></div>
    <div id="verifyBox" style="display:none;margin-top:10px;padding:10px;background:#0f172a;border:1px solid #475569;border-radius:8px;">
      <div id="verifyPrompt" style="font-size:13px;margin-bottom:8px;"></div>
      <div style="display:flex;gap:8px;flex-wrap:wrap;">
        <input id="verifyCode" placeholder="输入滑块 ticket 或短信验证码" style="min-width:260px;" />
        <button onclick="submitVerify()">提交验证</button>
      </div>
    </div>
  </div>
  <div class="card">
    <strong>账号列表</strong>
    <table><thead><tr><th>UIN</th><th>备注</th><th>状态</th><th>操作</th></tr></thead><tbody id="accounts"></tbody></table>
  </div>
  <div class="card">
    <strong>最近执行记录</strong>
    <table><thead><tr><th>时间</th><th>UIN</th><th>任务</th><th>结果</th><th>详情</th></tr></thead><tbody id="runs"></tbody></table>
  </div>
  <div class="card">
    <strong>服务日志</strong>
    <pre id="logs"></pre>
  </div>
<script src="https://captcha.gtimg.com/TCaptcha.js" onerror="window.__tcaptchaFailed=true"></script>
<script>
async function api(url, opts) {
  const r = await fetch(url, opts);
  const text = await r.text();
  try { return JSON.parse(text); } catch { return { error: 'HTTP ' + r.status + ': ' + (text || r.statusText) }; }
}
async function addAccount() {
  const uin = document.getElementById('uin').value.trim();
  const nickname = document.getElementById('nick').value.trim();
  if (!uin) return;
  await api('/api/accounts', { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({uin, nickname, enabled:true}) });
  refreshAll();
}
async function runOne(uin) {
  await api('/api/accounts/' + encodeURIComponent(uin) + '/run', { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify({force:false}) });
  refreshAll();
}
async function runAll() {
  await api('/api/scheduler/run', { method:'POST' });
  refreshAll();
}
let activeLoginId = null;
let loginPollTimer = null;
async function startAndroidLogin() {
  const uin = document.getElementById('loginUin').value.trim();
  const password = document.getElementById('loginPwd').value;
  if (!uin || !password) {
    document.getElementById('loginStatus').textContent = '请输入 QQ号 和 密码';
    return;
  }
  document.getElementById('verifyBox').style.display = 'none';
  document.getElementById('loginStatus').textContent = '正在发起登录...';
  const res = await api('/api/accounts/android/login', {
    method: 'POST',
    headers: {'Content-Type':'application/json'},
    body: JSON.stringify({uin, password})
  });
  if (res.error) {
    document.getElementById('loginStatus').textContent = '登录失败: ' + res.error;
    return;
  }
  activeLoginId = res.qrId;
  pollLoginState();
}
async function pollLoginState() {
  if (!activeLoginId) return;
  if (loginPollTimer) clearTimeout(loginPollTimer);
  const st = await api('/api/accounts/qr/' + encodeURIComponent(activeLoginId));
  if (st.status === 'LOGGING_IN') {
    document.getElementById('loginStatus').textContent = '正在登录 ' + (st.uin||'') + ' ...';
    document.getElementById('verifyBox').style.display = 'none';
    loginPollTimer = setTimeout(pollLoginState, 1200);
  } else if (st.status === 'NEED_CAPTCHA') {
    document.getElementById('loginStatus').textContent = '需要滑块验证（完成滑块后将自动提交）';
    document.getElementById('verifyPrompt').innerHTML = '<button onclick="openAutoCaptcha()" style="margin-right:8px;">打开滑块验证</button> <a href="' + st.url + '" target="_blank" style="color:#60a5fa;font-size:12px;">备用原链接</a>';
    window.__lastCaptchaUrl = st.url;
    document.getElementById('verifyBox').style.display = 'block';
    if (!window.__captchaShownFor || window.__captchaShownFor !== activeLoginId) {
      window.__captchaShownFor = activeLoginId;
      openAutoCaptcha();
    }
    loginPollTimer = setTimeout(pollLoginState, 2000);
  } else if (st.status === 'NEED_SMS') {
    document.getElementById('loginStatus').textContent = '需要短信验证码';
    document.getElementById('verifyPrompt').textContent = '短信验证 (' + (st.url||'') + ')，请输入收到的验证码：';
    document.getElementById('verifyBox').style.display = 'block';
    loginPollTimer = setTimeout(pollLoginState, 2000);
  } else if (st.status === 'LOGGED_IN') {
    document.getElementById('verifyBox').style.display = 'none';
    document.getElementById('loginStatus').textContent = '登录成功：' + st.uin;
    activeLoginId = null;
    refreshAll();
  } else {
    document.getElementById('verifyBox').style.display = 'none';
    document.getElementById('loginStatus').textContent = '登录失败：' + (st.error || st.status);
    activeLoginId = null;
  }
}
async function openAutoCaptcha() {
  if (!window.TencentCaptcha || !window.__lastCaptchaUrl) return;
  try {
    const u = new URL(window.__lastCaptchaUrl);
    const aid = u.searchParams.get('aid') || '16';
    const sid = u.searchParams.get('sid') || '';
    const uin = u.searchParams.get('uin') || '0';
    const cap = new window.TencentCaptcha(aid, async (res) => {
      if (res && res.ret === 0 && res.ticket) {
        document.getElementById('loginStatus').textContent = '滑块已完成，正在自动提交验证...';
        await api('/api/accounts/android/verify', {
          method: 'POST',
          headers: {'Content-Type':'application/json'},
          body: JSON.stringify({loginId: activeLoginId, code: res.ticket})
        });
        document.getElementById('verifyBox').style.display = 'none';
        pollLoginState();
      }
    }, { sid, uin });
    cap.show();
  } catch (e) {
    console.warn('TencentCaptcha init failed', e);
  }
}
async function submitVerify() {
  if (!activeLoginId) return;
  const code = document.getElementById('verifyCode').value.trim();
  if (!code) return;
  await api('/api/accounts/android/verify', {
    method: 'POST',
    headers: {'Content-Type':'application/json'},
    body: JSON.stringify({loginId: activeLoginId, code})
  });
  document.getElementById('verifyCode').value = '';
  document.getElementById('verifyBox').style.display = 'none';
  pollLoginState();
}
async function refreshAll() {
  const [h, sh, accs, runs, logs] = await Promise.all([api('/health'), api('/api/sign/health'), api('/api/accounts'), api('/api/runs?limit=20'), api('/api/logs?limit=50')]);
  document.getElementById('health').textContent = '日期: ' + h.day + ' | 账号数: ' + h.accounts + ' | Transport: ' + h.transportType;
  document.getElementById('signHealth').textContent = sh.configured ? (sh.healthy ? '签名服务正常 (' + sh.url + ')' : '签名服务异常: ' + sh.detail) : '未配置签名服务';
  document.getElementById('accounts').innerHTML = accs.map(a =>
    '<tr><td>' + a.uin + '</td><td>' + (a.nickname||'-') + '</td><td>' + (a.enabled?'启用':'停用') + '</td><td><button onclick="runOne(\'' + a.uin + '\')">执行</button></td></tr>'
  ).join('');
  document.getElementById('runs').innerHTML = runs.map(r =>
    '<tr><td>' + new Date(r.createdAt).toLocaleTimeString() + '</td><td>' + r.uin + '</td><td>' + r.taskKey + '</td><td>' + (r.ok?'OK':(r.pending?'PENDING':'FAIL')) + '</td><td>' + r.detail + '</td></tr>'
  ).join('');
  document.getElementById('logs').textContent = logs.join('\n');
}
refreshAll();
</script>
</body>
</html>
""".trimIndent()
