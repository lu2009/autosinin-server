package io.github.luna.autosinin.protocol

import io.github.luna.autosinin.server.core.StubProtoTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DramaSsoTest {

    private val sso = DramaSso(StubProtoTransport())

    private fun byteAt(body: ByteArray, index: Int): Int = body[index].toInt() and 0xff

    @Test
    fun adBodyRewritesTokenForShorterUin() {
        val tenDigits = sso.adBody("1794726218978_3885997084")
        val nineDigits = sso.adBody("1794726218978_123456789")
        val eightDigits = sso.adBody("1794726218978_12345678")

        // 长度前缀跟着 token 一起缩，不能只换内容
        assertEquals(tenDigits.size - 1, nineDigits.size)
        assertEquals(tenDigits.size - 2, eightDigits.size)
        assertEquals(23, byteAt(nineDigits, 1))
        assertEquals(22, byteAt(eightDigits, 1))

        val text = nineDigits.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("1794726218978_123456789"))
        assertFalse("不能把模板里别人的 token 发出去", text.contains("3885997084"))
    }

    @Test
    fun adBodyKeepsTemplateWhenTokenIsAlreadyTenDigits() {
        val body = sso.adBody("1794726218978_3885997084")
        assertEquals(24, byteAt(body, 1))
        assertTrue(body.toString(Charsets.ISO_8859_1).contains("1794726218978_3885997084"))
    }
}
