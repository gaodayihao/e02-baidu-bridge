package com.e02.baidubridge.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.AEADBadTagException

class LbsAesCryptoTest {

    @Test
    fun encryptDecryptRoundTripWithJsonAndChinese() {
        val workKey = LbsAesCrypto.generateTestWorkKeyBase64()
        val plain = """{"requestId":1001,"function":"route_plan","data":"杭州西湖景区"}"""
        val cipher = LbsAesCrypto.encrypt(plain, workKey)
        val decrypted = LbsAesCrypto.decrypt(cipher, workKey)
        assertEquals(plain, decrypted)
    }

    @Test
    fun decryptToleratesMimeLineBreaksInKeyAndCipher() {
        val workKey = LbsAesCrypto.generateTestWorkKeyBase64()
        val wrappedKey = workKey.chunked(8).joinToString("\n") + "\n"
        val plain = """{"function":"request_keyword_search","data":"${"加油站测试".repeat(30)}"}"""
        val cipher = LbsAesCrypto.encrypt(plain, workKey)
        val wrappedCipher = cipher.chunked(76).joinToString("\n") + "\n"

        val decrypted = LbsAesCrypto.decrypt(wrappedCipher, wrappedKey)
        assertEquals(plain, decrypted)
    }

    @Test
    fun decryptRejectsTamperedCiphertext() {
        val workKey = LbsAesCrypto.generateTestWorkKeyBase64()
        val cipher = LbsAesCrypto.encrypt("hello-e02-baidu-bridge", workKey)
        val bytes = Base64.getDecoder().decode(cipher)
        bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
        val tampered = Base64.getEncoder().encodeToString(bytes)

        try {
            LbsAesCrypto.decrypt(tampered, workKey)
            fail("Expected AEADBadTagException or GeneralSecurityException for tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // expected
        } catch (_: GeneralSecurityException) {
            // expected
        }
    }
}
