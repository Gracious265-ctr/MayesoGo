package com.mayesogo.app.security

import com.mayesogo.app.data.exams.ExamPackage
import com.mayesogo.app.data.exams.ExamPackageException
import com.mayesogo.app.data.exams.ExamPackageFormatException
import com.mayesogo.app.data.exams.ExamPackageParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.zip.GZIPInputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject

/** The key was wrong or the package bytes were altered in transit or at rest. */
class ExamPackageDecryptionException(
    message: String,
    cause: Throwable? = null,
) : ExamPackageException(message, cause)

/**
 * Reads exam packages produced by the Django backend.
 *
 * Layout: a 12-byte nonce, then AES-256-GCM ciphertext with its 16-byte tag.
 * The decrypted bytes are gzip-compressed JSON. The key comes from the
 * invigilator's QR code, is used once and is zeroed before this method returns.
 * Nothing here logs the key or the plaintext.
 */
class ExamCrypto @Inject constructor() {
    /**
     * Read and verify one package file.
     *
     * @param key the 32-byte per-exam key; it is zeroed before returning or
     *   throwing, so the caller must not reuse the array.
     * @param expectedExamId reject a package that belongs to another exam.
     */
    fun readPackage(
        file: File,
        key: ByteArray,
        expectedExamId: Long? = null,
    ): ExamPackage {
        val encrypted = try {
            file.readBytes()
        } catch (error: IOException) {
            key.fill(0)
            throw ExamPackageFormatException(
                "The exam package file could not be read.",
                error,
            )
        }
        return readPackage(encrypted, key, expectedExamId)
    }

    /**
     * Decrypt, decompress, parse and validate one package.
     *
     * @param key the 32-byte per-exam key; it is zeroed before returning or
     *   throwing.
     */
    fun readPackage(
        encrypted: ByteArray,
        key: ByteArray,
        expectedExamId: Long? = null,
    ): ExamPackage {
        val compressed = decryptPackage(encrypted, key)
        try {
            val json = gunzip(compressed)
            val packageData = ExamPackageParser.parse(json)
            if (expectedExamId != null && packageData.examId != expectedExamId) {
                throw ExamPackageFormatException(
                    "This package belongs to a different exam."
                )
            }
            return packageData
        } finally {
            compressed.fill(0)
        }
    }

    /**
     * Low-level half of [readPackage]: verify and decrypt only.
     *
     * Returns the gzip-compressed plaintext and zeroes [key]. Kept separate so
     * the backend's crypto test vector can be checked without gzip framing.
     */
    fun decryptPackage(encrypted: ByteArray, key: ByteArray): ByteArray {
        try {
            if (key.size != KEY_SIZE) {
                throw ExamPackageDecryptionException(
                    "The exam key is not a valid 256-bit key."
                )
            }
            if (encrypted.size < NONCE_SIZE + TAG_SIZE) {
                throw ExamPackageDecryptionException(
                    "The package is too short to be a valid exam package."
                )
            }

            val nonce = encrypted.copyOfRange(0, NONCE_SIZE)
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(key, "AES"),
                    GCMParameterSpec(TAG_BITS, nonce),
                )
                return cipher.doFinal(
                    encrypted,
                    NONCE_SIZE,
                    encrypted.size - NONCE_SIZE,
                )
            } finally {
                nonce.fill(0)
            }
        } catch (error: AEADBadTagException) {
            throw ExamPackageDecryptionException(
                "The package could not be decrypted. The key is wrong or the " +
                    "package was tampered with.",
                error,
            )
        } catch (error: GeneralSecurityException) {
            throw ExamPackageDecryptionException(
                "The package could not be decrypted.",
                error,
            )
        } finally {
            key.fill(0)
        }
    }

    private fun gunzip(data: ByteArray): String = try {
        GZIPInputStream(ByteArrayInputStream(data))
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
    } catch (error: IOException) {
        throw ExamPackageFormatException(
            "The package contents are not valid compressed data.",
            error,
        )
    }

    private companion object {
        const val KEY_SIZE = 32
        const val NONCE_SIZE = 12
        const val TAG_SIZE = 16
        const val TAG_BITS = 128
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
