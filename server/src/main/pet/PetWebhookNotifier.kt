package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.ServerLog
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * 关页 / 账号异常推送：支持 Server酱（SendKey 或完整 .send 地址）、企业微信群机器人、
 * PushPlus 以及通用 Webhook（Bark / ntfy / 自建转发）。
 * 正常告警走 fire-and-forget，不阻塞巡检；测试接口可同步返回回执。
 */
object PetWebhookNotifier {
    private const val TAG = "PET_WEBHOOK"
    private const val DEFAULT_TITLE = "AutoSinin 提醒"
    private val SCT_KEY_REGEX = Regex("^SCT[A-Za-z0-9]+$")
    private val SCTP_KEY_REGEX = Regex("^sctp(\\d+)t[A-Za-z0-9]+$", RegexOption.IGNORE_CASE)
    private val SERVERCHAN_OK_REGEX = Regex("\"(?:code|errno)\"\\s*:\\s*0")

    private val client: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build()
    }

    /** 全局推送地址：优先 AUTOSININ_NOTIFY_WEBHOOK_URL，其次 AUTOSININ_SERVERCHAN_KEY。 */
    fun globalWebhookUrl(): String =
        System.getenv("AUTOSININ_NOTIFY_WEBHOOK_URL")?.trim().orEmpty()
            .ifBlank { System.getenv("AUTOSININ_SERVERCHAN_KEY")?.trim().orEmpty() }

    /** 把用户填写的完整 URL 或 Server酱 SendKey 规范化为可请求的 HTTP(S) URL。 */
    fun resolveTargetUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        SCTP_KEY_REGEX.matchEntire(trimmed)?.let { m ->
            val uid = m.groupValues[1]
            return "https://$uid.push.ft07.com/send/$trimmed.send"
        }
        if (SCT_KEY_REGEX.matches(trimmed)) {
            return "https://sctapi.ftqq.com/$trimmed.send"
        }
        return ""
    }

    fun send(url: String, text: String) {
        send(url = url, title = DEFAULT_TITLE, text = text)
    }

    fun send(url: String, title: String, text: String) {
        val target = resolveTargetUrl(url)
        if (target.isEmpty()) return
        val body = buildPayload(target, title.ifBlank { DEFAULT_TITLE }, text)
        runCatching {
            val req = HttpRequest.newBuilder(URI.create(target))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build()
            client.sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenAccept { resp ->
                    if (resp.statusCode() !in 200..299) {
                        ServerLog.w(TAG, "webhook 返回 HTTP ${resp.statusCode()}：${resp.body().take(120)}")
                    }
                }
                .exceptionally { e ->
                    ServerLog.w(TAG, "webhook 发送失败：${e.message?.take(80)}")
                    null
                }
        }.onFailure { ServerLog.w(TAG, "webhook 请求构造失败：${it.message?.take(80)}") }
    }

    fun sendGlobal(title: String, text: String) {
        val url = globalWebhookUrl()
        if (url.isNotBlank()) send(url, title, text)
    }

    fun sendSync(url: String, title: String, text: String): Pair<Boolean, String> {
        val target = resolveTargetUrl(url)
        if (target.isEmpty()) {
            return false to "推送地址格式无效，请填写 Server酱 SendKey 或 http(s):// 地址"
        }
        val body = buildPayload(target, title.ifBlank { DEFAULT_TITLE }, text)
        return runCatching {
            val req = HttpRequest.newBuilder(URI.create(target))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            val respBody = resp.body().orEmpty().trim()
            val host = runCatching { URI.create(target).host?.lowercase().orEmpty() }.getOrDefault("")
            when {
                resp.statusCode() !in 200..299 ->
                    false to "推送失败（HTTP ${resp.statusCode()}）：${respBody.take(120)}"
                host.contains("ftqq.com") || host.contains("ft07.com") ->
                    if (SERVERCHAN_OK_REGEX.containsMatchIn(respBody)) {
                        true to "Server酱推送成功，请查看微信消息"
                    } else {
                        false to "Server酱返回异常：${respBody.take(120)}"
                    }
                else ->
                    true to "推送成功（HTTP ${resp.statusCode()}）"
            }
        }.getOrElse { e ->
            false to "推送请求失败：${e.message?.take(100) ?: e.javaClass.simpleName}"
        }
    }

    internal fun buildPayload(targetUrl: String, title: String, text: String): String {
        val host = runCatching { URI.create(targetUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        val escapedTitle = escapeJson(title)
        val escapedText = escapeJson(text)
        return when {
            host.contains("ftqq.com") || host.contains("ft07.com") -> {
                """{"title":"$escapedTitle","desp":"$escapedText"}"""
            }
            host.contains("qyapi.weixin.qq.com") -> {
                val content = if (title.isNotBlank()) "$title\n$text" else text
                """{"msgtype":"text","text":{"content":"${escapeJson(content)}"}}"""
            }
            host.contains("pushplus.plus") -> {
                val token = extractQueryParam(targetUrl, "token")
                if (token.isNotBlank()) {
                    """{"token":"${escapeJson(token)}","title":"$escapedTitle","content":"$escapedText"}"""
                } else {
                    """{"title":"$escapedTitle","content":"$escapedText"}"""
                }
            }
            else -> {
                """{"title":"$escapedTitle","text":"$escapedText","body":"$escapedText"}"""
            }
        }
    }

    private fun extractQueryParam(url: String, key: String): String {
        val query = runCatching { URI.create(url).rawQuery.orEmpty() }.getOrDefault("")
        if (query.isEmpty()) return ""
        return query.split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else part.substring(0, idx) to part.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
            ?.let { runCatching { URLDecoder.decode(it, StandardCharsets.UTF_8) }.getOrDefault(it) }
            .orEmpty()
    }

    private fun escapeJson(s: String): String = s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
        .replace("\t", "\\t")
}
