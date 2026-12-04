package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PetPlannerTest {

    private val course = CourseInfo(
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

    private val job = JobInfo(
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

    private val values = PetValuesSnapshot(feel = 60.0, hunger = 80.0, clean = 80.0, total = 80.0, gold = 1000.0)

    @Test
    fun goldGoalPrefersJob() {
        val d = PetPlanner.choose(
            PetPolicyConfig(goal = PetGoal.GOLD, usePlanner = false),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(courses = listOf(course), jobs = listOf(job)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.START_WORK, d.kind)
        assertEquals("切菜", d.option?.name)
    }

    @Test
    fun attrGoalPrefersCourseInGreedyMode() {
        // DayPlanner 按同一量纲横比 + STUDY_TIE_BREAK=1.05：课程 rate=29.3 与打工 29.3 相当时靠 tie-break 选学习
        val d = PetPlanner.choose(
            PetPolicyConfig(goal = PetGoal.ATTR, usePlanner = false),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(courses = listOf(course.copy(attrGain = 5)), jobs = listOf(job)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.START_STUDY, d.kind)
        assertEquals("语文", d.option?.name)
    }

    @Test
    fun emptyCatalogReturnsIdle() {
        val d = PetPlanner.choose(PetPolicyConfig(), PetAccountState(), values, PetCatalog(), nowMs = 1L)
        assertEquals(PetActionKind.IDLE, d.kind)
    }

    @Test
    fun taskLongerThanRemainingWindowIsExcluded() {
        val d = PetPlanner.choose(
            PetPolicyConfig(goal = PetGoal.GOLD, usePlanner = false),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(courses = listOf(course), jobs = listOf(job)),
            nowMs = 1_700_000_000_000L,
            windowEndAtMs = 1_700_000_000_000L + 3 * 60_000L,
        )
        assertEquals(PetActionKind.IDLE, d.kind)
    }

    @Test
    fun solverPathStillChoosesAStartAction() {
        val d = PetPlanner.choose(
            PetPolicyConfig(goal = PetGoal.GOLD, usePlanner = true),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(courses = listOf(course), jobs = listOf(job)),
            nowMs = 1_700_000_000_000L,
        )
        assertTrue(d.kind == PetActionKind.START_WORK || d.kind == PetActionKind.START_STUDY)
    }

    @Test
    fun preferCareerTypePinsJobsEvenWhenAnotherCareerHasHigherPoints() {
        val pinnedJob = job.copy(name = "洗盘子", careerType = 3, subEventType = 301, points = 30, income = 80)
        val higherPointsJob = job.copy(name = "送外卖", careerType = 7, subEventType = 701, points = 60, income = 100)
        val d = PetPlanner.choose(
            PetPolicyConfig(goal = PetGoal.POINTS, usePlanner = true, preferCareerType = 3),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(jobs = listOf(pinnedJob, higherPointsJob)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.START_WORK, d.kind)
        assertEquals(3L, d.careerType)
        assertEquals("洗盘子", d.option?.name)
    }

    @Test
    fun studyAttrExcludesNonTargetCourses() {
        val strCourse = course.copy(name = "举重", attr = Attr.STRENGTH, attrGain = 10, subEventType = 102)
        val greedy = PetPlanner.choose(
            PetPolicyConfig(goal = PetGoal.ATTR, usePlanner = false, pkEnabled = false, studyAttr = "智力"),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(courses = listOf(strCourse)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.IDLE, greedy.kind)
    }

    @Test
    fun preferAdventureNameOnlyAppliesInOnlyModeAndFallsBackWhenMissing() {
        val walk = AdventureInfo("附近走走", 401, income = 5, incomeKnown = true, attr = Attr.NONE, attrGain = 0, staminaCost = 2, cleanCost = 2, durationMin = 1, durationSec = 45, canDo = true)
        val poem = AdventureInfo("诗和远方", 402, income = 200, incomeKnown = true, attr = Attr.NONE, attrGain = 0, staminaCost = 2, cleanCost = 2, durationMin = 120, durationSec = 7200, canDo = true)

        val pinned = PetPlanner.choose(
            PetPolicyConfig(advMode = "only", goal = PetGoal.GOLD, usePlanner = false, preferAdventureName = "诗和远方"),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(adventures = listOf(walk, poem)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.START_ADVENTURE, pinned.kind)
        assertEquals("诗和远方", pinned.option?.name)

        val fallback = PetPlanner.choose(
            PetPolicyConfig(advMode = "only", goal = PetGoal.GOLD, usePlanner = false, preferAdventureName = "不存在的冒险"),
            PetAccountState(dayStartGold = 1000),
            values,
            PetCatalog(adventures = listOf(walk, poem)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.START_ADVENTURE, fallback.kind)
    }

    @Test
    fun workPointsRankModeIgnoresFatigueAndNetLossBrake() {
        val highPtsLowGold = job.copy(name = "高工分亏本岗", subEventType = 6402, points = 72, income = 5, durationMin = 45, staminaCost = 20, cleanCost = 20)
        val lowPtsHighGold = job.copy(name = "低工分高薪岗", subEventType = 6403, points = 10, income = 200, durationMin = 10, staminaCost = 5, cleanCost = 5)
        val tiredState = PetAccountState(
            dayStartGold = 1000,
            fatigueMinutes = 800,
            fatigueTextSubs = mapOf(6402L to "宠物已疲劳"),
        )
        val d = PetPlanner.choose(
            PetPolicyConfig(rankMode = PetRankMode.WORK_POINTS, goal = PetGoal.GOLD, usePlanner = true, reserveGold = 100),
            tiredState,
            values.copy(gold = 500.0),
            PetCatalog(courses = listOf(course), jobs = listOf(highPtsLowGold, lowPtsHighGold)),
            nowMs = 1_700_000_000_000L,
            penalizedSubs = setOf(6402L),
        )
        assertEquals(PetActionKind.START_WORK, d.kind)
        assertEquals("高工分亏本岗", d.option?.name)
    }

    @Test
    fun studyCreditsRankModeIgnoresStudyBrakeAndPicksHighestCreditAcrossAllAttrs() {
        val strCourse = course.copy(name = "力量课", subEventType = 6101, attr = Attr.STRENGTH, attrGain = 4, fee = 20, durationMin = 10)
        val charmCourse = course.copy(name = "魅力高分课", subEventType = 6102, attr = Attr.CHARM, attrGain = 12, fee = 40, durationMin = 10)
        val tiredState = PetAccountState(
            dayStartGold = 1000,
            fatigueMinutes = 800,
            fatigueTextSubs = mapOf(6102L to "宠物已疲劳"),
        )
        val d = PetPlanner.choose(
            PetPolicyConfig(
                rankMode = PetRankMode.STUDY_CREDITS,
                studyAttr = "力量",
                studyBrake = "full",
                reserveGold = 100,
            ),
            tiredState,
            values.copy(gold = 300.0),
            PetCatalog(courses = listOf(strCourse, charmCourse), jobs = listOf(job)),
            nowMs = 1_700_000_000_000L,
            penalizedSubs = setOf(6102L),
        )
        assertEquals(PetActionKind.START_STUDY, d.kind)
        assertEquals("魅力高分课", d.option?.name)
    }

    @Test
    fun studyCreditsRankModeRecoversGoldWhenBelowReserve() {
        val priceyCourse = course.copy(name = "高学费高分课", subEventType = 6103, attr = Attr.INTEL, attrGain = 20, fee = 150, durationMin = 10)
        val adv = AdventureInfo(
            name = "短冒险",
            subEventType = 6701,
            income = 60,
            incomeKnown = true,
            attr = Attr.NONE,
            attrGain = 0,
            staminaCost = 5,
            cleanCost = 5,
            durationMin = 1,
            durationSec = 45,
            canDo = true,
        )
        val d = PetPlanner.choose(
            PetPolicyConfig(rankMode = PetRankMode.STUDY_CREDITS, reserveGold = 100),
            PetAccountState(dayStartGold = 1000, fatigueMinutes = 800),
            values.copy(gold = 120.0),
            PetCatalog(courses = listOf(priceyCourse), jobs = listOf(job), adventures = listOf(adv)),
            nowMs = 1_700_000_000_000L,
        )
        assertEquals(PetActionKind.START_ADVENTURE, d.kind)
        assertEquals("短冒险", d.option?.name)
    }
}

class PetSchedulerServiceTest {

    private class FakeExecutor : PetCycleExecutor {
        val calls = mutableListOf<String>()
        override fun runOnce(uin: String, trigger: String): PetCycleOutcome {
            calls += "$uin:$trigger"
            return PetCycleOutcome(uin, ok = true, detail = "fake")
        }
    }

    @Test
    fun respectsWindowAndOnlineGate() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "a", enabled = true))
        val store = PetLedgerStore(ledger)
        val exec = FakeExecutor()
        var inWindow = false
        var online = true
        store.saveConfig("10001", PetPolicyConfig(enabled = true))
        val scheduler = PetSchedulerService(
            ledger = ledger,
            store = store,
            executor = exec,
            enabled = true,
            windowActive = { _, _ -> inWindow },
            isOnline = { online },
            log = {},
        )
        val now = 1_700_000_000_000L

        scheduler.tick(async = false, nowMs = now)
        assertTrue(exec.calls.isEmpty())

        inWindow = true
        online = false
        scheduler.tick(async = false, nowMs = now)
        assertTrue(exec.calls.isEmpty())

        online = true
        scheduler.tick(async = false, nowMs = now)
        assertEquals(listOf("10001:schedule"), exec.calls)
    }

    @Test
    fun wrapUpRunsOncePerDay() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10002", "b", enabled = true))
        val store = PetLedgerStore(ledger)
        store.saveConfig("10002", PetPolicyConfig(enabled = true, windowWrapUpMinutes = 10))
        store.saveState("10002", PetAccountState(nextWakeAtMs = Long.MAX_VALUE, lastCycleAtMs = 1))
        val exec = FakeExecutor()
        val now = 1_700_000_000_000L
        val scheduler = PetSchedulerService(
            ledger = ledger,
            store = store,
            executor = exec,
            enabled = true,
            windowActive = { _, _ -> true },
            windowEndAt = { _, _ -> now + 5 * 60_000L },
            isOnline = { true },
            log = {},
        )

        scheduler.tick(async = false, nowMs = now)
        scheduler.tick(async = false, nowMs = now + 1_000)
        assertEquals(listOf("10002:window_wrap_up"), exec.calls)
        assertEquals("2023-11-15", store.loadState("10002").windowWrappedDay)
    }

    @Test
    fun disabledConfigIsNeverExecuted() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10003", "c", enabled = true))
        val store = PetLedgerStore(ledger)
        store.saveConfig("10003", PetPolicyConfig(enabled = false))
        val exec = FakeExecutor()
        val scheduler = PetSchedulerService(
            ledger = ledger,
            store = store,
            executor = exec,
            enabled = true,
            windowActive = { _, _ -> true },
            isOnline = { true },
            log = {},
        )
        scheduler.tick(async = false, nowMs = 1_700_000_000_000L)
        assertTrue(exec.calls.isEmpty())
        assertFalse(scheduler.shouldRunNow("10003", 1_700_000_000_000L))
    }
}
