package io.github.luna.autosinin.server.pet

/**
 * 风控/预算门控（迁移自 `CareManager.CareBan`、`PayMonitor`、`PauseGate`、`RecallGuard` 的纯逻辑部分）。
 *
 * 服务端姿态：
 *  - **付费/点券动作硬锁**：`allowPaidActions=false` 时不放行任何付费分支；
 *  - 金币直购（饼干/香皂）受当日支出上限与预留金双重约束；
 *  - 写请求撞到 “Ban state / forbid write” 时进入指数冷却（15 分钟起，翻倍封顶 6 小时），
 *    到期自动重探，不再像旧版那样锁一整天。
 */
object PetGuards {

    const val FAIL_LIMIT = 3
    const val BAN_BASE_MS = 15 * 60_000L
    const val BAN_MAX_MS = 6 * 60 * 60_000L

    const val KEY_FEED = "feed"
    const val KEY_BATH = "bath"

    private val BAN_KEYWORDS = listOf("ban state", "forbit write", "forbid write")

    fun isBanText(why: String): Boolean = BAN_KEYWORDS.any { why.contains(it, ignoreCase = true) }

    /** 第 [hits] 次撞 Ban 的冷却时长（15→30→60→120→240→360 分钟封顶）。 */
    fun banCooldownMs(hits: Int): Long {
        var ms = BAN_BASE_MS
        repeat((hits - 1).coerceIn(0, 10)) { ms = (ms * 2).coerceAtMost(BAN_MAX_MS) }
        return ms.coerceAtMost(BAN_MAX_MS)
    }

    fun banUntil(state: PetAccountState, key: String): Long =
        if (key == KEY_FEED) state.feedBanUntilMs else state.bathBanUntilMs

    fun banHits(state: PetAccountState, key: String): Int =
        if (key == KEY_FEED) state.feedFailCount else state.bathFailCount

    fun failCount(state: PetAccountState, key: String): Int = state.count("$key-fail")

    /** 被拦下 = 语义性连拒满额（当天跳过），或正处在 Ban 冷却里（到期自动放行）。 */
    fun careBlocked(state: PetAccountState, key: String, nowMs: Long): Boolean =
        failCount(state, key) >= FAIL_LIMIT || banUntil(state, key) > nowMs

    /**
     * 记一次写失败：Ban 文案进冷却（不计语义连拒）；其它错误累计连拒，满 [FAIL_LIMIT] 当天跳过。
     * @return 更新后的 state 与给用户看的一句话。
     */
    fun noteCareFailure(state: PetAccountState, key: String, why: String, nowMs: Long): Pair<PetAccountState, String> {
        if (isBanText(why)) {
            val hits = banHits(state, key) + 1
            val ms = banCooldownMs(hits)
            val updated = if (key == KEY_FEED) {
                state.copy(feedFailCount = hits, feedBanUntilMs = nowMs + ms)
            } else {
                state.copy(bathFailCount = hits, bathBanUntilMs = nowMs + ms)
            }
            val min = (ms + 59_999L) / 60_000L
            return updated to "服务端临时禁止写请求，冷却 $min 分钟（第 $hits 次）"
        }
        val n = failCount(state, key) + 1
        val updated = state.bump("$key-fail")
        return updated to if (n < FAIL_LIMIT) {
            "第 $n 次未生效（满 $FAIL_LIMIT 次当天跳过）：${why.take(90)}"
        } else {
            "连续 $n 次被拒，今天不再重试：${why.take(90)}"
        }
    }

    fun clearCareFailure(state: PetAccountState, key: String): PetAccountState {
        val nextCounters = state.counters - "$key-fail"
        return if (key == KEY_FEED) {
            state.copy(feedFailCount = 0, feedBanUntilMs = 0, counters = nextCounters)
        } else {
            state.copy(bathFailCount = 0, bathBanUntilMs = 0, counters = nextCounters)
        }
    }

    /** 金币直购是否放行：当日模块支出 + 本次 ≤ 上限，且买完不低于预留金。 */
    fun spendAllowed(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        currentGold: Long,
        amount: Long,
    ): Boolean {
        if (amount <= 0) return true
        if (state.moduleSpendGold + amount > cfg.dailySpendCapGold) return false
        return currentGold - amount >= cfg.reserveGold
    }

    /** 付费/点券动作是否放行（服务端默认硬锁）。 */
    fun paidActionAllowed(cfg: PetPolicyConfig): Boolean = cfg.allowPaidActions

    /**
     * 召回判定（对齐原 `RecallGuard`）：
     *  - 自家任务不主动召回（只在出窗收尾/自家冒险天气异常时处理）；
     *  - 外部任务必须是**打工**（state=51）；
     *  - 默认必须有 0x994a“雇佣了”通知确认；只有开了 `recallExternalOn` 才允许对
     *    “不是本模块开的打工”（含用户亲手开的）直接按进度召回；
     *  - 到 `recallAtProgress`（或 immediate）才召回。
     * 返回 null 表示不召回。
     */
    fun recallReason(
        cfg: PetPolicyConfig,
        pending: PetPendingStory,
        mine: Boolean,
        hiredConfirmed: Boolean,
        workingState: Boolean,
        progress: Double,
        remainingSec: Long,
        weatherWarned: Boolean,
        nowMs: Long,
        windowEndAtMs: Long,
    ): String? {
        if (remainingSec <= 0) return null
        if (cfg.weatherGuard && weatherWarned && mine) return "叙事出现天气异常（整趟零金币），提前召回"
        // 自家正常进行中的任务不因出窗而强行召回，让其自然跑完并在下次上线后结算
        if (!cfg.recallEnabled || mine) return null
        if (!workingState) return null
        if (!hiredConfirmed && !cfg.recallExternalOn) return null
        val label = if (hiredConfirmed) "确认被雇" else "外部打工"
        val wrapAt = if (cfg.windowWrapUpMinutes > 0 && windowEndAtMs > 0) {
            windowEndAtMs - cfg.windowWrapUpMinutes * 60_000L
        } else {
            Long.MAX_VALUE
        }
        if (nowMs >= wrapAt) return "$label：临近在线窗口结束，提前召回"
        if (cfg.recallMode == "immediate") {
            return "$label：已设为立刻召回"
        }
        if (cfg.recallAtProgress <= 0.0) return null
        if (progress >= cfg.recallAtProgress) {
            return "$label：进度 ${(progress * 100).toInt()}% 已进入高分成区间，召回"
        }
        return null
    }
}
