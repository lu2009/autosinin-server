package io.github.luna.autosinin.protocol.pet

import io.github.luna.autosinin.server.core.ProtoTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PetGatewayTest {

    private class ScriptedTransport(
        var response: ByteArray?,
        var code: Int = 0,
    ) : ProtoTransport {
        var calls = 0
        override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
            calls++
            return ProtoTransport.RawResponse(code, "scripted", response)
        }
    }

    private fun envelope(command: Int, retcode: Int, body: ByteArray): ByteArray =
        PetProtoCodec.fieldVarint(1, command.toLong()) +
            PetProtoCodec.fieldVarint(2, 1) +
            PetProtoCodec.fieldVarint(3, retcode.toLong()) +
            PetProtoCodec.fieldBytes(4, body)

    @Test
    fun unwrapsOidbEnvelope() {
        val business = petPb { str(1, "pet-1") }
        val t = ScriptedTransport(envelope(0x99f2, 0, business))
        val gw = PetGateway(t, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        assertArrayEquals(business, gw.read("10001", PetCommands.OWN_PROFILE, ByteArray(0)))
    }

    @Test
    fun businessRetcodeBecomesServerError() {
        val t = ScriptedTransport(envelope(0x975e, PetProto.CODE_PET_ID_MISMATCH, ByteArray(0)))
        val gw = PetGateway(t, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        val e = assertThrows(PetGateway.PetServerError::class.java) {
            gw.read("10001", PetCommands.STORY_START, ByteArray(0))
        }
        assertEquals(PetProto.CODE_PET_ID_MISMATCH, e.code)
    }

    @Test
    fun nonEnvelopeResponseIsReturnedAsBusinessBody() {
        val raw = petPb { num(1, 7) }
        val t = ScriptedTransport(raw)
        val gw = PetGateway(t, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        assertArrayEquals(raw, gw.read("10001", PetCommands.CHECKIN_FOOD, ByteArray(0)))
    }

    @Test
    fun writeIsOneShotEvenWhenResponseIsEmpty() {
        val t = ScriptedTransport(envelope(0x992d, 0, ByteArray(0)))
        val gw = PetGateway(t, readRetries = 3, readRetryDelayMs = 0, sleeper = {}, log = {})
        val out = gw.writeOnce("10001", PetCommands.FEED, petPb { str(4, "pet-1") })
        assertEquals(0, out.size)
        assertEquals("写命令不得重发", 1, t.calls)
    }

    @Test
    fun transportErrorIsNotReady() {
        val t = ScriptedTransport(null, code = -10003)
        val gw = PetGateway(t, readRetries = 1, readRetryDelayMs = 0, sleeper = {}, log = {})
        assertThrows(PetGateway.PetNotReady::class.java) {
            gw.read("10001", PetCommands.OWN_PROFILE, ByteArray(0))
        }
    }
}
