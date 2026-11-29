package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog

/**
 * 自身资料查询：OidbSvcTrpcTcp.0xfe1_2。
 *
 * 优先按 uid 查询（服务端已不接受 uin，返回 oidb 316 "one of uid/openid is invalid"）。
 * 请求体 = 1:uid|uin 2:0 3:重复{1:字段号}，按 uin 查询时末尾补 12:1；
 * 响应体 = 1:用户{1:uid 2:属性表{2:重复{1:字段号 2:值}}} 3:uin，字段 20002 即昵称。
 */
class SelfProfile(private val transport: ProtoTransport) {

    data class Profile(val uin: String, val nickname: String)

    fun fetch(uin: String, uid: String = ""): Profile? {
        val uinLong = uin.trim().toLongOrNull()
        val attempts = buildList {
            if (uid.isNotBlank()) add(uidBody(uid))
            if (uinLong != null) add(uinBody(uinLong))
        }
        val last = attempts.lastIndex
        for ((index, body) in attempts.withIndex()) {
            val profile = request(uin, body, quiet = index != last)
            if (profile != null) return profile
        }
        return null
    }

    private fun request(uin: String, body: ByteArray, quiet: Boolean = false): Profile? {
        val rsp = transport.sendOidb(
            uin = uin,
            cmd = CMD,
            serviceType = SERVICE_TYPE,
            body = body,
            trace = "${uin}_selfprofile_${System.currentTimeMillis()}",
        )
        val raw = rsp.bytes
        if (raw == null) {
            if (!quiet) ServerLog.w(TAG, "uin=$uin self profile 无响应：${rsp.detail}")
            return null
        }

        val fields = parseFields(raw)
        val code = fields.firstOrNull { it.number == ERROR_CODE_FIELD && it.wire == WIRE_VARINT }?.varint ?: -1L
        val payload = fields.firstOrNull { it.number == BODY_FIELD && it.wire == WIRE_BYTES }?.payload
        if (code != 0L || payload == null) {
            if (!quiet) {
                ServerLog.w(
                    TAG,
                    "uin=$uin self profile 失败：oidbCode=$code msg=${rsp.msg} len=${raw.size} head=${raw.copyOf(minOf(raw.size, 64)).toHex()}",
                )
            }
            return null
        }

        val bodyFields = parseFields(payload)
        val nickname = nicknameOfContainer(bodyFields)
            ?: bodyFields
                .filter { it.number == USER_ENTRY_FIELD && it.wire == WIRE_BYTES }
                .firstNotNullOfOrNull { nicknameOfContainer(parseFields(it.payload)) }
        val resolvedUin = bodyFields.firstOrNull { it.number == RESPONSE_UIN_FIELD && it.wire == WIRE_VARINT }?.varint?.toString()

        if (nickname.isNullOrBlank()) {
            if (!quiet) {
                ServerLog.w(
                    TAG,
                    "uin=$uin self profile 未返回昵称（len=${raw.size}）head=${payload.copyOf(minOf(payload.size, 120)).toHex()}",
                )
            }
            return null
        }
        ServerLog.i(TAG, "uin=$uin self profile 昵称=$nickname")
        return Profile(resolvedUin ?: uin, nickname)
    }

    private fun uinBody(uin: Long): ByteArray =
        PbEdit.varintField(1, uin) +
            PbEdit.varintField(2, 0L) +
            keyList() +
            PbEdit.varintField(UIN_FLAG_FIELD, 1L)

    private fun uidBody(uid: String): ByteArray =
        PbEdit.bytes(1, uid.toByteArray(Charsets.UTF_8)) +
            PbEdit.varintField(2, 0L) +
            keyList()

    private fun keyList(): ByteArray =
        KEYS.fold(ByteArray(0)) { acc, key -> acc + PbEdit.bytes(3, PbEdit.varintField(1, key.toLong())) }

    private fun nicknameOfContainer(fields: List<PbField>): String? {
        val properties = fields.firstOrNull { it.number == PROPERTIES_FIELD && it.wire == WIRE_BYTES }?.payload
            ?: return null
        return parseFields(properties)
            .filter { it.number == PROPERTY_ENTRY_FIELD && it.wire == WIRE_BYTES }
            .firstNotNullOfOrNull { nicknameOf(it.payload) }
    }

    private fun nicknameOf(property: ByteArray): String? {
        val fields = parseFields(property)
        val key = fields.firstOrNull { it.number == 1 && it.wire == WIRE_VARINT }?.varint ?: return null
        if (key != NICKNAME_FIELD) return null
        return fields.firstOrNull { it.number == 2 && it.wire == WIRE_BYTES }
            ?.payload
            ?.toString(Charsets.UTF_8)
            ?.trim()
            ?.ifEmpty { null }
    }

    private data class PbField(val number: Int, val wire: Int, val varint: Long, val payload: ByteArray)

    private fun parseFields(bytes: ByteArray): List<PbField> {
        val out = ArrayList<PbField>()
        var idx = 0
        while (idx < bytes.size) {
            val (tag, afterTag) = readVarint(bytes, idx) ?: return out
            idx = afterTag
            val number = (tag ushr 3).toInt()
            when ((tag and 0x07).toInt()) {
                WIRE_VARINT -> {
                    val (value, afterValue) = readVarint(bytes, idx) ?: return out
                    idx = afterValue
                    out.add(PbField(number, WIRE_VARINT, value, ByteArray(0)))
                }
                WIRE_I64 -> {
                    if (idx + 8 > bytes.size) return out
                    out.add(PbField(number, WIRE_I64, 0L, bytes.copyOfRange(idx, idx + 8)))
                    idx += 8
                }
                WIRE_BYTES -> {
                    val (len, afterLen) = readVarint(bytes, idx) ?: return out
                    val end = afterLen + len.toInt()
                    if (len < 0 || end > bytes.size) return out
                    out.add(PbField(number, WIRE_BYTES, 0L, bytes.copyOfRange(afterLen, end)))
                    idx = end
                }
                WIRE_I32 -> {
                    if (idx + 4 > bytes.size) return out
                    out.add(PbField(number, WIRE_I32, 0L, bytes.copyOfRange(idx, idx + 4)))
                    idx += 4
                }
                else -> return out
            }
        }
        return out
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Long, Int>? {
        var value = 0L
        var shift = 0
        var idx = start
        while (idx < bytes.size && shift <= 63) {
            val b = bytes[idx++].toInt() and 0xff
            value = value or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return value to idx
            shift += 7
        }
        return null
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG = "PROFILE"
        private const val CMD = 0xfe1
        private const val SERVICE_TYPE = 2

        private const val NICKNAME_FIELD = 20002L
        private val KEYS = intArrayOf(20002)

        private const val WIRE_VARINT = 0
        private const val WIRE_I64 = 1
        private const val WIRE_BYTES = 2
        private const val WIRE_I32 = 5

        private const val ERROR_CODE_FIELD = 3
        private const val BODY_FIELD = 4
        private const val PROPERTIES_FIELD = 2
        private const val PROPERTY_ENTRY_FIELD = 2
        private const val RESPONSE_UIN_FIELD = 3
        private const val USER_ENTRY_FIELD = 1
        private const val UIN_FLAG_FIELD = 12
    }
}
