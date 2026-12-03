package io.github.luna.autosinin.server.acidify

import io.github.luna.autosinin.qqclient.SsoClient
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.StubProtoTransport
import kotlinx.coroutines.runBlocking

/**
 * 基于自研 Android SSO 客户端 (SsoClient.sendPacket) 的服务端 ProtoTransport 实现。
 * 若对应 uin 未在线，则回退到 fallback（如 HttpGatewayProtoTransport 或 StubProtoTransport）。
 */
class AcidifyTransport(
    private val sessionManager: AcidifySessionManager,
    private val fallback: ProtoTransport = StubProtoTransport(),
    private val timeoutMs: Long = 15_000L,
) : ProtoTransport {

    override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse =
        runBlocking { sendPbRawAsync(uin, cmd, body, trace) }

    override suspend fun sendPbRawAsync(
        uin: String,
        cmd: String,
        body: ByteArray,
        trace: String,
    ): ProtoTransport.RawResponse {
        val client = sessionManager.getBot(uin)
        if (client == null || !client.isOnline) {
            return fallback.sendPbRawAsync(uin, cmd, body, trace)
        }
        val startedAt = System.currentTimeMillis()
        val first = attemptAsync(client, cmd, body)
        if (first.code != SESSION_EXPIRED) return first

        val renewed = sessionManager.renewForRetry(uin, startedAt)
        if (!renewed) return first
        val fresh = sessionManager.getBot(uin) ?: return first
        return attemptAsync(fresh, cmd, body)
    }

    private suspend fun attemptAsync(
        client: SsoClient,
        cmd: String,
        body: ByteArray,
    ): ProtoTransport.RawResponse = runCatching {
        val rsp = client.sendPacket(cmd, body, timeoutMs)
        ProtoTransport.RawResponse(
            code = rsp.retCode,
            msg = rsp.extra,
            bytes = rsp.response,
        )
    }.getOrElse {
        ProtoTransport.RawResponse(
            code = -1,
            msg = "sso sendPacket error: ${it.javaClass.simpleName}: ${it.message}",
            bytes = null,
        )
    }

    companion object {
        private const val SESSION_EXPIRED = -10003
    }
}
