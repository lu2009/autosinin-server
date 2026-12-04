package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.PbEdit
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.random.Random

/**
 * QQ 宠物激励视频广告纯协议 API（对应原项目 `pet/service/RewardAdApi.kt`）。
 *
 * 相比 Android 宿主反射 `VasRewardAdHelper`，服务端直接通过 `MobileAdv.AdvGet` + `MobileAdv.AdvReport`
 * 两步 Protobuf SSO 发包，天然免疫新版 QQ 客户端类名混淆变化，且便于按需调整 `advPos` / `actionValue` / `deviceOs`。
 *
 * 抓包定义（与原版一致）：
 *  - [TYPE_STORY_COIN] = 60：结算页「看视频 +金币」，`rewardItem = {"petId":"...","storyId":"..."}`
 *  - [TYPE_GIFT_BUNDLE] = 61：每日广告免费福利，`rewardItem = {"scene":"gift_bundle","gift_bundle":{"gift_id":"10002","pet_id":"..."}}`
 */
class PetRewardAdApi(
    private val session: PetSessionApi,
    private val advPos: Long = DEFAULT_ADV_POS,
    private val actionType: Long = DEFAULT_ACTION_TYPE,
    private val actionValue: Long = DEFAULT_ELAPSED_SEC,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class AdResult(
        val ok: Boolean,
        val code: Int,
        val message: String,
        /** 非空表示服务器已明确返回 report 响应（用于区分“已领过/被拒”与“网络/加载失败”）。 */
        val remote: String = "",
        val busiBuffer: String = "",
        val isEnd: Boolean = false,
    )

    data class AdvGetParsed(
        val errCode: Long,
        val errMsg: String,
        val recommCookie: ByteArray,
        val time: Long,
        val nonce: Long,
        val signature: ByteArray,
    )

    data class AdvReportParsed(
        val retCode: Long,
        val errorMsg: String,
        val busiBuffer: String,
    )

    private val lock = ReentrantLock(true)
    private val highPriorityWaiters = AtomicInteger(0)

    fun hasHighPriorityWaiter(): Boolean = highPriorityWaiters.get() > 0

    /**
     * 领取一次广告奖励。成功 = 服务器 `ret_code == 0`。任何失败均收成 [AdResult]，不抛给自动流程。
     *
     * 使用公平 [ReentrantLock] 并支持 [highPriority] 标记：
     *  - 主巡检/手动领奖默认 `highPriority = true`，后台历史补领设为 `false`；
     *  - 历史补领在每轮开始前通过 [hasHighPriorityWaiter] 主动让路，避免长耗时扫库卡死主巡检。
     *
     * @param simulateDelayMs AdvGet 与 AdvReport 之间的模拟等待（毫秒），<=0 不等待（用于单测）。
     */
    fun watch(
        rewardType: Int,
        rewardItem: String,
        simulateDelayMs: Long = DEFAULT_SIMULATE_DELAY_MS,
        highPriority: Boolean = true,
    ): AdResult {
        if (highPriority) highPriorityWaiters.incrementAndGet()
        lock.lock()
        try {
            return watchLocked(rewardType, rewardItem, simulateDelayMs)
        } finally {
            lock.unlock()
            if (highPriority) highPriorityWaiters.decrementAndGet()
        }
    }

    private fun watchLocked(
        rewardType: Int,
        rewardItem: String,
        simulateDelayMs: Long,
    ): AdResult {
        val itemBytes = rewardItem.toByteArray(Charsets.UTF_8)
        var last = ""
        for (attempt in 0 until 2) {
            val now = clock()
            val getReq = buildAdvGetReq(rewardType.toLong(), itemBytes, advPos)
            val getResp = runCatching {
                session.sendRaw(CMD_ADV_GET, getReq, "${session.uin}_pet_adv_get_${rewardType}_$now")
            }.getOrElse { t ->
                last = "广告加载异常：${t.message ?: t.javaClass.simpleName}"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            val getBytes = getResp.bytes
            if (getResp.code != 0 || getBytes == null || getBytes.isEmpty()) {
                last = "广告加载失败（${getResp.detail}）"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            val parsedGet = parseAdvGetRsp(getBytes)
            if (parsedGet == null) {
                last = "广告加载回包解析失败（len=${getBytes.size}）"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            if (parsedGet.errCode != 0L) {
                last = "广告加载拒绝（errCode=${parsedGet.errCode}${if (parsedGet.errMsg.isNotBlank()) " ${parsedGet.errMsg}" else ""}）"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            if (parsedGet.signature.isEmpty()) {
                last = "广告加载缺少 signature"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }

            if (simulateDelayMs > 0L) {
                sleeper(simulateDelayMs + Random.nextLong(DEFAULT_SIMULATE_JITTER_MS))
            }

            val reportReq = buildAdvReportReq(
                rewardType = rewardType.toLong(),
                rewardItem = itemBytes,
                parsed = parsedGet,
                advPos = advPos,
                actionType = actionType,
                actionValue = actionValue,
            )
            val reportResp = runCatching {
                session.sendRaw(CMD_ADV_REPORT, reportReq, "${session.uin}_pet_adv_report_${rewardType}_${clock()}")
            }.getOrElse { t ->
                last = "奖励上报异常：${t.message ?: t.javaClass.simpleName}"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            val reportBytes = reportResp.bytes
            if (reportResp.code != 0 || reportBytes == null || reportBytes.isEmpty()) {
                last = "奖励上报失败（${reportResp.detail}）"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            val parsedReport = parseAdvReportRsp(reportBytes)
            if (parsedReport == null) {
                last = "奖励上报回包解析失败（len=${reportBytes.size}）"
                if (attempt == 0 && simulateDelayMs > 0L) sleeper(RETRY_DELAY_MS)
                continue
            }
            val remoteJson = buildRemoteSummary(parsedReport)
            return if (parsedReport.retCode == 0L) {
                AdResult(
                    ok = true,
                    code = 0,
                    message = "已领取",
                    remote = remoteJson,
                    busiBuffer = parsedReport.busiBuffer,
                    isEnd = true,
                )
            } else {
                val msg = buildString {
                    append("服务器未发奖（remoteCode=${parsedReport.retCode}")
                    if (parsedReport.errorMsg.isNotBlank()) append(" ").append(parsedReport.errorMsg)
                    append("）")
                }
                AdResult(
                    ok = false,
                    code = parsedReport.retCode.toInt(),
                    message = msg,
                    remote = remoteJson,
                    busiBuffer = parsedReport.busiBuffer,
                    isEnd = true,
                )
            }
        }
        return AdResult(ok = false, code = -1, message = last.ifBlank { "广告领取失败" })
    }

    /** 每日广告免费福利（rewardType 61）。 */
    fun watchDailyGift(
        petId: String,
        simulateDelayMs: Long = DEFAULT_SIMULATE_DELAY_MS,
        highPriority: Boolean = true,
    ): AdResult = watch(TYPE_GIFT_BUNDLE, dailyGiftItem(petId), simulateDelayMs = simulateDelayMs, highPriority = highPriority)

    /** 结算页看视频加金币（rewardType 60）。 */
    fun watchStoryCoin(
        petId: String,
        storyId: String,
        simulateDelayMs: Long = DEFAULT_SIMULATE_DELAY_MS,
        highPriority: Boolean = true,
    ): AdResult = watch(TYPE_STORY_COIN, storyCoinItem(petId, storyId), simulateDelayMs = simulateDelayMs, highPriority = highPriority)

    companion object {
        const val TYPE_STORY_COIN = 60
        const val TYPE_GIFT_BUNDLE = 61
        const val DAILY_GIFT_ID = "10002"

        const val CMD_ADV_GET = "MobileAdv.AdvGet"
        const val CMD_ADV_REPORT = "MobileAdv.AdvReport"

        const val DEFAULT_ADV_POS = 7L
        const val DEFAULT_ACTION_TYPE = 4L
        const val DEFAULT_ELAPSED_SEC = 15L
        const val DEFAULT_SIMULATE_DELAY_MS = 900L
        const val DEFAULT_SIMULATE_JITTER_MS = 1_200L
        const val RETRY_DELAY_MS = 1_500L

        /** 服务器已领过该条记录的广告奖励。 */
        const val REMOTE_ALREADY_CLAIMED = 1000360
        /** 服务器参数错误（不应写入 doneIds，连续出现应触发失败停手）。 */
        const val REMOTE_PARAM_ERROR = 1000002

        /** 每日广告免费福利的 rewardItem（gift_bundle + 固定礼包 10002）。纯函数，可单测。 */
        fun dailyGiftItem(petId: String): String =
            """{"scene":"gift_bundle","gift_bundle":{"gift_id":"$DAILY_GIFT_ID","pet_id":"${escapeJson(petId)}"}}"""

        /** 结算页看视频加金币的 rewardItem。纯函数，可单测。 */
        fun storyCoinItem(petId: String, storyId: String): String =
            """{"petId":"${escapeJson(petId)}","storyId":"${escapeJson(storyId)}"}"""

        private fun escapeJson(s: String): String =
            s.replace("\\", "\\\\").replace("\"", "\\\"")

        private fun buildRemoteSummary(r: AdvReportParsed): String =
            """{"code":0,"remoteCode":${r.retCode},"remoteErrMsg":"${escapeJson(r.errorMsg)}","remoteBusiBuffer":"${escapeJson(r.busiBuffer)}"}"""

        private fun minimalDeviceInfo(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(PbEdit.varintField(5, 2L))
            out.write(PbEdit.bytes(9, "14".toByteArray(Charsets.UTF_8)))
            return out.toByteArray()
        }

        internal fun buildAdvGetReq(
            rewardType: Long,
            rewardItem: ByteArray,
            advPos: Long = DEFAULT_ADV_POS,
        ): ByteArray {
            val rewardReqInfo = ByteArrayOutputStream().apply {
                write(PbEdit.varintField(1, rewardType))
                write(PbEdit.bytes(2, rewardItem))
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                write(PbEdit.bytes(2, minimalDeviceInfo()))
                write(PbEdit.varintField(3, advPos))
                write(PbEdit.bytes(7, rewardReqInfo))
                write(PbEdit.bytes(10, "android".toByteArray(Charsets.UTF_8)))
            }.toByteArray()
        }

        internal fun buildAdvReportReq(
            rewardType: Long,
            rewardItem: ByteArray,
            parsed: AdvGetParsed,
            advPos: Long = DEFAULT_ADV_POS,
            actionType: Long = DEFAULT_ACTION_TYPE,
            actionValue: Long = DEFAULT_ELAPSED_SEC,
        ): ByteArray {
            val rewardReportInfo = ByteArrayOutputStream().apply {
                write(PbEdit.varintField(1, rewardType))
                write(PbEdit.bytes(2, rewardItem))
                write(PbEdit.varintField(3, parsed.time))
                write(PbEdit.varintField(4, parsed.nonce))
                write(PbEdit.bytes(5, parsed.signature))
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                write(PbEdit.bytes(2, minimalDeviceInfo()))
                write(PbEdit.varintField(3, advPos))
                if (parsed.recommCookie.isNotEmpty()) write(PbEdit.bytes(4, parsed.recommCookie))
                write(PbEdit.varintField(5, actionType))
                write(PbEdit.varintField(6, actionValue))
                write(PbEdit.bytes(8, rewardReportInfo))
            }.toByteArray()
        }

        internal fun parseAdvGetRsp(raw: ByteArray): AdvGetParsed? {
            val buf = stripOptionalLengthPrefix(raw)
            val errCode = readVarintField(buf, 1) ?: 0L
            val errMsg = readBytesField(buf, 2)?.toString(Charsets.UTF_8).orEmpty()
            val firstMsg = readBytesField(buf, 3)
            val recommCookie = firstMsg?.let { readBytesField(it, 3) } ?: ByteArray(0)
            val rspInfo = readBytesField(buf, 5)
            val time = rspInfo?.let { readVarintField(it, 1) } ?: 0L
            val nonce = rspInfo?.let { readVarintField(it, 2) } ?: 0L
            val sig = rspInfo?.let { readBytesField(it, 3) } ?: ByteArray(0)
            if (rspInfo == null && errCode == 0L && firstMsg == null) return null
            return AdvGetParsed(errCode, errMsg, recommCookie, time, nonce, sig)
        }

        internal fun parseAdvReportRsp(raw: ByteArray): AdvReportParsed? {
            val buf = stripOptionalLengthPrefix(raw)
            if (buf.isEmpty()) return null
            val retCode = readVarintField(buf, 1) ?: 0L
            val errorMsg = readBytesField(buf, 2)?.toString(Charsets.UTF_8).orEmpty()
            val busiBuffer = readBytesField(buf, 3)?.toString(Charsets.UTF_8).orEmpty()
            return AdvReportParsed(retCode, errorMsg, busiBuffer)
        }

        private fun stripOptionalLengthPrefix(raw: ByteArray): ByteArray {
            if (raw.size >= 4) {
                val len = ((raw[0].toInt() and 0xFF) shl 24) or
                    ((raw[1].toInt() and 0xFF) shl 16) or
                    ((raw[2].toInt() and 0xFF) shl 8) or
                    (raw[3].toInt() and 0xFF)
                if (len == raw.size) return raw.copyOfRange(4, raw.size)
            }
            return raw
        }

        private fun readBytesField(buf: ByteArray, targetField: Int): ByteArray? {
            var i = 0
            while (i < buf.size) {
                val (tag, n1) = readVarint(buf, i) ?: return null
                i = n1
                val fieldNo = (tag ushr 3).toInt()
                when ((tag and 0x7L).toInt()) {
                    0 -> i = (readVarint(buf, i) ?: return null).second
                    1 -> i += 8
                    2 -> {
                        val (len, n2) = readVarint(buf, i) ?: return null
                        val end = n2 + len.toInt()
                        if (end > buf.size || len < 0) return null
                        if (fieldNo == targetField) return buf.copyOfRange(n2, end)
                        i = end
                    }
                    5 -> i += 4
                    else -> return null
                }
            }
            return null
        }

        private fun readVarintField(buf: ByteArray, targetField: Int): Long? {
            var i = 0
            while (i < buf.size) {
                val (tag, n1) = readVarint(buf, i) ?: return null
                i = n1
                val fieldNo = (tag ushr 3).toInt()
                when ((tag and 0x7L).toInt()) {
                    0 -> {
                        val (v, n2) = readVarint(buf, i) ?: return null
                        if (fieldNo == targetField) return v
                        i = n2
                    }
                    1 -> i += 8
                    2 -> {
                        val (len, n2) = readVarint(buf, i) ?: return null
                        val end = n2 + len.toInt()
                        if (end > buf.size || len < 0) return null
                        i = end
                    }
                    5 -> i += 4
                    else -> return null
                }
            }
            return null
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
