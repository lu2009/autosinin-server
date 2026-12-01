package io.github.luna.autosinin.qqclient

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class NtLoginCryptoTest {

    @Test
    fun publicKeyIsAlwaysUncompressed65Bytes() {
        repeat(200) {
            val handle = NtLoginCrypto.generateKeyPair()
            assertEquals(65, handle.publicUncompressed.size)
            assertEquals(4, handle.publicUncompressed[0].toInt())
        }
    }

    @Test
    fun ecdhAgreesInBothDirections() {
        repeat(50) {
            val a = NtLoginCrypto.generateKeyPair()
            val b = NtLoginCrypto.generateKeyPair()
            val ab = NtLoginCrypto.sharedSecretX(a, b.publicUncompressed)
            val ba = NtLoginCrypto.sharedSecretX(b, a.publicUncompressed)
            assertEquals(32, ab.size)
            assertArrayEquals(ab, ba)
        }
    }

    @Test
    fun aesGcmRoundTripsWithIvAndTag() {
        val key = ByteArray(32) { i -> (i * 7).toByte() }
        val data = "hello 中文字符串".toByteArray(Charsets.UTF_8)
        val envelope = NtLoginCrypto.aesGcmEncrypt(key, data)
        assertEquals(data.size + 12 + 16, envelope.size)
        assertArrayEquals(data, NtLoginCrypto.aesGcmDecrypt(key, envelope))
    }
}
