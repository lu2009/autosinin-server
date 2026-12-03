package io.github.luna.autosinin.server

import io.github.luna.autosinin.server.acidify.AcidifyFriendOperator
import io.github.luna.autosinin.server.acidify.AcidifySessionManager
import io.github.luna.autosinin.server.acidify.AcidifyTicketProvider
import io.github.luna.autosinin.server.acidify.AcidifyTransport
import io.github.luna.autosinin.server.core.HttpClients
import io.github.luna.autosinin.server.core.HttpGatewayProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import io.github.luna.autosinin.server.engine.DailyWindowPlanner
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.github.luna.autosinin.server.pet.PetCycleRunner
import io.github.luna.autosinin.server.pet.PetLedgerStore
import io.github.luna.autosinin.server.pet.PetRuntime
import io.github.luna.autosinin.server.pet.PetSchedulerService
import io.github.luna.autosinin.server.pet.PetService
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.io.File

fun main() {
    val port = System.getenv("AUTOSININ_PORT")?.toIntOrNull() ?: 8080
    val host = System.getenv("AUTOSININ_HOST") ?: "0.0.0.0"
    val dbPath = System.getenv("AUTOSININ_DB_PATH") ?: "data/autosinin.db"
    val sessionDir = File(System.getenv("AUTOSININ_SESSION_DIR") ?: "data/sessions")
    val signUrl = System.getenv("AUTOSININ_SIGN_URL")?.trim().orEmpty()
    val signToken = System.getenv("AUTOSININ_SIGN_TOKEN")?.trim().orEmpty()
    val httpProxy = System.getenv("AUTOSININ_HTTP_PROXY")?.trim().orEmpty()
    val protocolMode = System.getenv("AUTOSININ_PROTOCOL_MODE")?.trim()?.lowercase() ?: "android"
    val gatewayUrl = System.getenv("AUTOSININ_GATEWAY_URL")?.trim().orEmpty()
    val gatewayToken = System.getenv("AUTOSININ_GATEWAY_TOKEN")?.trim()
    val scheduleStart = System.getenv("AUTOSININ_SCHEDULE_START") ?: "00:00"
    val scheduleEnd = System.getenv("AUTOSININ_SCHEDULE_END") ?: "06:00"
    val scheduleEnabled = System.getenv("AUTOSININ_SCHEDULE_ENABLED")?.toBooleanStrictOrNull() ?: true
    val dailyWindowEnabled = System.getenv("AUTOSININ_DAILY_WINDOW_ENABLED")?.toBooleanStrictOrNull() ?: true
    val petEnabled = System.getenv("AUTOSININ_PET_ENABLED")?.toBooleanStrictOrNull() ?: true

    val ledger = SqliteAccountLedger(dbPath)
    val planner = DailyWindowPlanner(ledger)
    val presenceStore = io.github.luna.autosinin.server.core.PresenceStore(ledger)
    val sessionManager = AcidifySessionManager(
        ledger = ledger,
        sessionDir = sessionDir,
        defaultSignUrl = signUrl,
        defaultSignToken = signToken,
        httpProxy = httpProxy,
        protocolMode = protocolMode,
        windowGate = { uin ->
            when (presenceStore.modeOf(uin)) {
                io.github.luna.autosinin.server.core.PresenceMode.MANUAL_ONLINE -> true
                io.github.luna.autosinin.server.core.PresenceMode.MANUAL_OFFLINE -> false
                io.github.luna.autosinin.server.core.PresenceMode.AUTO ->
                    !dailyWindowEnabled || planner.planFor(uin).isOnlineWindow(System.currentTimeMillis())
            }
        },
    )
    sessionManager.restoreAllSessions()

    val fallbackTransport = if (gatewayUrl.isNotBlank()) {
        ServerLog.i("MAIN", "Fallback HttpGatewayProtoTransport -> $gatewayUrl")
        HttpGatewayProtoTransport(gatewayUrl, gatewayToken)
    } else {
        StubProtoTransport()
    }
    val transport = AcidifyTransport(sessionManager = sessionManager, fallback = fallbackTransport)
    val tickets = AcidifyTicketProvider(sessionManager = sessionManager, fallback = ledger)
    val friendOperator = AcidifyFriendOperator(sessionManager)

    val engine = TaskEngine(
        ledger = ledger,
        transport = transport,
        tickets = tickets,
        friendOperator = friendOperator,
        beforeRun = { uin -> sessionManager.refreshIfStale(uin) },
        accountReady = { uin -> sessionManager.isReadyForTasks(uin) },
        deviceInfo = { uin ->
            sessionManager.getBot(uin)?.sessionStore?.let {
                io.github.luna.autosinin.server.core.DeviceInfo(it.androidId, it.qimei)
            }
        },
    )
    val scheduler = TaskScheduler(
        ledger = ledger,
        engine = engine,
        planner = planner,
        windowStart = scheduleStart,
        windowEnd = scheduleEnd,
        enabled = scheduleEnabled,
        windowEnabled = dailyWindowEnabled,
        connectUin = { uin -> sessionManager.connect(uin) },
        disconnectUin = { uin, reason -> sessionManager.disconnect(uin, reason) },
        isOnlineUin = { uin -> sessionManager.isOnline(uin) },
    )
    scheduler.start()

    // —— QQ 宠物托管：独立节拍器，与主任务共用同一每日在线窗口与长连接 ——
    val petStore = PetLedgerStore(ledger)
    val petRuntime = PetRuntime(transport)
    val petWindowEndAt: (String, Long) -> Long = { uin, now ->
        if (!dailyWindowEnabled || presenceStore.modeOf(uin) != io.github.luna.autosinin.server.core.PresenceMode.AUTO) {
            0L
        } else {
            scheduler.windowStatus(uin, now).endAtMs
        }
    }
    val petRunner = PetCycleRunner(
        store = petStore,
        runtime = petRuntime,
        windowEndAt = petWindowEndAt,
        notifier = io.github.luna.autosinin.server.pet.PetWebhookNotifier::send,
    )
    val petScheduler = PetSchedulerService(
        ledger = ledger,
        store = petStore,
        executor = petRunner,
        enabled = petEnabled,
        windowActive = { uin, now ->
            when (presenceStore.modeOf(uin)) {
                io.github.luna.autosinin.server.core.PresenceMode.MANUAL_ONLINE -> true
                io.github.luna.autosinin.server.core.PresenceMode.MANUAL_OFFLINE -> false
                io.github.luna.autosinin.server.core.PresenceMode.AUTO ->
                    !dailyWindowEnabled || scheduler.isInsideWindow(uin, now)
            }
        },
        windowEndAt = petWindowEndAt,
        isOnline = { uin -> sessionManager.isOnline(uin) },
    )
    petScheduler.start()
    val petService = PetService(
        ledger = ledger,
        store = petStore,
        runner = petRunner,
        scheduler = petScheduler,
        connectUin = { uin -> sessionManager.connect(uin) },
        disconnectUin = { uin, reason -> sessionManager.disconnect(uin, reason) },
        isOnline = { uin -> sessionManager.isOnline(uin) },
        windowStage = { uin -> scheduler.windowStatus(uin).let { it.stage to it.window } },
        windowEndAt = { uin -> petWindowEndAt(uin, System.currentTimeMillis()) },
    )

    Runtime.getRuntime().addShutdownHook(
        Thread {
            petScheduler.stop()
            petService.shutdown()
            scheduler.stop()
            shutdownAutoSininBackground()
            sessionManager.shutdown()
            ledger.close()
            HttpClients.shutdown()
        },
    )

    ServerLog.i("MAIN", "Starting autosinin-server on http://$host:$port (db=$dbPath, signUrl=${signUrl.ifBlank { "none" }})")
    embeddedServer(Netty, port = port, host = host) {
        configureAutoSininModule(
            ledger = ledger,
            transport = transport,
            engine = engine,
            scheduler = scheduler,
            sessionManager = sessionManager,
            petService = petService,
            petRuntime = petRuntime,
        )
    }.start(wait = true)
}
