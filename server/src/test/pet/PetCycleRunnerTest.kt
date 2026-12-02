package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.PbEdit
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetProtoCodec
import io.github.luna.autosinin.protocol.pet.petPb
import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 内存版宠物服务器：只实现主循环用到的命令，回包信封与真实 SsoClient 一致。 */
private class FakePetServer : ProtoTransport {

    var hunger = 30.0
    var clean = 30.0
    var friendHunger = 30f
    var friendClean = 30f
    var gold = 1000.0

    var feedCalls = 0
    var bathCalls = 0
    var startWorkCalls = 0
    var startStudyCalls = 0
    var settleCalls = 0
    var encourageCalls = 0
    var reportEventCalls = 0

    var storyId = ""
    var storyRemainingSec = 0L
    var storyDurationSec = 600L
    private var storySeq = 0

    /** 模拟 0x975a 只回状态/剩余/总、不带 storyId 的形态。 */
    var omitStoryIdInStatus = false
    /** 模拟开工写回包丢失：任务其实已建立，但回包为空。 */
    var dropStartResponse = false
    /** 0x994a 通知。 */
    var hiredNoticeAtMs = 0L
    var hiredNoticeEmployer = "好友A"
    /** 0x9c19 业务码（0=成功，136610=无可领）。 */
    var mailCode = 0
    var mailCalls = 0
    var mailListCalls = 0
    /** 0x9acb 事件流里的袋 id（可能混有好友的）。 */
    var homeEventBags: List<String> = emptyList()
    /** 好友池里带袋的好友。 */
    var friendPoolWithBag: Pair<String, String>? = null
    var hireFriend: Pair<String, String>? = null
    var hireable = true
    var rejectHiredStart = false
    var lastHiredPartner: Pair<String, String>? = null
    val openedBags = mutableListOf<Pair<String, String>>()
    val friendFeeds = mutableListOf<Pair<String, String>>()
    val friendBaths = mutableListOf<Pair<String, String>>()
    var oneClickCalls = 0
    var feedPushes = 0
    var diaryLikes = 0
    var rejectCareerGate = false
    var startPkCalls = 0
    var pkWin = true
    var sparkStage = 1
    var lastRecallStoryId = ""
    var twoCareers = false
    var rejectJobCareerType = 0L
    val pokedUins = mutableListOf<String>()
    var recallCalls = 0
    /** 短任务：开工后立即从 0x975a 消失，只留在 0x9876 出门记录里。 */
    var endImmediatelyOnStart = false
    var historyStoryId = ""
    var rejectSettle135004 = false

    override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
        val tail = cmd.substringAfterLast('.')
        val command = tail.substringBefore('_').removePrefix("0x").toInt(16)
        val env = runCatching { PetProtoCodec.parseMessage(body) }.getOrDefault(emptyMap())
        val req = runCatching { PetProtoCodec.parseMessage(PetProtoCodec.firstBytes(env, 4)) }
            .getOrDefault(emptyMap())

