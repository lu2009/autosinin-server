package io.github.luna.autosinin.qqclient

import io.github.luna.autosinin.protocol.PbEdit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NtLoginPbReaderTest {

    private fun bytesOf(vararg parts: ByteArray): ByteArray =
        parts.fold(ByteArray(0)) { acc, p -> acc + p }

    @Test
    fun missingFieldDoesNotPoisonLaterLookups() {
        // 服务端没轮换 a1：field 3 缺失，4/5/6 仍必须读到，否则会误报 incomplete tickets
        val body = bytesOf(
            PbEdit.bytes(4, "a2".toByteArray()),
            PbEdit.bytes(5, "d2".toByteArray()),
            PbEdit.bytes(6, "d2key".toByteArray()),
        )
        val reader = NtLoginClient.PbReader(body)

        assertNull(reader.bytes(3))
        assertArrayEquals("a2".toByteArray(), reader.bytes(4))
        assertArrayEquals("d2".toByteArray(), reader.bytes(5))
        assertArrayEquals("d2key".toByteArray(), reader.bytes(6))
    }

    @Test
    fun readsFieldsInDescendingOrder() {
        val body = bytesOf(
            PbEdit.bytes(6, byteArrayOf(6)),
            PbEdit.bytes(5, byteArrayOf(5)),
            PbEdit.bytes(4, byteArrayOf(4)),
            PbEdit.bytes(3, byteArrayOf(3)),
        )
        val reader = NtLoginClient.PbReader(body)

        assertArrayEquals(byteArrayOf(3), reader.bytes(3))
        assertArrayEquals(byteArrayOf(4), reader.bytes(4))
        assertArrayEquals(byteArrayOf(5), reader.bytes(5))
        assertArrayEquals(byteArrayOf(6), reader.bytes(6))
    }

    @Test
    fun varintLookupSurvivesEarlierMissingBytes() {
        val errorInfo = bytesOf(PbEdit.varintField(2, 7L), PbEdit.bytes(3, "boom".toByteArray()))
        val reader = NtLoginClient.PbReader(errorInfo)

        assertNull(reader.varint(1))
        assertEquals(7L, reader.varint(2) ?: -1L)
        assertArrayEquals("boom".toByteArray(), reader.bytes(3))
    }

    @Test
    fun skipsEveryWireTypeBeforeTheTarget() {
        val body = bytesOf(
            PbEdit.varintField(1, 300L),
            byteArrayOf(0x11, 1, 2, 3, 4, 5, 6, 7, 8),
            PbEdit.bytes(3, "skip".toByteArray()),
            byteArrayOf(0x25, 1, 2, 3, 4),
            PbEdit.bytes(5, "target".toByteArray()),
        )
        val reader = NtLoginClient.PbReader(body)

        assertArrayEquals("target".toByteArray(), reader.bytes(5))
        assertEquals(300L, reader.varint(1) ?: -1L)
    }

    @Test
    fun truncatedBufferReturnsNullInsteadOfThrowing() {
        val body = bytesOf(PbEdit.bytes(3, ByteArray(8)))
        val reader = NtLoginClient.PbReader(body.copyOf(body.size - 3))

        assertNull(reader.bytes(3))
        assertNull(reader.varint(1))
    }
}
