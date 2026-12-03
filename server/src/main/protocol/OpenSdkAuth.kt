package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.qqclient.AndroidAppInfo
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import java.io.ByteArrayOutputStream

/**
 * Android QQ 原生 OpenSDK SSO 授权：ConnAuthSvr.sdk_auth_api。
 * 复用现有 D2Auth 长连接，直接换取第三方 App 的 access_token 与 openid。
 */
class OpenSdkAuth(private val transport: ProtoTransport) {

    data class AuthResult(
        val ok: Boolean,
        val ret: Long,
        val msg: String,
        val accessToken: String = "",
        val openId: String = "",
        val payToken: String = "",
        val expiresIn: Long = 0L,
    )

    fun authorize(
        uin: String,
        appId: Long,
        signMd5Lower: String,
        pkgName: String,
        openApis: List<Long> = listOf(1010L, 1030L),
        qqVersion: String = AndroidAppInfo.DEFAULT_QQ_VERSION,
    ): AuthResult {
        val body = buildAuthorizeRequest(
            appId = appId,
            signMd5Lower = signMd5Lower.lowercase(),
            pkgName = pkgName,
            openApis = openApis,
            qqVersion = qqVersion,
        )
        val trace = "${uin}_opensdk_auth_${appId}_${System.currentTimeMillis()}"
        val rsp = transport.sendPbRaw(uin, CMD_SDK_AUTH, body, trace)
        val raw = rsp.bytes
        if (rsp.code != 0 || raw == null || raw.isEmpty()) {
            ServerLog.w(TAG, "uin=$uin appId=$appId sso failed: ${rsp.detail}")
            return AuthResult(ok = false, ret = rsp.code.toLong(), msg = rsp.detail)
        }

        val parsed = parseAuthorizeResponse(raw)
        ServerLog.i(
            TAG,
            "uin=$uin appId=$appId ret=${parsed.ret} msg=${parsed.msg} " +
                "tokenLen=${parsed.accessToken.length} openId=${parsed.openId.take(8)}… exp=${parsed.expiresIn}",
        )
        return parsed
    }

    companion object {
        private const val TAG = "OPENSDK"
        const val CMD_SDK_AUTH = "ConnAuthSvr.sdk_auth_api"

        const val QQ_MUSIC_APP_ID = 100497308L
        const val QQ_MUSIC_PKG = "com.tencent.qqmusic"
        const val QQ_MUSIC_SIGN_MD5 = "cbd27cd7c861227d013a25b2d10f0799"

        const val YUANBAO_APP_ID = 102115491L

        internal fun buildAuthorizeRequest(
            appId: Long,
            signMd5Lower: String,
            pkgName: String,
            openApis: List<Long>,
            qqVersion: String,
        ): ByteArray {
            // sign 不是证书 MD5 本身：QQ 客户端算的是 md5(pkg + "_" + 证书MD5 + "_" + 秒级时间)
            val time = System.currentTimeMillis() / 1000L
            val sign = md5Hex("${pkgName}_${signMd5Lower.lowercase()}_$time")
            return ByteArrayOutputStream().apply {
                // 字段号来自 QQ 9.x 的 SdkAuthorize.AuthorizeRequest
                write(PbEdit.bytes(1, "token".toByteArray(Charsets.UTF_8)))              // response_type
                write(PbEdit.varintField(2, appId))                                      // client_id
                for (api in openApis) write(PbEdit.varintField(3, api))                  // openapi
                write(PbEdit.bytes(4, "openmobile_android".toByteArray(Charsets.UTF_8))) // pf
                write(PbEdit.varintField(5, 2L))                                         // need_pay = 1 (sint32 zigzag)
                write(PbEdit.bytes(6, sign.toByteArray(Charsets.UTF_8)))                 // sign
                write(PbEdit.bytes(7, "1.5.9".toByteArray(Charsets.UTF_8)))              // sdkv
                write(PbEdit.bytes(8, "android".toByteArray(Charsets.UTF_8)))            // sdkp
                write(PbEdit.varintField(9, time))                                       // time
                write(PbEdit.bytes(10, qqVersion.toByteArray(Charsets.UTF_8)))           // qqv
                write(PbEdit.bytes(11, "15".toByteArray(Charsets.UTF_8)))                // os
                write(PbEdit.varintField(16, 1L))                                        // app_type = 1
                write(PbEdit.bytes(17, pkgName.toByteArray(Charsets.UTF_8)))             // appUniqueIdentifier
                write(PbEdit.varintField(18, 1L))                                        // referer
                write(PbEdit.bytes(70, "support_110537=1&login_type=0".toByteArray(Charsets.UTF_8))) // url_encoded_data
            }.toByteArray()
        }

        internal fun md5Hex(raw: String): String {
            val digest = java.security.MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) { for (b in digest) append("%02x".format(b.toInt() and 0xff)) }
        }

        internal fun parseAuthorizeResponse(raw: ByteArray): AuthResult {
            var ret = -1L
            var msg = ""
            var accessToken = ""
            var expiresIn = 0L
            var openId = ""
            var payToken = ""

            var i = 0
            while (i < raw.size) {
                val (tag, n1) = readVarint(raw, i) ?: break
                i = n1
                val field = (tag ushr 3).toInt()
                when ((tag and 0x7L).toInt()) {
                    0 -> {
                        val (v, n2) = readVarint(raw, i) ?: break
                        i = n2
                        when (field) {
                            1 -> ret = v
                            4 -> expiresIn = v
                        }
                    }
                    1 -> i += 8
                    2 -> {
                        val (len, n2) = readVarint(raw, i) ?: break
                        val end = n2 + len.toInt()
                        if (len < 0 || end > raw.size) break
                        val str = String(raw, n2, len.toInt(), Charsets.UTF_8)
                        when (field) {
                            2 -> msg = str
                            3 -> accessToken = str
                            5 -> openId = str
                            6 -> payToken = str
                        }
                        i = end
                    }
                    5 -> i += 4
                    else -> break
                }
            }
            val ok = ret == 0L && accessToken.isNotBlank() && openId.isNotBlank()
            return AuthResult(ok, ret, msg, accessToken, openId, payToken, expiresIn)
        }

        private fun readVarint(buf: ByteArray, start: Int): Pair<Long, Int>? {
            var res = 0L
            var shift = 0
            var i = start
            while (i < buf.size && shift < 64) {
                val b = buf[i++].toInt() and 0xFF
                res = res or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return res to i
                shift += 7
            }
            return null
        }
    }
}