        var retcode = 0
        val business = when (command) {
            0x99f2 -> petPb { msg(1) { str(1, "小白"); str(5, uin); str(8, "pet-1") } }
            0x96f2 -> {
                val target = PetProtoCodec.firstString(req, 1)
                val friendTarget = target.isNotEmpty() && target != "pet-1"
                val mode = PetProtoCodec.firstBytes(req, 2).firstOrNull()?.toInt() ?: 1
                if (friendTarget) {
                    petPb {
                        msg(1) {
                            msg(1) { float(3, 50f) }
                            msg(2) { float(3, friendHunger) }
                            msg(3) { float(3, friendClean) }
                            msg(4) { float(3, 50f) }
                        }
                    }
                } else if (mode == 6) {
                    petPb { msg(1) { msg(5) { float(3, gold.toFloat()) } } }
                } else {
                    petPb {
                        msg(1) {
                            msg(1) { float(3, 60f) }
                            msg(2) { float(3, hunger.toFloat()) }
                            msg(3) { float(3, clean.toFloat()) }
                            msg(4) { float(3, 80f) }
                        }
                    }
                }
            }
            0x9949 -> petPb { msg(4) { num(1, 10); num(2, 1); str(3, "饼干"); str(4, "1") } }
            0x9bf2 -> petPb { msg(1) { msg(1) { str(1, "1"); num(2, 5) } } }
            0x9ad4 -> petPb { msg(1) { num(4, 2000) } }
            0x9c6d -> petPb { num(1, 5) }
            0x9c11 -> { mailListCalls++; ByteArray(0) }
            0x9c19 -> { mailCalls++; if (mailCode != 0) retcode = mailCode; ByteArray(0) }
            0x9e9c -> ByteArray(0)
            0x9acb -> petPb { homeEventBags.forEach { msg(2) { str(1, it) } } }
            0x994a -> if (hiredNoticeAtMs <= 0) ByteArray(0) else petPb {
                msg(1) {
                    str(2, "01:45 雇佣了")
                    str(5, hiredNoticeEmployer)
                    num(3, hiredNoticeAtMs)
                    num(6, 6400)
                }
            }
            0x975a -> if (storyId.isEmpty()) ByteArray(0) else petPb {
                if (!omitStoryIdInStatus) str(2, storyId)
                msg(1) {
                    num(1, 51); num(2, storyRemainingSec); num(3, storyDurationSec)
                    num(4, System.currentTimeMillis() / 1000)
                }
            }
            0x975f -> petPb { str(1, "宠物认真工作中") }
            0x96a4 -> petPb {
                str(1, "{\"count\":5}")
                msg(2) { msg(1) { num(1, 6000); num(2, 6400); num(3, 6401) } }
                msg(2) { msg(1) { num(1, 6000); num(2, 6100); num(3, 6101) } }
            }
            0x9b60 -> if (PetProtoCodec.firstVarint(req, 1) == 6100L) {
                petPb { num(4, 1) }
            } else {
                petPb {
                    msg(1) { str(1, "厨师"); num(4, 1); num(20, 7) }
                    if (twoCareers) msg(1) { str(1, "歌手"); num(4, 1); num(20, 8) }
                }
            }
            0x9ab2 -> when (PetProtoCodec.firstVarint(req, 1)) {
                6100L -> petPb {
                    msg(1) {
                        str(1, "语文"); str(6, "体力5 清洁5"); str(7, "10分钟"); str(8, "力量+3")
                        num(50, 1); num(52, 6101)
                    }
                }
                6400L -> {
                    val careerType = PetProtoCodec.firstVarint(req, 10)
                    if (careerType == rejectJobCareerType) {
                        retcode = 135061
                        ByteArray(0)
                    } else {
                        petPb {
                            msg(1) {
                                str(1, if (careerType == 8L) "切菜8" else "切菜")
                                str(6, "体力5 清洁5"); str(7, "10分钟")
                                str(8, "![icon](https://x/i.png) 120"); str(15, "+10点")
                                num(50, 1); num(52, 6401)
                            }
                        }
                    }
                }
                else -> ByteArray(0)
            }
            0x975e -> {
                if (PetProtoCodec.firstVarint(req, 1) == 6400L) startWorkCalls++ else startStudyCalls++
                if (rejectCareerGate && PetProtoCodec.firstVarint(req, 1) == 6400L) {
                    retcode = 14561
                    ByteArray(0)
                } else {
                storySeq++
                val scene = PetProtoCodec.firstVarint(req, 1)
                val partner = runCatching {
                    val p = PetProtoCodec.sub(req, 4)
                    val uin = PetProtoCodec.firstString(p, 2)
                    val pet = PetProtoCodec.firstString(p, 1)
                    if (uin.isEmpty() || pet.isEmpty()) null else uin to pet
                }.getOrNull()
                lastHiredPartner = partner
                val prefix = when (scene) {
                    6100L -> "6100"
                    6900L -> { startPkCalls++; "6900" }
                    else -> "6400"
                }
                storyId = if (scene == 6900L) "${prefix}_pk$storySeq" else "${prefix}_story$storySeq"
                storyRemainingSec = storyDurationSec
                if (endImmediatelyOnStart) {
                    historyStoryId = storyId
                    storyId = ""
                    storyRemainingSec = 0
                }
                if (partner != null && rejectHiredStart) {
                    retcode = 136200
                    ByteArray(0)
                } else if (dropStartResponse) {
                    ByteArray(0)
                } else {
                    petPb {
                        str(1, storyId)
                        msg(4) { num(1, 51); num(2, storyDurationSec); num(3, storyDurationSec); num(4, System.currentTimeMillis() / 1000) }
                    }
                }
                }
            }
            0x9762 -> petPb {
                msg(1) {
                    msg(1) {
                        str(1, "2026-11-30")
                        msg(2) { str(1, "uuid-1") }
                    }
                }
            }
            0x9ba3 -> {
                diaryLikes++
                petPb { str(1, "谢谢你的赞") }
            }
            0x985b -> {
                pokedUins += PetProtoCodec.firstVarint(req, 1).toString()
                ByteArray(0)
            }
            0x9b87 -> petPb {
                msg(1) {
                    msg(1) { str(1, "火花好友"); str(5, "30001"); str(8, "spark-pet") }
                    msg(10) { num(1, sparkStage); num(2, 5) }
                    str(16, "5天没互踩，今日互踩即可重燃")
                }
            }
            0x9c44 -> { encourageCalls++; ByteArray(0) }
            0x96a6 -> { reportEventCalls++; ByteArray(0) }
            0x992d -> {
                val friendUin = PetProtoCodec.firstString(req, 1)
                if (friendUin.isNotEmpty()) {
                    friendFeeds += (friendUin to PetProtoCodec.firstString(req, 4))
                    friendHunger = (friendHunger + 10f).coerceAtMost(100f)
                } else {
                    feedCalls++
                    hunger = (hunger + 10).coerceAtMost(100.0)
                }
                ByteArray(0)
            }
            0x9b80 -> {
                oneClickCalls++
                petPb { num(1, 1) }
            }
            0x99ef -> {
                feedPushes++
                ByteArray(0)
            }
            0x9bf3 -> {
                val friendUin = PetProtoCodec.firstString(req, 4)
                if (friendUin.isNotEmpty()) {
                    friendBaths += (friendUin to PetProtoCodec.firstString(req, 1))
                    friendClean = (friendClean + 10f).coerceAtMost(100f)
                } else {
                    bathCalls++
                    clean = (clean + 10).coerceAtMost(100.0)
                }
                petPb { num(1, 70) }
            }
            0x9760 -> {
                lastRecallStoryId = storyId
                val action = PetProtoCodec.firstVarint(req, 2)
                if (action == 6000L) recallCalls++ else settleCalls++
                if (action == 1000L && rejectSettle135004) {
                    retcode = 135004
                    ByteArray(0)
                } else {
                    val wasPk = storyId.startsWith("6900_")
                    storyId = ""
                    storyRemainingSec = 0
                    petPb {
                        msg(1) {
                            str(7, if (wasPk) "街巷跑腿" else "切菜")
                            str(12, "")
                            msg(3) { msg(1) { str(2, "金币"); num(3, if (wasPk) 15 else 120) } }
                            msg(18) { str(8, if (wasPk) (if (pkWin) "大获全胜" else "惜败") else "完成") }
                            msg(16) { num(7, 80) }
                        }
                    }
                }
            }
            0x9874 -> petPb {
                msg(1) {
                    str(7, "切菜")
                    msg(3) { msg(1) { str(2, "金币"); num(3, 120) } }
                }
            }
            0x9876 -> if (historyStoryId.isEmpty()) ByteArray(0) else petPb {
                msg(1) {
                    str(1, historyStoryId)
                    str(3, "切菜")
                    num(4, 1)
                    str(5, "完成")
                    num(8, 2)
                }
            }
            0x985d -> {
                val f = friendPoolWithBag ?: hireFriend
                if (f == null) {
                    ByteArray(0)
                } else {
                    petPb {
                        msg(1) {
                            msg(1) { str(1, "好友"); str(5, f.first); str(8, f.second) }
                            msg(14) { num(3, 1000); num(4, 1000) }
                            if (f === friendPoolWithBag) bytes(21, petPb { str(1, "6400-friendbag") })
                        }
                    }
                }
            }
            0x985e -> ByteArray(0)
            0x9d70 -> {
                openedBags += (PetProtoCodec.firstString(req, 2) to PetProtoCodec.firstString(req, 3))
                ByteArray(0)
            }
            0x9875 -> if (hireable) {
                petPb { msg(1) { num(1, 20) } }
            } else {
                petPb { msg(1) { num(1, 20); str(6, "对方宠物今天被雇佣次数已达上限") } }
            }
            else -> ByteArray(0)
        }
        val envelope = PbEdit.varintField(1, command.toLong()) +
            PbEdit.varintField(2, 0L) +
            PbEdit.varintField(3, retcode.toLong()) +
            PbEdit.bytes(4, business)
        return ProtoTransport.RawResponse(0, "ok", envelope)
    }
}

