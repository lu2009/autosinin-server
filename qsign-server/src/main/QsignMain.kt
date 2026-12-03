package io.github.luna.autosinin.qsign

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.File
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class QsignHealth(
    val ok: Boolean,
    val libfekitExists: Boolean,
    val totalSigns: Long = 0,
    val failedSigns: Long = 0,
    val avgSignMs: Long = 0,
)

@Serializable
data class SignRequest(
    val uin: Long,
    val cmd: String,
    val buffer: String,
    val guid: String = "",
    val seq: Int = 0,
    val version: String = "",
    val qua: String = "",
)

@Serializable
data class SignValue(
    val sign: String,
    val token: String,
    val extra: String,
)

@Serializable
data class EnergyRequest(
    val uin: Long,
    val data: String,
    val guid: String = "",
    val ver: String = "",
    val version: String = "",
    val qua: String = "",
)

@Serializable
data class DebugXwidRequest(
    val uin: Long,
    val data: String,
    val guid: String = "",
    val version: String = "",
    val qua: String = "",
)

@Serializable
data class QsignResponse<T>(
    val code: Int,
    val msg: String,
    val data: T? = null,
)

private val qsignLogger = LoggerFactory.getLogger("qsign-server")

fun Application.qsignModule(emulator: FekitEmulator?, fekitExists: Boolean) {
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    val totalSigns = AtomicLong(0)
    val failedSigns = AtomicLong(0)
    val totalSignMs = AtomicLong(0)

    // Unidbg / Dynarmic 单实例非线程安全，所有原生签名调用必须串行化
    val emuMutex = Mutex()
    suspend fun <T> withEmu(block: () -> T): T = emuMutex.withLock {
        withContext(Dispatchers.IO) { block() }
    }
    routing {
        get("/health") {
            val status = if (emulator != null) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable
            val count = totalSigns.get()
            val avg = if (count > 0) totalSignMs.get() / count else 0L
            call.respond(
                status,
                QsignHealth(
                    ok = emulator != null,
                    libfekitExists = fekitExists,
                    totalSigns = count,
                    failedSigns = failedSigns.get(),
                    avgSignMs = avg,
                ),
            )
        }
        post("/sign") {
            val emu = emulator ?: return@post call.respond(
                HttpStatusCode.ServiceUnavailable,
                QsignResponse<SignValue>(code = -1, msg = "libfekit.so not loaded"),
            )
            val result = runCatching {
                val req = call.receive<SignRequest>()
                val t0 = System.currentTimeMillis()
                val out = withEmu {
                    emu.sign(
                        uin = req.uin.toString(),
                        cmd = req.cmd,
                        buffer = hexToBytes(req.buffer),
                        seq = req.seq,
                        quaOverride = req.qua.ifBlank { null },
                        guidOverride = req.guid.ifBlank { null },
                    )
                }
                val cost = System.currentTimeMillis() - t0
                totalSigns.incrementAndGet()
                totalSignMs.addAndGet(cost)
                qsignLogger.info("[/sign] uin={} cmd={} seq={} qua={} signLen={} tokenLen={} extraLen={} ms={}", req.uin, req.cmd, req.seq, req.qua, out.sign.size, out.token.size, out.extra.size, cost)
                SignValue(sign = out.sign.toHex(), token = out.token.toHex(), extra = out.extra.toHex())
            }
            result.fold(
                onSuccess = { call.respond(HttpStatusCode.OK, QsignResponse(code = 0, msg = "success", data = it)) },
                onFailure = {
                    failedSigns.incrementAndGet()
                    qsignLogger.warn("[/sign] failed: {}: {}", it.javaClass.simpleName, it.message)
                    call.respond(HttpStatusCode.OK, QsignResponse<SignValue>(code = -1, msg = describe(it)))
                },
            )
        }
        post("/energy") {
            val emu = emulator ?: return@post call.respond(
                HttpStatusCode.ServiceUnavailable,
                QsignResponse<String>(code = -1, msg = "libfekit.so not loaded"),
            )
            val result = runCatching {
                val req = call.receive<EnergyRequest>()
                val t0 = System.currentTimeMillis()
                val payload = decodeHexOrUtf8(req.data)
                val out = withEmu {
                    emu.energy(
                        uin = req.uin.toString(),
                        salt = req.ver,
                        data = payload,
                        guidOverride = req.guid.ifBlank { null },
                    )
                }
                qsignLogger.info("[/energy] uin={} ver={} dataLen={} outLen={} ms={}", req.uin, req.ver, payload.size, out.size, System.currentTimeMillis() - t0)
                out.toHex()
            }
            result.fold(
                onSuccess = { call.respond(HttpStatusCode.OK, QsignResponse(code = 0, msg = "success", data = it)) },
                onFailure = {
                    qsignLogger.warn("[/energy] failed: {}: {}", it.javaClass.simpleName, it.message)
                    call.respond(HttpStatusCode.OK, QsignResponse<String>(code = -1, msg = describe(it)))
                },
            )
        }
        post("/get_tlv553") {
            val emu = emulator ?: return@post call.respond(
                HttpStatusCode.ServiceUnavailable,
                QsignResponse<String>(code = -1, msg = "libfekit.so not loaded"),
            )
            val result = runCatching {
                val req = call.receive<DebugXwidRequest>()
                val t0 = System.currentTimeMillis()
                val out = withEmu {
                    emu.getDebugXwid(
                        uin = req.uin.toString(),
                        data = req.data,
                        guidOverride = req.guid.ifBlank { null },
                    )
                }
                qsignLogger.info("[/get_tlv553] uin={} data={} outLen={} ms={}", req.uin, req.data, out.size, System.currentTimeMillis() - t0)
                out.toHex()
            }
            result.fold(
                onSuccess = { call.respond(HttpStatusCode.OK, QsignResponse(code = 0, msg = "success", data = it)) },
                onFailure = {
                    qsignLogger.warn("[/get_tlv553] failed: {}: {}", it.javaClass.simpleName, it.message)
                    call.respond(HttpStatusCode.OK, QsignResponse<String>(code = -1, msg = describe(it)))
                },
            )
        }
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private fun describe(e: Throwable): String = "${e.javaClass.simpleName}: ${e.message}"

private fun hexToBytes(hex: String): ByteArray {
    val clean = hex.trim()
    if (clean.isEmpty()) return ByteArray(0)
    require(clean.length % 2 == 0) { "Invalid hex length: ${clean.length}" }
    return ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

private fun decodeHexOrUtf8(value: String): ByteArray {
    val clean = value.trim()
    if (clean.isEmpty()) return ByteArray(0)
    val isHex = clean.length % 2 == 0 && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    return if (isHex) hexToBytes(clean) else clean.toByteArray(Charsets.UTF_8)
}

fun main() {
    val port = System.getenv("QSIGN_PORT")?.toIntOrNull() ?: 8081
    val fekitFile = File(System.getenv("QSIGN_FEKIT_PATH") ?: "data/qsign/libfekit.so")
    val qsecFile = File(System.getenv("QSIGN_QSEC_PATH") ?: "data/qsign/libQSec.so")
    if (!fekitFile.exists()) {
        qsignLogger.error("missing {}; please place libfekit.so and libQSec.so in data/qsign/", fekitFile.absolutePath)
    }
    val qqVersion = System.getenv("QSIGN_QQ_VERSION")?.trim()?.ifBlank { null } ?: FekitEmulator.DEFAULT_QQ_VERSION
    val qua = System.getenv("QSIGN_QUA")?.trim()?.ifBlank { null } ?: FekitEmulator.DEFAULT_QUA
    val emulator = if (fekitFile.exists()) FekitEmulator(fekitFile, qsecFile, qqVersion = qqVersion, qua = qua) else null

    embeddedServer(Netty, port = port, host = "0.0.0.0") {
        qsignModule(emulator, fekitFile.exists())
    }.start(wait = true)
}
