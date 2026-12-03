package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.OutingKind
import io.github.luna.autosinin.protocol.pet.OutingRecord
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.api.PetApis
import io.github.luna.autosinin.protocol.pet.api.PetRewardAdApi
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * 历史结算广告奖励补领（rewardType 60，1:1 移植自原项目 `optimizer/AdHistorySweeper.kt`）。
 *
 * 读《出门记录》0x9876_1（游标 = 上一页最后一条时间戳），挑已完成的打工（或全部可领记录：打工/冒险，跳过学习/PK），
 * 跳过已处理集合，逐条走 [PetApis.rewardAd] 领取结算页广告奖励。
 *
 * 同一条 story 只发一次奖；已领过的 report 会回 remoteCode=1000360，计入“已领过”并落盘，
 * 下一轮不再碰。加载阶段失败的条目不落盘，留到下次再试；连续 [FAIL_STREAK_LIMIT] 条失败就停手。
 * 断点（已处理 ID、待补 ID、游标、本段扫描完成标记）持久化到 [PetAccountState]。
 */
class PetAdHistorySweeper(
    private val store: PetLedgerStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai"),
    private val log: (String) -> Unit = {},
    private val onProgress: (PetAdSweepProgress) -> Unit = {},
) {
    data class Outcome(
        val scanned: Int = 0,
        val work: Int = 0,
        val tried: Int = 0,
        val ok: Int = 0,
        val refused: Int = 0,
        val failed: Int = 0,
        val skippedDone: Int = 0,
        val stop: String = "",
    ) {
        fun describe(): String = buildString {
            append("扫描 $scanned 条，打工 $work 条，跳过已领 $skippedDone，")
            append("尝试 $tried，成功 $ok，已领过/被拒 $refused，失败 $failed")
            if (stop.isNotEmpty()) append("（$stop）")
        }
    }

    fun sweep(
        uin: String,
        apis: PetApis,
        maxScan: Int = DEFAULT_MAX_SCAN,
        workOnly: Boolean = true,
        maxPages: Int = Int.MAX_VALUE,
        simulateDelayMs: Long = PetRewardAdApi.DEFAULT_SIMULATE_DELAY_MS,
        betweenItemsDelayMs: Long = 1_000L,
        cancelled: () -> Boolean = { false },
    ): Outcome {
        val startedAt = clock()
        val scanLimit = if (maxScan <= 0) Int.MAX_VALUE else maxScan

        fun report(
            running: Boolean = true,
            scanned: Int = 0,
            total: Int = 0,
            done: Int = 0,
            ok: Int = 0,
            refused: Int = 0,
            failed: Int = 0,
            skippedDone: Int = 0,
            pending: Int = 0,
            scanAt: Long = 0L,
            current: String = "",
            stop: String = "",
        ) {
            onProgress(
                PetAdSweepProgress(
                    running = running,
                    scanned = scanned,
                    total = total,
                    done = done,
                    ok = ok,
                    refused = refused,
                    failed = failed,
                    skippedDone = skippedDone,
                    pending = pending,
                    scanAt = scanAt,
                    current = current,
                    stop = stop,
                    startedAt = startedAt,
                    endedAt = if (running) 0L else clock(),
                ),
            )
        }

        report(current = "正在读取记录")
        val initState = store.loadState(uin)
        apis.session.adoptPetId(initState.petId, initState.petName)
        val petId = runCatching { apis.ensurePetId() }.getOrElse {
            report(running = false, stop = "还没读到 petId")
            return Outcome(stop = "还没读到 petId")
        }
        if (petId.isEmpty()) {
            report(running = false, stop = "还没读到 petId")
            return Outcome(stop = "还没读到 petId")
        }

        val sweepState = store.loadAdSweepState(uin)
        val done = sweepState.doneIds.toMutableSet()
        // 学习(6100)/PK(6900) 结算页没有视频广告可领，直接从历史遗留队列中清理，避免报 1000002 参数错误。
        val pending = sweepState.pendingIds.toMutableSet().apply {
            removeAll { it in done || !isAdEligible(OutingKind.ofStoryId(it)) }
        }
        val resumablePending = pending.filter { matchesMode(OutingKind.ofStoryId(it), workOnly) }
        var cursor = sweepState.cursorMs
        var scanDone = sweepState.scanDone
        var lastPersistAt = startedAt
        var dirtySincePersist = 0

        fun persistSweepState(force: Boolean = false) {
            val now = clock()
            if (!force && dirtySincePersist < PERSIST_BATCH_ITEMS && now - lastPersistAt < PERSIST_INTERVAL_MS) {
                return
            }
            store.saveAdSweepState(
                uin,
                PetAdSweepState(
                    doneIds = done.toList().takeLast(PetAccountState.MAX_AD_SWEEP_DONE),
                    pendingIds = pending.toList().take(PetAccountState.MAX_AD_SWEEP_PENDING),
                    cursorMs = cursor,
                    scanDone = scanDone,
                ),
            )
            lastPersistAt = now
            dirtySincePersist = 0
        }

        val seen = HashSet<String>()
        val candidates = ArrayList<OutingRecord>()
        val resumedFrom = cursor
        var pages = 0
        var scanned = 0
        var work = 0
        var skippedDone = 0
        var stop = ""
        var hitScanLimit = false
        var reachedEnd = false
        var lastScannedAt = 0L

        if (scanDone && resumablePending.isNotEmpty()) {
            log("uin=$uin 上一段已扫描完，接着补 ${resumablePending.size} 条")
            resumablePending.forEach { candidates += OutingRecord(it, it, 1, "") }
        } else {
            if (resumablePending.isNotEmpty()) log("uin=$uin 继续上次没扫完的那段（已有 ${resumablePending.size} 条待补），扫完一起补")
            log(
                "uin=$uin 扫描起点：" + if (resumedFrom > 0L) "接着上次的位置（${stamp(resumedFrom)} 之前的记录）"
                else "从最新记录开始",
            )
            scan@ while (pages < maxPages) {
                if (cancelled()) { stop = "已取消"; break }
                if (scanned >= scanLimit) { hitScanLimit = true; break }
                val page = PetResult.read { apis.story.history(PAGE, cursor) }.getOrNull()
                if (page == null) { stop = "记录读取失败"; break }
                if (page.records.isEmpty()) { reachedEnd = true; break }
                for (r in page.records) {
                    if (scanned >= scanLimit) { hitScanLimit = true; break@scan }
                    if (!seen.add(r.storyId)) continue
                    scanned++
                    if (r.atMs > 0) lastScannedAt = r.atMs
                    if (!matchesMode(r.kind, workOnly)) continue
                    work++
                    if (r.result <= 0) continue
                    if (r.storyId in done) { skippedDone++; continue }
                    candidates += r
                    pending += r.storyId
                }
                pages++
                report(
                    scanned = scanned,
                    pending = pending.size,
                    scanAt = lastScannedAt,
                    current = (if (resumedFrom > 0L) "接着上次的位置" else "从最新记录开始") + " · 本轮已扫描 $scanned 条",
                )
                val next = page.nextCursorMs
                if (next <= 0L || next == cursor) { reachedEnd = true; break }
                cursor = next
                dirtySincePersist += PAGE
                if (pages % PERSIST_SCAN_PAGES == 0) persistSweepState(force = true)
            }
            if (hitScanLimit) {
                stop = if (scanLimit == Int.MAX_VALUE) "" else "本次扫描条数已扫完"
                if (lastScannedAt > 0L) cursor = lastScannedAt
            }
            // 扫到一半取消/读取失败 → 这一段还没扫完，不提前补领，留给下一轮扫完一起补。
            scanDone = reachedEnd || hitScanLimit
            if (scanDone && resumablePending.isNotEmpty()) {
                val existingIds = candidates.mapTo(HashSet(candidates.size)) { it.storyId }
                val merged = ArrayList<OutingRecord>(resumablePending.size + candidates.size)
                resumablePending.forEach { id ->
                    if (id !in existingIds) merged += OutingRecord(id, id, 1, "")
                }
                merged += candidates
                candidates.clear()
                candidates += merged
            } else if (!scanDone) {
                candidates.clear()
            }
            persistSweepState(force = true)
        }

        var tried = 0
        var ok = 0
        var refused = 0
        var failed = 0
        var streak = 0
        report(
            scanned = scanned,
            total = candidates.size,
            skippedDone = skippedDone,
            pending = pending.size,
            scanAt = lastScannedAt,
            current = "",
        )
        try {
        for (idx in candidates.indices) {
            val r = candidates[idx]
            if (cancelled()) { stop = "已取消"; break }
            while (apis.rewardAd.hasHighPriorityWaiter() && !cancelled()) {
                sleeper(200L)
            }
            if (cancelled()) { stop = "已取消"; break }
            tried++
            val res = apis.rewardAd.watchStoryCoin(petId, r.storyId, simulateDelayMs = simulateDelayMs, highPriority = false)
            when {
                res.ok -> {
                    ok++; streak = 0; done += r.storyId; pending -= r.storyId; dirtySincePersist++
                    log("uin=$uin 历史广告 ${r.title}（${r.storyId}）：已领")
                }
                res.remote.isNotEmpty() && res.code != PetRewardAdApi.REMOTE_PARAM_ERROR -> {
                    refused++; streak = 0; done += r.storyId; pending -= r.storyId; dirtySincePersist++
                    log("uin=$uin 历史广告 ${r.title}（${r.storyId}）：${res.message}，记为已处理")
                }
                else -> {
                    failed++; streak++
                    log("uin=$uin 历史广告 ${r.title}（${r.storyId}）：${res.message}")
                    if (streak >= FAIL_STREAK_LIMIT) { stop = "连续 $FAIL_STREAK_LIMIT 条失败，停手"; break }
                }
            }
            persistSweepState(force = false)
            report(
                scanned = scanned,
                total = candidates.size,
                done = tried,
                ok = ok,
                refused = refused,
                failed = failed,
                skippedDone = skippedDone,
                pending = pending.size,
                scanAt = lastScannedAt,
                current = r.title,
                stop = "",
            )
            if (betweenItemsDelayMs > 0L && idx + 1 < candidates.size && !cancelled()) {
                sleeper(betweenItemsDelayMs + Random.nextLong(600L))
            }
        }
        if (pending.isEmpty()) {
            scanDone = false
            if (reachedEnd) cursor = 0L
        } else if (reachedEnd && pending.none { matchesMode(OutingKind.ofStoryId(it), workOnly) }) {
            cursor = 0L
        }
        } finally {
            persistSweepState(force = true)
        }
        if (stop.isEmpty() && candidates.isEmpty()) stop = "没有可补领的记录"
        report(
            running = false,
            scanned = scanned,
            total = candidates.size,
            done = tried,
            ok = ok,
            refused = refused,
            failed = failed,
            skippedDone = skippedDone,
            pending = pending.size,
            scanAt = lastScannedAt,
            stop = stop,
        )
        return Outcome(scanned, work, tried, ok, refused, failed, skippedDone, stop)
    }

    private fun stamp(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(FMT)

    companion object {
        private const val PAGE = 20
        private const val FAIL_STREAK_LIMIT = 4
        private const val PERSIST_BATCH_ITEMS = 10
        private const val PERSIST_SCAN_PAGES = 5
        private const val PERSIST_INTERVAL_MS = 15_000L
        const val DEFAULT_MAX_SCAN = 500
        private val FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

        internal fun isAdEligible(kind: OutingKind): Boolean =
            kind == OutingKind.WORK || kind == OutingKind.ADVENTURE

        internal fun matchesMode(kind: OutingKind, workOnly: Boolean): Boolean =
            if (workOnly) kind == OutingKind.WORK else isAdEligible(kind)
    }
}
