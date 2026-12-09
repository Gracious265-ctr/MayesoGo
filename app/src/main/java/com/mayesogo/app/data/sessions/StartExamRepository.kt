package com.mayesogo.app.data.sessions

import com.mayesogo.app.BuildConfig
import com.mayesogo.app.data.exams.ExamPackage
import com.mayesogo.app.data.exams.ExamPackageException
import com.mayesogo.app.data.exams.StoredExamQuestions
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.QuestionDao
import com.mayesogo.app.data.local.dao.SessionDao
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
import com.mayesogo.app.security.ExamCrypto
import java.io.File
import java.util.UUID
import javax.inject.Inject

/** Decrypts and parses a downloaded package. Separated so tests can fake it. */
interface ExamPackageOpener {
    fun open(file: File, key: ByteArray, expectedExamId: Long): ExamPackage
}

class CryptoExamPackageOpener @Inject constructor(
    private val crypto: ExamCrypto,
) : ExamPackageOpener {
    override fun open(
        file: File,
        key: ByteArray,
        expectedExamId: Long,
    ): ExamPackage = crypto.readPackage(file, key, expectedExamId)
}

class RoomStartExamStore @Inject constructor(
    private val examDao: ExamDao,
    private val sessionDao: SessionDao,
    private val questionDao: QuestionDao,
) : StartExamStore {
    override suspend fun exam(examId: Long) = examDao.getById(examId)

    override suspend fun existingSession(examId: Long) =
        sessionDao.getForExam(examId)

    override suspend fun saveQuestions(
        examId: Long,
        questions: List<QuestionEntity>,
    ) {
        questionDao.replaceForExam(examId, questions)
    }

    override suspend fun createSession(
        session: SessionEntity,
        events: List<SessionEventEntity>,
    ) {
        sessionDao.createSessionWithEvents(session, events)
    }
}

/** What the start screen needs before any location or QR step. */
data class StartExamLoad(
    val exam: ExamEntity?,
    val existingSession: SessionEntity?,
    val packageReady: Boolean,
)

interface StartExamRepository {
    suspend fun load(examId: Long): StartExamLoad

    /**
     * Validate the preconditions, decrypt the package and create the local
     * session. [qr]'s key is zeroed before this method returns.
     */
    suspend fun start(
        examId: Long,
        qr: QrPayload,
        evidence: StartEvidence,
    ): StartResult
}

