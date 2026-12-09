package com.mayesogo.app.data.sessions

import com.mayesogo.app.data.exams.ExamPackage
import com.mayesogo.app.data.exams.ExamPackageFormatException
import com.mayesogo.app.data.exams.ExamPackageLocation
import com.mayesogo.app.data.exams.PackageOption
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.PackageQuestionType
import com.mayesogo.app.data.local.entity.EventType
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.LocationMode
import com.mayesogo.app.data.local.entity.QuestionEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionEventEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.platform.device.DeviceIdSource
import com.mayesogo.app.platform.device.SeedSource
import com.mayesogo.app.platform.device.SessionClock
import com.mayesogo.app.platform.time.TimeProvider
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartExamRepositoryTest {
    private val packageFile: File = Files.createTempFile("package", ".mgp").toFile()

    @After
    fun deletePackage() {
        packageFile.delete()
    }

    @Test
    fun loadReturnsTheCachedExamAndSession() = runTest {
        val existing = session()
        val store = FakeStore(exam(), existing)
        val loaded = repository(store, FakeOpener(packageData())).load(1)

        assertEquals(1L, loaded.exam?.id)
        assertEquals(existing.id, loaded.existingSession?.id)
        assertTrue(loaded.packageReady)
    }

    @Test
    fun loadReportsWhenThePackageIsNotDownloaded() = runTest {
        val store = FakeStore(exam(packagePath = null, packageVersion = 0))
        val loaded = repository(store, FakeOpener(packageData())).load(1)

        assertFalse(loaded.packageReady)
    }

    @Test
    fun startsASessionAndRecordsTheLocationAndQrEvents() = runTest {
        val store = FakeStore(exam())
        val opener = FakeOpener(packageData())
        val qr = qr()

        val result = repository(store, opener).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Started)
        val created = store.createdSession!!
        assertEquals("device-1", created.deviceId)
        assertEquals(42L, created.seed)
        assertEquals(2, created.packageVersion)
        assertEquals(NOW, created.startedAt)
        assertEquals(NOW + 65 * 60_000L, created.deadlineAt)
        assertEquals(SessionStatus.IN_PROGRESS, created.status)
        assertEquals(SyncStatus.PENDING, created.syncStatus)
        assertFalse(created.randomize)
        assertEquals(1, store.savedQuestions.size)
        assertEquals(1L, store.savedQuestions.single().id)
        assertEquals(11.0, created.startLat ?: Double.NaN, 0.0)
        assertEquals(22.0, created.startLng ?: Double.NaN, 0.0)
        assertEquals(5.0, created.startAccuracyM ?: Double.NaN, 0.0)
        assertFalse(created.startIsMock)
        assertEquals(1L, opener.expectedExamId)
        assertTrue(opener.seenKey!!.any { it != 0.toByte() })

        assertEquals(
            listOf(EventType.LOCATION_CHECK, EventType.QR_SCANNED),
            store.createdEvents.map { it.type },
        )
        assertTrue(store.createdEvents.all { it.seq == 0L })
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun aNoFixOverrideIsRecordedAsBothEvents() = runTest {
        val store = FakeStore(exam())
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = StartEvidence(
                location = null,
                noFix = true,
                locationOverride = true,
                locationAt = NOW,
                qrAt = NOW,
            ),
        )

        assertTrue(result is StartResult.Started)
        assertEquals(
            listOf(
                EventType.NO_FIX,
                EventType.LOCATION_OVERRIDE,
                EventType.QR_SCANNED,
            ),
            store.createdEvents.map { it.type },
        )
    }

    @Test
    fun rejectsAMockLocationAndStillZeroesTheKey() = runTest {
        val store = FakeStore(exam())
        val qr = qr()
        val evidence = evidence(
            location = StartLocationEvidence(
                lat = 11.0,
                lng = 22.0,
                accuracyM = 5.0,
                isMock = true,
                insideArea = true,
                at = NOW,
            )
        )

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence,
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsAGeofencedStartWithoutLocationEvidence() = runTest {
        val store = FakeStore(exam())
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = StartEvidence(
                location = null,
                noFix = true,
                locationOverride = false,
                locationAt = NOW,
                qrAt = NOW,
            ),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsAnOverrideForAGeofenceOnlyExam() = runTest {
        val store = FakeStore(exam(locationMode = LocationMode.GEOFENCE))
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = StartEvidence(
                location = null,
                noFix = true,
                locationOverride = true,
                locationAt = NOW,
                qrAt = NOW,
            ),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun anExamWithoutALocationCheckStartsWithNoLocationEvidence() = runTest {
        val store = FakeStore(exam(locationMode = LocationMode.NONE))
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = StartEvidence(
                location = null,
                noFix = false,
                locationOverride = false,
                locationAt = NOW,
                qrAt = NOW,
            ),
        )

        assertTrue(result is StartResult.Started)
        assertEquals(
            listOf(EventType.QR_SCANNED),
            store.createdEvents.map { it.type },
        )
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsAQRCodeForAnotherExam() = runTest {
        val store = FakeStore(exam())
        val qr = qr(examId = 2)

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsAQRCodeForAnotherPackageVersion() = runTest {
        val store = FakeStore(exam())
        val qr = qr(packageVersion = 1)

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsWhenThePackageHasNotBeenDownloaded() = runTest {
        val store = FakeStore(exam(packagePath = null, packageVersion = 0))
        val qr = qr(packageVersion = 0)

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsWhenThePackageFileIsMissing() = runTest {
        val missing = File(packageFile.parentFile, "missing-${packageFile.name}")
        val store = FakeStore(exam(packagePath = missing.absolutePath))
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsBeforeTheWindowOpens() = runTest {
        val store = FakeStore(exam(startAt = NOW + 10 * 60_000))
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsAfterTheExamEnds() = runTest {
        val store = FakeStore(exam(endAt = NOW - 1))
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsADecryptionFailureAndZeroesTheKey() = runTest {
        val store = FakeStore(exam())
        val qr = qr()
        val opener = FakeOpener(
            result = null,
            failure = ExamPackageFormatException("bad package"),
        )

        val result = repository(store, opener).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun rejectsAPackageThatDoesNotMatchTheQRCode() = runTest {
        val store = FakeStore(exam())
        val qr = qr()
        val opener = FakeOpener(packageData(examId = 99))

        val result = repository(store, opener).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertTrue(result is StartResult.Rejected)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun anExistingInProgressSessionIsResumed() = runTest {
        val existing = session()
        val store = FakeStore(exam(), existing)
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertEquals(StartResult.AlreadyInProgress(existing.id), result)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    @Test
    fun anExistingSubmittedSessionCannotBeRestarted() = runTest {
        val existing = session(status = SessionStatus.SUBMITTED)
        val store = FakeStore(exam(), existing)
        val qr = qr()

        val result = repository(store, FakeOpener(packageData())).start(
            examId = 1,
            qr = qr,
            evidence = evidence(),
        )

        assertEquals(StartResult.Submitted(existing.id), result)
        assertNull(store.createdSession)
        assertTrue(qr.key.all { it == 0.toByte() })
    }

    private fun repository(
        store: StartExamStore,
        opener: ExamPackageOpener,
        now: Long = NOW,
    ) = DefaultStartExamRepository(
        store = store,
        opener = opener,
        timeProvider = TimeProvider { now },
        sessionClock = FakeClock(),
        deviceIdSource = DeviceIdSource { "device-1" },
        seedSource = SeedSource { 42L },
    )

    private fun exam(
        startAt: Long = NOW - 60_000,
        endAt: Long = NOW + 3_600_000,
        packagePath: String? = packageFile.absolutePath,
        packageVersion: Int = 2,
        locationMode: String = LocationMode.GEOFENCE_QR,
    ) = ExamEntity(
        id = 1,
        title = "Demo Exam",
        courseCode = "BIO101",
        courseTitle = "Biology",
        startAt = startAt,
        endAt = endAt,
        durationMinutes = 60,
        graceMinutes = 5,
        locationMode = locationMode,
        packagePath = packagePath,
        packageVersion = packageVersion,
        serverPackageVersion = packageVersion,
    )

    private fun qr(
        examId: Long = 1,
        packageVersion: Int = 2,
    ) = QrPayload(
        version = 1,
        examId = examId,
        packageVersion = packageVersion,
        key = ByteArray(32) { it.toByte() },
    )

    private fun evidence(
        location: StartLocationEvidence? = StartLocationEvidence(
            lat = 11.0,
            lng = 22.0,
            accuracyM = 5.0,
            isMock = false,
            insideArea = true,
            at = NOW,
        ),
    ) = StartEvidence(
        location = location,
        noFix = false,
        locationOverride = false,
        locationAt = NOW,
        qrAt = NOW,
    )

    private fun session(status: String = SessionStatus.IN_PROGRESS) = SessionEntity(
        id = "session-1",
        examId = 1,
        deviceId = "device-1",
        seed = 1,
        packageVersion = 2,
        startedAt = NOW,
        deadlineAt = NOW + 60 * 60_000L,
        elapsedRealtimeAnchor = 1,
        bootCount = 1,
        status = status,
    )

    private fun packageData(examId: Long = 1, version: Int = 2) = ExamPackage(
        formatVersion = 1,
        examId = examId,
        title = "Demo Exam",
        packageVersion = version,
        durationMinutes = 60,
        graceMinutes = 5,
        randomize = false,
        instructions = "",
        startAt = NOW - 60_000,
        endAt = NOW + 3_600_000,
        location = ExamPackageLocation(
            mode = LocationMode.GEOFENCE_QR,
            centre = null,
            radiusM = null,
            wifiName = "",
        ),
        questions = listOf(
            PackageQuestion(
                id = 1,
                position = 1,
                type = PackageQuestionType.MCQ,
                text = "Question?",
                marks = BigDecimal("1.0"),
                options = listOf(
                    PackageOption(id = 1, position = 1, text = "A"),
                    PackageOption(id = 2, position = 2, text = "B"),
                ),
            )
        ),
    )

    private class FakeStore(
        var exam: ExamEntity?,
        var existing: SessionEntity? = null,
    ) : StartExamStore {
        var createdSession: SessionEntity? = null
        var createdEvents: List<SessionEventEntity> = emptyList()
        var savedQuestions: List<QuestionEntity> = emptyList()

        override suspend fun exam(examId: Long): ExamEntity? =
            exam?.takeIf { it.id == examId }

        override suspend fun existingSession(examId: Long): SessionEntity? =
            existing?.takeIf { it.examId == examId }

        override suspend fun saveQuestions(
            examId: Long,
            questions: List<QuestionEntity>,
        ) {
            savedQuestions = questions
        }

        override suspend fun createSession(
            session: SessionEntity,
            events: List<SessionEventEntity>,
        ) {
            createdSession = session
            createdEvents = events
        }
    }

    private class FakeOpener(
        private val result: ExamPackage?,
        private val failure: Exception? = null,
    ) : ExamPackageOpener {
        var expectedExamId: Long? = null
        var seenKey: ByteArray? = null

        override fun open(
            file: File,
            key: ByteArray,
            expectedExamId: Long,
        ): ExamPackage {
            this.expectedExamId = expectedExamId
            seenKey = key.copyOf()
            failure?.let { throw it }
            return result!!
        }
    }

    private class FakeClock : SessionClock {
        override fun elapsedRealtimeMillis(): Long = 1_234L

        override fun bootCount(): Int = 7
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
