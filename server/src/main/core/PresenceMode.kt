package io.github.luna.autosinin.server.core

import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * 账号在线状态的人工覆盖：
 *  - AUTO：完全跟随每日随机在线窗口；
 *  - MANUAL_ONLINE：强制保持在线（窗外也建连/恢复）；
 *  - MANUAL_OFFLINE：强制离线（窗内也不自动建连/恢复）。
 */
enum class PresenceMode {
    AUTO,
    MANUAL_ONLINE,
    MANUAL_OFFLINE,
}

/**
 * 按 uin 持久化到 kv_state 的 presence.<uin>；AUTO 时清空，避免残留旧状态。
 * 内置按 [AccountLedger] 维度共享的写穿缓存，确保不同调用点新建的 PresenceStore(ledger) 保持一致，
 * 并消除 TaskScheduler / PetSchedulerService / /api/accounts 热路径的重复 SQLite 读取。
 */
class PresenceStore(private val ledger: AccountLedger) {

    private val cache: ConcurrentHashMap<String, PresenceMode> = cacheFor(ledger)

    fun modeOf(uin: String): PresenceMode = cache.computeIfAbsent(uin) {
        runCatching {
            PresenceMode.valueOf(ledger.getState(key(uin)).orEmpty())
        }.getOrDefault(PresenceMode.AUTO)
    }

    fun set(uin: String, mode: PresenceMode) {
        ledger.setState(key(uin), if (mode == PresenceMode.AUTO) "" else mode.name)
        cache[uin] = mode
    }

    fun evict(uin: String) {
        cache.remove(uin)
    }

    fun key(uin: String): String = "presence.$uin"

    companion object {
        private val caches = WeakHashMap<AccountLedger, ConcurrentHashMap<String, PresenceMode>>()

        private fun cacheFor(ledger: AccountLedger): ConcurrentHashMap<String, PresenceMode> =
            synchronized(caches) {
                caches.getOrPut(ledger) { ConcurrentHashMap() }
            }
    }
}
