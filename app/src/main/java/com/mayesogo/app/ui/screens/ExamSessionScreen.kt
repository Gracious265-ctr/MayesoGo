package com.mayesogo.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.PackageQuestionType
import com.mayesogo.app.data.sessions.TimerWarning
import com.mayesogo.app.ui.exam.ExamQuestionUi
import com.mayesogo.app.ui.exam.ExamSessionUiState
import com.mayesogo.app.ui.exam.ExamSessionViewModel
import java.util.Locale

/**
 * The exam screen: one question at a time, with a palette for quick jumps and
 * review flags. Every answer change is written to Room immediately, so leaving
 * the screen or losing the process never loses work.
 *
 * The window is marked secure and kept awake for as long as this screen is
 * composed. The countdown survives rotation and process death because it is
 * derived from the session's monotonic anchor, not from a local timer value.
 */
@Composable
fun ExamSessionScreen(
    sessionId: String,
    onLeave: () -> Unit,
    onSubmitted: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ExamSessionViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var showLeaveDialog by rememberSaveable { mutableStateOf(false) }
    var showSubmitDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.submitted, state.loading) {
        if (!state.loading && state.submitted) {
            onSubmitted(sessionId)
        }
    }

    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_SECURE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        onDispose {
            window?.clearFlags(
                WindowManager.LayoutParams.FLAG_SECURE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onAppForeground()
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val mustLeave = state.error != null || state.submitted || state.autoSubmitted
    BackHandler {
        if (mustLeave) {
            onLeave()
        } else {
            showLeaveDialog = true
        }
    }

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = { Text("Leave the exam?") },
            text = {
                Text(
                    "Your answers are already saved on this phone. You can " +
                        "come back to this session from the exam list."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLeaveDialog = false
                        onLeave()
                    },
                ) {
                    Text("Leave")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) {
                    Text("Stay")
                }
            },
        )
    }

    if (showSubmitDialog) {
        val unanswered = (state.questions.size - state.answeredCount)
            .coerceAtLeast(0)
        AlertDialog(
            onDismissRequest = { showSubmitDialog = false },
            title = { Text("Submit exam?") },
            text = {
                Text(
                    "Answered: ${state.answeredCount}\n" +
                        "Unanswered: $unanswered\n" +
                        "Flagged for review: ${state.flaggedCount}\n\n" +
                        "You cannot change your answers after submitting."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSubmitDialog = false
                        viewModel.submit()
                    },
                    enabled = !state.submitting,
                ) {
                    Text(if (state.submitting) "Submitting…" else "Submit")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSubmitDialog = false }) {
                    Text("Keep working")
                }
            },
        )
    }

    when {
        state.loading -> Loading(modifier)
        state.error != null -> ExamError(
            message = state.error.orEmpty(),
            onLeave = onLeave,
            modifier = modifier,
        )

        else -> ExamContent(
            state = state,
            onSelectOption = viewModel::selectOption,
            onTextChange = viewModel::updateText,
            onToggleFlag = viewModel::toggleFlag,
            onGoTo = viewModel::goTo,
            onPrevious = viewModel::previous,
            onNext = viewModel::next,
            onSubmit = { showSubmitDialog = true },
            modifier = modifier,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun ExamContent(
    state: ExamSessionUiState,
    onSelectOption: (Long, Long) -> Unit,
    onTextChange: (Long, String) -> Unit,
    onToggleFlag: (Long) -> Unit,
    onGoTo: (Int) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = state.currentQuestion ?: return
    val question = current.question
    val progress = if (state.questions.isEmpty()) {
        0f
    } else {
        state.answeredCount.toFloat() / state.questions.size
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(tonalElevation = 3.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.examTitle.ifBlank { "Exam" },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Question ${state.currentIndex + 1} of " +
                                "${state.questions.size}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${state.answeredCount} answered" +
                                if (state.flaggedCount > 0) {
                                    "  ·  ${state.flaggedCount} flagged"
                                } else {
                                    ""
                                },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Time left",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = formatRemaining(state.remainingMillis),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = when (state.timerWarning) {
                                TimerWarning.ONE_MINUTE ->
                                    MaterialTheme.colorScheme.error

                                TimerWarning.TEN_MINUTES ->
                                    MaterialTheme.colorScheme.tertiary

                                null -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        state.timerWarning?.let { warning ->
            TimerWarningBanner(warning)
        }

        QuestionPalette(
            questions = state.questions,
            currentIndex = state.currentIndex,
            onGoTo = onGoTo,
        )

        state.saveError?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (state.instructions.isNotBlank()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Instructions",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = state.instructions,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            key(question.id) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Question ${state.currentIndex + 1}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${question.marks.stripTrailingZeros().toPlainString()} " +
                            if (question.marks.compareTo(java.math.BigDecimal.ONE) == 0) {
                                "mark"
                            } else {
                                "marks"
                            },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = question.text,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(16.dp))

                QuestionInput(
                    item = current,
                    onSelectOption = { optionId ->
                        onSelectOption(question.id, optionId)
                    },
                    onTextChange = { text ->
                        onTextChange(question.id, text)
                    },
                )
            }
        }

        HorizontalDivider()

        Surface(tonalElevation = 3.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPrevious,
                    enabled = state.currentIndex > 0,
                ) {
                    Text("Previous")
                }
                FilterChip(
                    selected = current.flagged,
                    onClick = { onToggleFlag(question.id) },
                    label = {
                        Text(if (current.flagged) "Flagged" else "Flag")
                    },
                )
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onNext,
                    enabled = state.currentIndex < state.questions.lastIndex,
                ) {
                    Text("Next")
                }
                Button(
                    onClick = onSubmit,
                    enabled = !state.submitting,
                ) {
                    Text("Submit")
                }
            }
        }
    }
}

