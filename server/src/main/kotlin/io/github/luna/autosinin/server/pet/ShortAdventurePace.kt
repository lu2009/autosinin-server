package io.github.luna.autosinin.server.pet

/**
 * 短冒险节奏（原 `optimizer/ShortAdventurePace.kt`）：
 * 两次短冒险之间至少隔 [gapMs]；连续失败/未确认按 1→2→4→8→16→30 分钟退避，成功清零。
 */
object ShortAdventurePace {
    const val SHORT_ADV_SEC = 300L

    fun waitMs(state: PetAccountState, nowMs: Long, gapMs: Long): Long {
        val byGap = if (state.shortAdvLastSentAtMs > 0 && gapMs > 0) {
            state.shortAdvLastSentAtMs + gapMs - nowMs
        } else {
            0L
        }
        val byBackoff = if (state.shortAdvBackoffUntilMs > nowMs) state.shortAdvBackoffUntilMs - nowMs else 0L
        return maxOf(byGap, byBackoff, 0L)
    }

    fun noteSent(state: PetAccountState, nowMs: Long): PetAccountState =
        state.copy(shortAdvLastSentAtMs = nowMs)

    fun noteOk(state: PetAccountState): PetAccountState =
        state.copy(shortAdvFails = 0, shortAdvBackoffUntilMs = 0L)

    fun noteFail(state: PetAccountState, nowMs: Long): PetAccountState {
        val fails = state.shortAdvFails + 1
        return state.copy(
            shortAdvFails = fails,
            shortAdvBackoffUntilMs = nowMs + backoffMs(fails),
        )
    }

    fun backoffMs(fails: Int): Long =
        if (fails <= 0) 0L else (60_000L shl (fails - 1).coerceIn(0, 5)).coerceAtMost(30 * 60_000L)
}
