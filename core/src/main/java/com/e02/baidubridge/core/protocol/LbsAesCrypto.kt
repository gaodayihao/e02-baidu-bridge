package com.e02.baidubridge.core.protocol

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM AES-128-GCM crypto matching Baidu Map Auto 22.2.1 LBSAESUtils.
 * Uses GCMParameterSpec(128, iv) for cross-platform compatibility (Android Conscrypt + PC JDK SunJCE).
 * Uses java.util.Base64.getMimeDecoder() to tolerate server-side 76-char line breaks.
 */
object LbsAesCrypto {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val ALGORITHM = "AES"
    private const val TAG_BIT_LENGTH = 128
    private const val KEY_BYTE_LENGTH = 16

    val FIXED_IV: ByteArray = "7777889654578967".toByteArray(StandardCharsets.UTF_8)

    fun encrypt(plainText: String, workKeyBase64: String): String {
        val keyBytes = Base64.getMimeDecoder().decode(workKeyBase64)
        val secretKey = SecretKeySpec(keyBytes, ALGORITHM)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, FIXED_IV))
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    fun decrypt(cipherBase64: String, workKeyBase64: String): String {
        val keyBytes = Base64.getMimeDecoder().decode(workKeyBase64)
        val cipherBytes = Base64.getMimeDecoder().decode(cipherBase64)
        val secretKey = SecretKeySpec(keyBytes, ALGORITHM)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BIT_LENGTH, FIXED_IV))
        val decrypted = cipher.doFinal(cipherBytes)
        return String(decrypted, StandardCharsets.UTF_8)
    }

    fun generateTestWorkKeyBase64(): String {
        val key = ByteArray(KEY_BYTE_LENGTH)
        SecureRandom().nextBytes(key)
        return Base64.getEncoder().encodeToString(key)
    }
}
