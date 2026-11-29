package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TicketProvider
import io.github.luna.autosinin.server.core.TicketRecord
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * QQ 音乐鉴权：OpenSdkAuth 拿票 → music.login.LoginServer.Login 换 musickey (qm_keyst)。
 */
class QqMusicAuth(
    private val transport: ProtoTransport,
    private val tickets: TicketProvider,
    private val ledger: AccountLedger,
    private val openSdkAuth: OpenSdkAuth = OpenSdkAuth(transport),
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {

    data class KeyResult(
        val ok: Boolean,
        val musicKey: String = "",
        val detail: String = "",
    )

    fun getOrRefreshMusicKey(uin: String, forceRefresh: Boolean = false): KeyResult {
        val nowSec = System.currentTimeMillis() / 1000L
        if (!forceRefresh) {
            val cachedKey = tickets.pskey(uin, DOMAIN_QM_KEYST)
            val expSec = ledger.getState(expireKey(uin))?.toLongOrNull() ?: 0L
            if (!cachedKey.isNullOrBlank() && expSec > nowSec + 300L) {
                return KeyResult(ok = true, musicKey = cachedKey, detail = "命中缓存 musickey")
            }
        }

        val auth = openSdkAuth.authorize(
            uin = uin,
            appId = OpenSdkAuth.QQ_MUSIC_APP_ID,
            signMd5Lower = OpenSdkAuth.QQ_MUSIC_SIGN_MD5,
            pkgName = OpenSdkAuth.QQ_MUSIC_PKG,
        )
        if (!auth.ok || auth.accessToken.isBlank() || auth.openId.isBlank()) {
            return KeyResult(
                ok = false,
                detail = "OpenSdkAuth 失败 ret=${auth.ret} msg=${auth.msg}",
            )
        }

        val uinLong = uin.toLongOrNull() ?: 0L
        val expIn = if (auth.expiresIn > 0L) auth.expiresIn else 5_184_000L
        val loginParam = JSONObject()
            .put("openid", auth.openId)
            .put("access_token", auth.accessToken)
            .put("loginMode", 2)
            .put("expired_in", expIn)
        val body = buildLoginBody(uinLong, loginParam)
        val sign = zzc(body)
        val url = "$MUSICS_URL?_=${System.currentTimeMillis()}&sign=$sign"

        val respText = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Referer", "https://y.qq.com/")
                .header("Origin", "https://y.qq.com")
                .header("User-Agent", UA_MUSIC)
                .post(body.toRequestBody(FORM_TYPE))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return KeyResult(false, detail = "LoginServer HTTP ${resp.code}")
                }
                resp.body?.string().orEmpty()
            }
        }.getOrElse {
            return KeyResult(false, detail = "LoginServer 请求异常: ${it.message}")
        }

        val req0 = runCatching { JSONObject(respText).optJSONObject("req_0") }.getOrNull()
        val code = req0?.optInt("code", -1) ?: -1
        val data = req0?.optJSONObject("data")
        val musicKey = data?.optString("musickey").orEmpty()
            .ifBlank { data?.optString("qm_keyst").orEmpty() }
        if (code != 0 || musicKey.isBlank()) {
            ServerLog.w(TAG, "uin=$uin LoginServer 失败 code=$code body=${respText.take(240)}")
            return KeyResult(false, detail = "LoginServer code=$code，未拿到 musickey")
        }

        val actualExpSec = data?.optLong("expired_in", 0L)?.takeIf { it > 0L } ?: expIn
        val expireAtSec = nowSec + actualExpSec
        ledger.upsertTicket(
            TicketRecord(
                uin = uin,
                domain = DOMAIN_QM_KEYST,
                pskey = musicKey,
            ),
        )
        ledger.setState(expireKey(uin), expireAtSec.toString())
        ServerLog.i(TAG, "uin=$uin musickey 已更新 len=${musicKey.length} expireAtSec=$expireAtSec")
        return KeyResult(ok = true, musicKey = musicKey, detail = "换取 musickey 成功")
    }

    private fun expireKey(uin: String): String = "qqmusic.qm_keyst.expire_at.$uin"

    companion object {
        private const val TAG = "QQMUSIC_AUTH"
        const val DOMAIN_QM_KEYST = "qqmusic.qm_keyst"
        private const val MUSICS_URL = "https://u6.y.qq.com/cgi-bin/musics.fcg"
        private const val UA_MUSIC = "QQMusic 20090008(android 15)"
        private val FORM_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

        private val P1_IDX = intArrayOf(23, 14, 6, 36, 16, 7, 19)
        private val P2_IDX = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5)
        private val MASK = intArrayOf(
            89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
            186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
        )

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()

        internal fun buildLoginBody(uin: Long, param: JSONObject): String {
            val comm = JSONObject()
                .put("g_tk", 5381L)
                .put("uin", uin)
                .put("format", "json")
                .put("inCharset", "utf-8")
                .put("outCharset", "utf-8")
                .put("notice", 0)
                .put("platform", "h5")
                .put("needNewCode", 1)
                .put("ct", 23)
                .put("cv", 0)
                .put("tmeLoginType", 2)
            val req0 = JSONObject()
                .put("module", "music.login.LoginServer")
                .put("method", "Login")
                .put("param", param)
            return JSONObject().put("comm", comm).put("req_0", req0).toString()
        }

        internal fun zzc(payload: String): String {
            val digest = MessageDigest.getInstance("SHA-1").digest(payload.toByteArray(Charsets.UTF_8))
            val h = buildString(digest.size * 2) {
                for (b in digest) append("%02X".format(b.toInt() and 0xff))
            }
            val p1 = buildString(P1_IDX.size) { for (i in P1_IDX) append(h[i]) }
            val p2 = buildString(P2_IDX.size) { for (i in P2_IDX) append(h[i]) }
            val p3 = ByteArray(MASK.size) { i ->
                val byteVal = h.substring(i * 2, i * 2 + 2).toInt(16)
                (MASK[i] xor byteVal).toByte()
            }
            val b64 = Base64.getEncoder().encodeToString(p3)
                .replace("\\", "").replace("/", "").replace("+", "").replace("=", "")
            return ("zzc$p1$b64$p2").lowercase()
        }
    }
}