package com.mayesogo.app.ui.exam

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.PackageQuestionType
import com.mayesogo.app.data.local.SelectionCodec
import com.mayesogo.app.data.local.entity.EventType
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.LocationMode
import com.mayesogo.app.data.local.entity.SessionEntity
import com.mayesogo.app.data.local.entity.SessionStatus
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.data.sessions.ExamSessionRepository
import com.mayesogo.app.data.sessions.ExamTimer
import com.mayesogo.app.data.sessions.LocationMonitor
import com.mayesogo.app.data.sessions.MonitoredLocationEvent
import com.mayesogo.app.data.sessions.SessionSyncScheduler
import com.mayesogo.app.data.sessions.TimerWarning
import com.mayesogo.app.platform.device.SessionClock
import com.mayesogo.app.platform.location.GeofenceChecker
import com.mayesogo.app.platform.location.LocationSource
import com.mayesogo.app.platform.time.TimeProvider
import com.mayesogo.app.platform.time.TimerTicker
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One question plus the local state the palette and inputs render. */
data class ExamQuestionUi(
    val question: PackageQuestion,
    val selectedOptionIds: Set<Long> = emptySet(),
    val text: String = "",
    val flagged: Boolean = false,
) {
    val answered: Boolean
        get() = selectedOptionIds.isNotEmpty() || text.isNotBlank()
}

data class ExamSessionUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val examTitle: String = "",
    val instructions: String = "",
    val questions: List<ExamQuestionUi> = emptyList(),
    val currentIndex: Int = 0,
    val saveError: String? = null,
    val remainingMillis: Long = 0,
    val timerWarning: TimerWarning? = null,
    /** True once this attempt reached zero and was closed locally. */
    val autoSubmitted: Boolean = false,
    /** True when the session was already submitted before the screen opened. */
    val submitted: Boolean = false,
    /** True while the manual submit write is in flight. */
    val submitting: Boolean = false,
) {
    val currentQuestion: ExamQuestionUi?
        get() = questions.getOrNull(currentIndex)

    val answeredCount: Int
        get() = questions.count { it.answered }

    val flaggedCount: Int
        get() = questions.count { it.flagged }
}

/**
 * Owns the exam screen state. The display order is computed once from the
 * session seed, every answer change is queued to Room in order, and a reload
 * rebuilds the exact same screen from the database.
 */
