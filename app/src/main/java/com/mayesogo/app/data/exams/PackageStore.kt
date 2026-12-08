package com.mayesogo.app.data.exams

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody

/** The downloaded bytes did not match the checksum advertised by the server. */
class PackageVerificationException(message: String) : IOException(message)

data class InstalledPackage(
    val path: String,
    val sha256: String,
    val version: Int,
    val bytes: Long,
)

/**
 * Writes exam packages into app-private storage.
 *
 * The body is streamed to a `.part` file while its SHA-256 is computed. Only a
 * verified file is renamed into its final name, so a failed download can never
 * look like a usable package. The decryption key is never written here.
 */
class PackageStore(
    private val directory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun install(
        examId: Long,
        version: Int,
        expectedSha256: String,
        body: ResponseBody,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit,
    ): InstalledPackage = withContext(ioDispatcher) {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Could not create the exam package directory.")
        }

        val partial = File(directory, "$examId-v$version.part")
        val target = File(directory, "$examId-v$version.mgp")
        val totalBytes = body.contentLength().takeIf { it > 0 }
        var movedFile: File? = null
        var installed = false

        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            body.byteStream().use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        read += count
                        onProgress(read, totalBytes)
                    }
                }
            }

            val actualSha256 = digest.digest().toHex()
            if (!actualSha256.equals(expectedSha256.trim(), ignoreCase = true)) {
                throw PackageVerificationException(
                    "The package checksum did not match the server value."
                )
            }

            if (target.exists() && !target.delete()) {
                throw IOException("Could not replace the old package file.")
            }
            if (!partial.renameTo(target)) {
                throw IOException("Could not move the package into place.")
            }
            movedFile = target
            deleteStaleFiles(examId, keep = target)
            installed = true

            InstalledPackage(
                path = target.absolutePath,
                sha256 = actualSha256,
                version = version,
                bytes = read,
            )
        } finally {
            body.close()
            partial.delete()
            if (!installed) {
                movedFile?.delete()
            }
        }
    }

    private fun deleteStaleFiles(examId: Long, keep: File) {
        val prefix = "$examId-"
        directory.listFiles()
            ?.filter { it.name.startsWith(prefix) && it.name != keep.name }
            ?.forEach { it.delete() }
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(Locale.ROOT, byte) }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
