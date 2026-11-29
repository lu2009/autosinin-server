package io.github.luna.autosinin.qqclient

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object NtLoginCrypto {
    private const val CURVE = "secp256r1"
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    class KeyPairHandle(
        val privateKey: PrivateKey,
        val publicUncompressed: ByteArray,
        val params: ECParameterSpec,
    )

    fun generateKeyPair(): KeyPairHandle {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE))
        val pair = generator.generateKeyPair()
        val public = pair.public as ECPublicKey
        return KeyPairHandle(pair.private, encodePoint(public.w), public.params)
    }

    private fun encodePoint(point: ECPoint): ByteArray {
        val out = ByteArray(1 + 32 + 32)
        out[0] = 0x04
        copyFixed(point.affineX, out, 1)
        copyFixed(point.affineY, out, 33)
        return out
    }

    private fun copyFixed(value: BigInteger, dest: ByteArray, offset: Int) {
        val raw = value.toByteArray()
        val start = if (raw.size > 32) raw.size - 32 else 0
        val len = minOf(32, raw.size)
        raw.copyInto(dest, offset + (32 - len), start, start + len)
    }

    private fun decodePoint(raw: ByteArray): ECPoint {
        require(raw.size == 65 && raw[0] == 0x04.toByte()) { "unsupported peer public key" }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        return ECPoint(x, y)
    }

    fun sharedSecretX(handle: KeyPairHandle, peerPublicUncompressed: ByteArray): ByteArray {
        val keyFactory = KeyFactory.getInstance("EC")
        val peer = keyFactory.generatePublic(ECPublicKeySpec(decodePoint(peerPublicUncompressed), handle.params))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(handle.privateKey)
        agreement.doPhase(peer, true)
        return agreement.generateSecret()
    }

    fun aesGcmEncrypt(key: ByteArray, data: ByteArray, iv: ByteArray? = null): ByteArray {
        val nonce = iv ?: ByteArray(IV_SIZE).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return nonce + cipher.doFinal(data)
    }

    fun aesGcmDecrypt(key: ByteArray, envelope: ByteArray): ByteArray {
        require(envelope.size > IV_SIZE + TAG_BITS / 8) { "gcm envelope too short" }
        val nonce = envelope.copyOfRange(0, IV_SIZE)
        val body = envelope.copyOfRange(IV_SIZE, envelope.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(body)
    }

    fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)
}