class PetCycleRunnerTest {

    private fun baseConfig(
        careEnabled: Boolean = false,
        workEnabled: Boolean = true,
        studyEnabled: Boolean = false,
        adventureEnabled: Boolean = false,
        goal: PetGoal = PetGoal.GOLD,
        usePlanner: Boolean = false,
        coinBagEnabled: Boolean = false,
        mailEnabled: Boolean = false,
        checkinEnabled: Boolean = false,
        recallExternalOn: Boolean = false,
    ) = PetPolicyConfig(
        enabled = true,
        pkEnabled = false,
        hireAlertOn = true,
        sparkRemindOn = true,
        sparkTonightOn = true,
        careEnabled = careEnabled,
        autoBuyFood = false,
        autoBuyBath = false,
        friendEnabled = false,
        workEnabled = workEnabled,
        studyEnabled = studyEnabled,
        adventureEnabled = adventureEnabled,
        goal = goal,
        usePlanner = usePlanner,
        pageRulesGate = false,
        coinBagEnabled = coinBagEnabled,
        mailEnabled = mailEnabled,
        checkinEnabled = checkinEnabled,
        dailyItemEnabled = false,
        recallExternalOn = recallExternalOn,
        recallAtProgress = 0.5,
        taskGapSeconds = 0,
    )

    private fun runner(
        transport: FakePetServer,
        ledger: SqliteAccountLedger,
        nowMs: Long = 1_700_000_000_000L,
        clock: () -> Long = { nowMs },
        notifier: (String, String) -> Unit = { _, _ -> },
    ): Pair<PetCycleRunner, PetLedgerStore> {
        val store = PetLedgerStore(ledger)
        val runtime = PetRuntime(
            transport,
            gatewayFactory = { PetGateway(transport, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {}) },
            log = {},
        )
        val runner = PetCycleRunner(
            store = store,
            runtime = runtime,
            clock = clock,
            sleeper = {},
            windowEndAt = { _, _ -> 0L },
            log = { _, _ -> },
            notifier = notifier,
        )
        return runner to store
    }

