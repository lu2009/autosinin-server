package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.api.PetRewardAdApi
import io.github.luna.autosinin.server.core.ProtoTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class Phase3AsyncAndQsignTest {

    @Test
    fun protoTransportAsyncDelegatesCleanly() = runBlocking {
        val transport = object : ProtoTransport {
            override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
                return ProtoTransport.RawResponse(0, "ok:$cmd", body)
            }
        }
        val raw = transport.sendPbRawAsync("10001", "test.cmd", byteArrayOf(1, 2), "trace")
        assertEquals(0, raw.code)
        assertEquals("ok:test.cmd", raw.msg)

        val oidb = transport.sendOidbAsync("10001", 0x9172, 1, byteArrayOf(3), "trace")
        assertEquals(0, oidb.code)
        assertTrue(oidb.msg.contains("0x9172_1"))
    }

    @Test
    fun rewardAdApiTracksHighPriorityWaiter() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val sawWaiter = AtomicBoolean(false)

        val transport = object : ProtoTransport {
            override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                return ProtoTransport.RawResponse(-1, "stub")
            }
        }
        val session = PetSessionApi("10001", PetGateway(transport, readRetries = 1, retryDelayMs = 0L))
        val adApi = PetRewardAdApi(session, sleeper = {})

        val bg = Thread {
            adApi.watchStoryCoin("pet1", "s1", simulateDelayMs = 0L, highPriority = false)
        }
        bg.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertFalse(adApi.hasHighPriorityWaiter())

        val hp = Thread {
            adApi.watchDailyGift("pet1", simulateDelayMs = 0L, highPriority = true)
        }
        hp.start()
        // Wait briefly for hp thread to increment highPriorityWaiters before blocking on lock
        val deadline = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < deadline && !adApi.hasHighPriorityWaiter()) {
            Thread.sleep(10)
        }
        sawWaiter.set(adApi.hasHighPriorityWaiter())
        assertTrue(sawWaiter.get())

        release.countDown()
        bg.join(2000)
        hp.join(2000)
        assertFalse(adApi.hasHighPriorityWaiter())
    }
}
