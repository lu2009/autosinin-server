package io.github.luna.autosinin.server.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PetStateAndGuardTest {

    @Test
    fun rolloverResetsDailyButKeepsIdentityAndPending() {
        val state = PetAccountState(
            day = "2026-11-29",
            petId = "pet-1",
            petName = "小白",
            lastObservedGold = 1200,
            dayStartGold = 1000,
            moduleSpendGold = 30,
            counters = mapOf("work" to 3),
            rewardsToday = mapOf("金币" to 120),
            pending = PetPendingStory("6400_x", "work"),
            fatigueMinutes = 120,
            feedFailCount = 2,
            feedBanUntilMs = 999,
        ).rolledTo("2026-11-30", nowMs = 5_000, currentGold = 1500)

        assertEquals("2026-11-30", state.day)
        assertEquals("pet-1", state.petId)
        assertEquals("6400_x", state.pending?.storyId)
        assertEquals(0, state.count("work"))
    }

    @Test
    fun rolloverClearsDailyCounters() {
        val state = PetAccountState(
            day = "2026-11-29",
            counters = mapOf("work" to 3),
            rewardsToday = mapOf("金币" to 120),
            fatigueMinutes = 120,
            feedBanUntilMs = 999,
            minutesByKind = mapOf("work" to 60),
            timeline = listOf(PetTimelineEvent(1_000, "work", "切菜", 600)),
        ).rolledTo("2026-11-30", nowMs = 5_000, currentGold = 1500)

        assertEquals(0, state.count("work"))
        assertTrue(state.rewardsToday.isEmpty())
        assertEquals(0, state.fatigueMinutes)
        assertTrue(state.minutesByKind.isEmpty())
        assertTrue(state.timeline.isEmpty())
        assertEquals(0, state.feedBanUntilMs)
        assertEquals(1500, state.dayStartGold)
    }

    @Test
    fun banCooldownDoublesAndCaps() {
        assertEquals(15 * 60_000L, PetGuards.banCooldownMs(1))
        assertEquals(30 * 60_000L, PetGuards.banCooldownMs(2))
        assertEquals(6 * 60 * 60_000L, PetGuards.banCooldownMs(20))
    }

    @Test
    fun failureCountsBlockForTheDayAfterLimit() {
        var state = PetAccountState()
        repeat(PetGuards.FAIL_LIMIT) {
            val (next, _) = PetGuards.noteCareFailure(state, PetGuards.KEY_FEED, "server said no", nowMs = 1_000)
            state = next
        }
        assertEquals(PetGuards.FAIL_LIMIT, PetGuards.failCount(state, PetGuards.KEY_FEED))
        assertTrue(PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs = 2_000))
    }

    @Test
    fun banTextEntersCooldownWithoutDailyFailureCount() {
        val (state, msg) = PetGuards.noteCareFailure(
            PetAccountState(), PetGuards.KEY_FEED, "Ban state forbit write req", nowMs = 10_000,
        )
        assertEquals(1, state.feedFailCount)
        assertEquals(10_000 + PetGuards.BAN_BASE_MS, state.feedBanUntilMs)
        assertEquals(0, PetGuards.failCount(state, PetGuards.KEY_FEED))
        assertTrue(msg.contains("冷却"))
    }

    @Test
    fun spendGuardRespectsDailyCapAndReserve() {
        val cfg = PetPolicyConfig(reserveGold = 500, dailySpendCapGold = 1000)
        val state = PetAccountState(moduleSpendGold = 900)
        assertTrue(PetGuards.spendAllowed(cfg, state, currentGold = 2000, amount = 100))
        assertTrue(!PetGuards.spendAllowed(cfg, state, currentGold = 2000, amount = 101))
        assertTrue(!PetGuards.spendAllowed(cfg, state, currentGold = 550, amount = 100))
    }

    @Test
    fun confirmedHiredExternalTaskRecallsAtConfiguredProgress() {
        val cfg = PetPolicyConfig(recallAtProgress = 0.71)
        val pending = PetPendingStory("6400_x", "work", external = true)
        val hit = PetGuards.recallReason(
            cfg, pending, mine = false, hiredConfirmed = true, workingState = true,
            progress = 0.8, remainingSec = 100, weatherWarned = false, nowMs = 0, windowEndAtMs = 0,
        )
        assertTrue(hit != null)
        val miss = PetGuards.recallReason(
            cfg, pending, mine = false, hiredConfirmed = true, workingState = true,
            progress = 0.5, remainingSec = 100, weatherWarned = false, nowMs = 0, windowEndAtMs = 0,
        )
        assertEquals(null, miss)
    }

    @Test
    fun ownTaskIsNeverAutoRecalled() {
        val cfg = PetPolicyConfig(recallAtProgress = 0.71)
        val pending = PetPendingStory("6400_x", "work", external = false)
        val reason = PetGuards.recallReason(
            cfg, pending, mine = true, hiredConfirmed = true, workingState = true,
            progress = 0.9, remainingSec = 100, weatherWarned = false, nowMs = 0, windowEndAtMs = 0,
        )
        assertEquals(null, reason)
    }

    @Test
    fun externalTaskWithoutNoticeNeedsExplicitOptIn() {
        val pending = PetPendingStory("6400_x", "work", external = true)
        val conservative = PetGuards.recallReason(
            PetPolicyConfig(recallAtProgress = 0.71, recallExternalOn = false), pending,
            mine = false, hiredConfirmed = false, workingState = true,
            progress = 0.9, remainingSec = 100, weatherWarned = false, nowMs = 0, windowEndAtMs = 0,
        )
        assertEquals(null, conservative)
        val optIn = PetGuards.recallReason(
            PetPolicyConfig(recallAtProgress = 0.71, recallExternalOn = true), pending,
            mine = false, hiredConfirmed = false, workingState = true,
            progress = 0.9, remainingSec = 100, weatherWarned = false, nowMs = 0, windowEndAtMs = 0,
        )
        assertTrue(optIn != null)
    }

    @Test
    fun externalAdventureIsNotRecalled() {
        val pending = PetPendingStory("6700_x", "adventure", external = true)
        val reason = PetGuards.recallReason(
            PetPolicyConfig(recallExternalOn = true), pending,
            mine = false, hiredConfirmed = true, workingState = false,
            progress = 0.9, remainingSec = 100, weatherWarned = false, nowMs = 0, windowEndAtMs = 0,
        )
        assertEquals(null, reason)
    }

    @Test
    fun windowEndDoesNotRecallOwnTaskButWrapsUpHiredWork() {
        val cfg = PetPolicyConfig(windowWrapUpMinutes = 10)
        val now = 1_000_000L
        val ownPending = PetPendingStory("6400_x", "work", external = false)
        val ownReason = PetGuards.recallReason(
            cfg, ownPending, mine = true, hiredConfirmed = false, workingState = true,
            progress = 0.1, remainingSec = 500, weatherWarned = false,
            nowMs = now, windowEndAtMs = now + 5 * 60_000L,
        )
        assertEquals(null, ownReason)

        val hiredPending = PetPendingStory("6400_y", "work", external = true)
        val hiredReason = PetGuards.recallReason(
            cfg, hiredPending, mine = false, hiredConfirmed = true, workingState = true,
            progress = 0.1, remainingSec = 500, weatherWarned = false,
            nowMs = now, windowEndAtMs = now + 5 * 60_000L,
        )
        assertTrue(hiredReason?.contains("窗口") == true)
    }

    @Test
    fun immediateRecallModeRecallsAtLowProgress() {
        val cfg = PetPolicyConfig(recallEnabled = true, recallMode = "immediate")
        val pending = PetPendingStory("6400_z", "work", external = true)
        val reason = PetGuards.recallReason(
            cfg, pending, mine = false, hiredConfirmed = true, workingState = true,
            progress = 0.05, remainingSec = 1000, weatherWarned = false,
            nowMs = 0, windowEndAtMs = 0,
        )
        assertTrue(reason?.contains("立刻召回") == true)
    }

    @Test
    fun goldBaselineAbsorbsManualSpending() {
        // 起点 1000，上次 900，模块自己花了 50，本次 800：跌幅 100 中 50 可解释，50 下调基线
        val r = PetGoldBaseline.adjusted(start = 1000, last = 900, selfSpend = 50, observed = 800)
        assertEquals(950, r.newStart)
        assertEquals(50, r.unexplained)
    }

    @Test
    fun scheduleAdvancesThroughStepsAndWraps() {
        val step1 = PetScheduleStep("s1", "study", "count", 1)
        val step2 = PetScheduleStep("s2", "work", "count", 1)
        val schedule = PetSchedule(enabled = true, wrap = "loop", steps = listOf(step1, step2))
        var state = PetAccountState(day = "2026-11-30")
        assertEquals("s1", PetSchedulePlanner.current(schedule, state)?.step?.id)
        state = PetSchedulePlanner.recordStart(schedule, state, step1, 10).first
        assertEquals(1, state.scheduleCursor)
        assertEquals("s2", PetSchedulePlanner.current(schedule, state)?.step?.id)
        state = PetSchedulePlanner.recordStart(schedule, state, step2, 20).first
        assertEquals(0, state.scheduleCursor)
        assertEquals(1, state.scheduleRound)
        assertTrue(state.scheduleStepCount.isEmpty())
        assertTrue(state.scheduleStepMinutes.isEmpty())
    }

    @Test
    fun scheduleStopEndsTheDay() {
        val step = PetScheduleStep("s1", "adventure", "count", 1)
        val schedule = PetSchedule(enabled = true, wrap = "stop", steps = listOf(step))
        var state = PetAccountState(day = "2026-11-30")
        state = PetSchedulePlanner.recordStart(schedule, state, step, 30).first
        assertTrue(state.scheduleFinished)
        assertEquals(null, PetSchedulePlanner.current(schedule, state))
    }

    @Test
    fun dailyReportCapturesCountsMinutesAndGold() {
        val state = PetAccountState(
            day = "2026-11-30",
            dayStartGold = 1000,
            lastObservedGold = 1120,
            counters = mapOf(
                "study" to 2, "work" to 1, "adventure" to 3,
                "pk" to 2, "pk_win" to 1, "pk_loss" to 1, "recall" to 4,
            ),
            minutesByKind = mapOf("study" to 40, "work" to 20, "adventure" to 30),
            rewardsToday = mapOf("金币" to 120),
            fatigueMinutes = 60,
        )
        val report = state.report(1120)
        assertEquals(2, report.study)
        assertEquals(1, report.work)
        assertEquals(3, report.adventure)
        assertEquals(1, report.pkWin)
        assertEquals(120, report.goldDelta)
        assertEquals(40, report.studyMinutes)
        assertEquals(120L, report.rewards["金币"])
        assertTrue(report.summary.contains("金币+120"))
    }

    @Test
    fun rolloverKeepsYesterdayReport() {
        val state = PetAccountState(
            day = "2026-11-29",
            dayStartGold = 1000,
            counters = mapOf("work" to 2, "pk_win" to 1),
            minutesByKind = mapOf("work" to 20),
        )
        val next = state.rolledTo("2026-11-30", nowMs = 5_000, currentGold = 1100)
        assertEquals(2, next.yesterdayReport?.work)
        assertEquals(1, next.yesterdayReport?.pkWin)
        assertEquals(100L, next.yesterdayReport?.goldDelta)
        assertTrue(next.yesterdayReport?.day == "2026-11-29")
        assertEquals(1, next.reportHistory.size)
        assertEquals("2026-11-29", next.reportHistory.first().day)
    }

    @Test
    fun pauseGateHandlesNightAndCrossMidnight() {
        assertTrue(PetPauseGate.inWindow(java.time.LocalTime.of(2, 0), 90, 390))
        assertFalse(PetPauseGate.inWindow(java.time.LocalTime.of(7, 0), 90, 390))
        assertTrue(PetPauseGate.inWindow(java.time.LocalTime.of(23, 30), 23 * 60, 2 * 60))
        assertTrue(PetPauseGate.inWindow(java.time.LocalTime.of(1, 0), 23 * 60, 2 * 60))
        assertFalse(PetPauseGate.inWindow(java.time.LocalTime.of(12, 0), 23 * 60, 2 * 60))
        val arm = PetPauseGate.armMs(1_700_000_000_000L, java.time.ZoneId.of("Asia/Shanghai"), 0, 1439)
        assertTrue(arm != null && arm > 0)
    }

    @Test
    fun payMonitorDetectsDropAndFatigue() {
        assertEquals(5, PetPayMonitor.DROP_PCT)
        assertTrue(PetPayMonitor.settlementDrop("work", 100, 90) != null)
        assertTrue(PetPayMonitor.settlementDrop("work", 100, 99) == null)
        assertFalse(PetPayMonitor.overallTired(479, 480))
        assertTrue(PetPayMonitor.overallTired(480, 480))
    }

    @Test
    fun dismissedAlertDoesNotComeBackForSameIncident() {
        var state = PetAccountState(day = "2026-11-30")
        state = state.withAlert("pay_tired", "疲劳了", 1_000, incident = "today")
        assertEquals(1, state.alerts.size)
        state = state.dismissAlert("pay_tired")
        assertTrue(state.alerts.isEmpty())
        state = state.withAlert("pay_tired", "疲劳了", 2_000, incident = "today")
        assertTrue(state.alerts.isEmpty())
        state = state.withAlert("pay_tired", "新的一天", 3_000, incident = "tomorrow")
        assertEquals(1, state.alerts.size)
    }

    @Test
    fun scheduleSkipsDisabledStepAndAdvancesFromRealIndex() {
        val disabled = PetScheduleStep("s1", "study", "count", 1, enabled = false)
        val second = PetScheduleStep("s2", "work", "count", 1)
        val third = PetScheduleStep("s3", "adventure", "count", 1)
        val schedule = PetSchedule(enabled = true, steps = listOf(disabled, second, third))
        var state = PetAccountState(day = "2026-11-30")
        val current = PetSchedulePlanner.current(schedule, state)
        assertEquals(1, current?.index)
        state = PetSchedulePlanner.recordStart(schedule, state, second, 10).first
        assertEquals(2, state.scheduleCursor)
        assertEquals("s3", PetSchedulePlanner.current(schedule, state)?.step?.id)
    }

    @Test
    fun rewardLearningAveragesOnlyAfterTwoSamples() {
        var state = PetAccountState(day = "2026-11-30")
        state = state.learnReward("w10", 120, 0, 0)
        assertEquals(null, state.learnedGold("w10"))
        state = state.learnReward("w10", 80, 0, 0)
        assertEquals(100L, state.learnedGold("w10"))
        assertEquals(2, state.rewardSamples["w10"]?.count)
    }

    @Test
    fun fullTierEquivalentRestoresFatigueDiscount() {
        assertEquals(1.0, PetOptimalPlanner.tierFactor(0, 10), 0.0001)
        assertEquals(0.25, PetOptimalPlanner.tierFactor(480, 10), 0.0001)
        assertEquals(100L, PetOptimalPlanner.fullTierEquivalent(25, 480, 10))
        assertEquals(40L, PetOptimalPlanner.fullTierEquivalent(40, 0, 10))
        assertEquals(150L, PetOptimalPlanner.fullTierEquivalent(15, 900, 10))
    }

    @Test
    fun adventureCapRollsBackZeroSamples() {
        var state = PetAccountState(day = "2026-11-30")
        state = state.noteAdventureResult(10, 100, 0).first
        assertEquals(1, state.rewardSamples["a10"]?.count)
        repeat(29) { state = state.noteAdventureResult(10, 0, 0).first }
        assertEquals(0, state.count("adv-capped"))
        val (capped, hit) = state.noteAdventureResult(10, 0, 0)
        assertTrue(hit)
        assertEquals(1, capped.count("adv-capped"))
        assertEquals(1, capped.rewardSamples["a10"]?.count)
        assertEquals(100L, capped.rewardSamples["a10"]?.gold)
        assertEquals(100, capped.advCapObserved)
    }

    @Test
    fun adventurePoolKeepsProbeFloorUntilCap() {
        assertEquals(5375.0, PetAdventurePool.left(0, 0, false, 100.0), 0.001)
        assertEquals(1000.0, PetAdventurePool.left(6000, 5000, false, 10.0), 0.001)
        assertEquals(200.0, PetAdventurePool.left(1000, 900, false, 10.0), 0.001)
        assertEquals(0.0, PetAdventurePool.left(6000, 5000, true, 10.0), 0.001)
    }

    @Test
    fun learnRewardAppendsCurvePoint() {
        var state = PetAccountState(day = "2026-11-30")
        state = state.learnReward("w26401", 120, 0, 0, nowMs = 1_000)
        assertEquals(1, state.rewardHistory.size)
        assertEquals("w26401", state.rewardHistory.first().key)
        assertEquals(120L, state.rewardHistory.first().goldAvg)
        state = state.learnReward("w26401", 80, 0, 0, nowMs = 2_000)
        assertEquals(2, state.rewardHistory.size)
        assertEquals(100L, state.rewardHistory.last().goldAvg)
    }

    @Test
    fun rolloverSavesAdventureLiveSeedAndResetsAdventureSamples() {
        val state = PetAccountState(
            day = "2026-11-29",
            counters = mapOf("adv_gold" to 1000, "adventure" to 20, "adv_nogold_streak" to 0),
            rewardSamples = mapOf(
                "a10" to PetRewardSample(count = 3, gold = 300),
                "w26401" to PetRewardSample(count = 2, gold = 240),
            ),
        )
        val next = state.rolledTo("2026-11-30", nowMs = 1_000, currentGold = 1000)
        assertEquals(50.0, next.advEvLive, 0.001)
        assertTrue(next.rewardSamples.keys.none { it.startsWith("a") })
        assertTrue(next.rewardSamples.containsKey("w26401"))
    }

    @Test
    fun dayPlannerRateMatchesOriginalFormulas() {
        val course = CourseInfo(
            name = "课", subEventType = 1, attr = io.github.luna.autosinin.protocol.pet.Attr.STRENGTH,
            attrGain = 10, fee = 0, staminaCost = 5, cleanCost = 5, durationMin = 10, canDo = true,
        )
        assertEquals(59.3, PetDayRate.courseRate(course), 0.0001)
        val job = JobInfo(
            name = "工", careerType = 7, subEventType = 2, income = 120, incomeKnown = true,
            points = 10, staminaCost = 5, cleanCost = 5, durationMin = 10, credit = 0, canDo = true,
        )
        assertEquals(29.3, PetDayRate.jobRate(job), 0.0001)
        val adv = AdventureInfo(
            name = "附近走走", subEventType = 0, income = 0, incomeKnown = false, attr = io.github.luna.autosinin.protocol.pet.Attr.NONE,
            attrGain = 0, staminaCost = 0, cleanCost = 0, durationMin = 1, durationSec = 60, canDo = true,
        )
        assertEquals(30.0, PetDayRate.adventureRate(adv), 0.0001)
        assertEquals(15.0, PetDayRate.adventureRate(adv, 2.0), 0.0001)
    }

    @Test
    fun adventureTripTimeCountsCompletionsOnly() {
        var state = PetAccountState(day = "2026-11-30")
        state = state.noteAdventureTrip("附近走走", 120_000, true)
        state = state.noteAdventureTrip("附近走走", 120_000, true)
        assertEquals(null, state.advTripMinutes("附近走走"))
        state = state.noteAdventureTrip("附近走走", 60_000, false)
        state = state.noteAdventureTrip("附近走走", 120_000, true)
        assertEquals(2.3333, state.advTripMinutes("附近走走")!!, 0.001)
        assertEquals(3, state.advTripSamples.values.sumOf { it.completions })
    }

    @Test
    fun adventureNameHistorySurvivesRollover() {
        var state = PetAccountState(day = "2026-11-29")
        state = state.learnReward("adv:附近走走", 30, 0, 0, 1_000)
        assertTrue(state.rewardSamples.containsKey("adv:附近走走"))
        val next = state.rolledTo("2026-11-30", nowMs = 2_000, currentGold = 1_000)
        assertTrue(next.rewardSamples.containsKey("adv:附近走走"))
        assertTrue(next.rewardSamples.containsKey("adv:附近走走"))
    }

    @Test
    fun adventureTripUsesSevenDayWindow() {
        val today = java.time.LocalDate.parse("2026-11-30").toEpochDay()
        var state = PetAccountState(day = "2026-11-30")
        // 窗口外：3 趟 1 分钟，全部应被忽略
        repeat(3) { state = state.noteAdventureTrip("附近走走", 60_000, true, today - 7) }
        // 窗口内：3 趟 2 分钟
        repeat(3) { state = state.noteAdventureTrip("附近走走", 120_000, true, today) }
        assertEquals(2.0, state.advTripMinutes("附近走走", today)!!, 0.0001)
        assertEquals(2.0, state.advTripMinutesByName(today)["附近走走"]!!, 0.0001)
    }

    @Test
    fun studyRotationCyclesAndSkipsMissingAttr() {
        assertEquals(io.github.luna.autosinin.protocol.pet.Attr.STRENGTH, StudyRotation.attrAt(0))
        assertEquals(io.github.luna.autosinin.protocol.pet.Attr.INTEL, StudyRotation.attrAt(1))
        assertEquals(io.github.luna.autosinin.protocol.pet.Attr.CHARM, StudyRotation.attrAt(2))
        assertEquals(io.github.luna.autosinin.protocol.pet.Attr.STRENGTH, StudyRotation.attrAt(3))
        val available = setOf(io.github.luna.autosinin.protocol.pet.Attr.INTEL, io.github.luna.autosinin.protocol.pet.Attr.CHARM)
        assertEquals(io.github.luna.autosinin.protocol.pet.Attr.INTEL, StudyRotation.resolve(0, available))
        assertEquals(io.github.luna.autosinin.protocol.pet.Attr.CHARM, StudyRotation.resolve(2, available))
        assertEquals(2, StudyRotation.indexAfter(0, io.github.luna.autosinin.protocol.pet.Attr.INTEL))
        assertEquals(0, StudyRotation.indexAfter(2, io.github.luna.autosinin.protocol.pet.Attr.CHARM))
    }

    @Test
    fun shortAdventurePaceBacksOffAndClears() {
        assertTrue(ShortAdventurePace.backoffMs(1) == 60_000L)
        assertTrue(ShortAdventurePace.backoffMs(6) == 30 * 60_000L)
        var state = PetAccountState(day = "2026-11-30")
        state = ShortAdventurePace.noteSent(state, 10_000)
        assertEquals(20_000L, ShortAdventurePace.waitMs(state, 10_000, 20_000))
        state = ShortAdventurePace.noteFail(state, 10_000)
        assertTrue(ShortAdventurePace.waitMs(state, 10_000, 0) >= 60_000L)
        state = ShortAdventurePace.noteOk(state)
        assertEquals(0, state.shortAdvFails)
        assertEquals(0L, ShortAdventurePace.waitMs(state, 10_000, 0))
    }

    @Test
    fun sparkPolicySortsRekindleThenLitByRisk() {
        val sparks = listOf(
            io.github.luna.autosinin.protocol.pet.SparkEntry("1", "a", "p1", io.github.luna.autosinin.protocol.pet.SparkStage.LIT, 10, pokedToday = false),
            io.github.luna.autosinin.protocol.pet.SparkEntry("2", "b", "p2", io.github.luna.autosinin.protocol.pet.SparkStage.REKINDLE, 2, gapDays = 6, pokedToday = false),
            io.github.luna.autosinin.protocol.pet.SparkEntry("3", "c", "p3", io.github.luna.autosinin.protocol.pet.SparkStage.REKINDLE, 1, gapDays = 5, pokedToday = false),
            io.github.luna.autosinin.protocol.pet.SparkEntry("4", "d", "p4", io.github.luna.autosinin.protocol.pet.SparkStage.UNLIT, 0, pokedToday = false),
        )
        val targets = SparkPolicy.dailyTargets(listOf("1", "2", "3", "4"), emptySet(), emptySet(), "999", sparks)
        assertEquals(listOf("2", "3", "1", "4"), targets)
        assertEquals(listOf("2", "3"), SparkPolicy.atRisk(sparks, emptySet()).map { it.uin })
        assertEquals(1, SparkPolicy.daysLeft(sparks[1]))
    }

    @Test
    fun sparkFriendHistoryKeepsThousandRows() {
        val rows = (1..1001).map {
            PetSparkFriendHistory(day = "2026-11-30", uin = it.toString(), nick = "n$it")
        }
        val state = PetAccountState(day = "2026-11-30").withSparkFriendHistory("2026-11-30", rows)
        assertEquals(1000, state.sparkFriendHistory.size)
        assertEquals("2", state.sparkFriendHistory.first().uin)
        assertEquals("1001", state.sparkFriendHistory.last().uin)
    }

    @Test
    fun friendMetaKeepsRemarkAndGroup() {
        var state = PetAccountState(day = "2026-11-30")
        state = state.withFriendMeta("20002", "老同学", "同学", 1_000)
        assertEquals("老同学", state.friendMeta["20002"]?.remark)
        assertEquals("同学", state.friendMeta["20002"]?.group)
        state = state.withFriendMeta("20002", "新备注", "同事", 2_000)
        assertEquals("新备注", state.friendMeta["20002"]?.remark)
        assertEquals("同事", state.friendMeta["20002"]?.group)
    }

    @Test
    fun rewardsNormalizeDirtyAndVariantNames() {
        val state = PetAccountState(
            day = "2026-12-02",
            rewardsToday = mapOf("工分 +" to 10L, "基础魅力" to 3L, "疲惫，收益减少" to 6L),
        ).addRewards(mapOf("工分" to 5L, "奖励魅力" to 2L, "额外智力" to 7L, "金币 +" to 100L))

        val normalized = state.normalizedRewards()
        assertEquals(15L, normalized["工分"])
        assertEquals(5L, normalized["魅力"])
        assertEquals(7L, normalized["智力"])
        assertEquals(100L, normalized["金币"])
        assertFalse(normalized.containsKey("疲惫，收益减少"))
        assertFalse(normalized.containsKey("基础魅力"))
    }

    @Test
    fun goldStartAndDeltaAlignWithAutoqqpet() {
        val unset = PetAccountState(day = "2026-12-02", values = PetValuesSnapshot(gold = 500.0))
        assertEquals(-1L, unset.effectiveGoldStart())
        assertEquals(0L, unset.goldDelta())

        val zeroStart = PetAccountState(
            day = "2026-12-02",
            dayStartGold = 0L,
            valuesAtMs = 1_000L,
            values = PetValuesSnapshot(gold = 80.0),
        )
        assertEquals(0L, zeroStart.effectiveGoldStart())
        assertEquals(80L, zeroStart.goldDelta())
    }
}
