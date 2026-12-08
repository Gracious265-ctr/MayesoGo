package com.mayesogo.app.data.sessions

import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class QrPayloadTest {
    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun parsesTheInvigilatorPayload() {
        val payload = QrPayloadParser.parse(
            """{"v":1,"exam_id":12,"package_version":3,"key_b64":"${
                Base64.getEncoder().encodeToString(key)
            }"}"""
        )

        assertEquals(1, payload.version)
        assertEquals(12L, payload.examId)
        assertEquals(3, payload.packageVersion)
        assertArrayEquals(key, payload.key)
    }

    @Test
    fun rejectsTextThatIsNotJson() {
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse("not a code")
        }
    }

    @Test
    fun rejectsAJsonArray() {
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse("[1,2,3]")
        }
    }

    @Test
    fun rejectsAnotherVersion() {
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse(payload(version = 2))
        }
    }

    @Test
    fun rejectsAMissingExamId() {
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse("""{"v":1,"package_version":3,"key_b64":"AA=="}""")
        }
    }

    @Test
    fun rejectsAKeyThatIsNot32Bytes() {
        val shortKey = Base64.getEncoder().encodeToString(ByteArray(16))
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse(
                """{"v":1,"exam_id":12,"package_version":3,"key_b64":"$shortKey"}"""
            )
        }
    }

    @Test
    fun rejectsBadBase64() {
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse(
                """{"v":1,"exam_id":12,"package_version":3,"key_b64":"***"}"""
            )
        }
    }

    @Test
    fun rejectsAnEmptyKey() {
        assertThrows(QrPayloadException::class.java) {
            QrPayloadParser.parse(
                """{"v":1,"exam_id":12,"package_version":3,"key_b64":""}"""
            )
        }
    }

    private fun payload(version: Int): String =
        """{"v":$version,"exam_id":12,"package_version":3,"key_b64":"${
            Base64.getEncoder().encodeToString(key)
        }"}"""
}
