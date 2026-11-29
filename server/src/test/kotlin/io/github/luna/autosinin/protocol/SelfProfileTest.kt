package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.ProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfProfileTest {

    @Test
    fun readsNicknameFromUidQuery() {
        val sent = mutableListOf<ByteArray>()
        val transport = transportReturning(okBody("u_test_uid", "momo", 3937903488L), sent)

        val profile = SelfProfile(transport).fetch("3937903488", "u_test_uid")

        assertEquals("momo", profile?.nickname)
        assertEquals("3937903488", profile?.uin)
        assertEquals(1, sent.size)
        assertTrue(sent.single().toString(Charsets.ISO_8859_1).contains("u_test_uid"))
    }

    @Test
    fun fallsBackToUinQueryWhenUidIsRejected() {
        val sent = mutableListOf<ByteArray>()
        val transport = object : ProtoTransport {
            override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
                sent += body
                val response = if (sent.size == 1) errorBody(316) else okBody("", "666", 2475318409L)
                return ProtoTransport.RawResponse(code = 0, msg = "", bytes = response)
            }
        }

        val profile = SelfProfile(transport).fetch("2475318409", "u_broken")

        assertEquals("666", profile?.nickname)
        assertEquals(2, sent.size)
        assertTrue(hasUinFlag(sent.last()))
    }

    @Test
    fun returnsNullWhenPropertyMissing() {
        val transport = transportReturning(okBody("u_x", "", 1L), mutableListOf())
        assertNull(SelfProfile(transport).fetch("1", "u_x"))
    }

    /** 按 uin 查询会在请求体尾部补 12:1（0x60 0x01），该标记不应出现在 uid 查询中。 */
    private fun hasUinFlag(body: ByteArray): Boolean =
        body.toList().windowed(2).any { it[0] == 0x60.toByte() && it[1] == 1.toByte() }

    private fun transportReturning(
        response: ByteArray,
        sent: MutableList<ByteArray>,
    ) = object : ProtoTransport {
        override fun sendPbRaw(uin: String, cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse {
            assertTrue(cmd.startsWith("OidbSvcTrpcTcp.0xfe1_2"))
            sent += body
            return ProtoTransport.RawResponse(code = 0, msg = "", bytes = response)
        }
    }

    private fun okBody(uid: String, nickname: String, uin: Long): ByteArray {
        val property = PbEdit.varintField(1, 20002L) + PbEdit.bytes(2, nickname.toByteArray(Charsets.UTF_8))
        val properties = PbEdit.bytes(2, property)
        val entry = PbEdit.bytes(1, uid.toByteArray(Charsets.UTF_8)) + PbEdit.bytes(2, properties)
        val body = PbEdit.bytes(1, entry) + PbEdit.varintField(3, uin)
        return PbEdit.varintField(3, 0L) + PbEdit.bytes(4, body)
    }

    private fun errorBody(code: Long): ByteArray =
        PbEdit.varintField(3, code) + PbEdit.bytes(5, "[oidb] one of uid/openid is invalid".toByteArray())
}
