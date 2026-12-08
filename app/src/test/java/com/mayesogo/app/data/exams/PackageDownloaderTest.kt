package com.mayesogo.app.data.exams

import com.google.gson.Gson
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.remote.ApiClientFactory
import com.mayesogo.app.data.remote.MayesoGoApi
import com.mayesogo.app.platform.time.TimeProvider
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackageDownloaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var api: MayesoGoApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = ApiClientFactory.createApi(
            baseUrl = server.url("/").toString(),
            client = ApiClientFactory.bareClient(enableLogging = false),
            gson = Gson(),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun downloadVerifiesStoresAndMarksThePackage() = runBlocking {
        val bytes = "package-content".toByteArray()
        val sha = sha256(bytes)
        server.enqueue(successResponse(bytes, version = 2, sha = sha))
        val metadata = FakeMetadataStore(exam(serverVersion = 2))
        val directory = tempFolder.newFolder("exams")
        var lastRead = 0L
        var lastTotal: Long? = null

        val result = downloader(metadata, directory).download(1) { read, total ->
            lastRead = read
            lastTotal = total
        }

        assertTrue("Expected success, got $result", result is PackageDownloadResult.Success)
        val success = result as PackageDownloadResult.Success
        assertEquals(2, success.version)
        assertEquals(sha, success.sha256)
        assertEquals(bytes.size.toLong(), lastRead)
        assertEquals(bytes.size.toLong(), lastTotal)
        assertArrayEquals(bytes, File(success.path).readBytes())
        assertEquals(sha, metadata.markedSha)
        assertEquals(2, metadata.markedVersion)
        assertEquals(NOW, metadata.markedAt)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun hashMismatchDeletesTheFileAndLeavesRoomAlone() = runBlocking {
        val directory = tempFolder.newFolder("exams")
        val metadata = FakeMetadataStore(exam(serverVersion = 2))
        server.enqueue(
            successResponse("tampered".toByteArray(), version = 2, sha = "00".repeat(32))
        )

        val result = downloader(metadata, directory).download(1)

        assertTrue("Expected a verification error, got $result", result is PackageDownloadResult.Error)
        assertEquals(emptyList<File>(), directory.listFiles()?.toList())
        assertNull(metadata.markedPath)
        assertNull(metadata.markedSha)
    }

    @Test
    fun interruptedDownloadLeavesNoPartialFile() = runBlocking {
        val directory = tempFolder.newFolder("exams")
        val metadata = FakeMetadataStore(exam(serverVersion = 2))
        repeat(3) {
            server.enqueue(
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
            )
        }

        val result = downloader(metadata, directory, attempts = 3).download(1)

        assertEquals(PackageDownloadResult.Offline, result)
        assertEquals(emptyList<File>(), directory.listFiles()?.toList())
        assertNull(metadata.markedPath)
    }

    @Test
    fun aTruncatedStreamThrowsAndLeavesNoPartialFile() = runBlocking {
        val directory = tempFolder.newFolder("exams")
        val store = PackageStore(directory)
        val body = object : ResponseBody() {
            override fun contentType(): MediaType? = null

            override fun contentLength(): Long = 4096

            override fun source(): BufferedSource = TruncatedSource().buffer()
        }

        try {
            store.install(1, 1, "irrelevant", body) { _, _ -> }
            fail("Expected the truncated body to fail.")
        } catch (expected: IOException) {
            assertFalse(
                "The failure should come from the stream, not the checksum.",
                expected.message?.contains("checksum") == true,
            )
        }

        assertEquals(emptyList<File>(), directory.listFiles()?.toList())
    }

    @Test
    fun aNewerServerVersionReplacesTheOldPackage() = runBlocking {
        val directory = tempFolder.newFolder("exams")
        val oldFile = File(directory, "1-v1.mgp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val bytes = "version-two".toByteArray()
        server.enqueue(successResponse(bytes, version = 2))
        val metadata = FakeMetadataStore(
            exam(
                serverVersion = 2,
                packageVersion = 1,
                packagePath = oldFile.absolutePath,
            )
        )

        val result = downloader(metadata, directory).download(1)

        assertTrue("Expected success, got $result", result is PackageDownloadResult.Success)
        val success = result as PackageDownloadResult.Success
        assertEquals(2, success.version)
        assertEquals(2, metadata.markedVersion)
        assertFalse("The old package should be pruned", oldFile.exists())
        assertArrayEquals(bytes, File(success.path).readBytes())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun theSameVersionIsNotDownloadedAgain() = runBlocking {
        val metadata = FakeMetadataStore(
            exam(serverVersion = 2, packageVersion = 2, packagePath = "/old/1-v2.mgp")
        )

        val result = downloader(metadata).download(1)

        assertEquals(PackageDownloadResult.AlreadyDownloaded(2), result)
        assertEquals(0, server.requestCount)
        assertNull(metadata.markedPath)
    }

    @Test
    fun aTransientNetworkFailureIsRetried() = runBlocking {
        val bytes = "after-retry".toByteArray()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(successResponse(bytes, version = 2))
        val metadata = FakeMetadataStore(exam(serverVersion = 2))

        val result = downloader(metadata, attempts = 3).download(1)

        assertTrue("Expected success, got $result", result is PackageDownloadResult.Success)
        assertEquals(2, server.requestCount)
        assertArrayEquals(bytes, File((result as PackageDownloadResult.Success).path).readBytes())
    }

    @Test
    fun aMissingChecksumIsRejected() = runBlocking {
        val directory = tempFolder.newFolder("exams")
        server.enqueue(MockResponse().setBody("no checksum"))

        val result = downloader(FakeMetadataStore(exam()), directory).download(1)

        assertTrue(result is PackageDownloadResult.Error)
        assertEquals(emptyList<File>(), directory.listFiles()?.toList())
    }

    private fun downloader(
        metadata: FakeMetadataStore,
        directory: File = tempFolder.newFolder(),
        attempts: Int = 3,
    ): PackageDownloader = PackageDownloader(
        api = api,
        store = PackageStore(directory),
        metadataStore = metadata,
        timeProvider = TimeProvider { NOW },
        retryPolicy = object : DownloadRetryPolicy {
            override val maxAttempts: Int = attempts

            override suspend fun waitBefore(attempt: Int) = Unit
        },
    )

    private fun exam(
        serverVersion: Int = 2,
        packageVersion: Int = 0,
        packagePath: String? = null,
    ) = ExamEntity(
        id = 1,
        title = "Demo Exam",
        courseCode = "DEMO101",
        courseTitle = "Demo Course",
        startAt = 1_000,
        endAt = 10_000,
        durationMinutes = 60,
        graceMinutes = 10,
        packagePath = packagePath,
        packageSha256 = if (packagePath != null) "old-sha" else null,
        packageVersion = packageVersion,
        serverPackageVersion = serverVersion,
        downloadedAt = if (packagePath != null) 500 else null,
    )

    private fun successResponse(
        bytes: ByteArray,
        version: Int,
        sha: String = sha256(bytes),
    ): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/octet-stream")
        .setHeader("X-Package-Version", version.toString())
        .setHeader("X-Package-SHA256", sha)
        .setBody(Buffer().write(bytes))

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString(separator = "") { "%02x".format(Locale.ROOT, it) }

    /** Sends a little data, then fails the way a dropped connection does. */
    private class TruncatedSource : Source {
        private val data = Buffer().write(ByteArray(2048) { 7 })
        private var sent = false

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (!sent) {
                sent = true
                return data.read(sink, byteCount)
            }
            throw IOException("connection closed while downloading")
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }

    private class FakeMetadataStore(var exam: ExamEntity?) : PackageMetadataStore {
        var markedPath: String? = null
        var markedSha: String? = null
        var markedVersion: Int? = null
        var markedAt: Long? = null

        override suspend fun get(examId: Long): ExamEntity? =
            exam?.takeIf { it.id == examId }

        override suspend fun markDownloaded(
            examId: Long,
            path: String,
            sha256: String,
            version: Int,
            downloadedAt: Long,
        ) {
            markedPath = path
            markedSha = sha256
            markedVersion = version
            markedAt = downloadedAt
            exam = exam?.copy(
                packagePath = path,
                packageSha256 = sha256,
                packageVersion = version,
                downloadedAt = downloadedAt,
            )
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
