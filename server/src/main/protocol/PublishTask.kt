package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import java.util.UUID

/**
 * 空间说说/盲盒发布任务：
 *   - publish_mood 对应 0x9172 task 1010（发布一条空间说说），默认发公开 + 24h 自删
 *   - publish_blind_box 对应 0x9172 task 1013（参与盲盒签并成功发布至空间）
 */
class PublishTask(private val transport: ProtoTransport) {

    data class Result(val ok: Boolean, val detail: String)

    fun publishMood(uin: String, seq: Int = 5): Result =
        publishWithRetry(uin, seq, "公开说说") { PublishReplay.buildPublicMood(it) }

    fun publishBlindBox(uin: String, seq: Int = 5): Result =
        publishWithRetry(uin, seq, "盲盒签") { PublishReplay.buildPublicBlindBox(it) }

    private fun publishWithRetry(
        uin: String,
        baseSeq: Int,
        label: String,
        sleepFn: (Long) -> Unit = { Thread.sleep(it) },
        builder: (PublishReplay.Params) -> ByteArray,
    ): Result {
        var last = Result(false, "${label}发布未执行")
        for (attempt in 0 until 2) {
            if (attempt > 0) sleepFn(1_500L)
            val nowMs = System.currentTimeMillis()
            val trace = "${uin}_${nowMs}_${(1000..9999).random()}"
            val body = builder(
                PublishReplay.Params(
                    uin = uin,
                    trace = trace,
                    uuid = UUID.randomUUID().toString(),
                    ts = nowMs / 1000L,
                    seq = baseSeq + attempt,
                ),
            )
            val r = transport.sendPbRaw(uin, PublishReplay.CMD, body, trace)
            val text = r.bytes?.toString(Charsets.UTF_8).orEmpty()
            ServerLog.i(TAG, "uin=$uin $label attempt=${attempt + 1} ${r.detail}")
            if (r.code != 0) {
                return Result(false, "${label}发布失败 ${r.detail}")
            }
            if (PublishReplay.isSuccessResponse(r.bytes)) {
                return Result(true, "${label}发布成功 ${r.detail}")
            }
            val msg = if (text.contains("遇到一点小问题")) {
                "${label}发布被频控：遇到一点小问题 (${r.detail})"
            } else {
                "${label}回包无 feedId（疑似被拒） ${r.detail}"
            }
            last = Result(false, msg)
            if (text.contains("遇到一点小问题")) break
        }
        return last
    }

    companion object {
        private const val TAG = "PUBLISH"
    }
}