    @Test
    fun caresThenStartsWorkAndSettlesOnNextCycle() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "测试号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10001",
            PetPolicyConfig(
                enabled = true,
                pkEnabled = false,
                careEnabled = true,
                feedThreshold = 40,
                cleanThreshold = 40,
                autoBuyFood = false,
                autoBuyBath = false,
                friendEnabled = false,
                studyEnabled = false,
                adventureEnabled = false,
                goal = PetGoal.GOLD,
                usePlanner = true,
                taskGapSeconds = 0,
            ),
        )

        val first = runner.runOnce("10001", "test")
        assertTrue(first.detail, first.ok)
        assertEquals(1, server.feedCalls)
        assertEquals(1, server.bathCalls)
        assertEquals(1, server.startWorkCalls)
        assertEquals(1, server.encourageCalls)
        assertEquals(1, server.reportEventCalls)

        val state = store.loadState("10001")
        assertEquals("pet-1", state.petId)
        assertNotNull(state.pending)
        assertEquals("work", state.pending?.kind)
        assertEquals(1, state.count("work"))
        assertTrue(state.nextWakeAtMs > 1_700_000_000_000L)
        assertTrue(state.fatigueMinutes >= 10)
        // 界面时间线/「今天」时长构成的数据源
        assertTrue(state.timeline.any { it.kind == "work" && it.name == "切菜" })
        assertTrue(state.timeline.any { it.kind == "care" })
        assertTrue((state.minutesByKind["work"] ?: 0) >= 10)

        // 到期：状态里 remaining=0 → 下一轮结算并入账。
        server.storyRemainingSec = 0
        val second = runner.runOnce("10001", "test")
        assertTrue(second.detail, second.ok)
        assertEquals(1, server.settleCalls)
        val afterSettle = store.loadState("10001")
        assertTrue(afterSettle.settledStoryIds.contains("6400_story1"))
        assertEquals(120L, afterSettle.rewardsToday["金币"])
        // 结算后同一轮会立即接下一趟（窗口内不空转）：pending 换成新 storyId。
        assertEquals("6400_story2", afterSettle.pending?.storyId)
        assertEquals(2, server.startWorkCalls)
    }

    @Test
    fun attrGoalPicksStudyWhenOnlyCoursesEnabled() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10002", "学习号", enabled = true))
        val server = FakePetServer()
        server.hunger = 80.0
        server.clean = 80.0
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10002",
            PetPolicyConfig(
                enabled = true,
                pkEnabled = false,
                careEnabled = true,
                friendEnabled = false,
                workEnabled = false,
                studyEnabled = true,
                adventureEnabled = false,
                goal = PetGoal.ATTR,
                usePlanner = true,
                studyAttr = "力量",
                attrLossBudget = 50,
            ),
        )

        val outcome = runner.runOnce("10002", "test")
        assertTrue(outcome.detail, outcome.ok)
        assertEquals(1, server.startStudyCalls)
        assertEquals(0, server.startWorkCalls)
        assertEquals("study", store.loadState("10002").pending?.kind)
    }

    @Test
    fun missingStoryIdUsesPendingInsteadOfSettling() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10010", "缺id号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10010", baseConfig())

        val first = runner.runOnce("10010", "test")
        assertTrue(first.detail, first.ok)
        val storyId = store.loadState("10010").pending?.storyId
        assertNotNull(storyId)

        // 0x975a 只回状态/剩余/总，不带 storyId：必须用 pending 补，不能结算。
        server.omitStoryIdInStatus = true
        server.storyRemainingSec = 300
        runner.runOnce("10010", "test")
        assertEquals(0, server.settleCalls)
        assertEquals(storyId, store.loadState("10010").pending?.storyId)

        // 真正到期后才结算。
        server.storyRemainingSec = 0
        runner.runOnce("10010", "test")
        assertEquals(1, server.settleCalls)
        val settled = store.loadState("10010")
        assertTrue(settled.settledStoryIds.contains(storyId!!))
        // 结算后同一轮可能立刻接下一趟；关键是不能还是原来那份。
        assertTrue(settled.pending?.storyId != storyId)
    }

    @Test
    fun emptyStartResponseIsClaimedAsMineNextCycle() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10011", "丢回包号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10011", baseConfig())

        server.dropStartResponse = true
        val first = runner.runOnce("10011", "test")
        assertTrue(first.detail, first.ok)
        val afterFirst = store.loadState("10011")
        // phase2 verifyStart 在同一轮原地核对 status() 即可认领为自家任务，无需等下一轮。
        assertNotNull(afterFirst.pending)
        assertNull(afterFirst.startClaim)
        assertTrue(afterFirst.isMine(server.storyId))
        assertEquals(false, afterFirst.pending?.external)
        assertEquals(1, afterFirst.count("work"))
        assertEquals(1, server.startWorkCalls)
        assertEquals(0, server.settleCalls)

        // 下一轮仍在运行：不重发、不结算、不召回。
        server.dropStartResponse = false
        server.storyRemainingSec = 500
        val second = runner.runOnce("10011", "test")
        assertTrue(second.detail, second.ok)
        val afterSecond = store.loadState("10011")
        assertNull(afterSecond.startClaim)
        assertTrue(afterSecond.isMine(server.storyId))
        assertEquals(false, afterSecond.pending?.external)
        assertEquals(1, afterSecond.count("work"))
        assertEquals(0, server.settleCalls)
        assertEquals(0, server.recallCalls)
        assertEquals(1, server.startWorkCalls)
    }

    @Test
    fun externalWorkNeedsNoticeBeforeRecall() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10012", "外部工号", enabled = true))
        val server = FakePetServer()
        var now = 1_700_000_000_000L
        val (runner, store) = runner(server, ledger, clock = { now })
        store.saveConfig("10012", baseConfig(workEnabled = false, recallExternalOn = false))

        server.storyId = "6400_external"
        server.storyDurationSec = 600
        server.storyRemainingSec = 300 // progress 0.5，已到阈值
        val first = runner.runOnce("10012", "test")
        assertTrue(first.detail, first.ok)
        assertEquals(0, server.recallCalls)
        assertEquals(true, store.loadState("10012").pending?.external)

        // 拉到落在任务时间窗内的雇佣通知后才允许召回。
        // Fake 的 startedAt 用真实墙钟，通知也必须落在真实墙钟的窗口里。
        server.hiredNoticeAtMs = System.currentTimeMillis() - 60_000L
        now += 120_000L
        runner.runOnce("10012", "test")
        assertEquals(1, server.recallCalls)
        assertNull(store.loadState("10012").pending)
    }

    @Test
    fun externalWorkWithoutNoticeStaysPut() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10013", "不召回号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10013", baseConfig(workEnabled = false))

        server.storyId = "6400_external2"
        server.storyDurationSec = 600
        server.storyRemainingSec = 100
        runner.runOnce("10013", "test")
        assertEquals(0, server.recallCalls)
        assertEquals(0, server.settleCalls)
        assertEquals(true, store.loadState("10013").pending?.external)
    }

    @Test
    fun coinBagsSeparateOwnAndFriendOwners() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10014", "福袋号", enabled = true))
        val server = FakePetServer()
        server.homeEventBags = listOf("6400-ownbag", "6400-friendbag")
        server.friendPoolWithBag = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10014",
            baseConfig(workEnabled = false, coinBagEnabled = true, checkinEnabled = false),
        )

        val out = runner.runOnce("10014", "test")
        assertTrue(out.detail, out.ok)
        assertTrue(server.openedBags.contains("pet-1" to "6400-ownbag"))
        assertTrue(server.openedBags.contains("friend-pet" to "6400-friendbag"))
        val bags = store.loadState("10014").claimedCoinBags
        assertTrue(bags.contains("6400-ownbag"))
        assertTrue(bags.contains("6400-friendbag"))
    }

    @Test
    fun coinBagEveryMinPullsNextWakeEarlier() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10042", "福袋定时号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10042",
            baseConfig(workEnabled = false, coinBagEnabled = true, checkinEnabled = false).copy(
                coinBagEveryMin = 2,
                idleRecheckSeconds = 1800,
            ),
        )

        val out = runner.runOnce("10042", "test")
        assertTrue(out.detail, out.ok)
        val state = store.loadState("10042")
        assertEquals(1_700_000_000_000L, state.lastCoinBagScanAtMs)
        assertEquals(1_700_000_000_000L + 2 * 60_000L, state.nextWakeAtMs)
    }

    @Test
    fun mailUsesBatchClaimResultOnly() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10015", "信箱号", enabled = true))
        val server = FakePetServer()
        server.mailCode = 136610
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10015", baseConfig(workEnabled = false, mailEnabled = true))

        val out = runner.runOnce("10015", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, server.mailCalls)
        assertEquals("不再读 0x9c11 附件数", 0, server.mailListCalls)
        val mailState = store.loadState("10015")
        assertEquals(0, mailState.count("mail_claim"))
        assertTrue(mailState.lastMailCheckAtMs > 0L)
    }

    @Test
    fun studyFeeIsCountedAsModuleSpend() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10016", "学费号", enabled = true))
        val server = FakePetServer()
        server.hunger = 80.0
        server.clean = 80.0
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10016",
            baseConfig(
                workEnabled = false,
                studyEnabled = true,
                goal = PetGoal.ATTR,
                usePlanner = false,
            ),
        )

        val out = runner.runOnce("10016", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, server.startStudyCalls)
        val state = store.loadState("10016")
        // 课程 "语文" 的 cost 文本里第一个数字是 5，作为学费写入模块支出。
        assertEquals(5L, state.moduleSpendGold)
        assertEquals(5L, state.selfSpendSinceObserved)
    }

    @Test
    fun shortTaskWithLostResponseIsRecoveredFromHistory() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10017", "短任务号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10017", baseConfig().copy(maxWorkPerDay = 1))

        server.dropStartResponse = true
        server.endImmediatelyOnStart = true
        val first = runner.runOnce("10017", "test")
        assertTrue(first.detail, first.ok)
        assertEquals(1, server.startWorkCalls)
        assertNotNull(store.loadState("10017").startClaim)
        assertNull(store.loadState("10017").pending)

        val historyId = server.historyStoryId
        server.dropStartResponse = false
        server.endImmediatelyOnStart = false
        val second = runner.runOnce("10017", "test")
        assertTrue(second.detail, second.ok)
        val state = store.loadState("10017")
        assertNull(state.startClaim)
        assertTrue(state.isMine(historyId))
        assertEquals(1, state.count("work"))
        assertEquals(0, server.settleCalls)
    }

    @Test
    fun autoHireStartsWorkWithFriend() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10018", "雇佣号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10018", baseConfig().copy(autoHireFriend = true))

        val out = runner.runOnce("10018", "test")
        assertTrue(out.detail, out.ok)
        assertEquals("20002" to "friend-pet", server.lastHiredPartner)
        assertEquals(1, server.startWorkCalls)
        val state = store.loadState("10018")
        assertEquals(1, state.hiresToday)
        assertEquals("friend-pet", state.activeHire?.petId)
        assertNotNull(state.pending)
    }

    @Test
    fun rejectedHireFallsBackToSelfWork() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10019", "雇佣失败号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        server.rejectHiredStart = true
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10019", baseConfig().copy(autoHireFriend = true))

        val out = runner.runOnce("10019", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(2, server.startWorkCalls) // 先试着雇，拒绝后自己开工
        assertNull(server.lastHiredPartner)
        val state = store.loadState("10019")
        assertEquals(0, state.hiresToday)
        assertNull(state.activeHire)
        assertNotNull(state.pending)
    }

    @Test
    fun hireDailyCapZeroDisablesHiring() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10020", "雇佣上限号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10020", baseConfig().copy(autoHireFriend = true, hireMaxPerDay = 0))

        runner.runOnce("10020", "test")
        assertEquals(1, server.startWorkCalls)
        assertNull(server.lastHiredPartner)
    }

    @Test
    fun friendCareFeedsAndBathsLowFriend() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10021", "代照顾号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10021",
            baseConfig(workEnabled = false).copy(
                friendCareEnabled = true,
                friendCareFloor = 60,
                feedPushEnabled = true,
            ),
        )

        val out = runner.runOnce("10021", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(listOf("20002" to "friend-pet"), server.friendFeeds)
        assertEquals(listOf("20002" to "friend-pet"), server.friendBaths)
        assertEquals(1, server.feedPushes)
        val state = store.loadState("10021")
        assertEquals(2, state.count("friend_care"))
    }

    @Test
    fun friendOneClickTakesPrecedence() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10022", "一键照顾号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10022",
            baseConfig(workEnabled = false).copy(
                friendOneClickEnabled = true,
                friendCareFloor = 60,
            ),
        )

        runner.runOnce("10022", "test")
        assertEquals(1, server.oneClickCalls)
        assertTrue(server.friendFeeds.isEmpty())
        assertTrue(server.friendBaths.isEmpty())
        assertEquals(1, store.loadState("10022").count("friend_oneclick"))
    }

    @Test
    fun friendCareDailyCapZeroStopsAll() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10023", "代照顾上限号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10023",
            baseConfig(workEnabled = false).copy(
                friendCareEnabled = true,
                friendCareMaxPerDay = 0,
            ),
        )

        runner.runOnce("10023", "test")
        assertTrue(server.friendFeeds.isEmpty())
        assertTrue(server.friendBaths.isEmpty())
        assertEquals(0, store.loadState("10023").count("friend_care"))
    }

    @Test
    fun diaryLikeRunsOncePerDay() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10024", "日记号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10024",
            baseConfig(workEnabled = false).copy(diaryLikeEnabled = true),
        )

        val out = runner.runOnce("10024", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, server.diaryLikes)
        assertEquals(1, store.loadState("10024").count("diary_like_try"))

        runner.runOnce("10024", "test")
        assertEquals(1, server.diaryLikes)
    }

    @Test
    fun careerGateStopsRetryingThatCareer() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10025", "门禁号", enabled = true))
        val server = FakePetServer()
        server.rejectCareerGate = true
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10025", baseConfig())

        val first = runner.runOnce("10025", "test")
        assertTrue(first.detail, first.detail.contains("职业门禁"))
        assertEquals(1, server.startWorkCalls)
        assertTrue(store.loadState("10025").count("career-gate-7") > 0)

        runner.runOnce("10025", "test")
        assertEquals(1, server.startWorkCalls) // 目录已过滤该职业，不再重试
    }

    @Test
    fun sparkUrgentRosterRaisesAlert() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10037", "断火号", enabled = true))
        val server = FakePetServer()
        server.sparkStage = 2
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10037",
            baseConfig(workEnabled = false).copy(sparkEnabled = true, hiredPollEnabled = false),
        )

        val out = runner.runOnce("10037", "test")
        assertTrue(out.detail, out.ok)
        val state = store.loadState("10037")
        assertEquals(1, state.sparkRoster.size)
        assertTrue(state.alerts.any { it.id == "spark" })
    }

    @Test
    fun sparkRoundPokesUnpokedFriends() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10026", "火花号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10026",
            baseConfig(workEnabled = false).copy(sparkEnabled = true, hiredPollEnabled = false),
        )

        val out = runner.runOnce("10026", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(listOf("30001"), server.pokedUins)
        assertEquals(1, store.loadState("10026").count("spark"))
    }

    @Test
    fun hiredNoticePollLogsNewNotice() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10027", "通知号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10027",
            baseConfig(workEnabled = false).copy(hiredPollEnabled = true),
        )
        server.hiredNoticeAtMs = 1_700_000_000_000L - 60_000L

        val out = runner.runOnce("10027", "test")
        assertTrue(out.detail, out.detail.contains("雇佣"))
        assertEquals(1_700_000_000_000L - 60_000L, store.loadState("10027").lastNoticeAtMs)
    }

    @Test
    fun studyFeeExplainsGoldDropOnNextObservation() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10028", "基线号", enabled = true))
        val server = FakePetServer()
        server.hunger = 80.0
        server.clean = 80.0
        var now = 1_700_000_000_000L
        val (runner, store) = runner(server, ledger, clock = { now })
        store.saveConfig(
            "10028",
            baseConfig(workEnabled = false, studyEnabled = true, goal = PetGoal.ATTR),
        )

        runner.runOnce("10028", "test")
        assertEquals(5L, store.loadState("10028").selfSpendSinceObserved)

        // 学费扣掉 5 金币：下次观测不应把它当成用户手动消费下调基线。
        server.gold = 995.0
        now += 60_000L
        runner.runOnce("10028", "test")
        val state = store.loadState("10028")
        assertEquals(1000L, state.dayStartGold)
        assertEquals(5L, state.moduleSpendGold)
        assertEquals(0L, state.selfSpendSinceObserved)
    }

    @Test
    fun careerGateDoesNotEmptyWholeJobCatalog() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10029", "职业门禁目录号", enabled = true))
        val server = FakePetServer()
        server.twoCareers = true
        server.rejectJobCareerType = 7L
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10029", baseConfig())

        val out = runner.runOnce("10029", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, server.startWorkCalls)
        assertNotNull(store.loadState("10029").pending)
    }

    @Test
    fun pkRoundStartsAndReadsWin() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10030", "PK号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10030",
            baseConfig(workEnabled = false).copy(
                pkEnabled = true,
                pkChancePercent = 100,
                pkMarginPct = 90,
            ),
        )

        val out = runner.runOnce("10030", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, server.startPkCalls)
        assertEquals(1, server.recallCalls)
        val state = store.loadState("10030")
        assertEquals(1, state.count("pk"))
        assertEquals(1, state.count("pk_win"))
        assertEquals(15L, state.rewardsToday["金币"])
        assertNull(state.pending)
    }

    @Test
    fun settlementFeedsRewardLearning() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10038", "学习账号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10038", baseConfig())

        runner.runOnce("10038", "test")
        server.storyRemainingSec = 0
        runner.runOnce("10038", "test")
        val state = store.loadState("10038")
        assertEquals(1, state.rewardSamples["w26401"]?.count)
        assertEquals(120L, state.rewardSamples["w26401"]?.gold)
        assertEquals(1, state.rewardSamples["w2c7t10"]?.count)
    }

    @Test
    fun scheduleRunsStepsInOrderAndWraps() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10031", "排班号", enabled = true))
        val server = FakePetServer()
        server.hunger = 80.0
        server.clean = 80.0
        val (runner, store) = runner(server, ledger)
        val schedule = PetSchedule(
            enabled = true,
            wrap = "loop",
            steps = listOf(
                PetScheduleStep("s1", "work", "count", 1),
                PetScheduleStep("s2", "study", "count", 1),
            ),
        )
        store.saveConfig("10031", baseConfig().copy(schedule = schedule))

        val first = runner.runOnce("10031", "test")
        assertTrue(first.detail, first.ok)
        assertEquals(1, server.startWorkCalls)
        assertEquals(1, store.loadState("10031").scheduleCursor)
        assertEquals("work", store.loadState("10031").pending?.kind)

        server.storyRemainingSec = 0
        val second = runner.runOnce("10031", "test")
        assertTrue(second.detail, second.ok)
        assertEquals(1, server.startStudyCalls)
        val state = store.loadState("10031")
        assertEquals("study", state.pending?.kind)
        assertEquals(0, state.scheduleCursor)
        assertEquals(1, state.scheduleRound)
    }

    @Test
    fun scheduleFeeRuleSwitchesToWork() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10032", "学费规则号", enabled = true))
        val server = FakePetServer()
        server.gold = 0.0
        val (runner, store) = runner(server, ledger)
        val schedule = PetSchedule(
            enabled = true,
            steps = listOf(PetScheduleStep("s1", "study", "count", 1)),
            rules = listOf(PetScheduleRule("r1", "study_fee_unaffordable", then = "work")),
        )
        store.saveConfig("10032", baseConfig(workEnabled = false, studyEnabled = false).copy(schedule = schedule))

        val out = runner.runOnce("10032", "test")
        assertTrue(out.detail, out.detail.contains("规则改做"))
        assertEquals(0, server.startStudyCalls)
        assertEquals(1, server.startWorkCalls)
        assertEquals("work", store.loadState("10032").pending?.kind)
    }

    @Test
    fun schedulePauseRuleStops() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10033", "暂停规则号", enabled = true))
        val server = FakePetServer()
        server.gold = 0.0
        val (runner, store) = runner(server, ledger)
        val schedule = PetSchedule(
            enabled = true,
            steps = listOf(PetScheduleStep("s1", "study", "count", 1)),
            rules = listOf(PetScheduleRule("r1", "study_fee_unaffordable", then = "pause")),
        )
        store.saveConfig("10033", baseConfig(workEnabled = false, studyEnabled = false).copy(schedule = schedule))

        val out = runner.runOnce("10033", "test")
        assertTrue(out.detail, out.detail.contains("规则停下"))
        assertEquals(0, server.startStudyCalls)
        assertEquals(0, server.startWorkCalls)
        assertNull(store.loadState("10033").pending)
    }

    @Test
    fun scheduleCareerPinningPicksRequestedCareer() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10034", "职业钉选号", enabled = true))
        val server = FakePetServer()
        server.twoCareers = true
        val (runner, store) = runner(server, ledger)
        val schedule = PetSchedule(
            enabled = true,
            steps = listOf(PetScheduleStep("s1", "work", "count", 1, career = 8)),
        )
        store.saveConfig("10034", baseConfig().copy(schedule = schedule))

        val out = runner.runOnce("10034", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, server.startWorkCalls)
        assertEquals("切菜8", store.loadState("10034").pending?.name)
    }

    @Test
    fun scheduleWithoutRuleSkipsBlockedStep() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10035", "默认跳过号", enabled = true))
        val server = FakePetServer()
        server.gold = 0.0
        val (runner, store) = runner(server, ledger)
        val schedule = PetSchedule(
            enabled = true,
            steps = listOf(
                PetScheduleStep("s1", "study", "count", 1),
                PetScheduleStep("s2", "work", "count", 1),
            ),
        )
        store.saveConfig("10035", baseConfig(workEnabled = false, studyEnabled = false).copy(schedule = schedule))

        val out = runner.runOnce("10035", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(0, server.startStudyCalls)
        assertEquals(1, server.startWorkCalls)
        assertEquals("work", store.loadState("10035").pending?.kind)
    }

    @Test
    fun pkLossBlacklistsOpponentAndRecordsHistory() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10036", "PK拉黑号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        server.pkWin = false
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10036",
            baseConfig(workEnabled = false).copy(
                pkEnabled = true,
                pkChancePercent = 100,
                pkBlacklistOnLoss = true,
            ),
        )

        val out = runner.runOnce("10036", "test")
        assertTrue(out.detail, out.ok)
        val state = store.loadState("10036")
        assertEquals(1, state.count("pk_loss"))
        assertEquals(listOf("20002"), state.pkExcludedUins)
        assertEquals(1, state.pkHistory.size)
        assertEquals("20002", state.pkHistory.first().uin)
        assertEquals(false, state.pkHistory.first().won)
    }

    @Test
    fun webhookReceivesNewAlert() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10039", "Webhook号", enabled = true))
        val server = FakePetServer()
        server.sparkStage = 2
        val sent = mutableListOf<String>()
        val (runner, store) = runner(server, ledger, notifier = { _, text -> sent += text })
        store.saveConfig(
            "10039",
            baseConfig(workEnabled = false).copy(
                sparkEnabled = true,
                hiredPollEnabled = false,
                notifyWebhookEnabled = true,
                notifyWebhookUrl = "https://example.test/hook",
            ),
        )

        val out = runner.runOnce("10039", "test")
        assertTrue(out.detail, out.ok)
        assertEquals(1, sent.size)
        assertTrue(sent.first(), sent.first().contains("火花"))
    }

    @Test
    fun globalTaskGapDelaysNextStart() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10040", "任务间隔号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10040", baseConfig().copy(taskGapSeconds = 10))

        runner.runOnce("10040", "test")
        assertEquals(1, server.startWorkCalls)
        server.storyRemainingSec = 0
        val second = runner.runOnce("10040", "test")
        assertTrue(second.detail, second.detail.contains("任务间隔"))
        assertEquals(1, server.startWorkCalls)
        assertTrue(store.loadState("10040").nextWakeAtMs >= 1_700_000_009_000L)
    }

    @Test
    fun sparkBlacklistSkipsFriendAndKeepsHistory() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10041", "火花黑名单号", enabled = true))
        val server = FakePetServer()
        server.sparkStage = 2
        val (runner, store) = runner(server, ledger)
        store.saveConfig(
            "10041",
            baseConfig(workEnabled = false).copy(
                sparkEnabled = true,
                sparkBlacklist = listOf("30001"),
                hiredPollEnabled = false,
            ),
        )

        val out = runner.runOnce("10041", "test")
        assertTrue(out.detail, out.ok)
        assertTrue(server.pokedUins.isEmpty())
        val state = store.loadState("10041")
        assertEquals(1, state.sparkFriendHistory.size)
        assertEquals("30001", state.sparkFriendHistory.first().uin)
    }

    @Test
    fun friendRosterReadsFullPool() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10042", "好友池号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, _) = runner(server, ledger)

        val roster = runner.friendRosterNow("10042")
        assertEquals(1, roster.size)
        assertEquals("20002", roster.first().uin)
        assertEquals("friend-pet", roster.first().petId)

        // 池读失败/离线时回退缓存
        server.hireFriend = null
        val cached = runner.friendRosterNow("10042")
        assertEquals(1, cached.size)
        val forced = runner.friendRosterNow("10042", forceRefresh = true)
        assertEquals(1, forced.size)
        assertEquals("20002", forced.first().uin)
    }

    @Test
    fun manualPauseStopsAllPackets() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10043", "暂停号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10043", baseConfig())
        val paused = store.loadState("10043").copy(pausedUntilMs = 1_700_000_060_000L, pauseReason = "测试")
        store.saveState("10043", paused)

        val out = runner.runOnce("10043", "test")
        assertTrue(out.detail, out.detail.contains("已暂停"))
        assertEquals(0, server.startWorkCalls)
    }

    @Test
    fun batchSparkPokeUpdatesStateOnce() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10044", "批量火花号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10044", baseConfig(workEnabled = false))

        val count = runner.pokeSparkBatchNow("10044", listOf("30001", "30001", "30002"))
        assertEquals(2, count)
        val state = store.loadState("10044")
        assertEquals(setOf("30001", "30002"), state.sparkPokedToday.toSet())
        assertEquals(2, server.pokedUins.size)
    }

    @Test
    fun manualRecallInQqClearsPendingWithoutRetryLoop() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10045", "外头召回号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10045", baseConfig(workEnabled = true, studyEnabled = false, adventureEnabled = false))

        runner.runOnce("10045", "test")
        val running = store.loadState("10045").pending
        assertNotNull(running)

        server.storyId = ""
        server.storyRemainingSec = 0
        server.rejectSettle135004 = true
        val afterRecall = runner.runOnce("10045", "test")
        assertTrue(afterRecall.detail, afterRecall.ok)
        val state = store.loadState("10045")
        assertTrue(state.pending?.storyId != running!!.storyId)
        assertTrue(state.settledStoryIds.contains(running.storyId))
    }

    @Test
    fun recallNowClearsPendingImmediately() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10046", "立即召回号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10046", baseConfig(workEnabled = true, studyEnabled = false, adventureEnabled = false))

        runner.runOnce("10046", "test")
        assertNotNull(store.loadState("10046").pending)

        val recalled = runner.recallNow("10046")
        assertTrue(recalled)
        assertEquals(1, server.recallCalls)
        val state = store.loadState("10046")
        assertNull(state.pending)
        assertEquals(1, state.count("recall"))
        assertTrue(state.lastAction.contains("已手动召回"))
    }

    @Test
    fun pkNowRunsImmediatePkAndRecordsHistory() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10047", "手动PK号", enabled = true))
        val server = FakePetServer()
        server.hireFriend = "20002" to "friend-pet"
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10047", baseConfig(workEnabled = false).copy(pkEnabled = false))
        store.saveState("10047", store.loadState("10047").copy(day = "2023-11-14", strength = 500, intel = 500, charm = 500))

        val (ok, detail) = runner.pkNow("10047")
        assertTrue(detail, ok)
        assertEquals(1, server.startPkCalls)
        val state = store.loadState("10047")
        assertEquals(1, state.count("pk"))
        assertEquals(1, state.pkHistory.size)
    }

    @Test
    fun nonWorkingStateDoesNotReuseOldWorkPendingOrMislabelAsWork() {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10048", "学习误标号", enabled = true))
        val server = FakePetServer()
        val (runner, store) = runner(server, ledger)
        store.saveConfig("10048", baseConfig(workEnabled = false, studyEnabled = false, adventureEnabled = false))
        // 旧的在跑登记是 work，但服务器 0x975a 返回一个非打工状态（state=0）且带学习 storyId
        store.saveState(
            "10048",
            store.loadState("10048").copy(
                day = "2023-11-14",
                pending = PetPendingStory(
                    storyId = "6400_old_work",
                    kind = "work",
                    name = "切菜",
                    dispatchedAtMs = 1_700_000_000_000L,
                    expectedEndAtMs = 1_700_000_600_000L,
                    durationSec = 600,
                ),
            ),
        )
        server.storyId = "6100_study_now"
        server.storyDurationSec = 600
        server.storyRemainingSec = 500

        val out = runner.runOnce("10048", "test")
        assertTrue(out.detail, out.ok)
        val state = store.loadState("10048")
        assertEquals("study", state.pending?.kind)
        assertEquals("6100_study_now", state.pending?.storyId)
    }
}
