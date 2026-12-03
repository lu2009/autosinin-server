package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.PetValues
import io.github.luna.autosinin.protocol.pet.api.PetApis
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong
import kotlin.random.Random

/** [PetCycleRunner] 各子模块的共享运行环境与通用节拍/时间工具。 */
internal class PetRunnerEnv(
    val store: PetLedgerStore,
    val runtime: PetRuntime,
    val clock: () -> Long,
    val sleeper: (Long) -> Unit,
    val random: Random,
    val windowEndAt: (String, Long) -> Long,
    val zone: ZoneId,
    val log: (String, String) -> Unit,
) {
    fun observeValues(
        state: PetAccountState,
        values: PetValues,
        nowMs: Long,
    ): PetAccountState {
        val gold = values.gold.roundToLong().coerceAtLeast(0)
        val previous = state.lastObservedGold
        val hadBaseline = state.hasGoldBaseline()
        var next = state.copy(
            values = PetValuesSnapshot(values.feel, values.hunger, values.clean, values.total, values.gold),
            valuesAtMs = nowMs,
            lastObservedGold = gold,
        )
        if (!hadBaseline) {
            next = next.copy(dayStartGold = gold)
        } else {
            // 只拿“上次观测以来”的自家支出解释跌幅；观测后清零（对齐原 GoldBaseline 口径）。
            val adjusted = PetGoldBaseline.adjusted(next.dayStartGold, previous, next.selfSpendSinceObserved, gold)
            if (adjusted.unexplained > 0) {
                next = next.copy(dayStartGold = adjusted.newStart)
                log(TAG, "uin=${state.petId} 金币基线校正：手动消费 ${adjusted.unexplained}，新基线 ${adjusted.newStart}")
            }
        }
        val lastPoint = next.goldCurve.lastOrNull()
        val shouldRecordCurve = lastPoint == null ||
            (nowMs - lastPoint.atMs) >= 600_000L ||
            kotlin.math.abs(gold - lastPoint.gold) >= 50L
        if (shouldRecordCurve) {
            next = next.copy(
                goldCurve = (next.goldCurve + PetGoldPoint(nowMs, gold)).takeLast(PetAccountState.MAX_GOLD_CURVE_POINTS),
            )
        }
        return next.copy(selfSpendSinceObserved = 0)
    }

    /** 三属性/每日经验不必每轮都读：6 小时一次足够支撑控制台展示与目标决策。 */
    fun refreshProfileDetails(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        nowMs: Long,
    ): PetAccountState {
        var next = state
        if (cfg.attrReadOn && nowMs - state.attributesAtMs >= DETAILS_REFRESH_MS) {
            val attrs = PetResult.read { apis.profile.attributes() }.getOrNull()
            if (attrs != null) {
                next = next.copy(
                    strength = attrs.strength,
                    intel = attrs.intel,
                    charm = attrs.charm,
                    attributesAtMs = nowMs,
                )
            }
        }
        if (cfg.expReadOn && nowMs - state.dailyExpAtMs >= DETAILS_REFRESH_MS) {
            val exp = PetResult.read { apis.profile.dailyExp() }.getOrNull()
            if (exp != null) {
                next = next.copy(dailyExpToday = exp.today, dailyExpCap = exp.cap, dailyExpAtMs = nowMs)
            }
        }
        return next
    }

    fun taskGapWaitMs(cfg: PetPolicyConfig, state: PetAccountState, nowMs: Long): Long {
        if (cfg.taskGapSeconds <= 0 || state.lastTaskEndAtMs <= 0) return 0L
        return (state.lastTaskEndAtMs + cfg.taskGapSeconds * 1000L - nowMs).coerceAtLeast(0L)
    }

    fun pace(cfg: PetPolicyConfig) {
        if (cfg.maxActionDelayMs <= 0L) return
        val low = cfg.minActionDelayMs.coerceAtLeast(0)
        val high = cfg.maxActionDelayMs.coerceAtLeast(low)
        val ms = if (high <= low) low else random.nextLong(low, high + 1)
        sleepQuietly(ms)
    }

    fun jitter() {
        sleepQuietly(random.nextLong(250L, 900L))
    }

    fun sleepQuietly(ms: Long) {
        try {
            sleeper(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    fun backoffMs(failures: Int): Long {
        val n = failures.coerceIn(1, 6)
        return minOf(FAIL_BACKOFF_MS shl (n - 1), 30 * 60_000L)
    }

    /** 瞬时网络/传输抖动快重试：前 2 次 8s → 15s，第 3 次起回落到标准指数退避。 */
    fun netRetryMs(failures: Int): Long = netRetryDelayMs(failures)

    fun clockText(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

    fun formatDuration(sec: Long): String = when {
        sec <= 0 -> "(时长未知)"
        sec < 60 -> "(${sec}秒)"
        else -> "(${sec / 60}分钟)"
    }

    companion object {
        internal fun netRetryDelayMs(failures: Int): Long = when (failures) {
            1 -> 8_000L
            2 -> 15_000L
            else -> minOf(FAIL_BACKOFF_MS shl (failures.coerceIn(1, 6) - 1), 30 * 60_000L)
        }

        const val TAG = "PET_RUN"
        const val MAIL_CHECK_INTERVAL_MS = 6 * 60 * 60_000L
        const val FRIEND_CARE_INTERVAL_MS = 30 * 60_000L
        const val SPARK_INTERVAL_MS = 5 * 60_000L
        const val SPARK_LIST_INTERVAL_MS = 3 * 60 * 60_000L
        const val SPARK_TONIGHT_INTERVAL_MS = 30 * 60_000L
        const val PAT_INTERVAL_MS = 5 * 60_000L
        const val NOTICE_POLL_MS = 10 * 60_000L
        const val FRIEND_ROSTER_TTL_MS = 6 * 60 * 60_000L
        const val DETAILS_REFRESH_MS = 60 * 60_000L
        const val WEATHER_CHECK_AFTER_SEC = 20L
        const val CLAIM_HISTORY_WINDOW_MS = 15 * 60_000L
        const val DEFAULT_TASK_DURATION_MS = 30 * 60_000L
        const val FAIL_BACKOFF_MS = 5 * 60_000L
        const val CYCLE_CONTINUE_DELAY_MS = 30_000L
    }
}

/** 模块自家支出：同时计入当日预算和“上次观测以来”的基线校正。 */
internal fun PetAccountState.noteSpend(amount: Long): PetAccountState =
    if (amount <= 0L) this
    else copy(
        moduleSpendGold = moduleSpendGold + amount,
        selfSpendSinceObserved = selfSpendSinceObserved + amount,
    )

internal fun Long?.orZero(): Long = this ?: 0L
