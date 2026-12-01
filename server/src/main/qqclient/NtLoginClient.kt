package io.github.luna.autosinin.qqclient

import io.github.luna.autosinin.protocol.PbEdit
import io.github.luna.autosinin.server.core.ServerLog
import java.io.ByteArrayOutputStream

/**
 * QQ 9.x 的 a1 快速登录 / 续期：
 *   SsoKeyExchange 换 AES-GCM 会话密钥 → SsoNTLoginEasyLogin 用 a1 换新票据。
 */
class NtLoginClient(private val sso: SsoClient) {

    data class Tickets(
        val a1: ByteArray,
        val a2: ByteArray,
        val d2: ByteArray,
        val d2Key: ByteArray,
    )

    sealed class Result {
        class Success(val tickets: Tickets) : Result()

        /** [rejected] 为 true 表示服务端明确拒绝了这张 a1，重试没有意义，需要人工重新登录。 */
        class Failure(
            val code: Long,
            val title: String,
            val content: String,
            val rejected: Boolean = false,
        ) : Result()
    }

    private var sessionKey: ByteArray? = null
    private var sessionTicket: ByteArray? = null
    private var sessionExpireAt: Long = 0L
    private var sessionFromCache = false
    private var cookie: String = ""

    private data class CachedSession(val key: ByteArray, val ticket: ByteArray, val expireAt: Long)

    /**
     * 复用缓存会话密钥失败时，服务端多半已经把它作废了，换一套密钥交换重试一次；
     * 全新换取仍失败说明 a1 本身不可用，不再重试（避免重复登录推高风险）。
     */
    suspend fun easyLogin(a1: ByteArray): Result {
        val first = attempt(a1)
        if (first is Result.Success) return first
        val result = first as Result.Failure

        if (!sessionFromCache) {
            sessions.remove(uinString())
            ServerLog.w(TAG, "uin=${sso.sessionStore.uin} EasyLogin 失败：${result.code} ${result.title}")
            return result
        }

        ServerLog.w(
            TAG,
            "uin=${sso.sessionStore.uin} 缓存会话密钥失效（${result.code}），重新密钥交换后重试一次",
        )
        dropSession()
        val second = attempt(a1)
        if (second is Result.Success) {
            ServerLog.i(TAG, "uin=${sso.sessionStore.uin} 重新密钥交换后 EasyLogin 成功")
            return second
        }
        val retry = second as Result.Failure
        sessions.remove(uinString())
        ServerLog.w(TAG, "uin=${sso.sessionStore.uin} EasyLogin 重试仍失败：${retry.code} ${retry.title}")
        return retry
    }

    private suspend fun attempt(a1: ByteArray): Result =
        runCatching { doEasyLogin(a1) }
            .getOrElse { Result.Failure(-1, "easyLogin exception", it.message.orEmpty()) }

    private fun dropSession() {
        sessions.remove(uinString())
        sessionKey = null
        sessionTicket = null
        sessionExpireAt = 0L
    }