@Composable
private fun QuestionPalette(
    questions: List<ExamQuestionUi>,
    currentIndex: Int,
    onGoTo: (Int) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(
            items = questions,
            key = { _, item -> item.question.id },
        ) { index, item ->
            val container = when {
                index == currentIndex -> MaterialTheme.colorScheme.primary
                item.answered -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            val content = when {
                index == currentIndex -> MaterialTheme.colorScheme.onPrimary
                item.answered -> MaterialTheme.colorScheme.onSecondaryContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                onClick = { onGoTo(index) },
                shape = RoundedCornerShape(8.dp),
                color = container,
                contentColor = content,
                modifier = Modifier.size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (item.flagged) {
                        Text(
                            text = "⚑",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestionInput(
    item: ExamQuestionUi,
    onSelectOption: (Long) -> Unit,
    onTextChange: (String) -> Unit,
) {
    when (item.question.type) {
        PackageQuestionType.MCQ -> OptionList(
            question = item.question,
            selected = item.selectedOptionIds,
            multiSelect = true,
            onSelectOption = onSelectOption,
        )

        PackageQuestionType.TRUE_FALSE -> OptionList(
            question = item.question,
            selected = item.selectedOptionIds,
            multiSelect = false,
            onSelectOption = onSelectOption,
        )

        PackageQuestionType.SHORT -> OutlinedTextField(
            value = item.text,
            onValueChange = onTextChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Your answer") },
            singleLine = true,
        )

        PackageQuestionType.ESSAY -> OutlinedTextField(
            value = item.text,
            onValueChange = onTextChange,
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            label = { Text("Your answer") },
        )
    }
}

@Composable
private fun OptionList(
    question: PackageQuestion,
    selected: Set<Long>,
    multiSelect: Boolean,
    onSelectOption: (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in question.options) {
            val isSelected = option.id in selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectOption(option.id) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (multiSelect) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onSelectOption(option.id) },
                    )
                } else {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onSelectOption(option.id) },
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = option.text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TimerWarningBanner(warning: TimerWarning) {
    val isFinalMinute = warning == TimerWarning.ONE_MINUTE
    Surface(
        color = if (isFinalMinute) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.tertiaryContainer
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = if (isFinalMinute) {
                "1 minute remaining. Finish your answer."
            } else {
                "10 minutes remaining. Check the questions you have flagged."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (isFinalMinute) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onTertiaryContainer
            },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

private fun formatRemaining(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0) + 999) / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}

@Composable
private fun Loading(modifier: Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun ExamError(
    message: String,
    onLeave: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onLeave) {
            Text("Back to exams")
        }
    }
}