class DefaultStartExamRepository @Inject constructor(
    private val store: StartExamStore,
    private val opener: ExamPackageOpener,
    private val timeProvider: TimeProvider,
    private val sessionClock: SessionClock,
    private val deviceIdSource: DeviceIdSource,
    private val seedSource: SeedSource,
) : StartExamRepository {
    override suspend fun load(examId: Long): StartExamLoad {
        val exam = store.exam(examId)
        val path = exam?.packagePath
        val packageReady = exam != null &&
            exam.isDownloaded &&
            path != null &&
            File(path).isFile
        return StartExamLoad(
            exam = exam,
            existingSession = store.existingSession(examId),
            packageReady = packageReady,
        )
    }

    override suspend fun start(
        examId: Long,
        qr: QrPayload,
        evidence: StartEvidence,
    ): StartResult {
        try {
            val exam = store.exam(examId)
                ?: return StartResult.Rejected(
                    "This exam is not saved on this phone."
                )

            val existing = store.existingSession(examId)
            if (existing != null) {
                return if (existing.status == SessionStatus.IN_PROGRESS) {
                    StartResult.AlreadyInProgress(existing.id)
                } else {
                    StartResult.Submitted(existing.id)
                }
            }

            if (qr.examId != exam.id) {
                return StartResult.Rejected(
                    "This QR code belongs to a different exam."
                )
            }
            if (qr.packageVersion != exam.packageVersion) {
                return StartResult.Rejected(
                    "This QR code is for package version ${qr.packageVersion}, " +
                        "but this phone has version ${exam.packageVersion}. " +
                        "Download the updated package first."
                )
            }

            val path = exam.packagePath
                ?: return StartResult.Rejected(
                    "Download the exam package before starting."
                )
            val file = File(path)
            if (!file.isFile) {
                return StartResult.Rejected(
                    "The exam package is missing. Download it again."
                )
            }

            val now = timeProvider.nowMillis()
            when (startWindowFor(exam, now)) {
                is StartWindow.TooEarly -> return StartResult.Rejected(
                    "This exam has not opened yet."
                )

                StartWindow.Ended -> return StartResult.Rejected(
                    "This exam has ended."
                )

                is StartWindow.Open -> Unit
            }

            if (evidence.location?.isMock == true) {
                return StartResult.Rejected(
                    "Mock location detected. Turn off mock location apps and try again."
                )
            }

            if (
                exam.locationMode != LocationMode.NONE &&
                evidence.location == null &&
                !evidence.locationOverride
            ) {
                return StartResult.Rejected(
                    "Check your location before starting the exam."
                )
            }
            if (
                exam.locationMode != LocationMode.GEOFENCE_QR &&
                evidence.locationOverride
            ) {
                return StartResult.Rejected(
                    "This exam does not allow a location override."
                )
            }

            val packageData = try {
                opener.open(file, qr.key, exam.id)
            } catch (error: ExamPackageException) {
                return StartResult.Rejected(
                    "The exam package could not be opened. Ask the invigilator " +
                        "for a new QR code."
                )
            }
            if (
                packageData.examId != exam.id ||
                packageData.packageVersion != qr.packageVersion
            ) {
                return StartResult.Rejected(
                    "The QR code does not match this exam package. Download the " +
                        "updated package and scan the new code."
                )
            }

            store.saveQuestions(
                examId = exam.id,
                questions = packageData.questions.map { question ->
                    StoredExamQuestions.toEntity(exam.id, question)
                },
            )

            val session = SessionEntity(
                id = UUID.randomUUID().toString(),
                examId = exam.id,
                deviceId = deviceIdSource.deviceId(),
                seed = seedSource.nextLong(),
                randomize = packageData.randomize,
                appVersion = BuildConfig.VERSION_NAME,
                packageVersion = qr.packageVersion,
                startedAt = now,
                deadlineAt = now + deadlineMinutes(exam) * 60_000L,
                elapsedRealtimeAnchor = sessionClock.elapsedRealtimeMillis(),
                bootCount = sessionClock.bootCount(),
                startLat = evidence.location?.lat,
                startLng = evidence.location?.lng,
                startAccuracyM = evidence.location?.accuracyM,
                startIsMock = evidence.location?.isMock ?: false,
            )
            store.createSession(session, buildEvents(session.id, evidence))
            return StartResult.Started(session.id)
        } finally {
            qr.key.fill(0)
        }
    }

    private fun buildEvents(
        sessionId: String,
        evidence: StartEvidence,
    ): List<SessionEventEntity> {
        val events = mutableListOf<SessionEventEntity>()
        evidence.location?.let { location ->
            events += SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = EventType.LOCATION_CHECK,
                at = location.at,
                lat = location.lat,
                lng = location.lng,
                accuracyM = location.accuracyM,
                isMock = location.isMock,
                insideArea = location.insideArea,
            )
        }
        if (evidence.noFix) {
            events += SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = EventType.NO_FIX,
                at = evidence.locationAt,
            )
        }
        if (evidence.locationOverride) {
            events += SessionEventEntity(
                sessionId = sessionId,
                seq = 0,
                type = EventType.LOCATION_OVERRIDE,
                at = evidence.locationAt,
            )
        }
        events += SessionEventEntity(
            sessionId = sessionId,
            seq = 0,
            type = EventType.QR_SCANNED,
            at = evidence.qrAt,
        )
        return events
    }

    private fun deadlineMinutes(exam: ExamEntity) =
        exam.durationMinutes + exam.graceMinutes
}
