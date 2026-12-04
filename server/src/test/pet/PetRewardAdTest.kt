package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.PbEdit
import io.github.luna.autosinin.protocol.pet.OutingKind
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.api.PetRewardAdApi
import io.github.luna.autosinin.protocol.pet.api.PetVipApi
import io.github.luna.autosinin.protocol.pet.PetProtoCodec
import io.github.luna.autosinin.server.core.ProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PetRewardAdTest {

    private fun buildAdvGetSuccessRsp(
        cookie: String = "ck_demo",
        time: Long = 1700000000L,
        nonce: Long = 42L,
        sig: String = "sig_abc",
    ): ByteArray {
        val firstMsg = ByteArrayOutputStream().apply {
            write(PbEdit.bytes(3, cookie.toByteArray(Charsets.UTF_8)))
        }.toByteArray()
        val rspInfo = ByteArrayOutputStream().apply {
            write(PbEdit.varintField(1, time))
            write(PbEdit.varintField(2, nonce))
            write(PbEdit.bytes(3, sig.toByteArray(Charsets.UTF_8)))
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            write(PbEdit.varintField(1, 0L))
            write(PbEdit.bytes(3, firstMsg))
            write(PbEdit.bytes(5, rspInfo))
        }.toByteArray()
    }

    private fun buildAdvReportRsp(retCode: Long, errMsg: String = "", busi: String = ""): ByteArray =
        ByteArrayOutputStream().apply {
            write(PbEdit.varintField(1, retCode))
            if (errMsg.isNotEmpty()) write(PbEdit.bytes(2, errMsg.toByteArray(Charsets.UTF_8)))
            if (busi.isNotEmpty()) write(PbEdit.bytes(3, busi.toByteArray(Charsets.UTF_8)))
        }.toByteArray()

    @Test
    fun rewardItemPayloadsMatchReferenceFormat() {
        assertEquals(
            """{"scene":"gift_bundle","gift_bundle":{"gift_id":"10002","pet_id":"pet_123"}}""",
            PetRewardAdApi.dailyGiftItem("pet_123"),
        )
        assertEquals(
            """{"petId":"pet_123","storyId":"6400_abc"}""",
            PetRewardAdApi.storyCoinItem("pet_123", "6400_abc"),
        )
    }

    @Test
    fun watchDailyGiftAndStoryCoinHandleSuccessRefusedAndTransportError() {
        val cmds = mutableListOf<String>()
        var reportRetCode = 0L
        var getShouldFail = false
        val transport = object : ProtoTransport {
            override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
                cmds += cmd
                return when (cmd) {
                    PetRewardAdApi.CMD_ADV_GET -> if (getShouldFail) {
                        ProtoTransport.RawResponse(-1, "network error")
                    } else {
                        ProtoTransport.RawResponse(0, "ok", bytes = buildAdvGetSuccessRsp())
                    }
                    PetRewardAdApi.CMD_ADV_REPORT -> ProtoTransport.RawResponse(
                        0,
                        "ok",
                        bytes = buildAdvReportRsp(reportRetCode, if (reportRetCode == 0L) "" else "already claimed", """{"gold":50}"""),
                    )
                    else -> ProtoTransport.RawResponse(-1, "unexpected cmd $cmd")
                }
            }
        }
        val gw = PetGateway(transport, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        val session = PetSessionApi("10001", gw)
        val api = PetRewardAdApi(session, sleeper = {}, clock = { 1_700_000_000_000L })

        // 1) 成功领取每日广告福利
        val okRes = api.watchDailyGift("pet_1", simulateDelayMs = 0L)
        assertTrue(okRes.ok)
        assertEquals(0, okRes.code)
        assertTrue(okRes.remote.contains("\"remoteCode\":0"))
        assertEquals("""{"gold":50}""", okRes.busiBuffer)
        assertEquals(listOf(PetRewardAdApi.CMD_ADV_GET, PetRewardAdApi.CMD_ADV_REPORT), cmds)

        // 2) 服务器明确拒绝（如 1000360 已领过）：remote 非空，供历史补领器标记已处理
        reportRetCode = 1000360L
        val refRes = api.watchStoryCoin("pet_1", "6400_1", simulateDelayMs = 0L)
        assertFalse(refRes.ok)
        assertEquals(1000360, refRes.code)
        assertTrue(refRes.remote.contains("\"remoteCode\":1000360"))

        // 3) AdvGet 加载失败：remote 为空，供历史补领器下次重试
        getShouldFail = true
        val failRes = api.watchStoryCoin("pet_1", "6400_2", simulateDelayMs = 0L)
        assertFalse(failRes.ok)
        assertEquals("", failRes.remote)
    }

    @Test
    fun watchAppliesReferenceSimulateAndRetryDelays() {
        val sleeps = mutableListOf<Long>()
        var getCalls = 0
        val transport = object : ProtoTransport {
            override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse =
                when (cmd) {
                    PetRewardAdApi.CMD_ADV_GET -> {
                        getCalls++
                        if (getCalls == 1) ProtoTransport.RawResponse(-1, "temporary error")
                        else ProtoTransport.RawResponse(0, "ok", bytes = buildAdvGetSuccessRsp())
                    }
                    PetRewardAdApi.CMD_ADV_REPORT -> ProtoTransport.RawResponse(0, "ok", bytes = buildAdvReportRsp(0L))
                    else -> ProtoTransport.RawResponse(-1, "unexpected cmd $cmd")
                }
        }
        val gw = PetGateway(transport, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        val session = PetSessionApi("10001", gw)
        val api = PetRewardAdApi(session, sleeper = { sleeps += it }, clock = { 1_700_000_000_000L })

        val res = api.watchStoryCoin("pet_1", "6400_1")
        assertTrue(res.ok)
        assertEquals(2, sleeps.size)
        assertEquals(PetRewardAdApi.RETRY_DELAY_MS, sleeps[0])
        assertTrue(
            "expected simulate delay in [900, 2100), got ${sleeps[1]}",
            sleeps[1] in PetRewardAdApi.DEFAULT_SIMULATE_DELAY_MS until (PetRewardAdApi.DEFAULT_SIMULATE_DELAY_MS + PetRewardAdApi.DEFAULT_SIMULATE_JITTER_MS),
        )
    }

    @Test
    fun configSanitizeAndStateCompactionEnforceAdSweepBounds() {
        val cfgHigh = PetPolicyConfig(adSweepMax = 9999).sanitized()
        assertEquals(2000, cfgHigh.adSweepMax)
        val cfgLow = PetPolicyConfig(adSweepMax = -5).sanitized()
        assertEquals(0, cfgLow.adSweepMax)

        val bloated = PetAccountState(
            adSweepDoneIds = (1..1700).map { "6400_$it" },
            adSweepPendingIds = (1..2300).map { "6400_p_$it" },
        )
        val compacted = bloated.compacted()
        assertEquals(PetAccountState.MAX_AD_SWEEP_DONE, compacted.adSweepDoneIds.size)
        assertEquals(PetAccountState.MAX_AD_SWEEP_PENDING, compacted.adSweepPendingIds.size)
    }

    @Test
    fun adSweepEligibilitySkipsStudyAndPkRecords() {
        assertTrue(PetAdHistorySweeper.isAdEligible(OutingKind.WORK))
        assertTrue(PetAdHistorySweeper.isAdEligible(OutingKind.ADVENTURE))
        assertFalse(PetAdHistorySweeper.isAdEligible(OutingKind.STUDY))
        assertFalse(PetAdHistorySweeper.isAdEligible(OutingKind.PK))
        assertFalse(PetAdHistorySweeper.isAdEligible(OutingKind.UNKNOWN))

        assertTrue(PetAdHistorySweeper.matchesMode(OutingKind.WORK, workOnly = true))
        assertFalse(PetAdHistorySweeper.matchesMode(OutingKind.ADVENTURE, workOnly = true))
        assertTrue(PetAdHistorySweeper.matchesMode(OutingKind.ADVENTURE, workOnly = false))
        assertFalse(PetAdHistorySweeper.matchesMode(OutingKind.STUDY, workOnly = false))
        assertFalse(PetAdHistorySweeper.matchesMode(OutingKind.PK, workOnly = false))
    }

    @Test
    fun vipClaimEncodesWebSsoField3AndParsesResponseField4() {
        var sentBody: ByteArray = ByteArray(0)
        val webSsoRsp = ByteArrayOutputStream().apply {
            write(PbEdit.varintField(1, 0L))
            write(PbEdit.varintField(3, 0L))
            write(PbEdit.bytes(4, """{"Code":0,"Msg":"ok"}""".toByteArray(Charsets.UTF_8)))
        }.toByteArray()
        val transport = object : ProtoTransport {
            override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
                assertEquals(PetVipApi.CMD_CLAIM, cmd)
                sentBody = body
                return ProtoTransport.RawResponse(0, "ok", bytes = webSsoRsp)
            }
        }
        val gw = PetGateway(transport, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        val api = PetVipApi(PetSessionApi("10001", gw))

        val json = api.claim("sub_act_42")
        val reqMsg = PetProtoCodec.parseMessage(sentBody)
        assertEquals("", PetProtoCodec.firstString(reqMsg, 1))
        val dataJson = PetProtoCodec.firstString(reqMsg, 3)
        assertTrue(dataJson.contains("\"SubActId\":\"sub_act_42\""))
        assertEquals("""{"Code":0,"Msg":"ok"}""", json)
    }
}
