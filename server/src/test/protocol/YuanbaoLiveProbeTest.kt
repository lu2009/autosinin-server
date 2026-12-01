package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.qqclient.AndroidAppInfo
import io.github.luna.autosinin.qqclient.AndroidSessionStore
import io.github.luna.autosinin.qqclient.EncryptType
import io.github.luna.autosinin.qqclient.QsignClient
import io.github.luna.autosinin.qqclient.RequestType
import io.github.luna.autosinin.qqclient.SsoClient
import io.github.luna.autosinin.qqclient.WtLoginClient
import io.github.luna.autosinin.server.core.DeviceInfo
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File

/**
 * 元宝 1052 真机验证：归因(0x9c7e) → OpenSDK 换票 → joint/login → batchCreate → chat。
 * 不花金币；会给账号的元宝会话发一条「你好」。
 *
 * PROBE_LIVE=1 PROBE_UIN=<你的QQ号> ./gradlew :server:test --tests "*YuanbaoLiveProbeTest" --info
 */
class YuanbaoLiveProbeTest {

    private val uin = System.getenv("PROBE_UIN")?.trim().orEmpty()
    private val signUrl = "http://127.0.0.1:8081"

    private class SsoTransport(private val sso: SsoClient) : ProtoTransport {
        override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse =
            runBlocking(Dispatchers.IO) {
                val rsp = sso.sendPacket(cmd, body, 20_000L, RequestType.D2Auth, EncryptType.WithD2Key)
                ProtoTransport.RawResponse(rsp.retCode, rsp.extra, rsp.response)
            }
    }

    @Test
    fun runYuanbao() {
        if (System.getenv("PROBE_LIVE") != "1") {
            println("[YbProbe] SKIP 会给元宝发消息/可能注册账号，需 PROBE_LIVE=1 才执行")
            return
        }
        if (uin.isBlank()) {
            println("[YbProbe] SKIP 需要 PROBE_UIN=<你的QQ号>")
            return
        }
        val sessionFile = listOf(
            File("../data/sessions/$uin.android.session.json"),
            File("data/sessions/$uin.android.session.json"),
        ).firstOrNull { it.isFile } ?: run { println("[YbProbe] SKIP 没有 session"); return }
        val store = AndroidSessionStore.fromJson(sessionFile.readText(Charsets.UTF_8))
        val ledger = SqliteAccountLedger(":memory:")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val sso = SsoClient(
            appInfo = AndroidAppInfo.ANDROID_PAD_9_3_85,
            sessionStore = store,
            signClient = QsignClient(signUrl),
            scope = scope,
            onOffline = { println("[YbProbe] offline: $it") },
        )
        try {
            runBlocking { WtLoginClient(sso).online() }
            val transport = SsoTransport(sso)
            println("[YbProbe] uin=$uin SSO 在线, androidId=${store.androidId.take(4)}…, qimeiLen=${store.qimei.length}")

            val status = MiniGameStatus(transport)
            val task = status.fetchTask(uin, 1052, "元宝")
            println("[YbProbe] 0x9172 task1052 found=${task != null} done=${task?.done} jump=${task?.jumpUrl?.take(120)}")

            val attr = YuanbaoAttributionTask(transport) { DeviceInfo(store.androidId, store.qimei) }
                .run(uin, task?.jumpUrl.orEmpty())
            println("[YbProbe] attribution ok=${attr.ok} detail=${attr.detail}")

            val auth = YuanbaoAuthClient(transport, ledger)
            val token = auth.getOrLogin(uin)
            println(
                "[YbProbe] yuanbao token ok=${token.ok} len=${token.token.length}" +
                    " user=${token.userId.take(8)}… openId=${token.openId.take(8)}… detail=${token.detail}"
            )
            if (!token.ok) return

            val chat = YuanbaoChatTask(auth, ledger) { DeviceInfo(store.androidId, store.qimei) }.run(uin)
            println("[YbProbe] chat ok=${chat.ok} pending=${chat.pending} detail=${chat.detail}")

            val after = status.fetchTask(uin, 1052, "元宝")
            println("[YbProbe] 0x9172 task1052 after: done=${after?.done} status=${after?.status}")
        } finally {
            runCatching { sso.close() }
            scope.cancel()
        }
    }
}