    private suspend fun doEasyLogin(a1: ByteArray): Result {
        ensureKeyExchange()
        val key = sessionKey ?: error("key exchange not ready")
        val ticket = sessionTicket ?: error("session ticket missing")

        val head = bytes(
            PbEdit.bytes(1, bytes(PbEdit.bytes(1, uinString().toByteArray(Charsets.UTF_8)))),
            PbEdit.bytes(
                2,
                bytes(
                    PbEdit.bytes(1, "ANDROID".toByteArray(Charsets.UTF_8)),
                    PbEdit.bytes(2, sso.sessionStore.deviceName.toByteArray(Charsets.UTF_8)),
                    PbEdit.varintField(3, 2L),
                    PbEdit.bytes(4, sso.sessionStore.guid),
                ),
            ),
            PbEdit.bytes(
                3,
                bytes(
                    PbEdit.bytes(1, sso.appInfo.ptVersion.toByteArray(Charsets.UTF_8)),
                    PbEdit.varintField(2, sso.appInfo.appId.toLong()),
                    PbEdit.bytes(3, sso.appInfo.packageName.toByteArray(Charsets.UTF_8)),
                    PbEdit.bytes(5, sso.appInfo.qua.toByteArray(Charsets.UTF_8)),
                ),
            ),
            PbEdit.bytes(5, bytes(PbEdit.bytes(1, cookie.toByteArray(Charsets.UTF_8)))),
            PbEdit.bytes(7, bytes(PbEdit.varintField(1, 1L))),
        )

        val common = bytes(
            PbEdit.bytes(1, head),
            PbEdit.bytes(2, bytes(PbEdit.bytes(1, a1))),
        )
        val forward = bytes(
            PbEdit.bytes(1, ticket),
            PbEdit.bytes(3, NtLoginCrypto.aesGcmEncrypt(key, common)),
            PbEdit.varintField(4, 1L),
        )

        val rsp = sso.sendPacket(
            command = EASY_LOGIN_CMD,
            payload = forward,
            timeoutMs = 20_000L,
            encryptType = EncryptType.WithEmptyKey,
            allowOffline = true,
        )
        if (rsp.retCode != 0) {
            return Result.Failure(rsp.retCode.toLong(), "sso ret=${rsp.retCode}", rsp.extra)
        }

        val forwardRsp = PbReader(rsp.response)
        val buffer = forwardRsp.bytes(3) ?: return Result.Failure(-1, "empty forward response", "")
        val plain = NtLoginCrypto.aesGcmDecrypt(key, buffer)
        val commonRsp = PbReader(plain)
        val headRsp = PbReader(commonRsp.bytes(1) ?: ByteArray(0))
        val errorInfo = headRsp.bytes(4)?.let { PbReader(it) }
        val errCode = errorInfo?.varint(1) ?: 0L
        if (errCode != 0L) {
            val title = errorInfo?.bytes(2)?.toString(Charsets.UTF_8).orEmpty()
            val content = errorInfo?.bytes(3)?.toString(Charsets.UTF_8).orEmpty()
            return Result.Failure(errCode, title, content, rejected = true)
        }
        val bodyRsp = PbReader(commonRsp.bytes(2) ?: ByteArray(0))
        val tickets = PbReader(bodyRsp.bytes(1) ?: return Result.Failure(-1, "no tickets", ""))
        val a1New = tickets.bytes(3) ?: ByteArray(0)
        val a2 = tickets.bytes(4) ?: ByteArray(0)
        val d2 = tickets.bytes(5) ?: ByteArray(0)
        val d2Key = tickets.bytes(6) ?: ByteArray(0)
        if (a2.isEmpty() || d2.isEmpty()) {
            return Result.Failure(-1, "incomplete tickets", "a2=${a2.size} d2=${d2.size}")
        }
        return Result.Success(Tickets(a1New, a2, d2, d2Key))
    }

    private suspend fun ensureKeyExchange() {
        try {
            doEnsureKeyExchange()
        } catch (e: Exception) {
            sessions.remove(uinString())
            throw e
        }
    }

    private suspend fun doEnsureKeyExchange() {
        val uinKey = uinString()
        val now = System.currentTimeMillis() / 1000
        if (sessionKey == null || sessionTicket == null || now >= sessionExpireAt - 300) {
            val cached = sessions[uinKey]
            if (cached != null && now < cached.expireAt - 300) {
                sessionKey = cached.key
                sessionTicket = cached.ticket
                sessionExpireAt = cached.expireAt
                sessionFromCache = true
            }
        }
        if (sessionKey != null && sessionTicket != null && now < sessionExpireAt - 300) return

        val handle = NtLoginCrypto.generateKeyPair()
        val shared = NtLoginCrypto.sharedSecretX(handle, SERVER_PUBLIC_KEY)
        val secretPlain = bytes(
            PbEdit.bytes(1, uinString().toByteArray(Charsets.UTF_8)),
            PbEdit.bytes(2, sso.sessionStore.guid),
        )
        val secret = NtLoginCrypto.aesGcmEncrypt(shared, secretPlain)
        val timestamp = (System.currentTimeMillis() / 1000) and 0xFFFFFFFFL

        val verifyPacket = ByteArrayOutputStream().apply {
            write(handle.publicUncompressed)
            writeIntBE(1)
            write(secret)
            writeIntBE(0)
            writeIntBE(timestamp.toInt())
        }.toByteArray()
        val verifyHash = NtLoginCrypto.aesGcmEncrypt(VERIFY_HASH_KEY, NtLoginCrypto.sha256(verifyPacket))

        val request = bytes(
            PbEdit.bytes(1, handle.publicUncompressed),
            PbEdit.varintField(2, 1L),
            PbEdit.bytes(3, secret),
            PbEdit.varintField(4, timestamp),
            PbEdit.bytes(5, verifyHash),
        )
        val rsp = sso.sendPacket(
            command = KEY_EXCHANGE_CMD,
            payload = request,
            timeoutMs = 20_000L,
            encryptType = EncryptType.WithEmptyKey,
            allowOffline = true,
        )
        check(rsp.retCode == 0) { "SsoKeyExchange ret=${rsp.retCode} ${rsp.extra}" }

        val reader = PbReader(rsp.response)
        val serverSecret = reader.bytes(1) ?: error("key exchange response missing secret")
        val serverPublic = reader.bytes(3) ?: error("key exchange response missing public key")
        val shared2 = NtLoginCrypto.sharedSecretX(handle, serverPublic)
        val plain = NtLoginCrypto.aesGcmDecrypt(shared2, serverSecret)
        val secretRsp = PbReader(plain)
        val key = secretRsp.bytes(1) ?: error("key exchange missing session key")
        val ticket = secretRsp.bytes(2) ?: error("key exchange missing session ticket")
        val expire = secretRsp.varint(3) ?: 0L

        sessionKey = key
        sessionTicket = ticket
        sessionExpireAt = if (expire > 1_000_000_000L) expire else (System.currentTimeMillis() / 1000) + 3600
        sessionFromCache = false
        sessions[uinKey] = CachedSession(key, ticket, sessionExpireAt)
        ServerLog.i(TAG, "uin=${sso.sessionStore.uin} key exchange ok, expire=$sessionExpireAt")
    }

