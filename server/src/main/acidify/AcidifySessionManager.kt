package io.github.luna.autosinin.server.acidify

import io.github.luna.autosinin.protocol.SelfProfile
import io.github.luna.autosinin.qqclient.AndroidAppInfo
import io.github.luna.autosinin.qqclient.AndroidSessionStore
import io.github.luna.autosinin.qqclient.DeviceProfile
import io.github.luna.autosinin.qqclient.QsignClient
import io.github.luna.autosinin.qqclient.RenewRejected
import io.github.luna.autosinin.qqclient.SsoClient
import io.github.luna.autosinin.qqclient.WtLoginClient
import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.PresenceMode
import io.github.luna.autosinin.server.core.PresenceStore
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.HttpClients
import io.github.luna.autosinin.server.core.ServerLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@Serializable
data class QrLoginStateDto(
    val qrId: String,
    val status: String,
    val url: String = "",
    val pngBase64: String = "",
    val uin: String = "",
    val error: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class SignHealthDto(
    val configured: Boolean,
    val url: String,
    val healthy: Boolean,
    val detail: String,
)

/**
 * 基于自研 Android SSO + WtLogin 客户端的多账号会话管理器（零 acidify-core 依赖）。
 */
class AcidifySessionManager(
    private val ledger: AccountLedger,
    private val sessionDir: File = File("data/sessions"),
    private val defaultSignUrl: String = "",
    @Suppress("unused") private val defaultSignToken: String = "",
    @Suppress("unused") private val httpProxy: String = "",
    private val protocolMode: String = "android",
    /** 启动恢复时是否允许建连（窗外不建连，进窗由调度器拉起）。 */
    private val windowGate: (String) -> Boolean = { true },
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val clients = ConcurrentHashMap<String, SsoClient>()
    private val qrSessions = ConcurrentHashMap<String, QrLoginStateDto>()
    private val pendingVerifications = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val healthClient = HttpClients.withTimeouts(connectSec = 5, readSec = 5, writeSec = 5)
    private val qsignClients = ConcurrentHashMap<String, QsignClient>()

    private fun qsignClientFor(signUrl: String): QsignClient =
        qsignClients.computeIfAbsent(signUrl.trimEnd('/')) { QsignClient(it) }
    private val selfProfile by lazy { SelfProfile(AcidifyTransport(this)) }

    init {
        sessionDir.mkdirs()
        startRefreshLoop()
        startWatchdog()
    }

    fun getBot(uin: String): SsoClient? = clients[uin]

    fun isOnline(uin: String): Boolean = clients[uin]?.isOnline == true

    fun listOnlineUins(): List<String> = clients.entries.filter { it.value.isOnline }.map { it.key }.sorted()

    /** 进窗按需建连（同步包装，供非协程调用点使用）。 */
    fun connect(uin: String): Boolean = runBlocking { connectAsync(uin) }

    /** 进窗按需建连（协程挂起版，避免在 Ktor 路由或后台协程内阻塞线程）。 */
    suspend fun connectAsync(uin: String): Boolean {
        if (isOnline(uin)) return true
        if (presence.modeOf(uin) == PresenceMode.MANUAL_OFFLINE) return false
        if (needVerify.containsKey(uin)) return false
        if ((connectBlockedUntil[uin] ?: 0L) > System.currentTimeMillis()) return false
        if (defaultSignUrl.isBlank()) return false
        val file = File(sessionDir, "$uin.android.session.json")
        if (!file.isFile) return false
        val store = withContext(Dispatchers.IO) {
            runCatching { AndroidSessionStore.fromJson(file.readText(Charsets.UTF_8)) }.getOrNull()
        } ?: return false
        return connectLocks.computeIfAbsent(uin) { Mutex() }.withLock {
            if (isOnline(uin)) return@withLock true
            runCatching {
                val sso = buildSsoClient(uin, store, defaultSignUrl)
                WtLoginClient(sso).recoverSession()
                clients[uin]?.close()
                clients[uin] = sso
                needVerify.remove(uin)
                saveAndroidSession(uin, store)
                touchAccount(uin, store.nickname)
                refreshProfile(uin)
                refreshIfStaleAsync(uin)
                ServerLog.i(TAG, "uin=$uin 进窗建连成功")
                connectBlockedUntil.remove(uin)
            }.onFailure {
                val msg = it.message.orEmpty()
                ServerLog.w(TAG, "uin=$uin 进窗建连失败：${it.javaClass.simpleName}: $msg")
                if (msg.contains("需要人工")) {
                    needVerify[uin] = msg
                    ServerLog.w(TAG, "uin=$uin 需要人工登录，已熔断自动建连")
                } else {
                    connectBlockedUntil[uin] = System.currentTimeMillis() + CONNECT_RETRY_COOLDOWN_MS
                }
            }.isSuccess
        }
    }

    /** 出窗彻底断开长连接（保留 session 文件，下次进窗再恢复）。 */
    fun disconnect(uin: String, reason: String) {
        recoveryJobs.remove(uin)?.cancel()
        val client = clients.remove(uin) ?: return
        runCatching { client.close() }
        ServerLog.i(TAG, "uin=$uin 长连接已断开（$reason）")
    }

    /**
     * 上线后补一条账号记录（保留用户已设置的每日任务开关），昵称缺失时保留旧值。
     */
    private fun touchAccount(uin: String, nickname: String = "") {
        removedUins.remove(uin)
        val existing = ledger.getAccount(uin)
        ledger.upsertAccount(
            AccountInfo(
                uin = uin,
                nickname = nickname.ifBlank { existing?.nickname.orEmpty() },
                enabled = true,
                tasksEnabled = existing?.tasksEnabled ?: true,
                qqVersion = existing?.qqVersion ?: AndroidAppInfo.DEFAULT_QQ_VERSION,
            ),
        )
    }

    /** 通过 0xfe1_2 拉取真实昵称并落库；失败返回 null，不影响登录。 */
    suspend fun refreshProfile(uin: String): String? = withContext(Dispatchers.IO) {
        val uid = clients[uin]?.sessionStore?.uid.orEmpty()
        val profile = runCatching { selfProfile.fetch(uin, uid) }.getOrElse {
            ServerLog.w(TAG, "uin=$uin 拉取昵称异常：${it.javaClass.simpleName}: ${it.message}")
            null
        } ?: return@withContext null
        if (!ledger.setNickname(uin, profile.nickname)) {
            ledger.upsertAccount(AccountInfo(uin = uin, nickname = profile.nickname, enabled = true))
        }
        clients[uin]?.sessionStore?.nickname = profile.nickname
        profile.nickname
    }

    /** 启动时自动从 sessionDir 加载已保存的 AndroidSessionStore 并尝试重连上线。 */
    fun restoreAllSessions() {
        if (defaultSignUrl.isBlank()) {
            ServerLog.w(TAG, "AUTOSININ_SIGN_URL not set; skip restoring sessions")
            return
        }
        val androidFiles = sessionDir.listFiles { f -> f.isFile && f.name.endsWith(".android.session.json") }.orEmpty()
        for (file in androidFiles) {
            runCatching {
                val store = AndroidSessionStore.fromJson(file.readText(Charsets.UTF_8))
                if (store.uin <= 0L) return@runCatching
                val uin = store.uin.toString()
                scope.launch {
                    restoreSingleAndroid(uin, store)
                }
            }.onFailure {
                ServerLog.w(TAG, "failed to load android session ${file.name}: ${it.message}")
            }
        }
    }

    private suspend fun restoreSingleAndroid(uin: String, store: AndroidSessionStore) {
        val mode = presence.modeOf(uin)
        if (mode == PresenceMode.MANUAL_OFFLINE) {
            ServerLog.i(TAG, "uin=$uin 手动下线中，跳过启动建连")
            return
        }
        if (mode != PresenceMode.MANUAL_ONLINE && !windowGate(uin)) {
            ServerLog.i(TAG, "uin=$uin 不在今日在线窗口，跳过启动建连")
            return
        }
        connectLocks.computeIfAbsent(uin) { Mutex() }.withLock {
            if (isOnline(uin)) return@withLock
        runCatching {
            if (store.deviceName.startsWith("Lagrange-") || store.deviceName == "22041211AC") {
                store.deviceName = REAL_DEVICE_NAME
            }
            val sso = buildSsoClient(uin, store, defaultSignUrl)
            // 启动恢复只走 a2/a1，不自动打密码登录（否则每次都推高一次风控）
            WtLoginClient(sso).recoverSession()
            clients[uin]?.close()
            clients[uin] = sso
            needVerify.remove(uin)
            saveAndroidSession(uin, store)
            touchAccount(uin, store.nickname)
            refreshProfile(uin)
            ServerLog.i(TAG, "uin=$uin android session restored and logged in")
        }.onFailure {
            val msg = it.message.orEmpty()
            ServerLog.w(TAG, "uin=$uin android restore failed: ${it.javaClass.simpleName}: $msg")
            if (msg.contains("需要人工")) {
                needVerify[uin] = msg
                ServerLog.w(TAG, "uin=$uin 需要人工登录（已停止自动重试，避免推高风控）")
            } else {
                scheduleRecovery(uin, "startup restore failed: $msg")
            }
        }
        }
    }

    fun startQrLogin(
        signUrlOverride: String? = null,
        @Suppress("unused") signTokenOverride: String? = null,
        targetUin: String? = null,
    ): QrLoginStateDto {
        val signUrl = signUrlOverride?.takeIf { it.isNotBlank() } ?: defaultSignUrl
        if (signUrl.isBlank()) {
            return QrLoginStateDto(qrId = "", status = "ERROR", error = "未配置 AUTOSININ_SIGN_URL")
        }
        pruneQrSessions()
        val qrId = "qr-${UUID.randomUUID().toString().take(8)}"
        val initial = QrLoginStateDto(qrId = qrId, status = "LOGGING_IN")
        qrSessions[qrId] = initial

        val store = createQrStore(targetUin)
        val sso = buildSsoClient("0", store, signUrl)
        val wt = WtLoginClient(sso)

        scope.launch {
            runCatching {
                val qr = wt.fetchQrCode()
                val pngB64 = Base64.getEncoder().encodeToString(qr.qrPng)
                qrSessions[qrId] = QrLoginStateDto(
                    qrId = qrId,
                    status = "WAITING_FOR_SCAN",
                    url = qr.qrUrl,
                    pngBase64 = pngB64,
                )
                ServerLog.i(TAG, "qrId=$qrId QR fetched url=${qr.qrUrl}")

                var confirmed: WtLoginClient.QrCodePollResult.Confirmed? = null
                repeat(60) {
                    delay(2000L)
                    when (val poll = wt.queryQrCodeState(qr.qrSig)) {
                        is WtLoginClient.QrCodePollResult.Confirmed -> {
                            confirmed = poll
                            return@repeat
                        }
                        WtLoginClient.QrCodePollResult.WaitingForScan -> {
                            qrSessions[qrId] = QrLoginStateDto(
                                qrId = qrId,
                                status = "WAITING_FOR_SCAN",
                                url = qr.qrUrl,
                                pngBase64 = pngB64,
                            )
                        }
                        WtLoginClient.QrCodePollResult.WaitingForConfirm -> {
                            qrSessions[qrId] = QrLoginStateDto(
                                qrId = qrId,
                                status = "WAITING_FOR_CONFIRMATION",
                                url = qr.qrUrl,
                                pngBase64 = pngB64,
                            )
                        }
                        WtLoginClient.QrCodePollResult.Expired -> {
                            qrSessions[qrId] = QrLoginStateDto(qrId = qrId, status = "EXPIRED", error = "二维码已过期")
                            sso.close()
                            return@launch
                        }
                        WtLoginClient.QrCodePollResult.Cancelled -> {
                            qrSessions[qrId] = QrLoginStateDto(qrId = qrId, status = "CANCELLED", error = "用户取消扫码")
                            sso.close()
                            return@launch
                        }
                        is WtLoginClient.QrCodePollResult.Unknown -> Unit
                    }
                }

                val res = confirmed ?: error("二维码轮询超时")
                wt.completeQrLogin(res)
                val uinStr = res.uin.toString()
                clients[uinStr]?.close()
                clients[uinStr] = sso
                // 手动登录成功即解除熔断，否则该账号后续掉线将不再自动恢复
                needVerify.remove(uinStr)
                clearRenewState(uinStr)
                saveAndroidSession(uinStr, store)
                touchAccount(uinStr, store.nickname)
                refreshProfile(uinStr)
                qrSessions[qrId] = QrLoginStateDto(qrId = qrId, status = "LOGGED_IN", uin = uinStr)
                ServerLog.i(TAG, "uin=$uinStr android QR login succeeded")
            }.onFailure { err ->
                sso.close()
                ServerLog.w(TAG, "qrId=$qrId android QR login failed: ${err.message}")
                qrSessions[qrId] = QrLoginStateDto(
                    qrId = qrId,
                    status = "ERROR",
                    error = "${err.javaClass.simpleName}: ${err.message}",
                )
            }
        }
        return initial
    }

    /** 发起一次 Android 协议账密登录（配合自建 :qsign-server），支持异步滑块/短信验证。 */
    fun startAndroidLogin(uin: Long, password: String, signUrlOverride: String? = null): QrLoginStateDto {
        val signUrl = signUrlOverride?.takeIf { it.isNotBlank() } ?: defaultSignUrl
        if (signUrl.isBlank()) {
            return QrLoginStateDto(qrId = "", status = "ERROR", error = "未配置 AUTOSININ_SIGN_URL")
        }
        pruneQrSessions()
        val uinStr = uin.toString()
        val loginId = "android-$uinStr-${UUID.randomUUID().toString().take(8)}"
        val initial = QrLoginStateDto(qrId = loginId, status = "LOGGING_IN", uin = uinStr)
        qrSessions[loginId] = initial

        val store = loadOrCreateStoreWithStableDevice(uin, password)
        val sso = buildSsoClient(uinStr, store, signUrl)
        val wt = WtLoginClient(sso)

        scope.launch {
            runCatching {
                wt.login(
                    onRequireCaptchaTicket = { url ->
                        val deferred = CompletableDeferred<String>()
                        pendingVerifications[loginId] = deferred
                        qrSessions[loginId] = QrLoginStateDto(
                            qrId = loginId,
                            status = "NEED_CAPTCHA",
                            url = url,
                            uin = uinStr,
                        )
                        ServerLog.i(TAG, "loginId=$loginId captcha required: $url")
                        try {
                            withTimeout(VERIFICATION_TIMEOUT_MS) { deferred.await() }
                        } finally {
                            pendingVerifications.remove(loginId, deferred)
                        }
                    },
                    onRequireSmsCode = { countryCode, phone, tips ->
                        val deferred = CompletableDeferred<String>()
                        pendingVerifications[loginId] = deferred
                        qrSessions[loginId] = QrLoginStateDto(
                            qrId = loginId,
                            status = "NEED_SMS",
                            url = "$countryCode $phone $tips".trim(),
                            uin = uinStr,
                        )
                        ServerLog.i(TAG, "loginId=$loginId sms required: $countryCode $phone")
                        try {
                            withTimeout(VERIFICATION_TIMEOUT_MS) { deferred.await() }
                        } finally {
                            pendingVerifications.remove(loginId, deferred)
                        }
                    },
                )
                clients[uinStr]?.close()
                clients[uinStr] = sso
                needVerify.remove(uinStr)
                clearRenewState(uinStr)
                saveAndroidSession(uinStr, store)
                touchAccount(uinStr, store.nickname)
                refreshProfile(uinStr)
                qrSessions[loginId] = QrLoginStateDto(qrId = loginId, status = "LOGGED_IN", uin = uinStr)
                ServerLog.i(TAG, "uin=$uinStr android login succeeded (mode=$protocolMode)")
            }.onFailure { err ->
                sso.close()
                pendingVerifications.remove(loginId)?.cancel()
                ServerLog.w(TAG, "uin=$uinStr android login failed: ${err.message}")
                qrSessions[loginId] = QrLoginStateDto(
                    qrId = loginId,
                    status = "ERROR",
                    uin = uinStr,
                    error = "${err.javaClass.simpleName}: ${err.message}",
                )
            }
        }

        return initial
    }

    fun submitVerification(loginId: String, value: String): Boolean {
        val deferred = pendingVerifications.remove(loginId) ?: return false
        return deferred.complete(value.trim())
    }

    fun getQrState(qrId: String): QrLoginStateDto? {
        pruneQrSessions()
        return qrSessions[qrId]
    }

    internal fun pruneQrSessions(nowMs: Long = System.currentTimeMillis()) {
        val cutoff = nowMs - QR_SESSION_TTL_MS
        qrSessions.entries.removeIf { (id, state) ->
            state.updatedAt < cutoff && !pendingVerifications.containsKey(id)
        }
    }

    fun checkSignServerHealth(): SignHealthDto {
        if (defaultSignUrl.isBlank()) {
            return SignHealthDto(configured = false, url = "", healthy = false, detail = "未配置 AUTOSININ_SIGN_URL")
        }
        val target = defaultSignUrl.trimEnd('/') + "/health"
        return runCatching {
            val req = Request.Builder().url(target).get().build()
            healthClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                SignHealthDto(
                    configured = true,
                    url = defaultSignUrl,
                    healthy = resp.isSuccessful,
                    detail = if (resp.isSuccessful) body.take(120) else "HTTP ${resp.code}",
                )
            }
        }.getOrElse {
            SignHealthDto(configured = true, url = defaultSignUrl, healthy = false, detail = "${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun createQrStore(targetUin: String?): AndroidSessionStore {
        val uinLong = targetUin?.trim()?.toLongOrNull()
        if (uinLong != null && uinLong > 0L) {
            return loadOrCreateStoreWithStableDevice(uinLong, "").apply {
                this.uin = 0L
                this.password = ""
            }
        }
        return AndroidSessionStore.empty(0L, "", DeviceProfile.freshAndroidId(), REAL_DEVICE_NAME)
    }

    private fun buildSsoClient(uin: String, store: AndroidSessionStore, signUrl: String): SsoClient {
        return SsoClient(
            appInfo = resolveAndroidAppInfo(),
            sessionStore = store,
            signClient = qsignClientFor(signUrl),
            scope = scope,
            onOffline = { reason ->
                val actualUin = if (store.uin > 0L) store.uin.toString() else uin
                when {
                    actualUin == "0" -> {
                        ServerLog.i(TAG, "uin=0（扫码未完成）连接结束: $reason")
                    }
                    reason.startsWith("server push:") -> {
                        ServerLog.w(TAG, "uin=$actualUin 被服务端踢下线，已熔断自动重连: $reason")
                        needVerify[actualUin] = "被服务端踢下线（$reason），请人工重新登录"
                        clients.remove(actualUin)?.close()
                    }
                    else -> {
                        ServerLog.w(TAG, "uin=$actualUin went offline: $reason")
                        scheduleRecovery(actualUin, reason)
                    }
                }
            },
        )
    }

    // ------------------------------------------------------------------
    // 掉线自愈 + 令牌保鲜
    // ------------------------------------------------------------------

    private val recoveryJobs = ConcurrentHashMap<String, Job>()
    /** 同一 uin 的建连/恢复串行化：启动恢复与调度器进窗建连可能同时发生。 */
    private val connectLocks = ConcurrentHashMap<String, Mutex>()

    /** 进窗建连失败后的冷却时间，避免每 30s tick 反复打登录接口。 */
    private val connectBlockedUntil = ConcurrentHashMap<String, Long>()

    private val presence = PresenceStore(ledger)
    private val needVerify = ConcurrentHashMap<String, String>()
    private val refreshDue = ConcurrentHashMap<String, Long>()
    private val renewMutexes = ConcurrentHashMap<String, Mutex>()
    private val renewCooldownUntil = ConcurrentHashMap<String, Long>()
    private val lastRenewSuccessAt = ConcurrentHashMap<String, Long>()

    /** 已从账号列表删除的 uin：在途的续期不能再把会话文件写回来。 */
    private val removedUins: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 手动登录成功后旧票据已作废，续期相关的限流状态一并清掉，否则新票据的 -10003 会被冷却误拦。 */
    private fun clearRenewState(uin: String) {
        lastRenewSuccessAt.remove(uin)
        renewCooldownUntil.remove(uin)
    }

    /** 需要人工验证（滑块/短信），自动恢复到此为止。 */
    private class NeedVerification(message: String) : Exception(message)

    /** 每隔一段时间用 a1 主动换新令牌，避免"放一夜就掉"。 */
    fun isReadyForTasks(uin: String): Boolean =
        clients[uin]?.isOnline == true && !needVerify.containsKey(uin)

    suspend fun renewNow(uin: String): Boolean = renewLocked(uin, "手动")

    suspend fun renewForRetry(uin: String, requestStartedAt: Long): Boolean {
        val lock = renewMutexes.computeIfAbsent(uin) { Mutex() }
        return lock.withLock {
            if ((lastRenewSuccessAt[uin] ?: 0L) > requestStartedAt) {
                ServerLog.i(TAG, "uin=$uin 本请求发起后已续期成功，直接复用新票据")
                return@withLock true
            }
            val now = System.currentTimeMillis()
            if (now < (renewCooldownUntil[uin] ?: 0L)) {
                ServerLog.i(TAG, "uin=$uin 续期冷却中且本请求未赶上，跳过")
                return@withLock false
            }
            renewCooldownUntil[uin] = now + RENEW_COOLDOWN_MS
            renewOnce(uin, "收到 -10003 后自动")
        }
    }

    fun refreshIfStale(uin: String) = runBlocking { refreshIfStaleAsync(uin) }

    suspend fun refreshIfStaleAsync(uin: String) {
        val client = clients[uin] ?: return
        if (!client.isOnline) return
        val updatedAt = client.sessionStore.psKeyUpdatedAt
        val ageMs = System.currentTimeMillis() - updatedAt
        if (updatedAt > 0L && ageMs < PSKEY_MAX_AGE_MS) {
            ServerLog.i(TAG, "uin=$uin p_skey 仍新鲜（${ageMs / 60_000} 分钟），跳过刷新")
            return
        }
        if (renewLocked(uin, "任务前")) {
            ServerLog.i(TAG, "uin=$uin 任务前刷新票据成功（原 p_skey 已 ${ageMs / 60_000} 分钟）")
        }
    }

    /** 定时刷新鲜、任务前刷新、业务重试、手动续期共用同一把账号锁，避免并发 EasyLogin 互顶票据。 */
    private suspend fun renewLocked(uin: String, reason: String): Boolean =
        renewMutexes.computeIfAbsent(uin) { Mutex() }.withLock { renewOnce(uin, reason) }

    /** 调用方必须已持有 renewMutexes[uin]；只有服务端明确拒绝 a1 才熔断，网络/签名抖动只算本次失败。 */
    private suspend fun renewOnce(uin: String, reason: String): Boolean {
        val client = clients[uin] ?: return false
        return try {
            WtLoginClient(client).renewSession()
            saveAndroidSession(uin, client.sessionStore)
            lastRenewSuccessAt[uin] = System.currentTimeMillis()
            ServerLog.i(TAG, "uin=$uin ${reason}续期成功")
            true
        } catch (e: RenewRejected) {
            needVerify[uin] = "需要人工重新登录：${reason}续期被拒绝（code=${e.code}）"
            clients.remove(uin)?.close()
            ServerLog.w(TAG, "uin=$uin ${reason}续期被服务端拒绝，已熔断：${e.message}")
            false
        } catch (e: Exception) {
            ServerLog.w(TAG, "uin=$uin ${reason}续期遇到瞬时异常，本次放弃、不熔断：${e.message}")
            false
        }
    }

    private fun nextRefreshAt(): Long {
        val span = REFRESH_MIN_MS + Random.nextLong(REFRESH_MAX_MS - REFRESH_MIN_MS)
        val jitter = (span * REFRESH_JITTER_RATIO).toLong()
        return System.currentTimeMillis() + span + Random.nextLong(-jitter, jitter + 1)
    }

    private fun startRefreshLoop() {
        scope.launch {
            while (isActive) {
                delay(REFRESH_TICK_MS)
                refreshDue.keys.retainAll(clients.keys)
                val snapshot = clients.entries.toList().filter { it.value.isOnline }
                var renewed = 0
                for ((uin, _) in snapshot) {
                    val due = refreshDue.getOrPut(uin) { nextRefreshAt() }
                    if (System.currentTimeMillis() < due) continue
                    if (renewed > 0) delay(Random.nextLong(STAGGER_MIN_MS, STAGGER_MAX_MS))
                    val next = nextRefreshAt()
                    if (renewLocked(uin, "定时")) {
                        ServerLog.i(TAG, "uin=$uin 下次定时续期约 ${(next - System.currentTimeMillis()) / 60_000} 分钟后")
                    } else {
                        scheduleRecovery(uin, "refresh failed")
                    }
                    refreshDue[uin] = next
                    renewed++
                }
            }
        }
    }

    /** 巡检：发现有客户端掉线且没有恢复任务在跑，就拉起来。 */
    private fun startWatchdog() {
        scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                pruneQrSessions()
                for ((uin, client) in clients.entries.toList()) {
                    if (!client.isOnline &&
                        recoveryJobs[uin]?.isActive != true &&
                        !needVerify.containsKey(uin)
                    ) {
                        scheduleRecovery(uin, "watchdog: client offline")
                    }
                }
            }
        }
    }

    /**
     * 自动恢复：a2 重连 → a1 续期，指数退避 2s→60s。
     * 绝不自动打密码登录（会推高风险且必然卡验证码）。
     */
    private fun scheduleRecovery(uin: String, reason: String) {
        val mode = presence.modeOf(uin)
        if (mode == PresenceMode.MANUAL_OFFLINE) {
            ServerLog.i(TAG, "uin=$uin 手动下线中，跳过自动恢复（reason=$reason）")
            return
        }
        // 窗外主动断开后，onOffline 回调不能把账号又拉回来；手动上线则放行
        if (mode != PresenceMode.MANUAL_ONLINE && !windowGate(uin)) {
            ServerLog.i(TAG, "uin=$uin 不在今日在线窗口，跳过自动恢复（reason=$reason）")
            return
        }
        if (recoveryJobs[uin]?.isActive == true) return
        // 熔断：已判定需要人工验证的账号不再自动重试，避免每 2 分钟打一轮登录推高风险
        if (needVerify.containsKey(uin)) {
            ServerLog.i(TAG, "uin=$uin 处于需人工验证状态，跳过自动恢复（reason=$reason）")
            return
        }
        recoveryJobs[uin] = scope.launch {
            var backoff = 2_000L
            try {
                repeat(MAX_RECOVERY_ATTEMPTS) { attempt ->
                    delay(backoff)
                    val outcome = runCatching { recoverOnce(uin) }
                    outcome.onSuccess {
                        needVerify.remove(uin)
                        ServerLog.i(TAG, "uin=$uin 自动恢复成功（第 ${attempt + 1} 次尝试，reason=$reason）")
                        return@launch
                    }
                    val err = outcome.exceptionOrNull()
                    if (err is NeedVerification) {
                        needVerify[uin] = err.message ?: "需要人工验证"
                        ServerLog.w(TAG, "uin=$uin 自动恢复停止：${err.message}")
                        clients.remove(uin)?.close()
                        return@launch
                    }
                    ServerLog.w(TAG, "uin=$uin 第 ${attempt + 1} 次恢复失败：${err?.message}")
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                }
                ServerLog.w(TAG, "uin=$uin 自动恢复放弃（已尝试 $MAX_RECOVERY_ATTEMPTS 次）")
                // 清掉残留离线客户端并关连接，避免 watchdog 反复命中与半开 socket 泄漏
                clients.remove(uin)?.close()
            } finally {
                recoveryJobs.remove(uin)
            }
        }
    }

    private suspend fun recoverOnce(uin: String) {
        val file = File(sessionDir, "$uin.android.session.json")
        if (!file.isFile) throw IllegalStateException("会话文件不存在：${file.name}")
        val store = AndroidSessionStore.fromJson(file.readText(Charsets.UTF_8))
        val sso = buildSsoClient(uin, store, defaultSignUrl)
        try {
            WtLoginClient(sso).recoverSession()
        } catch (e: Exception) {
            sso.close()
            val msg = e.message.orEmpty()
            // a1 被服务端明确拒绝时自动恢复没有意义，直接停下等人工登录
            if (e is RenewRejected || msg.contains("Captcha") || msg.contains("人工")) {
                throw NeedVerification("需要人工登录：$msg")
            }
            throw e
        }
        clients[uin]?.close()
        clients[uin] = sso
        saveAndroidSession(uin, store)
        touchAccount(uin, store.nickname)
        refreshProfile(uin)
    }

    /** 当前需要人工验证的账号（供 UI 提示）。 */
    fun pendingVerifications(): Map<String, String> = needVerify.toMap()

    /**
     * 删除账号：断开连接、停掉恢复任务、清掉续期状态与会话/设备文件。
     * 只删数据库的话账号会继续在后台挂机，重启时 restoreAllSessions 还会把它拉回来。
     */
    fun forgetAccount(uin: String) {
        clients.remove(uin)?.close()
        recoveryJobs.remove(uin)?.cancel()
        refreshDue.remove(uin)
        needVerify.remove(uin)
        connectLocks.remove(uin)
        connectBlockedUntil.remove(uin)
        renewMutexes.remove(uin)
        renewCooldownUntil.remove(uin)
        lastRenewSuccessAt.remove(uin)
        removedUins.add(uin)
        runCatching { File(sessionDir, "$uin.android.session.json").delete() }
        ServerLog.i(TAG, "uin=$uin 账号已删除，连接与会话文件已清理")
    }

    private fun saveAndroidSession(uin: String, store: AndroidSessionStore) {
        // 账号已删除时不能再落盘，否则在途续期会把刚删掉的会话文件写回来
        if (uin in removedUins) {
            ServerLog.w(TAG, "uin=$uin 账号已删除，跳过写会话文件")
            return
        }
        val file = File(sessionDir, "$uin.android.session.json")
        writeTextAtomically(file, store.toJson())
        saveDeviceProfile(uin, store)
    }

    private fun writeTextAtomically(target: File, content: String) {
        val dir = target.parentFile ?: File(".")
        dir.mkdirs()
        val tmp = File(dir, "${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    @Serializable
    private data class StoredDeviceProfile(
        val guidHex: String,
        val androidId: String,
        val qimei: String,
        val deviceName: String,
        // 完整设备档案；旧文件没有该字段时按默认（真机 rubens）补齐
        val device: DeviceProfile = DeviceProfile(),
    )

    private fun deviceDir(): File = File(sessionDir.parentFile ?: File("data"), "devices")

    private fun saveDeviceProfile(uin: String, store: AndroidSessionStore) {
        runCatching {
            val dir = deviceDir().apply { mkdirs() }
            val profile = StoredDeviceProfile(
                guidHex = store.guid.joinToString("") { "%02x".format(it) },
                androidId = store.androidId,
                qimei = store.qimei,
                deviceName = store.deviceName,
                device = store.device,
            )
            val json = DEVICE_JSON.encodeToString(StoredDeviceProfile.serializer(), profile)
            writeTextAtomically(File(dir, "$uin.device.json"), json)
        }
    }

    private fun loadOrCreateStoreWithStableDevice(uin: Long, password: String): AndroidSessionStore {
        val uinStr = uin.toString()
        val sessionFile = File(sessionDir, "$uinStr.android.session.json")
        if (sessionFile.isFile) {
            runCatching {
                val existing = AndroidSessionStore.fromJson(sessionFile.readText(Charsets.UTF_8)).apply {
                    this.uin = uin
                    this.password = password
                    if (this.deviceName.startsWith("Lagrange-") || this.deviceName == "22041211AC") {
                        this.deviceName = REAL_DEVICE_NAME
                    }
                    this.state = AndroidSessionStore.State()
                }
                saveDeviceProfile(uinStr, existing)
                return existing
            }
        }
        val devFile = File(deviceDir(), "$uinStr.device.json")
        if (devFile.isFile) {
            runCatching {
                val prof = DEVICE_JSON.decodeFromString(StoredDeviceProfile.serializer(), devFile.readText(Charsets.UTF_8))
                val guidBytes = prof.guidHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                if (guidBytes.size == 16) {
                    return AndroidSessionStore(
                        uin = uin,
                        password = password,
                        guid = guidBytes,
                        androidId = prof.androidId,
                        qimei = prof.qimei,
                        deviceName = prof.deviceName,
                        device = prof.device,
                    )
                }
            }
        }
        val fresh = AndroidSessionStore.empty(uin, password, DeviceProfile.freshAndroidId(), REAL_DEVICE_NAME)
        saveDeviceProfile(uinStr, fresh)
        return fresh
    }

    fun shutdown() {
        clients.values.forEach { it.close() }
        clients.clear()
        scope.cancel()
    }

    private fun resolveAndroidAppInfo(): AndroidAppInfo =
        if (protocolMode == "android_phone") AndroidAppInfo.DEFAULT_PHONE else AndroidAppInfo.DEFAULT_PAD

    companion object {
        private const val TAG = "SSO_MGR"
        private const val REAL_DEVICE_NAME = "24091RPADC"
        private const val REFRESH_TICK_MS = 5 * 60 * 1000L
        private const val REFRESH_MIN_MS = 3 * 24 * 60 * 60 * 1000L
        private const val REFRESH_MAX_MS = 5 * 24 * 60 * 60 * 1000L
        private const val REFRESH_JITTER_RATIO = 0.05
        private const val PSKEY_MAX_AGE_MS = 6 * 60 * 60 * 1000L
        private const val CONNECT_RETRY_COOLDOWN_MS = 10 * 60 * 1000L
        private const val RENEW_COOLDOWN_MS = 5 * 60 * 1000L
        private const val STAGGER_MIN_MS = 30_000L
        private const val STAGGER_MAX_MS = 90_000L
        private const val WATCHDOG_INTERVAL_MS = 2 * 60 * 1000L       // 2 分钟巡检
        private const val QR_SESSION_TTL_MS = 10 * 60 * 1000L          // 10 分钟清理过期登录态
        private const val VERIFICATION_TIMEOUT_MS = 5 * 60 * 1000L     // 5 分钟验证码超时
        private const val MAX_RECOVERY_ATTEMPTS = 10
        private const val MAX_BACKOFF_MS = 60_000L
        private val DEVICE_JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    }
}
