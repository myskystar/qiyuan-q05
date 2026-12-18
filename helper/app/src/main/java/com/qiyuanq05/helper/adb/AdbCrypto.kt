package com.qiyuanq05.helper.adb

import android.content.Context
import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Persistent RSA-2048 key manager for standard AOSP ADB authentication.
 * Implements AOSP's 524-byte RSAPublicKey struct and raw SHA-1 DigestInfo signing.
 */
class AdbCrypto(private val keyPair: KeyPair) {

    fun signToken(token: ByteArray): ByteArray {
        // AOSP adbd treats the 20-byte AUTH token as an already-computed SHA-1 hash
        // and verifies it via RSA_verify(NID_sha1, token, 20, sig, ...).
        val signature = Signature.getInstance("NONEwithRSA")
        signature.initSign(keyPair.private)
        signature.update(SHA1_DIGEST_INFO_PREFIX)
        signature.update(token)
        return signature.sign()
    }

    fun getAdbPublicKeyPayload(identity: String = "qiyuan-helper@android"): ByteArray {
        val rsaPub = keyPair.public as RSAPublicKey
        val androidPubKeyBytes = encodeAospRsaPublicKey(rsaPub)
        val b64 = Base64.encodeToString(androidPubKeyBytes, Base64.NO_WRAP)
        return "$b64 $identity\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun encodeAospRsaPublicKey(publicKey: RSAPublicKey): ByteArray {
        val modulus = publicKey.modulus
        val r32 = BigInteger.ZERO.setBit(32)
        val n0inv = r32.subtract(modulus.modInverse(r32)).toInt()

        val r = BigInteger.ZERO.setBit(KEY_LENGTH_BITS)
        val rr = r.multiply(r).mod(modulus)

        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(KEY_LENGTH_WORDS)
        buf.putInt(n0inv)

        var remN = modulus
        for (i in 0 until KEY_LENGTH_WORDS) {
            val qr = remN.divideAndRemainder(r32)
            remN = qr[0]
            buf.putInt(qr[1].toInt())
        }

        var remRR = rr
        for (i in 0 until KEY_LENGTH_WORDS) {
            val qr = remRR.divideAndRemainder(r32)
            remRR = qr[0]
            buf.putInt(qr[1].toInt())
        }

        buf.putInt(publicKey.publicExponent.toInt())
        return buf.array()
    }

    companion object {
        private const val KEY_LENGTH_BITS = 2048
        private const val KEY_LENGTH_WORDS = KEY_LENGTH_BITS / 32 // 64
        private val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )

        fun loadOrCreate(context: Context): AdbCrypto {
            val privFile = File(context.filesDir, "adbkey.priv")
            val pubFile = File(context.filesDir, "adbkey.pub")
            if (privFile.exists() && pubFile.exists()) {
                runCatching {
                    val kf = KeyFactory.getInstance("RSA")
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                    val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                    return AdbCrypto(KeyPair(pub, priv))
                }
            }
            val gen = KeyPairGenerator.getInstance("RSA")
            gen.initialize(KEY_LENGTH_BITS)
            val pair = gen.generateKeyPair()
            privFile.writeBytes(pair.private.encoded)
            pubFile.writeBytes(pair.public.encoded)
            return AdbCrypto(pair)
        }
    }
}