    private fun uinString(): String = sso.sessionStore.uin.toString()

    private fun bytes(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (p in parts) out.write(p)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeIntBE(v: Int) {
        write((v ushr 24) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    internal class PbReader(private val buf: ByteArray) {
        private var pos = 0

        fun varint(field: Int): Long? {
            pos = 0
            while (pos < buf.size) {
                val tag = readVarint() ?: return null
                val number = (tag ushr 3).toInt()
                val wire = (tag and 7).toInt()
                if (number == field && wire == 0) return readVarint()
                if (!skip(wire)) return null
            }
            return null
        }

        fun bytes(field: Int): ByteArray? {
            pos = 0
            while (pos < buf.size) {
                val tag = readVarint() ?: return null
                val number = (tag ushr 3).toInt()
                val wire = (tag and 7).toInt()
                if (number == field && wire == 2) {
                    val len = readVarint()?.toInt() ?: return null
                    if (len < 0 || pos + len > buf.size) return null
                    val out = buf.copyOfRange(pos, pos + len)
                    pos += len
                    return out
                }
                if (!skip(wire)) return null
            }
            return null
        }

        private fun readVarint(): Long? {
            var value = 0L
            var shift = 0
            while (shift < 64) {
                if (pos >= buf.size) return null
                val b = buf[pos++].toInt() and 0xFF
                value = value or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
            }
            return null
        }

        private fun skip(wire: Int): Boolean {
            when (wire) {
                0 -> return readVarint() != null
                1 -> {
                    if (pos + 8 > buf.size) return false
                    pos += 8
                }
                2 -> {
                    val len = readVarint()?.toInt() ?: return false
                    if (len < 0 || pos + len > buf.size) return false
                    pos += len
                }
                5 -> {
                    if (pos + 4 > buf.size) return false
                    pos += 4
                }
                else -> return false
            }
            return true
        }
    }

    companion object {
        private const val TAG = "NTLOGIN"
        private val sessions = java.util.concurrent.ConcurrentHashMap<String, CachedSession>()
        private const val KEY_EXCHANGE_CMD = "trpc.login.ecdh.EcdhService.SsoKeyExchange"
        private const val EASY_LOGIN_CMD = "trpc.login.ecdh.EcdhService.SsoNTLoginEasyLogin"

        private val VERIFY_HASH_KEY =
            "e2733bf403149913cbf80c7a95168bd4ca6935ee53cd39764beebe2e007e3aee".hexToBytes()
        private val SERVER_PUBLIC_KEY =
            "049d1423332735980edabe7e9ea451b3395b6f35250db8fc56f25889f628cbae3e8e73077914071eeebc108f4e0170057792bb17aa303af652313d17c1ac815e79"
                .hexToBytes()

        private fun String.hexToBytes(): ByteArray =
            chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
