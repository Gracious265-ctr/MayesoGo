package com.mayesogo.app.data.exams

import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.platform.time.TimeProvider
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

sealed interface PackageDownloadResult {
    data class Success(
        val path: String,
        val sha256: String,
        val version: Int,
    ) : PackageDownloadResult

    data class AlreadyDownloaded(val version: Int) : PackageDownloadResult

    data object Offline : PackageDownloadResult

    data class Error(val message: String) : PackageDownloadResult
}

/**
 * Streams, verifies and stores one exam package.
 *
 * Only a package whose SHA-256 matches the `X-Package-SHA256` header is kept.
 * A newer server version always replaces the package already on disk; the same
 * version is left alone. The decryption key never reaches this class.
 */
class PackageDownloader @Inject constructor(
    private val api: MayesoGoApi,
    private val store: PackageStore,
    private val metadataStore: PackageMetadataStore,
    private val timeProvider: TimeProvider,
    private val retryPolicy: DownloadRetryPolicy,
) {
    suspend fun download(
        examId: Long,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ): PackageDownloadResult {
        val exam = metadataStore.get(examId)
            ?: return PackageDownloadResult.Error("This exam is not saved on this phone.")

        if (exam.isDownloaded && exam.packageVersion >= exam.serverPackageVersion) {
            return PackageDownloadResult.AlreadyDownloaded(exam.packageVersion)
        }

        var attempt = 0
        while (true) {
            try {
                return downloadOnce(exam, onProgress)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                attempt += 1
                if (attempt >= retryPolicy.maxAttempts) {
                    return PackageDownloadResult.Offline
                }
                retryPolicy.waitBefore(attempt)
            }
        }
    }

    private suspend fun downloadOnce(
        exam: ExamEntity,
        onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit,
    ): PackageDownloadResult {
        val response = api.examPackage(exam.id)
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            return when (response.code()) {
                401, 403 -> PackageDownloadResult.Error(
                    "Your session has expired. Sign in again."
                )

                404 -> PackageDownloadResult.Error(
                    "This exam package is not available yet."
                )

                else -> PackageDownloadResult.Error(
                    "Could not download the package (HTTP ${response.code()})."
                )
            }
        }

        val body = response.body()
            ?: return PackageDownloadResult.Error("The server sent an empty package.")
        val sha256 = response.headers()["X-Package-SHA256"]?.trim().orEmpty()
        if (sha256.isBlank()) {
            body.close()
            return PackageDownloadResult.Error(
                "The server did not send a package checksum."
            )
        }
        val version = response.headers()["X-Package-Version"]
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
            ?: exam.serverPackageVersion

        val installed = try {
            store.install(exam.id, version, sha256, body, onProgress)
        } catch (verification: PackageVerificationException) {
            return PackageDownloadResult.Error(
                "The downloaded package failed its checksum. Try again."
            )
        }

        metadataStore.markDownloaded(
            examId = exam.id,
            path = installed.path,
            sha256 = installed.sha256,
            version = installed.version,
            downloadedAt = timeProvider.nowMillis(),
        )
        return PackageDownloadResult.Success(
            path = installed.path,
            sha256 = installed.sha256,
            version = installed.version,
        )
    }
}
