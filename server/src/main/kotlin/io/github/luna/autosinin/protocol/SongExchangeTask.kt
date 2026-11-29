package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.ServerLog
import io.github.luna.autosinin.server.core.TicketProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * 听歌领金币兑换加速（任务 1020 / taskID=1084）：
 *   1. 先看 0x9172 的 1020 是否已完成（已完成就不花金币）
 *   2. PointAccountCgi.GetBalance（comm 带 point_business="coin"）
 *   3. ExchangeCgi.QQAccelerateTaskFulfillment（{"taskID":1084}）
 *   4. 遇 1000/2000 鉴权失效自动刷新 musickey 重试一次
 *
 * 注意：1020 是「自确认」任务——安卓端 SongExchangeAction / TaskCompletion 把它列进
 * SELF_VERIFIED_IDS，0x9172 只在第 6/13 天才结算它，当天不会变 done。
 * 所以兑换 code=0 必须记为成功，不能再挂 pending，否则每轮任务都会重复花 100 金币。
 */
class SongExchangeTask(
    private val auth: QqMusicAuth,
    private val miniGameStatus: MiniGameStatus? = null,
    private val httpClient: OkHttpClient = QqMusicAuth.defaultHttpClient(),
) {

    data class Result(
        val ok: Boolean,
        val pending: Boolean,
        val detail: String,
    )

    fun run(uin: String): Result {
        val before = runCatching { miniGameStatus?.fetchTask(uin, 1020, "听歌") }.getOrNull()
        if (before?.done == true) {
            return Result(ok = true, pending = false, detail = "0x9172 显示听歌兑换已完成 task=1020")
        }

        var keyRes = auth.getOrRefreshMusicKey(uin, forceRefresh = false)
        if (!keyRes.ok || keyRes.musicKey.isBlank()) {
            return Result(ok = false, pending = false, detail = keyRes.detail)
        }

        var attempt = 0
        while (attempt < 2) {
            attempt++
            val key = keyRes.musicKey
            val cookie = "uin=o$uin; p_uin=o$uin; qm_keyst=$key; qqmusic_key=$key;"
            val gtk = TicketProvider.bkn(key)

            val bal = postRpc(
                uin = uin,
                gtk = gtk,
                cookie = cookie,
                module = "music.pointcgi.PointAccountCgi",
                method = "GetBalance",
                param = JSONObject().put("appID", BALANCE_APP_ID),
                pointBusiness = "coin",
            )
            if (isAuthExpired(bal.code) && attempt == 1) {
                ServerLog.w(TAG, "uin=$uin GetBalance 鉴权失效(${bal.code})，强制刷新 musickey")
                keyRes = auth.getOrRefreshMusicKey(uin, forceRefresh = true)
                if (!keyRes.ok) return Result(false, false, "刷新 musickey 失败: ${keyRes.detail}")
                continue
            }
            if (bal.code != 0) {
                return Result(false, false, "GetBalance 失败: ${bal.detail}")
            }

            val balance = extractBalance(bal.raw)
            ServerLog.i(TAG, "uin=$uin coin balance=$balance")
            if (balance != null && balance <= 0L) {
                return Result(false, false, "金币余额不足 balance=$balance，跳过兑换")
            }

            val ex = postRpc(
                uin = uin,
                gtk = gtk,
                cookie = cookie,
                module = "music.pointcgi.ExchangeCgi",
                method = "QQAccelerateTaskFulfillment",
                param = JSONObject().put("taskID", TASK_ID),
                pointBusiness = null,
            )
            if (isAuthExpired(ex.code) && attempt == 1) {
                ServerLog.w(TAG, "uin=$uin ExchangeCgi 鉴权失效(${ex.code})，强制刷新 musickey")
                keyRes = auth.getOrRefreshMusicKey(uin, forceRefresh = true)
                if (!keyRes.ok) return Result(false, false, "刷新 musickey 失败: ${keyRes.detail}")
                continue
            }
            if (ex.code != 0) {
                return Result(false, false, "兑换失败: ${ex.detail}")
            }

            return Result(
                ok = true,
                pending = false,
                detail = "已提交听歌兑换(taskID=$TASK_ID, balance=${balance ?: "?"})，按自确认成功记录" +
                    "（1020 仅在 0x9172 第 6/13 天结算）",
            )
        }

        return Result(false, false, "听歌兑换重试后仍失败")
    }

    private data class RpcResult(val code: Int, val detail: String, val raw: String?)

    private fun postRpc(
        uin: String,
        gtk: Long,
        cookie: String,
        module: String,
        method: String,
        param: JSONObject,
        pointBusiness: String?,
    ): RpcResult {
        val comm = JSONObject()
            .put("g_tk", gtk)
            .put("uin", uin.toLongOrNull() ?: 0L)
            .put("format", "json")
            .put("inCharset", "utf-8")
            .put("outCharset", "utf-8")
            .put("notice", 0)
            .put("platform", "h5")
            .put("needNewCode", 1)
            .put("ct", 23)
            .put("cv", 0)
        if (!pointBusiness.isNullOrBlank()) {
            comm.put("point_business", pointBusiness)
        }
        val body = JSONObject()
            .put("comm", comm)
            .put("req_0", JSONObject().put("module", module).put("method", method).put("param", param))
            .toString()

        val url = "$MUSICS_URL?_=${System.currentTimeMillis()}&sign=${QqMusicAuth.zzc(body)}"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Cookie", cookie)
                .header("Referer", "https://y.qq.com/")
                .header("Origin", "https://y.qq.com")
                .header("User-Agent", UA_MUSIC)
                .post(body.toRequestBody(FORM_TYPE))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return RpcResult(-1, "http=${resp.code} body=${text.take(160)}", text)
                }
                val req0 = runCatching { JSONObject(text).optJSONObject("req_0") }.getOrNull()
                val code = req0?.optInt("code", -1) ?: -1
                val msg = req0?.optString("msg").orEmpty()
                val detail = "code=$code" + (if (msg.isNotBlank()) " msg=$msg" else "") + " body=${text.take(180)}"
                RpcResult(code, detail, text)
            }
        }.getOrElse {
            RpcResult(-1, "请求异常: ${it.message}", null)
        }
    }

    private fun isAuthExpired(code: Int): Boolean = code == 1000 || code == 2000

    companion object {
        private const val TAG = "SONG"
        private const val MUSICS_URL = "https://u6.y.qq.com/cgi-bin/musics.fcg"
        private const val UA_MUSIC = "QQMusic 20090008(android 15)"
        private const val TASK_ID = 1084
        private const val BALANCE_APP_ID = 1_000_001L
        private val FORM_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

        private val BALANCE_KEYS = setOf("balance", "coin", "coins", "gold", "point", "points", "remain")

        internal fun extractBalance(json: String?): Long? {
            if (json.isNullOrBlank()) return null
            fun walk(node: Any?): Long? {
                when (node) {
                    is JSONObject -> {
                        val keys = node.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            if (k.lowercase() in BALANCE_KEYS) {
                                val v = node.opt(k)
                                if (v is Number) return v.toLong()
                                if (v is String) v.toLongOrNull()?.let { return it }
                            }
                        }
                        val keys2 = node.keys()
                        while (keys2.hasNext()) {
                            walk(node.opt(keys2.next()))?.let { return it }
                        }
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) {
                            walk(node.opt(i))?.let { return it }
                        }
                    }
                }
                return null
            }
            return runCatching { walk(JSONObject(json)) }.getOrNull()
        }
    }
}