@HiltViewModel
class ExamSessionViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ExamSessionRepository,
    private val timeProvider: TimeProvider,
    private val sessionClock: SessionClock,
    private val timerTicker: TimerTicker,
    private val locationSource: LocationSource,
    private val geofenceChecker: GeofenceChecker,
    private val syncScheduler: SessionSyncScheduler,
) : ViewModel() {
    private val sessionId: String =
        savedStateHandle.get<String>("sessionId").orEmpty()

    private val _uiState = MutableStateFlow(ExamSessionUiState())
    val uiState: StateFlow<ExamSessionUiState> = _uiState.asStateFlow()

    private val writes = Channel<PendingWrite>(Channel.UNLIMITED)
    private val locationMonitor = LocationMonitor()
    private var loadedSession: SessionEntity? = null
    private var loadedExam: ExamEntity? = null
    private var timerJob: Job? = null
    private var monitoringJob: Job? = null
    private var inForeground = true
    private var anomalyLogged = false
    private var autoSubmitInFlight = false
    private var lastLifecycleEvent: String? = null

    init {
        viewModelScope.launch {
            for (write in writes) {
                persist(write)
            }
        }
        startTimer()
        load()
    }

    fun retry() {
        _uiState.value = ExamSessionUiState()
        anomalyLogged = false
        lastLifecycleEvent = null
        loadedSession = null
        loadedExam = null
        stopMonitoring()
        startTimer()
        load()
    }

    fun selectOption(questionId: Long, optionId: Long) {
        if (!isEditable()) return
        val item = _uiState.value.questions
            .firstOrNull { it.question.id == questionId } ?: return
        val selection = when (item.question.type) {
            PackageQuestionType.MCQ -> if (optionId in item.selectedOptionIds) {
                item.selectedOptionIds - optionId
            } else {
                item.selectedOptionIds + optionId
            }

            PackageQuestionType.TRUE_FALSE -> setOf(optionId)
            PackageQuestionType.SHORT,
            PackageQuestionType.ESSAY,
            -> return
        }

        updateQuestion(questionId) { it.copy(selectedOptionIds = selection) }
        enqueueAnswer(questionId, selection, item.text)
    }

    fun updateText(questionId: Long, text: String) {
        if (!isEditable()) return
        val item = _uiState.value.questions
            .firstOrNull { it.question.id == questionId } ?: return
        if (item.question.type != PackageQuestionType.SHORT &&
            item.question.type != PackageQuestionType.ESSAY
        ) {
            return
        }

        updateQuestion(questionId) { it.copy(text = text) }
        enqueueAnswer(questionId, item.selectedOptionIds, text)
    }

    /** Persist the final answer state and leave the attempt pending upload. */
    fun submit() {
        val state = _uiState.value
        if (state.submitting || state.submitted || state.autoSubmitted) return
        _uiState.update { it.copy(submitting = true, saveError = null) }
        viewModelScope.launch {
            try {
                val submittedAt = timeProvider.nowMillis()
                repository.submit(sessionId, submittedAt)
                loadedSession = loadedSession?.copy(
                    status = SessionStatus.SUBMITTED,
                    submittedAt = submittedAt,
                    syncStatus = SyncStatus.PENDING,
                )
                _uiState.update {
                    it.copy(
                        submitting = false,
                        submitted = true,
                        autoSubmitted = false,
                    )
                }
                timerJob?.cancel()
                stopMonitoring()
                syncScheduler.scheduleUpload(sessionId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        submitting = false,
                        saveError = "Your exam could not be submitted. " +
                            "Keep the app open and try again.",
                    )
                }
            }
        }
    }

    fun toggleFlag(questionId: Long) {
        if (!isEditable()) return
        val item = _uiState.value.questions
            .firstOrNull { it.question.id == questionId } ?: return
        val flagged = !item.flagged
        updateQuestion(questionId) { it.copy(flagged = flagged) }
        writes.trySend(PendingWrite.Flag(questionId, flagged))
    }

    fun goTo(index: Int) {
        if (!isEditable()) return
        val state = _uiState.value
        if (index !in state.questions.indices) return
        if (index == state.currentIndex) return
        _uiState.update { it.copy(currentIndex = index) }
        writes.trySend(
            PendingWrite.CurrentQuestion(state.questions[index].question.id)
        )
    }

    fun previous() {
        goTo(_uiState.value.currentIndex - 1)
    }

    fun next() {
        goTo(_uiState.value.currentIndex + 1)
    }

    private fun load() {
        if (sessionId.isBlank()) {
            _uiState.update {
                it.copy(
                    loading = false,
                    error = "This exam session could not be found.",
                )
            }
            return
        }

        viewModelScope.launch {
            val snapshot = try {
                repository.load(sessionId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = "This exam could not be opened. Try again.",
                    )
                }
                return@launch
            }

            if (snapshot == null) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = "This exam session could not be found.",
                    )
                }
                return@launch
            }
            if (snapshot.questions.isEmpty()) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = "The questions for this session are not on " +
                            "this phone. Ask the invigilator for help.",
                    )
                }
                return@launch
            }

            loadedSession = snapshot.session
            loadedExam = snapshot.exam
            val remaining = timerFor(snapshot.session)
            if (remaining.usedWallClock) {
                recordClockAnomaly(timeProvider.nowMillis())
            }

            val savedAnswers = snapshot.answers.associateBy { it.questionId }
            val questions = snapshot.questions.map { question ->
                val answer = savedAnswers[question.id]
                ExamQuestionUi(
                    question = question,
                    selectedOptionIds = SelectionCodec
                        .decode(answer?.selection)
                        .toSet(),
                    text = answer?.text.orEmpty(),
                    flagged = answer?.flagged == true,
                )
            }
            val savedIndex = questions.indexOfFirst {
                it.question.id == snapshot.session.currentQuestionId
            }
            val firstUnanswered = questions.indexOfFirst { !it.answered }
            val currentIndex = when {
                savedIndex >= 0 -> savedIndex
                firstUnanswered >= 0 -> firstUnanswered
                else -> 0
            }
            val finished = snapshot.session.status != SessionStatus.IN_PROGRESS

            _uiState.value = ExamSessionUiState(
                loading = false,
                examTitle = snapshot.exam.title,
                instructions = snapshot.exam.instructions,
                questions = questions,
                currentIndex = currentIndex,
                remainingMillis = remaining.millis,
                timerWarning = ExamTimer.warningFor(remaining.millis),
                autoSubmitted =
                    snapshot.session.status == SessionStatus.AUTO_SUBMITTED,
                submitted = finished,
            )

            if (finished) {
                timerJob?.cancel()
                stopMonitoring()
            } else if (remaining.millis <= 0) {
                autoSubmit(snapshot.session)
            } else {
                startMonitoringIfReady()
            }
        }
    }

    /** Called by the ticker and directly by tests with a controlled clock. */
    internal fun onTimerTick() {
        val session = loadedSession ?: return
        val state = _uiState.value
        if (state.submitted || state.autoSubmitted) return

        val remaining = timerFor(session)
        if (remaining.usedWallClock) {
            viewModelScope.launch {
                recordClockAnomaly(timeProvider.nowMillis())
            }
        }

        if (remaining.millis <= 0) {
            _uiState.update {
                it.copy(remainingMillis = 0, timerWarning = null)
            }
            autoSubmit(session)
        } else {
            _uiState.update {
                it.copy(
                    remainingMillis = remaining.millis,
                    timerWarning = ExamTimer.warningFor(remaining.millis),
                )
            }
        }
    }

    fun onAppForeground() {
        inForeground = true
        logLifecycle(EventType.APP_FOREGROUND)
        startMonitoringIfReady()
    }

    fun onAppBackground() {
        inForeground = false
        stopMonitoring()
        logLifecycle(EventType.APP_BACKGROUND)
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            timerTicker.ticks().collect {
                onTimerTick()
            }
        }
    }

    /**
     * Begin in-exam location monitoring when the screen is visible and the
     * exam is still live. The flow is advisory: failures only stop updates,
     * never the exam. Readings are reduced to events by [LocationMonitor].
     */
    private fun startMonitoringIfReady() {
        if (!inForeground) return
        if (monitoringJob != null) return
        val session = loadedSession ?: return
        val exam = loadedExam ?: return
        if (session.status != SessionStatus.IN_PROGRESS) return
        if (exam.locationMode == LocationMode.NONE) return
        val venueLat = exam.venueLat ?: return
        val venueLng = exam.venueLng ?: return
        val radius = exam.radiusM ?: return

        monitoringJob = viewModelScope.launch {
            try {
                locationSource
                    .locationUpdates(LOCATION_INTERVAL_MILLIS)
                    .collect { sample ->
                        val inside = sample?.let {
                            geofenceChecker.check(
                                latitude = it.lat,
                                longitude = it.lng,
                                isMock = it.isMock,
                                venueLat = venueLat,
                                venueLng = venueLng,
                                radiusMeters = radius,
                            ).inside
                        }
                        val at = timeProvider.nowMillis()
                        recordLocationEvents(
                            locationMonitor.onReading(sample, inside, at)
                        )
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                // Permission was revoked mid-exam. It is still one outage.
                recordLocationEvents(
                    locationMonitor.onReading(
                        sample = null,
                        insideArea = null,
                        at = timeProvider.nowMillis(),
                    )
                )
            } catch (_: Exception) {
                // Location is advisory; never interrupt the attempt.
            }
        }
    }

    private suspend fun recordLocationEvents(
        events: List<MonitoredLocationEvent>,
    ) {
        for (event in events) {
            try {
                repository.logLocationEvent(sessionId, event)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Audit events are best effort while the exam stays usable.
            }
        }
    }

    private fun stopMonitoring() {
        monitoringJob?.cancel()
        monitoringJob = null
    }

    private fun timerFor(session: SessionEntity) = ExamTimer.remaining(
        session = session,
        nowWallMillis = timeProvider.nowMillis(),
        nowElapsedMillis = sessionClock.elapsedRealtimeMillis(),
        currentBootCount = sessionClock.bootCount(),
    )

    private suspend fun recordClockAnomaly(at: Long) {
        if (anomalyLogged) return
        anomalyLogged = true
        try {
            repository.markClockAnomaly(sessionId, at)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The wall-clock countdown still works; the event is best effort.
        }
    }

    private fun autoSubmit(session: SessionEntity) {
        if (autoSubmitInFlight) return
        autoSubmitInFlight = true
        viewModelScope.launch {
            try {
                val submittedAt = timeProvider.nowMillis()
                repository.autoSubmit(sessionId, submittedAt)
                loadedSession = session.copy(
                    status = SessionStatus.AUTO_SUBMITTED,
                    submittedAt = submittedAt,
                )
                _uiState.update {
                    it.copy(
                        remainingMillis = 0,
                        timerWarning = null,
                        autoSubmitted = true,
                        submitted = true,
                        saveError = null,
                    )
                }
                timerJob?.cancel()
                stopMonitoring()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        saveError = "Time is up, but the exam could not be " +
                            "closed on this phone. Keep the app open and ask " +
                            "the invigilator for help.",
                    )
                }
            } finally {
                autoSubmitInFlight = false
            }
        }
    }

    private fun logLifecycle(type: String) {
        val session = loadedSession ?: return
        if (session.status != SessionStatus.IN_PROGRESS ||
            _uiState.value.submitted
        ) {
            return
        }
        if (lastLifecycleEvent == type) return
        lastLifecycleEvent = type
        viewModelScope.launch {
            try {
                repository.logEvent(sessionId, type, timeProvider.nowMillis())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Audit events are best effort while the exam stays usable.
            }
        }
    }

    private fun isEditable(): Boolean {
        val state = _uiState.value
        return !state.loading &&
            !state.submitted &&
            !state.autoSubmitted &&
            state.remainingMillis > 0
    }

    private fun updateQuestion(
        questionId: Long,
        transform: (ExamQuestionUi) -> ExamQuestionUi,
    ) {
        _uiState.update { state ->
            val index = state.questions.indexOfFirst {
                it.question.id == questionId
            }
            if (index < 0) return@update state
            val questions = state.questions.toMutableList()
            questions[index] = transform(questions[index])
            state.copy(questions = questions)
        }
    }

    private fun enqueueAnswer(
        questionId: Long,
        selection: Set<Long>,
        text: String,
    ) {
        writes.trySend(
            PendingWrite.Answer(
                questionId = questionId,
                selection = SelectionCodec.encode(selection),
                text = text,
                answeredAt = timeProvider.nowMillis(),
            )
        )
    }

    private suspend fun persist(write: PendingWrite) {
        try {
            when (write) {
                is PendingWrite.Answer -> repository.saveAnswer(
                    sessionId = sessionId,
                    questionId = write.questionId,
                    selection = write.selection,
                    text = write.text,
                    answeredAt = write.answeredAt,
                )

                is PendingWrite.Flag -> repository.setFlag(
                    sessionId = sessionId,
                    questionId = write.questionId,
                    flagged = write.flagged,
                )

                is PendingWrite.CurrentQuestion -> try {
                    repository.setCurrentQuestion(
                        sessionId = sessionId,
                        questionId = write.questionId,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Position is a convenience; answers are already durable.
                }
            }
            if (write !is PendingWrite.CurrentQuestion &&
                _uiState.value.saveError != null
            ) {
                _uiState.update { it.copy(saveError = null) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _uiState.update {
                it.copy(
                    saveError = "Your last change could not be saved. " +
                        "Check that this phone has free space.",
                )
            }
        }
    }

    private sealed interface PendingWrite {
        data class Answer(
            val questionId: Long,
            val selection: String,
            val text: String,
            val answeredAt: Long,
        ) : PendingWrite

        data class Flag(
            val questionId: Long,
            val flagged: Boolean,
        ) : PendingWrite

        data class CurrentQuestion(
            val questionId: Long,
        ) : PendingWrite
    }

    private companion object {
        const val LOCATION_INTERVAL_MILLIS = 30_000L
    }
}
