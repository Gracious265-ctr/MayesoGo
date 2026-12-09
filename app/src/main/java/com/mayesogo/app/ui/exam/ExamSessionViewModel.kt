package com.mayesogo.app.ui.exam

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.PackageQuestionType
import com.mayesogo.app.data.local.SelectionCodec
import com.mayesogo.app.data.sessions.ExamSessionRepository
import com.mayesogo.app.platform.time.TimeProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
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
) : ViewModel() {
    private val sessionId: String =
        savedStateHandle.get<String>("sessionId").orEmpty()

    private val _uiState = MutableStateFlow(ExamSessionUiState())
    val uiState: StateFlow<ExamSessionUiState> = _uiState.asStateFlow()

    private val writes = Channel<PendingWrite>(Channel.UNLIMITED)

    init {
        viewModelScope.launch {
            for (write in writes) {
                persist(write)
            }
        }
        load()
    }

    fun retry() {
        _uiState.value = ExamSessionUiState()
        load()
    }

    fun selectOption(questionId: Long, optionId: Long) {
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

    fun toggleFlag(questionId: Long) {
        val item = _uiState.value.questions
            .firstOrNull { it.question.id == questionId } ?: return
        val flagged = !item.flagged
        updateQuestion(questionId) { it.copy(flagged = flagged) }
        writes.trySend(PendingWrite.Flag(questionId, flagged))
    }

    fun goTo(index: Int) {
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

            _uiState.value = ExamSessionUiState(
                loading = false,
                examTitle = snapshot.exam.title,
                instructions = snapshot.exam.instructions,
                questions = questions,
                currentIndex = currentIndex,
            )
        }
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
}
