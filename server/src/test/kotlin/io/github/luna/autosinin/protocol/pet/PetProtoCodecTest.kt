package io.github.luna.autosinin.protocol.pet

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PetProtoCodecTest {

    @Test fun varintRoundTrip() {
        for (v in listOf(0L, 1L, 127L, 128L, 300L, 38752L, Long.MAX_VALUE, -1L)) {
            val msg = PetProtoCodec.parseMessage(PetProtoCodec.fieldVarint(3, v))
            assertEquals(v, PetProtoCodec.firstVarint(msg, 3))
        }
    }

    @Test fun negativeVarintIsTenBytes() {
        assertEquals(10, PetProtoCodec.varint(-1L).size)
    }

    @Test fun builderAndStrings() {
        val body = petPb { str(1, "pet-123"); num(100, 2); msg(4) { str(1, "petX"); str(2, "10001") } }
        val m = PetProtoCodec.parseMessage(body)
        assertEquals("pet-123", PetProtoCodec.firstString(m, 1))
        assertEquals(2L, PetProtoCodec.firstVarint(m, 100))
        val sub = PetProtoCodec.sub(m, 4)
        assertEquals("petX", PetProtoCodec.firstString(sub, 1))
        assertEquals("10001", PetProtoCodec.firstString(sub, 2))
    }

    @Test fun groupIsParsedAsLenBytes() {
        // field 5 start-group (tag 0x2b) { field1 varint 7 } end-group (tag 0x2c)
        val bytes = byteArrayOf(0x2b, 0x08, 0x07, 0x2c, 0x10, 0x09)
        val m = PetProtoCodec.parseMessage(bytes)
        assertEquals(7L, PetProtoCodec.firstVarint(PetProtoCodec.sub(m, 5), 1))
        assertEquals(9L, PetProtoCodec.firstVarint(m, 2))
    }

    @Test fun fixed32Float() {
        // field 3 fixed32 = 100.0f (0x42c80000 little endian)
        val bytes = byteArrayOf(0x1d, 0x00, 0x00, 0xc8.toByte(), 0x42)
        assertEquals(100.0, PetProtoCodec.firstFloat(PetProtoCodec.parseMessage(bytes), 3), 1e-6)
    }

    @Test fun repeatedAndHex() {
        val body = petPb { msg(1) { str(1, "a") }; msg(1) { str(1, "b") } }
        assertEquals(listOf("a", "b"), PetProtoCodec.repeated(PetProtoCodec.parseMessage(body), 1).map { PetProtoCodec.firstString(it, 1) })
        assertArrayEquals(body, PetProtoCodec.hex(PetProtoCodec.toHex(body)))
    }

    @Test fun stringsWalksNestedText() {
        val body = petPb { msg(4) { msg(1) { str(1, "宠物认真工作了一整天"); str(2, "工分 +3") } } }
        val texts = PetProtoCodec.strings(body).map { it.second }
        assertTrue(texts.contains("宠物认真工作了一整天"))
        assertTrue(texts.contains("工分 +3"))
    }
}