package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * 1:1 还原 Autoqqpet 核心逻辑的专项回归测试（覆盖阶段一～七全部关键语义）。
 */
class PetParityRegressionTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val values = PetValuesSnapshot(feel = 90.0, hunger = 80.0, clean = 80.0, total = 85.0, gold = 1000.0)

    @Test
    fun adventureZeroSamplesCountedAndExactRollbackOnCap() {
        var state = PetAccountState(day = "2026-12-02")
        repeat(5) { state = state.noteAdventureResult(1, 100, 0).first }
        assertEquals(5, state.rewardSamples["a1"]?.count)
        assertEquals(500L, state.rewardSamples["a1"]?.gold)

        repeat(29) { state = state.noteAdventureResult(1, 0, 0).first }
        assertEquals(34, state.rewardSamples["a1"]?.count)
        assertEquals(0, state.count("adv-capped"))

        val (capped, hit) = state.noteAdventureResult(1, 0, 0)
        assertTrue(hit)
        assertEquals(1, capped.count("adv-capped"))
        // 精确回滚 29 个已喂入的 0 样本，完整保留 5 个正样本
        assertEquals(5, capped.rewardSamples["a1"]?.count)
        assertEquals(500L, capped.rewardSamples["a1"]?.gold)
        assertEquals(500, capped.advCapObserved)
    }

    @Test
    fun weatherCheckPlanRetriesAndAdopts() {
        assertEquals(18_000L, PetWeatherCheckPlan.nextAfterReadFail(0, 10_000L))
        assertEquals(18_000L, PetWeatherCheckPlan.nextAfterReadFail(2, 10_000L))
        assertNull(PetWeatherCheckPlan.nextAfterReadFail(3, 10_000L))

        assertEquals(18_000L, PetWeatherCheckPlan.nextAfterRecallFail(0, 10_000L))
        assertEquals(18_000L, PetWeatherCheckPlan.nextAfterRecallFail(1, 10_000L))
        assertNull(PetWeatherCheckPlan.nextAfterRecallFail(2, 10_000L))

        assertTrue(PetWeatherCheckPlan.inconclusive(null))
        assertTrue(PetWeatherCheckPlan.inconclusive(emptyList()))
        assertFalse(PetWeatherCheckPlan.inconclusive(listOf("出发了")))

        val pending = PetPendingStory("6700_1", "adventure", "附近走走", dispatchedAtMs = 1_000L)
        assertTrue(PetWeatherCheckPlan.shouldAdopt(pending, "6700_1", 30L))
        assertFalse(PetWeatherCheckPlan.shouldAdopt(pending, "6700_1", 10L))
        assertFalse(PetWeatherCheckPlan.shouldAdopt(pending.copy(external = true), "6700_1", 30L))
    }

    @Test
    fun taskClockAndStartRetryAndTaskGapWake() {
        assertEquals(1_700_000_600_000L, PetTaskClock.endAt(1_700_000_000L, 600L, 1_700_000_050_000L))
        assertEquals(30_000L, PetStartRetry.delayMs(1))
        assertEquals(60_000L, PetStartRetry.delayMs(2))
        assertEquals(120_000L, PetStartRetry.delayMs(3))
        assertEquals(300_000L, PetStartRetry.delayMs(4))
        assertEquals(600_000L, PetStartRetry.delayMs(5))
        assertEquals(110_000L, PetTaskGapWake.atMillis(100_000L, 10))
        assertNull(PetTaskGapWake.atMillis(100_000L, 0))
    }

    @Test
    fun payMonitorAssessRawAndWithTextAndCrossFactorTextHit() {
        val c1 = CourseInfo("高数", 101L, Attr.INTEL, attrGain = 10, fee = 10, staminaCost = 5, cleanCost = 2, durationMin = 10, canDo = true)
        val firstRates = LinkedHashMap<String, Int>()
        val first = PetPayMonitor.assessRaw(listOf(c1), emptyList(), firstRates)
        assertTrue(first.penalized.isEmpty())
        assertEquals(6000, firstRates["s101"])

        val dropped = PetPayMonitor.assessRaw(listOf(c1.copy(attrGain = 5)), emptyList(), firstRates)
        assertTrue(101L in dropped.penalized)
        assertTrue(dropped.allGone)

        val display = PetPayMonitor.displayOnly(dropped)
        assertTrue(display.penalized.isEmpty())
        assertTrue(display.allDropped)

        val tiredByText = PetPayMonitor.withText(display, mapOf(101L to "收益降低"), listOf(c1), emptyList(), fatigueMin = 60)
        assertTrue(tiredByText.allGone)
        assertTrue(101L in tiredByText.penalized)

        // textHit 在未满 8h 时按半档折算
        assertEquals(1.0, PetDayRate.crossFactor(60, 0, textHit = false), 0.001)
        assertEquals(0.625, PetDayRate.crossFactor(60, 0, textHit = true), 0.001)
    }

    @Test
    fun goldGoalAdventureFirstAndCareBlockedPreventsLoop() {
        val adv = AdventureInfo("附近走走", 401L, income = 20, incomeKnown = true, attr = Attr.NONE, attrGain = 0, staminaCost = 10, cleanCost = 5, durationMin = 1, durationSec = 45, canDo = true)
        val job = JobInfo("切菜", careerType = 1L, subEventType = 201L, income = 60, incomeKnown = true, points = 10, staminaCost = 5, cleanCost = 5, durationMin = 30, credit = 10, canDo = true)
        val cfg = PetPolicyConfig(goal = PetGoal.GOLD, usePlanner = true)

        // 正常状态：金币优先 + 池子未见底 → 冒险先行
        val d1 = PetPlanner.choose(cfg, PetAccountState(dayStartGold = 1000), values, PetCatalog(jobs = listOf(job), adventures = listOf(adv)), nowMs = 1_700_000_000_000L, zone = zone)
        assertEquals(PetActionKind.START_ADVENTURE, d1.kind)

        // 体力不足且未被拦下 → 返回 CARE(feed)
        val lowHunger = values.copy(hunger = 5.0)
        val d2 = PetPlanner.choose(cfg, PetAccountState(dayStartGold = 1000), lowHunger, PetCatalog(jobs = listOf(job), adventures = listOf(adv)), nowMs = 1_700_000_000_000L, zone = zone)
        assertEquals(PetActionKind.CARE, d2.kind)
        assertEquals("feed", d2.careKind)

        // 体力不足但喂食处于 Ban 冷却 → 不返回 CARE，避免 5 秒死循环
        val blockedState = PetAccountState(dayStartGold = 1000, feedBanUntilMs = 1_700_000_900_000L)
        val d3 = PetPlanner.choose(cfg, blockedState, lowHunger, PetCatalog(jobs = listOf(job), adventures = listOf(adv)), nowMs = 1_700_000_000_000L, zone = zone)
        assertTrue(d3.kind != PetActionKind.CARE)
    }

    @Test
    fun dayPlannerBalancedStudyFallbackAndPkFallback() {
        val expensiveStr = CourseInfo("高阶力量", 101L, Attr.STRENGTH, attrGain = 10, fee = 900, staminaCost = 5, cleanCost = 5, durationMin = 10, canDo = true)
        val cheapInt = CourseInfo("基础智力", 102L, Attr.INTEL, attrGain = 8, fee = 50, staminaCost = 5, cleanCost = 5, durationMin = 10, canDo = true)
        // 均衡学习指针=0（力量），但力量课交完学费低于预留 300 → 自动顺延到智力课
        val d = PetPlanner.choose(
            PetPolicyConfig(advMode = "mix", goal = PetGoal.ATTR, usePlanner = false, balancedStudy = true, reserveGold = 300),
            PetAccountState(studyRotationNext = 0),
            values.copy(gold = 1000.0),
            PetCatalog(courses = listOf(expensiveStr, cheapInt)),
            nowMs = 1_700_000_000_000L,
            zone = zone,
        )
        assertEquals(PetActionKind.START_STUDY, d.kind)
        assertEquals("基础智力", d.option?.name)

        // 三边全空且开启 PK → 回退 PK
        val pkFallback = PetPlanner.choose(
            PetPolicyConfig(advMode = "mix", goal = PetGoal.ATTR, usePlanner = false, studyAttr = "魅力", pkEnabled = true),
            PetAccountState(),
            values,
            PetCatalog(courses = listOf(cheapInt)),
            nowMs = 1_700_000_000_000L,
            zone = zone,
        )
        assertEquals(PetActionKind.PK, pkFallback.kind)
    }

    @Test
    fun unifiedLedgerRejectRollbackAndWrapPreservesIncomplete() {
        val s1 = PetScheduleStep("s1", "study", "count", 2)
        val s2 = PetScheduleStep("s2", "work", "count", 1)
        val schedule = PetSchedule(enabled = true, wrap = "loop", steps = listOf(s1, s2))

        // s1 做了 1/2（未完成），s2 做了 1/1（已完成并触发换轮）
        var state = PetAccountState(day = "2026-12-02", scheduleRound = 0)
        state = state.upsertLedgerRow("6100_1", "study", 1_000L, 600L, stepId = "s1", stepRound = 0)
        state = state.copy(scheduleStepCount = mapOf("s1" to 1), scheduleStepMinutes = mapOf("s1" to 10))
        state = state.upsertLedgerRow("6400_1", "work", 2_000L, 1200L, stepId = "s2", stepRound = 0)
        val (wrapped, done) = PetSchedulePlanner.recordStart(schedule, state, s2, 20)
        assertTrue(done)
        assertEquals(1, wrapped.scheduleRound)
        // s1 未完成，换轮后仍保留 1 次进度；s2 已完成，换轮后归零
        assertEquals(1, PetSchedulePlanner.count(wrapped, "s1"))
        assertEquals(0, PetSchedulePlanner.count(wrapped, "s2"))

        // 结算被拒回滚台账与计数
        val rolledBack = wrapped.markLedgerRejected("6100_1")
        assertEquals(0, rolledBack.count("study"))
        assertEquals(0, PetSchedulePlanner.count(rolledBack, "s1"))
    }

    @Test
    fun catalogReaderGameDay5AmAndNetHealth() {
        val before5Am = Instant.parse("2026-12-01T20:30:00Z").toEpochMilli() // 04:30 Asia/Shanghai
        val after5Am = Instant.parse("2026-12-01T21:30:00Z").toEpochMilli()  // 05:30 Asia/Shanghai
        assertEquals(PetCatalogReader.gameDay(before5Am, zone) + 1L, PetCatalogReader.gameDay(after5Am, zone))

        val (c1, inv1) = PetCatalogReader.invalidateForReject(PetCatalogCache(gameDay = 100L), 135052, 10_000L)
        assertTrue(inv1)
        assertEquals(-1L, c1.gameDay)
        val (_, inv2) = PetCatalogReader.invalidateForReject(c1, 135052, 60_000L)
        assertFalse(inv2)

        val nh = PetNetHealth(threshold = 2)
        assertFalse(nh.recordRound("10001", bad = true, nowMs = 1_000L))
        assertEquals(0L, nh.staleAt("10001"))
        assertTrue(nh.recordRound("10001", bad = true, nowMs = 2_000L))
        assertEquals(2_000L, nh.staleAt("10001"))
        assertFalse(nh.recordRound("10001", bad = false, nowMs = 3_000L))
        assertEquals(0L, nh.staleAt("10001"))
    }

    @Test
    fun plannerHonorsZeroDayStartGoldAndWindowEndHorizon() {
        // 1) dayStartGold = 0 时不应被当前余额覆盖为基线：当前有 500 金币、学费 300 仍可放心上课
        val cfg = PetPolicyConfig(
            usePlanner = true,
            goal = PetGoal.ATTR,
            studyAttr = "智力",
            reserveGold = 100,
        )
        val state = PetAccountState(day = "2026-12-02", dayStartGold = 0L)
        val values = PetValuesSnapshot(feel = 100.0, hunger = 100.0, clean = 100.0, total = 300.0, gold = 500.0)
        val course = CourseInfo("高数", 101L, Attr.INTEL, attrGain = 20, fee = 300, staminaCost = 10, cleanCost = 10, durationMin = 30, canDo = true)
        val nowMs = Instant.parse("2026-12-02T02:00:00Z").toEpochMilli() // 10:00 Asia/Shanghai
        val d = PetPlanner.choose(cfg, state, values, PetCatalog(courses = listOf(course)), nowMs = nowMs, zone = zone)
        assertEquals(PetActionKind.START_STUDY, d.kind)

        // 2) 在线窗口仅剩 40 分钟时，规划地平线同步收窄，不选超窗任务
        val longJob = JobInfo("长工", 1L, 201L, income = 500, incomeKnown = true, points = 60, staminaCost = 10, cleanCost = 10, durationMin = 60, credit = 60, canDo = true)
        val shortJob = JobInfo("短工", 1L, 202L, income = 120, incomeKnown = true, points = 15, staminaCost = 5, cleanCost = 5, durationMin = 20, credit = 15, canDo = true)
        val windowEndMs = nowMs + 40 * 60_000L
        val dWin = PetPlanner.choose(
            cfg.copy(goal = PetGoal.GOLD),
            state,
            values,
            PetCatalog(jobs = listOf(longJob, shortJob)),
            nowMs = nowMs,
            windowEndAtMs = windowEndMs,
            zone = zone,
        )
        assertEquals(PetActionKind.START_WORK, dWin.kind)
        assertEquals("短工", dWin.option?.name)
    }

    @Test
    fun plannerHonorsPreferAdventureNameInExplicitAndLegacyOnlyMode() {
        val advShort = AdventureInfo("附近走走", 301L, income = 15, incomeKnown = true, attr = Attr.NONE, attrGain = 0, points = 0, staminaCost = 0, cleanCost = 0, durationMin = 1, durationSec = 45, canDo = true)
        val advLong = AdventureInfo("诗和远方", 302L, income = 100, incomeKnown = true, attr = Attr.NONE, attrGain = 0, points = 0, staminaCost = 0, cleanCost = 0, durationMin = 120, durationSec = 7200, canDo = true)
        val state = PetAccountState(day = "2026-12-02")
        val values = PetValuesSnapshot(feel = 100.0, hunger = 100.0, clean = 100.0, total = 300.0, gold = 500.0)
        val nowMs = Instant.parse("2026-12-02T02:00:00Z").toEpochMilli()

        val legacyCfg = PetPolicyConfig(
            usePlanner = true,
            advMode = "auto",
            workEnabled = false,
            studyEnabled = false,
            adventureEnabled = true,
            preferAdventureName = "诗和远方",
        )
        val dLegacy = PetPlanner.choose(legacyCfg, state, values, PetCatalog(adventures = listOf(advShort, advLong)), nowMs = nowMs, zone = zone)
        assertEquals(PetActionKind.START_ADVENTURE, dLegacy.kind)
        assertEquals("诗和远方", dLegacy.option?.name)
    }

    @Test
    fun hireBlacklistAndWhitelistSanitizeAndFilter() {
        val cfgBl = PetPolicyConfig(
            hireListMode = "bl",
            hireList = listOf(" 20001 ", "20001", "", "20002"),
        ).sanitized()
        assertEquals("bl", cfgBl.hireListMode)
        assertEquals(listOf("20001", "20002"), cfgBl.hireList)
        assertFalse(FriendLists.allows("20001", cfgBl.hireList, cfgBl.hireListMode))
        assertTrue(FriendLists.allows("20003", cfgBl.hireList, cfgBl.hireListMode))

        val cfgWl = PetPolicyConfig(
            hireListMode = "invalid",
            hireList = listOf("20001"),
        ).sanitized()
        assertEquals("wl", cfgWl.hireListMode)
        assertTrue(FriendLists.allows("20001", cfgWl.hireList, cfgWl.hireListMode))
        assertFalse(FriendLists.allows("20003", cfgWl.hireList, cfgWl.hireListMode))
    }
}
