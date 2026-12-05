package io.github.luna.autosinin.server

import io.github.luna.autosinin.server.acidify.AcidifySessionManager
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.github.luna.autosinin.server.pet.PetRuntime
import io.github.luna.autosinin.server.pet.PetService
import io.github.luna.autosinin.server.pet.PetWebhookNotifier
import io.github.luna.autosinin.server.routes.registerAccountRoutes
import io.github.luna.autosinin.server.routes.registerPetRoutes
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.defaultForFile
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.request.path
import io.ktor.server.http.content.LocalFileContent
import io.ktor.server.http.content.staticFiles
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.minimumSize
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.lang.management.ManagementFactory
import java.security.MessageDigest

private val backgroundScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

internal fun shutdownAutoSininBackground() {
    backgroundScope.cancel()
}
private val TIME_PATTERN = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$")

fun Application.configureAutoSininModule(
    ledger: AccountLedger,
    transport: ProtoTransport,
    engine: TaskEngine,
    scheduler: TaskScheduler,
    sessionManager: AcidifySessionManager? = null,
    petService: PetService? = null,
    petRuntime: PetRuntime? = null,
    apiToken: String = System.getenv("AUTOSININ_API_TOKEN")?.trim().orEmpty(),
) {
    install(Compression) {
        gzip {
            priority = 1.0
            minimumSize(1024)
        }
    }

    install(ContentNegotiation) {
        json(
            Json {
                prettyPrint = false
                ignoreUnknownKeys = true
                encodeDefaults = true
            },
        )
    }

    if (apiToken.isNotEmpty()) {
        val expectedBytes = apiToken.toByteArray(Charsets.UTF_8)
        intercept(ApplicationCallPipeline.Plugins) {
            val reqPath = call.request.path()
            if (reqPath == "/api" || reqPath.startsWith("/api/")) {
                val auth = call.request.headers[HttpHeaders.Authorization].orEmpty()
                val provided = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
                val ok = provided.isNotEmpty() &&
                    MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), expectedBytes)
                if (!ok) {
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Unauthorized"))
                    finish()
                }
            }
        }
    }

    val staticDir = resolveStaticDir()

    routing {
        if (staticDir != null) {
            staticFiles("/assets", File(staticDir, "assets")) {
                cacheControl {
                    listOf(CacheControl.MaxAge(maxAgeSeconds = 31_536_000, visibility = CacheControl.Visibility.Public))
                }
            }
            get("/") {
                call.response.header(HttpHeaders.CacheControl, "no-cache")
                call.respondFile(File(staticDir, "index.html"))
            }
        } else {
            get("/") {
                call.respondText(
                    "autosinin-server is running. Build web/dist to serve the Web UI.",
                    ContentType.Text.Plain,
                )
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

        get("/api/metrics/runtime") {
            val runtimeMx = ManagementFactory.getRuntimeMXBean()
            val memMx = ManagementFactory.getMemoryMXBean()
            val heap = memMx.heapMemoryUsage
            val nonHeap = memMx.nonHeapMemoryUsage
            val sqlite = ledger as? SqliteAccountLedger
            val cache = petService?.cacheStats()
            call.respond(
                RuntimeMetricsDto(
                    uptimeMs = runtimeMx.uptime,
                    heapUsedMb = heap.used / (1024L * 1024L),
                    heapMaxMb = (if (heap.max > 0) heap.max else heap.committed) / (1024L * 1024L),
                    nonHeapUsedMb = nonHeap.used / (1024L * 1024L),
                    activeThreads = Thread.activeCount(),
                    totalAccounts = ledger.listAccounts().size,
                    onlineAccounts = sessionManager?.listOnlineUins()?.size ?: 0,
                    dbSizeKb = (sqlite?.dbFileSizeBytes() ?: 0L) / 1024L,
                    walSizeKb = (sqlite?.walFileSizeBytes() ?: 0L) / 1024L,
                    petConfigCacheSize = cache?.configCacheSize ?: 0,
                    petStateCacheSize = cache?.stateCacheSize ?: 0,
                    petAdSweepCacheSize = cache?.adSweepCacheSize ?: 0,
                    petAdSweepRunningCount = petService?.adSweepActiveCount() ?: 0,
                ),
            )
        }

        get("/api/tasks") {
            call.respond(TASK_CATALOG)
        }

        registerAccountRoutes(
            ledger = ledger,
            engine = engine,
            scheduler = scheduler,
            sessionManager = sessionManager,
            petRuntime = petRuntime,
            petService = petService,
            backgroundScope = backgroundScope,
        )

        registerPetRoutes(ledger = ledger, petService = petService)

        get("/api/scheduler") {
            call.respond(scheduler.status())
        }

        post("/api/scheduler/config") {
            val req = runCatching { call.receive<SchedulerConfigRequest>() }.getOrElse {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body"))
            }
            val bad = listOfNotNull(req.windowStart, req.windowEnd)
                .filter { it.isNotBlank() }
                .firstOrNull { !TIME_PATTERN.matches(it.trim()) }
            if (bad != null) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("时间格式应为 HH:mm：$bad"))
            }
            call.respond(scheduler.setSchedule(req.windowStart, req.windowEnd))
        }

        post("/api/scheduler/run") {
            val force = call.request.queryParameters["force"]?.toBooleanStrictOrNull() ?: false
            if (scheduler.status().running) {
                return@post call.respond(RunAcceptedResponse(false, "已在执行中，请稍后刷新查看结果"))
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

        post("/api/notify/test") {
            val req = runCatching { call.receive<NotifyTestRequest>() }.getOrElse { NotifyTestRequest() }
            val target = req.url.trim().ifBlank { PetWebhookNotifier.globalWebhookUrl() }
            if (target.isBlank()) {
                return@post call.respond(
                    HttpStatusCode.BadRequest,
                    NotifyTestResponse(
                        ok = false,
                        message = "未填写推送地址，且服务端未配置 AUTOSININ_SERVERCHAN_KEY / AUTOSININ_NOTIFY_WEBHOOK_URL",
                    ),
                )
            }
            val title = req.title.trim().ifBlank { "AutoSinin 推送测试" }
            val text = req.text.trim().ifBlank {
                "这是一条来自 AutoSinin 的微信/Webhook 测试消息，说明推送通道已连通。"
            }
            val (ok, msg) = PetWebhookNotifier.sendSync(target, title, text)
            call.respond(
                if (ok) HttpStatusCode.OK else HttpStatusCode.BadGateway,
                NotifyTestResponse(ok = ok, message = msg),
            )
        }

        if (staticDir != null) {
            val staticRoot = staticDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
            get("/{path...}") {
                val tail = call.parameters.getAll("path").orEmpty().joinToString("/")
                if (tail.startsWith("api/") || tail == "api" || tail.startsWith("assets/")) {
                    return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("Not Found"))
                }
                val candidate = if (tail.isNotBlank()) File(staticDir, tail) else null
                if (candidate != null && candidate.canonicalPath.startsWith(staticRoot) && candidate.isFile) {
                    if (tail == "sw.js" || tail == "index.html") {
                        call.response.header(HttpHeaders.CacheControl, "no-cache")
                    }
                    call.respond(LocalFileContent(candidate, contentType = contentTypeForStaticFile(candidate)))
                } else {
                    val indexFile = File(staticDir, "index.html")
                    if (indexFile.exists()) {
                        call.response.header(HttpHeaders.CacheControl, "no-cache")
                        call.respondFile(indexFile)
                    } else {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("Not Found"))
                    }
                }
            }
        }
    }
}

private fun contentTypeForStaticFile(file: File): ContentType = when (file.extension.lowercase()) {
    "webmanifest" -> ContentType("application", "manifest+json")
    "js", "mjs" -> ContentType.Application.JavaScript
    "svg" -> ContentType.Image.SVG
    else -> ContentType.defaultForFile(file)
}

private fun resolveStaticDir(): File? = listOf(
    File("/app/static"),
    File("web/dist"),
    File("../web/dist"),
).firstOrNull { File(it, "index.html").isFile }
