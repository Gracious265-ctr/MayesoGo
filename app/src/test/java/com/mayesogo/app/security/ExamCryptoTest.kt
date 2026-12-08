package com.mayesogo.app.security

import com.google.gson.JsonParser
import com.mayesogo.app.data.exams.ExamPackageFormatException
import com.mayesogo.app.data.exams.PackageQuestionType
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.Base64
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExamCryptoTest {
    @Test
    fun djangoTestVectorDecryptsToTheSamePlaintext() {
        // Printed by `python manage.py crypto_test_vector`. Keeping the exact
        // values here proves the Django and Kotlin formats agree.
        val key = decode(KEY_B64)
        val encrypted = decode(PACKAGE_B64)

        val plaintext = ExamCrypto().decryptPackage(encrypted, key)

        assertArrayEquals(decode(PLAINTEXT_B64), plaintext)
        assertArrayEquals("The key must be zeroed after use.", ZERO_KEY, key)
    }

    @Test
    fun fullPackageIsDecryptedAndParsed() {
        val key = key()
        val encrypted = encrypt(packageJson(), key)

        val packageData = ExamCrypto().readPackage(encrypted, key, expectedExamId = 42)

        assertEquals(1, packageData.formatVersion)
        assertEquals(42L, packageData.examId)
        assertEquals("Demo Exam", packageData.title)
        assertEquals(3, packageData.packageVersion)
        assertEquals(60, packageData.durationMinutes)
        assertEquals(10, packageData.graceMinutes)
        assertTrue(packageData.randomize)
        assertEquals("Answer all questions.", packageData.instructions)
        assertEquals(
            OffsetDateTime.parse("2026-12-09T11:12:09.222475+00:00")
                .toInstant().toEpochMilli(),
            packageData.startAt,
        )
        assertEquals(
            OffsetDateTime.parse("2026-12-09T13:12:09.222475+00:00")
                .toInstant().toEpochMilli(),
            packageData.endAt,
        )
        assertEquals("GEOFENCE_QR", packageData.location.mode)
        assertEquals(-15.3923, packageData.location.centre!!.lat, 0.0)
        assertEquals(35.3188, packageData.location.centre.lng, 0.0)
        assertEquals(150, packageData.location.radiusM)
        assertEquals("MAYESO-WIFI", packageData.location.wifiName)

        assertEquals(2, packageData.questions.size)
        val choice = packageData.questions[0]
        assertEquals(7L, choice.id)
        assertEquals(1, choice.position)
        assertEquals(PackageQuestionType.MCQ, choice.type)
        assertEquals("2 + 2 = ?", choice.text)
        assertEquals(BigDecimal("1.50"), choice.marks)
        assertEquals(listOf(71L, 72L), choice.options.map { it.id })
        assertEquals(listOf("4", "5"), choice.options.map { it.text })

        val essay = packageData.questions[1]
        assertEquals(PackageQuestionType.ESSAY, essay.type)
        assertTrue(essay.options.isEmpty())
        assertArrayEquals("The key must be zeroed after use.", ZERO_KEY, key)
    }

    @Test
    fun wrongKeyIsRejectedClearly() {
        val encrypted = encrypt(packageJson(), key())
        val wrongKey = ByteArray(32) { 0x11 }

        val error = assertDecryptionFails(encrypted, wrongKey)

        assertTrue(error.message!!.contains("wrong or the package was tampered"))
        assertArrayEquals(ZERO_KEY, wrongKey)
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val key = key()
        val encrypted = encrypt(packageJson(), key)
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()

        val error = assertDecryptionFails(encrypted, key)

        assertTrue(error.message!!.contains("tampered"))
        assertArrayEquals(ZERO_KEY, key)
    }

    @Test
    fun tamperedNonceIsRejected() {
        val key = key()
        val encrypted = encrypt(packageJson(), key)
        encrypted[0] = (encrypted[0].toInt() xor 1).toByte()

        assertDecryptionFails(encrypted, key)

        assertArrayEquals(ZERO_KEY, key)
    }

    @Test
    fun truncatedPackageIsRejected() {
        val key = key()

        val error = assertDecryptionFails(ByteArray(20), key)

        assertTrue(error.message!!.contains("too short"))
        assertArrayEquals(ZERO_KEY, key)
    }

    @Test
    fun aKeyThatIsNot256BitsIsRejected() {
        val key = ByteArray(16) { 1 }

        val error = assertDecryptionFails(ByteArray(64), key)

        assertTrue(error.message!!.contains("256-bit"))
        assertArrayEquals(ByteArray(16), key)
    }

    @Test
    fun contentsThatAreNotGzipAreRejected() {
        val key = key()
        val encrypted = encrypt(packageJson(), key, gzip = false)

        val error = assertFormatFails(encrypted, key)

        assertTrue(error.message!!.contains("compressed"))
        assertArrayEquals(ZERO_KEY, key)
    }

    @Test
    fun invalidJsonIsRejected() {
        val key = key()
        val encrypted = encrypt("this is not json", key)

        val error = assertFormatFails(encrypted, key)

        assertTrue(error.message!!.contains("valid JSON"))
        assertArrayEquals(ZERO_KEY, key)
    }

    @Test
    fun answerDataInThePackageIsRejected() {
        val key = key()
        val json = packageJson().replace(
            "\"text\":\"4\"",
            "\"text\":\"4\",\"is_correct\":true",
        )
        val encrypted = encrypt(json, key)

        val error = assertFormatFails(encrypted, key)

        assertTrue(error.message!!.contains("answer data"))
        assertArrayEquals(ZERO_KEY, key)
    }

    @Test
    fun aPackageForAnotherExamIsRejected() {
        val key = key()
        val encrypted = encrypt(packageJson(), key)

        val error = assertFormatFails(encrypted, key, expectedExamId = 99)

        assertTrue(error.message!!.contains("different exam"))
    }

    @Test
    fun anUnsupportedFormatVersionIsRejected() {
        val key = key()
        val encrypted = encrypt(
            packageJson().replace("\"format_version\":1", "\"format_version\":2"),
            key,
        )

        val error = assertFormatFails(encrypted, key)

        assertTrue(error.message!!.contains("not supported"))
    }

    @Test
    fun anUnknownQuestionTypeIsRejected() {
        val key = key()
        val encrypted = encrypt(
            packageJson().replace("\"qtype\":\"MCQ\"", "\"qtype\":\"MATCH\""),
            key,
        )

        val error = assertFormatFails(encrypted, key)

        assertTrue(error.message!!.contains("question type"))
    }

    @Test
    fun aPackageWithoutALocationIsRejected() {
        val key = key()
        val encrypted = encrypt(
            packageJson().replace("\"centre\":{\"lat\":-15.3923,\"lng\":35.3188}", "\"centre\":null"),
            key,
        )

        val error = assertFormatFails(encrypted, key)

        assertTrue(error.message!!.contains("no exam location"))
    }

    private fun assertDecryptionFails(
        encrypted: ByteArray,
        key: ByteArray,
    ): ExamPackageDecryptionException {
        try {
            ExamCrypto().readPackage(encrypted, key)
            fail("Expected the package to be rejected.")
            throw AssertionError("unreachable")
        } catch (error: ExamPackageDecryptionException) {
            return error
        }
    }

    private fun assertFormatFails(
        encrypted: ByteArray,
        key: ByteArray,
        expectedExamId: Long? = null,
    ): ExamPackageFormatException {
        try {
            ExamCrypto().readPackage(encrypted, key, expectedExamId)
            fail("Expected the package to be rejected.")
            throw AssertionError("unreachable")
        } catch (error: ExamPackageFormatException) {
            return error
        }
    }

    private fun key(): ByteArray = ByteArray(32) { it.toByte() }

    private fun encrypt(
        json: String,
        key: ByteArray,
        gzip: Boolean = true,
    ): ByteArray {
        val payload = if (gzip) gzip(json.toByteArray()) else json.toByteArray()
        val nonce = ByteArray(12) { (it + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, nonce),
        )
        return nonce + cipher.doFinal(payload)
    }

    private fun gzip(data: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(data) }
        return output.toByteArray()
    }

    private fun decode(value: String): ByteArray = Base64.getDecoder().decode(value)

    private fun packageJson(): String = JsonParser.parseString(
        """
        {
          "format_version": 1,
          "exam_id": 42,
          "title": "Demo Exam",
          "package_version": 3,
          "duration_minutes": 60,
          "grace_minutes": 10,
          "randomize": true,
          "instructions": "Answer all questions.",
          "start_at": "2026-12-09T11:12:09.222475+00:00",
          "end_at": "2026-12-09T13:12:09.222475+00:00",
          "location": {
            "mode": "GEOFENCE_QR",
            "centre": {"lat": -15.3923, "lng": 35.3188},
            "radius_m": 150,
            "wifi_name": "MAYESO-WIFI"
          },
          "questions": [
            {
              "id": 7,
              "position": 1,
              "qtype": "MCQ",
              "text": "2 + 2 = ?",
              "marks": "1.50",
              "options": [
                {"id": 71, "position": 1, "text": "4"},
                {"id": 72, "position": 2, "text": "5"}
              ]
            },
            {
              "id": 8,
              "position": 2,
              "qtype": "ESSAY",
              "text": "Explain your reasoning.",
              "marks": "5.00",
              "options": []
            }
          ]
        }
    """.trimIndent()
    ).toString()

    private companion object {
        const val KEY_B64 =
            "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val PLAINTEXT_B64 =
            "eyJleGFtX2lkIjoxLCJtZXNzYWdlIjoibWF5ZXNvZ28gY3J5cHRvIHRlc3QgdmVjdG9yIn0="
        const val PACKAGE_B64 =
            "Dw4NDAsKCQgHBgUE3xLUJDq68MeP/YtuFLjkZBoVfgeqe8tGOyjXmkFl10Uk6bE5W" +
                "z0UrlTQX5mzek1mY2+HcxUNm/4wmv/46zq+vYM/Lf3s"

        val ZERO_KEY = ByteArray(32)
    }
}
