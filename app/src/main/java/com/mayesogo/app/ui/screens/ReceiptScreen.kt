package com.mayesogo.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.data.sessions.ExamReceipt
import com.mayesogo.app.ui.exams.formatStartTime
import com.mayesogo.app.ui.receipt.ReceiptUiState
import com.mayesogo.app.ui.receipt.ReceiptViewModel

/**
 * The receipt shown after a manual or automatic submission. It reads from
 * Room, so it also works after process death or a restart.
 */
@Composable
fun ReceiptScreen(
    sessionId: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReceiptViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()

    when {
        state.loading -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }

        state.error != null -> ReceiptError(
            message = state.error.orEmpty(),
            onDone = onDone,
            modifier = modifier,
        )

        else -> ReceiptContent(
            receipt = state.receipt,
            onDone = onDone,
            modifier = modifier,
        )
    }
}

@Composable
private fun ReceiptContent(
    receipt: ExamReceipt?,
    onDone: () -> Unit,
    modifier: Modifier,
) {
    if (receipt == null) {
        ReceiptError(
            message = "This receipt could not be found.",
            onDone = onDone,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Exam submitted",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = receipt.examTitle,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                ReceiptRow("Submitted", formatStartTime(receipt.submittedAt))
                Spacer(Modifier.height(8.dp))
                ReceiptRow("Answers saved", receipt.answeredCount.toString())
                Spacer(Modifier.height(8.dp))
                ReceiptRow("Sync status", syncLabel(receipt.syncStatus))
                if (receipt.syncedAt != null) {
                    Spacer(Modifier.height(8.dp))
                    ReceiptRow("Uploaded", formatStartTime(receipt.syncedAt))
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = syncExplanation(receipt.syncStatus),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onDone) {
            Text("Back to exams")
        }
    }
}

@Composable
private fun ReceiptRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ReceiptError(
    message: String,
    onDone: () -> Unit,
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
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onDone) {
            Text("Back to exams")
        }
    }
}

private fun syncLabel(status: String): String = when (status) {
    SyncStatus.SYNCED -> "Uploaded"
    SyncStatus.FAILED -> "Saved on this phone"
    else -> "Saved on this phone"
}

private fun syncExplanation(status: String): String = when (status) {
    SyncStatus.SYNCED ->
        "Your answers are on the server. You can close this screen."

    SyncStatus.FAILED ->
        "Your answers are saved on this phone. The upload failed and will be " +
            "retried automatically."

    else ->
        "Your answers are saved on this phone. They will upload automatically " +
            "when a connection is available."
}
