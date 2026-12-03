package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.qqclient.AndroidAppInfo
import io.github.luna.autosinin.server.core.DeviceInfo
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import org.json.JSONObject
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * 等级任务 1052「去元宝体验技能」的 QQ 侧归因（纯协议，不打开元宝）。
 *
 * 迁移自 Android 端 YuanbaoReport：
 *   0x9172 取 1052 的 jumpUrl（含 chid / trid / openid）
 *   → 0x9ae4 取 encryptedUin（Base64）
 *   → 0x9c7e 上报 click 归因
 *
 * 0x9c7e body 是 protobuf field1 = JSON 字符串；sign =
 *   md5("click" + "tenqq" + "" + deviceId + qimei36 + timestamp + "yuanbao_active_report")
 */
class YuanbaoAttributionTask(
    private val transport: ProtoTransport,
    private val deviceInfo: (String) -> DeviceInfo?,
) {

    data class Params(
        val chid: String,
        val siteSetName: String,
        val openId: String,
        val source: String = "tenqq",
    )

    data class Outcome(
        val ok: Boolean,
        val detail: String,
        val params: Params? = null,
    )

    fun run(uin: String, jumpUrl: String, qqVersion: String = AndroidAppInfo.DEFAULT_QQ_VERSION): Outcome {
        val p = parseJump(jumpUrl)
            ?: return Outcome(false, "jumpUrl 缺少 chid/trid/openid：${jumpUrl.take(160)}")
        val dev = deviceInfo(uin) ?: return Outcome(false, "读不到 androidId/qimei36", p)
        if (dev.androidId.isBlank() || dev.qimei36.isBlank()) {
            return Outcome(false, "androidId/qimei36 为空", p)
        }
        val encryptedUin = encryptedUin(uin, qqVersion)
            ?: return Outcome(false, "0x9ae4 没拿到 encryptedUin", p)

        val ts = System.currentTimeMillis() / 1000L
        val json = body(dev.androidId, dev.qimei36, ts, encryptedUin, p)
        val business = PbEdit.bytes(1, json.toByteArray(Charsets.UTF_8))
        val raw = transport.sendOidb(
            uin = uin,
            cmd = CMD_REPORT,
            serviceType = 0,
            body = business,
            trace = "${uin}_yuanbao_report_${System.currentTimeMillis()}",
            platform = "android $qqVersion",
        )
        val retcode = raw.bytes?.let { WelfareSignProto.parseOidb(it)?.retcode } ?: -1
        val ok = raw.code == 0 && retcode == 0
        ServerLog.i(
            TAG,
            "uin=$uin 0x9c7e ok=$ok code=${raw.code} retcode=$retcode " +
                "chid=${p.chid} site=${p.siteSetName} openid=${p.openId.take(8)}…",
        )
        return Outcome(ok, "0x9c7e code=${raw.code} retcode=$retcode", p)
    }

    /** 0x9ae4：取 encryptedUin（base64 字符串）。 */
    fun encryptedUin(uin: String, qqVersion: String = AndroidAppInfo.DEFAULT_QQ_VERSION): String? {
        val raw = transport.sendOidb(
            uin = uin,
            cmd = CMD_ENCRYPT_UIN,
            serviceType = 0,
            body = ByteArray(0),
            trace = "${uin}_yuanbao_enc_${System.currentTimeMillis()}",
            platform = "android $qqVersion",
        )
        val bytes = raw.bytes ?: return null
        val body = WelfareSignProto.parseOidb(bytes)?.body ?: bytes
        val hit = extractEncryptedUin(body)
        ServerLog.i(TAG, "uin=$uin 0x9ae4 code=${raw.code} len=${bytes.size} enc=${hit?.take(8)}…")
        return hit
    }

    companion object {
        private const val TAG = "YUANBAORPT"
        const val CMD_ENCRYPT_UIN = 0x9ae4
        const val CMD_REPORT = 0x9c7e

        /** 只读解析 jumpUrl；解析不到 chid/site/openid 返回 null。 */
        fun parseJump(url: String): Params? {
            val raw = url.trim()
            if (!raw.startsWith("http")) return null
            val q = raw.indexOf('?')
            if (q < 0) return null
            val map = LinkedHashMap<String, String>()
            raw.substring(q + 1).split('&').forEach { pair ->
                if (pair.isEmpty()) return@forEach
                val i = pair.indexOf('=')
                val k = if (i < 0) pair else pair.substring(0, i)
                val v = if (i < 0) "" else pair.substring(i + 1)
                val dk = runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)
                val dv = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
                map[dk] = dv
            }
            val chid = map["chid"].orEmpty()
            // source=imgH5LandingPage 时站点名在 trid；也兼容 site_set_name。
            val site = map["site_set_name"].orEmpty().ifBlank { map["trid"].orEmpty() }
            val openId = map["openid"].orEmpty().ifBlank { map["qq_open_id"].orEmpty() }
            val source = map["source"].orEmpty().ifBlank { "tenqq" }
            if (chid.isBlank() || site.isBlank() || openId.isBlank()) return null
            return Params(chid, site, openId, source)
        }

        fun sign(deviceId: String, qimei36: String, timestampSec: Long): String =
            md5Hex("click" + "tenqq" + "" + deviceId + qimei36 + timestampSec + "yuanbao_active_report")

        fun body(
            deviceId: String,
            qimei36: String,
            timestampSec: Long,
            encryptedUin: String,
            p: Params,
        ): String = JSONObject().apply {
            put("source", "tenqq")
            put("qimei36", qimei36)
            put("action", "click")
            put("device_id", deviceId)
            put("open_id", "")
            put("timestamp", timestampSec.toString())
            put("platform", "android")
            put("sign", sign(deviceId, qimei36, timestampSec))
            put(
                "params",
                JSONObject().apply {
                    put("chid", p.chid)
                    put("site_set_name", p.siteSetName)
                    put("qq_open_id", p.openId)
                    put("qq_uin", encryptedUin)
                    put("scene_type", "2")
                },
            )
        }.toString()

        /** 业务体 field1 是 base64 字符串；解析失败时扫描 base64 形状兜底。 */
        internal fun extractEncryptedUin(business: ByteArray): String? {
            if (business.isEmpty()) return null
            run {
                var i = 0
                while (i < business.size) {
                    val tag = readVarint(business, i) ?: break
                    i = tag.second
                    val field = (tag.first ushr 3).toInt()
                    val wire = (tag.first and 7).toInt()
                    if (wire == 2) {
                        val len = readVarint(business, i) ?: break
                        i = len.second
                        val n = len.first.toInt()
                        if (n < 0 || i + n > business.size) break
                        if (field == 1) {
                            val s = String(business, i, n, Charsets.UTF_8)
                            if (isEncryptedUin(s)) return s
                        }
                        i += n
                    } else if (wire == 0) {
                        i = readVarint(business, i)?.second ?: break
                    } else break
                }
            }
            val text = String(business, Charsets.ISO_8859_1)
            val candidates = Regex("[A-Za-z0-9+/]{16,}={0,2}").findAll(text)
                .flatMap { m -> (0..(m.value.length - 4)).asSequence().map { m.value.substring(it) } }
                .filter { isEncryptedUin(it) }
                .toList()
            candidates.firstOrNull { decodeLen(it) == 16 }?.let { return it }
            candidates.firstOrNull { decodeLen(it) in 8..128 }?.let { return it }
            return null
        }

        private fun decodeLen(s: String): Int = runCatching {
            java.util.Base64.getDecoder().decode(s).size
        }.getOrDefault(-1)

        private fun isEncryptedUin(s: String): Boolean {
            if (s.length < 16 || s.length % 4 != 0) return false
            if (!Regex("^[A-Za-z0-9+/]+={0,2}$").matches(s)) return false
            return runCatching { java.util.Base64.getDecoder().decode(s).size in 8..128 }.getOrDefault(false)
        }

        internal fun md5Hex(s: String): String {
            val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(d.size * 2)
            for (b in d) sb.append("%02x".format(b.toInt() and 0xff))
            return sb.toString()
        }

        private fun readVarint(b: ByteArray, start: Int): Pair<Long, Int>? {
            var v = 0L
            var shift = 0
            var i = start
            while (i < b.size && shift < 64) {
                val x = b[i].toInt() and 0xff
                i++
                v = v or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return v to i
                shift += 7
            }
            return null
        }
    }
}
