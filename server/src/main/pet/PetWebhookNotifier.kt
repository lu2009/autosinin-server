package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.server.core.ServerLog
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * 关页通知：把新提醒以 `{"text":"..."}` POST 到用户配置的 webhook。
 * 只做 fire-and-forget，不阻塞巡检；失败只记日志，不影响任务。
 */
object PetWebhookNotifier {
    private val client: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build()
    }

    fun send(url: String, text: String) {
        val target = url.trim()
        if (!target.startsWith("http://") && !target.startsWith("https://")) return
        val escaped = text
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "\\r")
            .replace("\n", "\\n")
            .replace("\t", "\\t")
        val body = """{"text":"$escaped"}"""
        runCatching {
            val req = HttpRequest.newBuilder(URI.create(target))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            client.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                .exceptionally { e ->
                    ServerLog.w(TAG, "webhook 发送失败：${e.message?.take(80)}")
                    null
                }
        }.onFailure { ServerLog.w(TAG, "webhook 请求构造失败：${it.message?.take(80)}") }
    }

    private const val TAG = "PET_WEBHOOK"
}
