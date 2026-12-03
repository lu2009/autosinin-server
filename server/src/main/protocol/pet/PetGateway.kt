package io.github.luna.autosinin.protocol.pet

import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog

/**
 * 宠物协议传输网关：把原 Android 项目 `QQPetBridge`（宿主进程内反射发包）替换为服务端的
 * [ProtoTransport]（SsoClient / Unidbg 签名后的 OIDB 直发）。
 *
 * 与原实现的差异只在“包壳”：
 *  - 原 QQPetBridge 拿到的是**已剥 OIDB 信封的业务 body**，`code` 直接是业务错误码；
 *  - 服务端 `sendOidb` 发的是 `{1:cmd,2:serviceType,4:body,6:platform}` 信封，回包同样是信封
 *    （`3=业务 retcode`，`4=业务 body`），所以这里统一拆一次信封。
 *
 * 读/写语义照搬原项目：
 *  - [read] 可短间隔重试（读命令幂等）；
 *  - [writeOnce] 严格 one-shot：空回包/超时不重发，靠后续状态查询或状态差判效；
 *  - 业务错误码（如 135075 petId 失效、150 子命令错误）以 [PetServerError] 抛出，供上层分类处理。
 */
class PetGateway(
    private val transport: ProtoTransport,
    private val readRetries: Int = 3,
    private val readRetryDelayMs: Long = 350L,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val log: (String) -> Unit = { ServerLog.i(TAG, it) },
    private val retryDelayMs: Long? = null,
) {

    open class PetProtocolException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

    /** 无回包/传输失败/服务器未就绪：可等下一轮再试。 */
    class PetNotReady(message: String, cause: Throwable? = null) : PetProtocolException(message, cause)

    /** 服务器明确的业务拒绝（正数业务码，如 135075、136610、150）。 */
    class PetServerError(
        val code: Int,
        message: String,
        val responseBody: ByteArray? = null,
    ) : PetProtocolException("code=$code: $message")

    /** 直发非 OIDB 协议包（如 MobileAdv.AdvGet / MobileAdv.AdvReport）。 */
    fun sendRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse =
        transport.sendPbRaw(uin, cmd, body, trace)

    fun read(uin: String, oidb: PetOidb, body: ByteArray): ByteArray {
        var lastErr: Throwable? = null
        val attempts = readRetries.coerceAtLeast(1)
        repeat(attempts) { attempt ->
            try {
                val rsp = transport.sendOidb(
                    uin = uin,
                    cmd = oidb.command,
                    serviceType = oidb.subCommand,
                    body = body,
                    trace = "${uin}_pet_${oidb.command.toString(16)}_${System.currentTimeMillis()}",
                )
                if (rsp.code != 0) throw PetNotReady("${oidb.name} transport code=${rsp.code} ${rsp.msg}")
                val out = unwrap(rsp.bytes, oidb.name, oidb.command)
                if (out.isNotEmpty() || attempt == attempts - 1) return out
                lastErr = PetNotReady("${oidb.name} empty response")
            } catch (e: PetServerError) {
                throw e
            } catch (e: PetNotReady) {
                lastErr = e
                if (attempt == attempts - 1) throw e
            } catch (e: Throwable) {
                lastErr = e
                if (attempt == attempts - 1) {
                    throw PetNotReady("${oidb.name} read failed: ${e.javaClass.simpleName}: ${e.message}", e)
                }
            }
            val delayMs = retryDelayMs ?: readRetryDelayMs
            if (delayMs > 0L) {
                try {
                    sleeper(delayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw PetNotReady("${oidb.name} interrupted")
                }
            }
        }
        throw PetNotReady(lastErr?.message ?: "${oidb.name} read failed", lastErr)
    }

    /** 写操作一次 one-shot：空回包或传输异常不重发，由上层按状态差或历史流水判定。 */
    fun writeOnce(uin: String, oidb: PetOidb, body: ByteArray): ByteArray {
        val rsp = transport.sendOidb(
            uin = uin,
            cmd = oidb.command,
            serviceType = oidb.subCommand,
            body = body,
            trace = "${uin}_pet_w_${oidb.command.toString(16)}_${System.currentTimeMillis()}",
        )
        if (rsp.code != 0) {
            // One-shot 语义：写命令的传输失败不再重发；用可重试异常类型只是为了保留“未确认”语义，
            // 由 PetResult.write 统一归类为 Unverified。
            throw PetNotReady("${oidb.name} write transport code=${rsp.code} ${rsp.msg}")
        }
        val out = unwrap(rsp.bytes, oidb.name, oidb.command)
        if (out.isEmpty()) {
            log("uin=$uin ${oidb.name} write returned empty body (one-shot, no retry)")
        }
        return out
    }

    /**
     * 直发一条完整命令名（WebSSO / JsapiTcp 形态，如 VIP 礼包 0x9377）。
     * 请求体由调用方负责（WebSSO 是 `{1:JSON}`）；回包尽量按 OIDB 信封拆，拆不动就原样返回。
     */
    fun sendRaw(uin: String, cmd: String, body: ByteArray): ByteArray {
        val rsp = transport.sendPbRaw(uin, cmd, body, "${uin}_pet_raw_${System.currentTimeMillis()}")
        if (rsp.code < 0) {
            throw PetNotReady("$cmd transport error code=${rsp.code}: ${rsp.msg}")
        }
        if (rsp.code > 0) {
            throw PetServerError(rsp.code, "$cmd error: ${rsp.msg}", rsp.bytes)
        }
        return unwrap(rsp.bytes, cmd, throwOnBusiness = false)
    }

    /**
     * 拆 OIDB 回包信封；不是信封就当业务 body。
     * 信封特征：`f1` varint 存在 + `f4` length-delimited 存在。
     */
    private fun unwrap(
        bytes: ByteArray?,
        name: String,
        expectedCommand: Int? = null,
        throwOnBusiness: Boolean = true,
    ): ByteArray {
        if (bytes == null || bytes.isEmpty()) return ByteArray(0)
        val msg = runCatching { PetProtoCodec.parseMessage(bytes) }.getOrNull()
            ?: return bytes
        val commandField = msg[1]?.firstOrNull { it.wireType == PetProtoCodec.WIRE_VARINT }
            ?: return bytes
        // 已知命令时先校验命令号：业务 body 恰好以 f1 varint 开头也不会被误当信封。
        if (expectedCommand != null && (commandField.value as Long).toInt() != expectedCommand) return bytes
        val retcodeField = msg[3]?.firstOrNull { it.wireType == PetProtoCodec.WIRE_VARINT }
        val bodyField = msg[4]?.firstOrNull { it.wireType == PetProtoCodec.WIRE_LEN }
        // 信封至少要有 retcode 或 body；两者都没有就只是同形的业务 body。
        if (retcodeField == null && bodyField == null) return bytes
        val retcode = (retcodeField?.value as? Long)?.toInt() ?: 0
        val body = bodyField?.value as? ByteArray
        val errMsg = PetProtoCodec.firstString(msg, 5).trim()
        if (retcode != 0 && throwOnBusiness) {
            val detail = if (errMsg.isNotEmpty()) "$name oidb retcode=$retcode: $errMsg" else "$name oidb retcode=$retcode"
            throw PetServerError(retcode, detail, body)
        }
        return body ?: ByteArray(0)
    }

    companion object {
        private const val TAG = "PET_GW"
    }
}
