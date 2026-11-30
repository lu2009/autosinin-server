package io.github.luna.autosinin.server.core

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

/** 按 uin 持久化到 kv_state 的 presence.<uin>；AUTO 时清空，避免残留旧状态。 */
class PresenceStore(private val ledger: AccountLedger) {

    fun modeOf(uin: String): PresenceMode = runCatching {
        PresenceMode.valueOf(ledger.getState(key(uin)).orEmpty())
    }.getOrDefault(PresenceMode.AUTO)

    fun set(uin: String, mode: PresenceMode) {
        ledger.setState(key(uin), if (mode == PresenceMode.AUTO) "" else mode.name)
    }

    fun key(uin: String): String = "presence.$uin"
}
