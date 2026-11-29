package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 元宝（任务 1052）登录：OpenSdkAuth(appId=102115491) 拿 accessToken + openId，
 * 再走 POST /api/joint/login 换元宝自有 token；401 时优先 /api/v5/accountLogic/token/refresh。
 */
class YuanbaoAuthClient(
    private val transport: ProtoTransport,
    private val ledger: AccountLedger,
    private val http: OkHttpClient = defaultHttpClient(),
    private val openSdkAuth: OpenSdkAuth = OpenSdkAuth(transport),
) {

    data class Token(
        val ok: Boolean,
        val token: String = "",
        val userId: String = "",
        val openId: String = "",
        val registered: Boolean = false,
        val detail: String = "",
    )

    fun getOrLogin(uin: String, force: Boolean = false): Token {
        val cached = ledger.getState(tokenKey(uin)).orEmpty()
        val expireAt = ledger.getState(expireKey(uin))?.toLongOrNull() ?: 0L
        if (!force && cached.isNotBlank() && expireAt > System.currentTimeMillis() / 1000L + 60L) {
            return Token(
                ok = true,
                token = cached,
                userId = ledger.getState(userKey(uin)).orEmpty(),
                openId = ledger.getState(openIdKey(uin)).orEmpty(),
                detail = "命中缓存 token",
            )
        }
        val fresh = login(uin)
        if (fresh.ok) return fresh
        val refreshed = refresh(uin)
        if (refreshed != null && refreshed.ok) return refreshed
        return fresh
    }

    /** 用 OpenSDK grant 换元宝 token；未注册时先补一次 joint/register。 */
    fun login(uin: String): Token {
        val auth = openSdkAuth.authorize(
            uin = uin,
            appId = APP_ID,
            signMd5Lower = SIGN_MD5,
            pkgName = PKG,
        )
        if (!auth.ok || auth.accessToken.isBlank() || auth.openId.isBlank()) {
            return Token(false, detail = "OpenSdkAuth 失败 ret=${auth.ret} msg=${auth.msg}")
        }
        val loginBody = JSONObject()
            .put("anonInheritAssets", JSONObject().put("conversation", false))
            .put("accessToken", auth.accessToken)
            .put("type", "qq")
            .put("apiFeature", "team")
            .put("appId", APP_ID.toString())
            .toString()
        val (code, text) = postJson(JOINT_LOGIN, loginBody)
        ServerLog.i(TAG, "uin=$uin joint/login http=$code len=${text.length}")
        if (code !in 200..299) {
            return Token(false, detail = "joint/login http=$code ${redact(text).take(160)}")
        }
        var root = runCatching { JSONObject(text) }.getOrNull()
            ?: return Token(false, detail = "joint/login 非 JSON")
        var token = root.optString("token")
        var openId = root.optString("openId").ifBlank { auth.openId }
        var userId = root.optString("userId")
        var registered = root.optBoolean("registered") || root.optBoolean("registrered")
        if (token.isBlank()) return Token(false, detail = "joint/login 无 token")

        if (!registered) {
            // 未注册：joint/register（X-Token=临时token，X-ID=openId），然后重登拿正式 userId
            val regBody = JSONObject()
                .put("accessToken", auth.accessToken)
                .put("type", "qq")
                .put("apiFeature", "team")
                .put("appId", APP_ID.toString())
                .put("token", token)
                .put("openId", openId)
                .put("anonInheritAssets", JSONObject().put("conversation", false))
                .toString()
            val (rc, rt) = postJson(REGISTER, regBody, token = token, userId = openId)
            ServerLog.i(TAG, "uin=$uin joint/register http=$rc ${redact(rt).take(120)}")
            if (rc in 200..299) {
                val (c2, t2) = postJson(JOINT_LOGIN, loginBody)
                if (c2 in 200..299) {
                    runCatching { JSONObject(t2) }.getOrNull()?.let { r2 ->
                        root = r2
                        token = r2.optString("token").ifBlank { token }
                        openId = r2.optString("openId").ifBlank { openId }
                        userId = r2.optString("userId")
                        registered = r2.optBoolean("registered") || r2.optBoolean("registrered")
                    }
                }
            }
        }

        val result = Token(true, token, userId, openId, registered, "joint/login 成功")
        save(uin, result)
        ServerLog.i(
            TAG,
            "uin=$uin 元宝登录成功 user=${userId.take(8)}… tokenLen=${token.length} registered=$registered",
        )
        return result
    }

    /** 用当前 token 续期；失败返回 null。 */
    fun refresh(uin: String): Token? {
        val current = ledger.getState(tokenKey(uin)).orEmpty()
        if (current.isBlank()) return null
        val (code, text) = postJson(
            TOKEN_REFRESH,
            JSONObject().put("tokenType", "login").toString(),
            token = current,
            userId = ledger.getState(userKey(uin)).orEmpty(),
        )
        ServerLog.i(TAG, "uin=$uin token/refresh http=$code len=${text.length}")
        if (code !in 200..299) return null
        val parsed = parseToken(text) ?: return null
        val token = parsed.copy(
            token = parsed.token.ifBlank { current },
            userId = parsed.userId.ifBlank { ledger.getState(userKey(uin)).orEmpty() },
            openId = parsed.openId.ifBlank { ledger.getState(openIdKey(uin)).orEmpty() },
        )
        save(uin, token)
        return token.copy(ok = true, detail = "token/refresh 成功")
    }

    // ---- 内部 ----

    private fun save(uin: String, token: Token) {
        ledger.setState(tokenKey(uin), token.token)
        ledger.setState(userKey(uin), token.userId)
        ledger.setState(openIdKey(uin), token.openId)
        val expireAt = System.currentTimeMillis() / 1000L + DEFAULT_TTL_SEC
        ledger.setState(expireKey(uin), expireAt.toString())
    }

    private fun postJson(url: String, body: String, token: String = "", userId: String = ""): Pair<Int, String> {
        val builder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-Source", "app")
            .header("X-AgentID", "naQivTmsDa")
            .header("User-Agent", UA)
        if (token.isNotBlank()) {
            builder.header("X-Token", token)
            builder.header("Authorization", "Bearer $token")
        }
        if (userId.isNotBlank()) builder.header("X-ID", userId)
        return runCatching {
            http.newCall(builder.build()).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        }.getOrElse { -1 to "HTTP 异常: ${it.message}" }
    }

    private fun parseToken(text: String): Token? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val ui = root.optJSONObject("userInfo") ?: root.optJSONObject("data") ?: root
        val token = firstNonBlank(ui, root, "token", "accessToken")
            .ifBlank { findString(root, setOf("token", "accesstoken"), filter = { it.length >= 100 }) }
        if (token.isBlank()) return null
        val openId = firstNonBlank(ui, root, "openId", "openid")
            .ifBlank { findString(root, setOf("openid"), null) }
        val userId = firstNonBlank(ui, root, "userID", "userId")
            .ifBlank { findString(root, setOf("userid"), null) }
        val registered = root.optBoolean("registered") || root.optBoolean("registrered")
        return Token(ok = true, token = token, userId = userId, openId = openId, registered = registered)
    }

    private fun firstNonBlank(a: JSONObject, b: JSONObject, vararg keys: String): String {
        for (k in keys) {
            a.optString(k).takeIf { it.isNotBlank() }?.let { return it }
            b.optString(k).takeIf { it.isNotBlank() }?.let { return it }
        }
        return ""
    }

    private fun findString(node: Any?, keys: Set<String>, filter: ((String) -> Boolean)?, depth: Int = 0): String {
        if (depth > 6) return ""
        when (node) {
            is JSONObject -> {
                val it = node.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = node.opt(k)
                    if (k.lowercase() in keys && v is String && v.isNotBlank() && (filter == null || filter(v))) return v
                    if (v is JSONObject || v is JSONArray) {
                        findString(v, keys, filter, depth + 1).takeIf { r -> r.isNotBlank() }?.let { return it }
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findString(node.opt(i), keys, filter, depth + 1).takeIf { r -> r.isNotBlank() }?.let { return it }
                }
            }
        }
        return ""
    }

    private fun redact(text: String): String =
        text.replace(Regex("\"(accessToken|token|access_token)\"\\s*:\\s*\"[^\"]+\""), "\"$1\":\"***\"")

    companion object {
        private const val TAG = "YUANBAO_AUTH"
        const val APP_ID = 102115491L
        const val PKG = "com.tencent.hunyuan.app.chat"

        /** 元宝 APK 签名证书 MD5（META-INF/HUNYUAN.RSA 实测）。 */
        const val SIGN_MD5 = "088a2bd0cbccac84927c722cf374ecba"

        private const val JOINT_LOGIN = "https://api.yuanbao.tencent.com/api/joint/login"
        private const val REGISTER = "https://api.yuanbao.tencent.com/api/joint/register"
        private const val TOKEN_REFRESH = "https://api.yuanbao.tencent.com/api/v5/accountLogic/token/refresh"
        private const val DEFAULT_TTL_SEC = 12 * 60 * 60L
        private const val UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/132.0.0.0 Mobile Safari/537.36"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        fun tokenKey(uin: String) = "yuanbao.token.$uin"
        fun userKey(uin: String) = "yuanbao.user_id.$uin"
        fun openIdKey(uin: String) = "yuanbao.open_id.$uin"
        fun expireKey(uin: String) = "yuanbao.expire_at.$uin"
        fun cidKey(uin: String) = "yuanbao.cid.$uin"
    }
}
