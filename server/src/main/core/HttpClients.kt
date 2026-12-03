package io.github.luna.autosinin.server.core

import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 全局共享 OkHttpClient（复用单一 ConnectionPool 与 Dispatcher 线程池）。
 * 各协议模块如需差异化超时，通过 [withTimeouts] 基于 `shared.newBuilder()` 派生，
 * 避免每账号/每次重连创建独立线程池与连接池造成泄漏。
 */
object HttpClients {
    val shared: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun withTimeouts(
        connectSec: Long = 10,
        readSec: Long = 15,
        writeSec: Long = 15,
    ): OkHttpClient = shared.newBuilder()
        .connectTimeout(connectSec, TimeUnit.SECONDS)
        .readTimeout(readSec, TimeUnit.SECONDS)
        .writeTimeout(writeSec, TimeUnit.SECONDS)
        .build()

    fun shutdown() {
        runCatching { shared.dispatcher.executorService.shutdown() }
        runCatching { shared.connectionPool.evictAll() }
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun postJson(
        url: String,
        jsonBody: String,
        client: OkHttpClient = shared,
    ): Pair<Int, String> {
        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(jsonBody.toRequestBody(jsonMediaType))
            .build()
        return client.newCall(req).execute().use { resp ->
            resp.code to resp.body?.string().orEmpty()
        }
    }
}
