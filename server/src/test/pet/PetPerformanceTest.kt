package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PetPerformanceTest {

    private class CountingLedger(
        private val delegate: AccountLedger = SqliteAccountLedger(":memory:"),
    ) : AccountLedger by delegate {
        val setStateCalls = AtomicInteger(0)
        val listAccountsCalls = AtomicInteger(0)

        override fun setState(key: String, value: String) {
            setStateCalls.incrementAndGet()
            delegate.setState(key, value)
        }

        override fun listAccounts(onlyEnabled: Boolean): List<AccountInfo> {
            listAccountsCalls.incrementAndGet()
            return delegate.listAccounts(onlyEnabled)
        }
    }

    @Test
    fun ledgerStoreSkipsRedundantWritesAndBatchesPerCycle() {
        val ledger = CountingLedger()
        val store = PetLedgerStore(ledger)
        val uin = "20001"

        val s1 = PetAccountState(petId = "p1", lastAction = "step1")
        store.saveState(uin, s1)
        assertEquals(1, ledger.setStateCalls.get())
        assertEquals(1L, store.stateVersion(uin))

        // 相同状态重复保存应跳过 SQLite 写入与版本递增
        store.saveState(uin, s1)
        assertEquals(1, ledger.setStateCalls.get())
        assertEquals(1L, store.stateVersion(uin))

        // 批处理内多次保存仅在退出时落盘 1 次，期间 loadState 可见最新内存态
        store.withStateBatch(uin) {
            store.saveState(uin, s1.copy(lastAction = "step2"))
            store.saveState(uin, s1.copy(lastAction = "step3"))
            assertEquals("step3", store.loadState(uin).lastAction)
            assertEquals(1, ledger.setStateCalls.get())
            store.saveState(uin, s1.copy(lastAction = "step4"))
        }
        assertEquals(2, ledger.setStateCalls.get())
        assertEquals("step4", store.loadState(uin).lastAction)
        assertEquals(4L, store.stateVersion(uin))

        // 批处理内改了又改回原状态：退出时无需写盘
        val beforeWrites = ledger.setStateCalls.get()
        val latest = store.loadState(uin)
        store.withStateBatch(uin) {
            store.saveState(uin, latest.copy(lastAction = "temp"))
            store.saveState(uin, latest)
        }
        assertEquals(beforeWrites, ledger.setStateCalls.get())

        // 批处理中途抛异常依然会刷盘防丢状态
        runCatching {
            store.withStateBatch(uin) {
                store.saveState(uin, latest.copy(lastError = "boom"))
                throw IllegalStateException("simulated failure")
            }
        }
        assertEquals(beforeWrites + 1, ledger.setStateCalls.get())
        assertEquals("boom", store.loadState(uin).lastError)
    }

    @Test
    fun ledgerStoreSkipsRedundantConfigWrites() {
        val ledger = CountingLedger()
        val store = PetLedgerStore(ledger)
        val uin = "20002"

        val cfg = PetPolicyConfig(enabled = true, goal = PetGoal.GOLD)
        store.saveConfig(uin, cfg)
        assertEquals(1, ledger.setStateCalls.get())
        assertEquals(1L, store.configVersion(uin))

        store.saveConfig(uin, cfg)
        assertEquals(1, ledger.setStateCalls.get())
        assertEquals(1L, store.configVersion(uin))

        store.saveConfig(uin, cfg.copy(goal = PetGoal.ATTR))
        assertEquals(2, ledger.setStateCalls.get())
        assertEquals(2L, store.configVersion(uin))
    }

    @Test
    fun plannerCachesIdenticalSolverInputAndInvalidatesOnChange() {
        PetPlanner.clearSolveCache()
        val course = CourseInfo(
            name = "语文",
            subEventType = 6101,
            attr = Attr.STRENGTH,
            attrGain = 3,
            fee = 10,
            staminaCost = 5,
            cleanCost = 5,
            durationMin = 10,
            canDo = true,
        )
        val job = JobInfo(
            name = "切菜",
            careerType = 7,
            subEventType = 6401,
            income = 120,
            incomeKnown = true,
            points = 10,
            staminaCost = 5,
            cleanCost = 5,
            durationMin = 10,
            credit = 10,
            canDo = true,
        )
        val catalog = PetCatalog(courses = listOf(course), jobs = listOf(job))
        val cfg = PetPolicyConfig(goal = PetGoal.GOLD, usePlanner = true)
        val state = PetAccountState(dayStartGold = 1000)
        val values = PetValuesSnapshot(feel = 60.0, hunger = 80.0, clean = 80.0, total = 80.0, gold = 1000.0)
        val nowMs = 1_700_000_000_000L

        val d1 = PetPlanner.choose(cfg, state, values, catalog, nowMs = nowMs)
        assertEquals(1, PetPlanner.solveCacheSize())

        // 同一分钟、相同输入命中缓存，不增加缓存条目且结果一致
        val d2 = PetPlanner.choose(cfg, state, values, catalog, nowMs = nowMs + 5_000L)
        assertEquals(1, PetPlanner.solveCacheSize())
        assertEquals(d1, d2)

        // 关键输入变化（金币变化）触发重新求解并新增缓存条目
        PetPlanner.choose(cfg, state, values.copy(gold = 500.0), catalog, nowMs = nowMs + 5_000L)
        assertEquals(2, PetPlanner.solveCacheSize())
    }

    @Test
    fun schedulerCachesAccountsListAndCapsConcurrentCycles() {
        val ledger = CountingLedger()
        listOf("30001", "30002", "30003", "30004").forEach { uin ->
            ledger.upsertAccount(AccountInfo(uin, "u$uin", enabled = true))
        }
        val store = PetLedgerStore(ledger)
        listOf("30001", "30002", "30003", "30004").forEach { uin ->
            store.saveConfig(uin, PetPolicyConfig(enabled = true))
        }

        val started = CountDownLatch(2)
        val release = CountDownLatch(1)
        val activeNow = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val exec = PetCycleExecutor { uin, _ ->
                val cur = activeNow.incrementAndGet()
                maxObserved.accumulateAndGet(cur) { a, b -> maxOf(a, b) }
                started.countDown()
                release.await(3, TimeUnit.SECONDS)
                activeNow.decrementAndGet()
                PetCycleOutcome(uin, ok = true, detail = "ok")
            }
            val scheduler = PetSchedulerService(
                ledger = ledger,
                store = store,
                executor = exec,
                scope = scope,
                enabled = true,
                windowActive = { _, _ -> true },
                isOnline = { true },
                log = {},
                maxConcurrentCycles = 2,
                accountsCacheTtlMs = 10_000L,
                staggerStepMs = 0L,
            )

            val t0 = 1_700_000_000_000L
            scheduler.tick(async = true, nowMs = t0)
            assertTrue("2 concurrent cycles should start", started.await(3, TimeUnit.SECONDS))
            assertEquals(2, scheduler.inFlightCount())
            assertEquals(1, ledger.listAccountsCalls.get())

            // TTL 内再次 tick 应命中账号列表缓存，且不超过并发上限 2
            scheduler.tick(async = true, nowMs = t0 + 3_000L)
            assertEquals(1, ledger.listAccountsCalls.get())
            assertEquals(2, scheduler.inFlightCount())
            assertTrue(maxObserved.get() <= 2)

            // 主动失效或超 TTL 后重新查库
            scheduler.invalidateAccountsCache()
            scheduler.tick(async = true, nowMs = t0 + 4_000L)
            assertEquals(2, ledger.listAccountsCalls.get())
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test
    fun accountStateCompactedEnforcesHardCapsAndNoopsWhenWithinBounds() {
        val clean = PetAccountState(petId = "p1", settledStoryIds = listOf("s1", "s2"))
        assertSame(clean, clean.compacted())

        val bloated = PetAccountState(
            settledStoryIds = (1..250).map { "s$it" },
            timeline = (1..90).map { PetTimelineEvent(atMs = it.toLong(), kind = "work", name = "j$it") },
            pkHistory = (1..80).map { PetPkRecord(uin = "u$it", name = "n$it", won = true, atMs = it.toLong()) },
            sparkFriendHistory = (1..650).map { PetSparkFriendHistory(day = "2026-12-01", uin = "u$it", nick = "n$it", stage = "LIT") },
            sparkHistory = (1..90).map { PetSparkDay(day = "d$it", roster = 1, poked = 1) },
            reportHistory = (1..45).map { PetDayReport(day = "d$it") },
            rewardSamples = (1..160).associate { "k$it" to PetRewardSample(count = 1, gold = 10L) },
            advTripSamples = (1..120).associate { "a$it" to PetTripSample(dispatches = 1, completions = 1, elapsedMs = 60_000L) },
            sparkLastPokedDay = (1..1200).associate { "u$it" to it },
        )
        val compacted = bloated.compacted()
        assertEquals(PetAccountState.MAX_SETTLED_IDS, compacted.settledStoryIds.size)
        assertEquals("s250", compacted.settledStoryIds.last())
        assertEquals(PetAccountState.MAX_TIMELINE, compacted.timeline.size)
        assertEquals(PetAccountState.MAX_PK_HISTORY, compacted.pkHistory.size)
        assertEquals(PetAccountState.MAX_SPARK_FRIEND_HISTORY, compacted.sparkFriendHistory.size)
        assertEquals(PetAccountState.MAX_SPARK_HISTORY, compacted.sparkHistory.size)
        assertEquals(PetAccountState.MAX_REPORT_HISTORY, compacted.reportHistory.size)
        assertEquals(PetAccountState.MAX_REWARD_SAMPLES, compacted.rewardSamples.size)
        assertEquals(PetAccountState.MAX_ADV_TRIP_SAMPLES, compacted.advTripSamples.size)
        assertEquals(PetAccountState.MAX_SPARK_LAST_POKED, compacted.sparkLastPokedDay.size)
        assertSame(compacted, compacted.compacted())
    }

    @Test
    fun perfStatsTracksDpHitsMissesAndStateWrites() {
        PetPlanner.clearSolveCache()
        val before = PetPerfStats.snap()

        val ledger = CountingLedger()
        val store = PetLedgerStore(ledger)
        store.saveState("40001", PetAccountState(lastAction = "a"))
        store.saveState("40001", PetAccountState(lastAction = "a")) // deduped

        val job = JobInfo("切菜", 7, 6401, income = 120, incomeKnown = true, points = 10, staminaCost = 5, cleanCost = 5, durationMin = 10, credit = 10, canDo = true)
        val cfg = PetPolicyConfig(goal = PetGoal.GOLD, usePlanner = true)
        val state = PetAccountState(dayStartGold = 1000)
        val values = PetValuesSnapshot(feel = 60.0, hunger = 80.0, clean = 80.0, total = 80.0, gold = 1000.0)
        val nowMs = 1_700_000_000_000L

        PetPlanner.choose(cfg, state, values, PetCatalog(jobs = listOf(job)), nowMs = nowMs)
        PetPlanner.choose(cfg, state, values, PetCatalog(jobs = listOf(job)), nowMs = nowMs + 1_000L)

        val delta = PetPerfStats.snap() - before
        assertEquals(1L, delta.stateWrites)
        assertEquals(1L, delta.dpCacheMisses)
        assertEquals(1L, delta.dpCacheHits)
    }
}
