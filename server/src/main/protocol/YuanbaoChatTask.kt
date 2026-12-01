package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.DeviceInfo
import io.github.luna.autosinin.server.core.ServerLog
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 元宝（任务 1052）提问：复用/新建会话 cid，发一次轻量提问。
 *
 *   POST /api/user/agent/conversation/batchCreate  {"agentId":"naQivTmsDa","count":1} -> {"ids":["<cid>"]}
 *   POST /api/chat/{cid}                           最小 MessageForSend（见 docs/REVERSE_INDEX.md）
 *
 * 鉴权头只需要 X-Token + X-ID(userId)；真机复验 X-Uskey 不是强依赖，
 * 但 X-A3 / X-A153 / X-Bus-Params-Md5 仍按 qimei + 当前时间重算后带上。
 */
class YuanbaoChatTask(
    private val auth: YuanbaoAuthClient,
    private val ledger: AccountLedger,
    private val http: OkHttpClient = YuanbaoAuthClient.defaultHttpClient(),
    private val deviceInfo: (String) -> DeviceInfo? = { null },
) {

    data class Result(
        val ok: Boolean,
        val pending: Boolean,
        val detail: String,
    )

    fun run(uin: String): Result {
        var token = auth.getOrLogin(uin)
        if (!token.ok) return Result(false, false, "元宝登录失败: ${token.detail}")
        if (token.userId.isBlank()) {
            return Result(false, false, "元宝 userId 为空（账号可能未注册完成）")
        }
        ServerLog.i(TAG, "uin=$uin token ok len=${token.token.length} user=${token.userId.take(8)}…")

        var cid = ledger.getState(YuanbaoAuthClient.cidKey(uin)).orEmpty()
        if (cid.isBlank()) {
            var (bc, bt) = createConversation(uin, token)
            if (bc == 401) {
                val refreshed = auth.refresh(uin)
                if (refreshed == null || !refreshed.ok) return Result(false, false, "batchCreate 401 且刷新失败")
                token = refreshed
                val again = createConversation(uin, token)
                bc = again.first
                bt = again.second
            }
            if (bc !in 200..299 || bt.isBlank()) {
                return Result(false, false, "batchCreate http=$bc ${bt.take(160)}")
            }
            cid = bt
            ledger.setState(YuanbaoAuthClient.cidKey(uin), cid)
            ServerLog.i(TAG, "uin=$uin 新建会话 cid=${cid.take(8)}…")
        }

        val qimei = deviceInfo(uin)?.qimei36.orEmpty()
        var (code, text) = chat(cid, token, qimei)
        if (code == 401) {
            val refreshed = auth.refresh(uin)
            if (refreshed == null || !refreshed.ok) return Result(false, false, "chat 401 且刷新失败")
            token = refreshed
            val retry = chat(cid, token, qimei)
            code = retry.first
            text = retry.second
        }
        val ok = code in 200..299
        ServerLog.i(TAG, "uin=$uin chat cid=${cid.take(8)}… http=$code head=${text.take(80)}")
        return Result(
            ok = ok,
            pending = false,
            detail = if (ok) {
                "元宝提问已受理 cid=${cid.take(8)}… http=$code"
            } else {
                "元宝提问失败 http=$code ${text.take(160)}"
            },
        )
    }

    /** 返回 (httpCode, cid)；cid 为空表示没解析到。 */
    private fun createConversation(uin: String, token: YuanbaoAuthClient.Token): Pair<Int, String> {
        val body = JSONObject()
            .put("agentId", AGENT_ID)
            .put("count", 1)
            .toString()
        val (code, text) = post(
            url = BATCH_CREATE,
            body = body,
            token = token.token,
            userId = token.userId,
            accept = "application/json",
            timeoutSec = 15,
            headLines = 0,
        )
        ServerLog.i(TAG, "uin=$uin batchCreate http=$code body=${text.take(160)}")
        if (code !in 200..299) return code to ""
        val cid = runCatching { JSONObject(text).optJSONArray("ids")?.optString(0).orEmpty() }
            .getOrDefault("")
            .ifBlank { extractCid(text).orEmpty() }
        return code to cid
    }

    private fun chat(cid: String, token: YuanbaoAuthClient.Token, qimei: String): Pair<Int, String> {
        val body = JSONObject()
            .put("agentId", AGENT_ID)
            .put("prompt", PROMPT)
            .put("displayPrompt", PROMPT)
            .put("chatScene", 0)
            .put("model", MODEL)
            .put("chatModelId", MODEL)
            .put("plugin", "Adaptive")
            .put("primaryConversationId", cid)
            .put("conversationId", cid)
            .put("needGuidance", false)
            .toString()
        val extra = LinkedHashMap<String, String>()
        if (qimei.isNotBlank()) {
            val busInfo = "qimei=$qimei&timestamp=${System.currentTimeMillis()}&platform=Android"
            extra["X-A3"] = qimei
            extra["X-A153"] = qimei
            extra["X-Bus-Params-Md5"] = YuanbaoAttributionTask.md5Hex(busInfo)
        }
        return post(
            url = CHAT_BASE + cid,
            body = body,
            token = token.token,
            userId = token.userId,
            accept = "text/event-stream",
            timeoutSec = 25,
            headLines = 8,
            extraHeaders = extra,
        )
    }

    private fun post(
        url: String,
        body: String,
        token: String,
        userId: String,
        accept: String,
        timeoutSec: Long,
        headLines: Int,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Pair<Int, String> {
        val client = http.newBuilder().readTimeout(timeoutSec, TimeUnit.SECONDS).build()
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", accept)
            .header("Accept-Encoding", "identity")
            .header("X-Source", "app")
            .header("X-AgentID", AGENT_ID)
            .header("User-Agent", UA)
        if (userId.isNotBlank()) builder.header("X-ID", userId)
        if (token.isNotBlank()) {
            builder.header("X-Token", token)
            builder.header("Authorization", "Bearer $token")
        }
        extraHeaders.forEach { (k, v) -> if (v.isNotBlank()) builder.header(k, v) }
        return runCatching {
            client.newCall(builder.build()).execute().use { resp ->
                val text = if (headLines > 0 && resp.code in 200..299) {
                    val src = resp.body?.source()
                    val sb = StringBuilder()
                    var n = 0
                    while (src != null && n < headLines) {
                        val line = src.readUtf8Line() ?: break
                        sb.append(line).append('\n')
                        n++
                        if (line.startsWith("data:") || line.startsWith("event:")) break
                    }
                    sb.toString()
                } else {
                    resp.body?.string().orEmpty()
                }
                resp.code to text
            }
        }.getOrElse { -1 to "HTTP 异常: ${it.javaClass.simpleName}: ${it.message}" }
    }

    /** 递归找 cid：conversationId / conversationID / cid。 */
    private fun extractCid(text: String): String? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        fun walk(node: Any?, depth: Int): String? {
            if (depth > 6) return null
            when (node) {
                is JSONObject -> {
                    for (k in listOf("conversationId", "conversationID", "cid", "conversation_id")) {
                        node.optString(k).takeIf { it.isNotBlank() }?.let { return it }
                    }
                    val it = node.keys()
                    while (it.hasNext()) {
                        walk(node.opt(it.next()), depth + 1)?.let { return it }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)?.let { return it }
                }
            }
            return null
        }
        return walk(root, 0)
    }

    companion object {
        private const val TAG = "YUANBAO_CHAT"
        private const val AGENT_ID = "naQivTmsDa"
        private const val MODEL = "gpt_175B_0404"
        private const val BATCH_CREATE = "https://api.yuanbao.tencent.com/api/user/agent/conversation/batchCreate"
        private const val CHAT_BASE = "https://api.yuanbao.tencent.com/api/chat/"
        private const val PROMPT = "你好"
        private const val UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/132.0.0.0 Mobile Safari/537.36"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
