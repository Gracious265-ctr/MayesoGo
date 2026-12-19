package com.mayesogo.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SyncStatus
import com.mayesogo.app.ui.exams.ExamDownloadUi
import com.mayesogo.app.ui.exams.ExamListItem
import com.mayesogo.app.ui.exams.ExamListUiState
import com.mayesogo.app.ui.exams.ExamListViewModel
import com.mayesogo.app.ui.exams.ExamUiStatus
import com.mayesogo.app.ui.exams.SessionSyncUi
import com.mayesogo.app.ui.exams.formatCountdown
import com.mayesogo.app.ui.exams.formatDuration
import com.mayesogo.app.ui.exams.formatStartTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamListScreen(
    onExamClick: (Long) -> Unit,
    onResults: () -> Unit,
    onSignOut: () -> Unit,
    studentId: String?,
    modifier: Modifier = Modifier,
    viewModel: ExamListViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Exams",
                    style = MaterialTheme.typography.headlineMedium,
                )
                if (studentId != null) {
                    Text(
                        text = "Signed in as $studentId",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Row {
                TextButton(onClick = onResults) {
                    Text("Results")
                }
                TextButton(onClick = onSignOut) {
                    Text("Sign out")
                }
            }
        }

        if (state.isOffline && state.exams.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = "Offline. Showing the exams saved on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (state.error != null && state.exams.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.error.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::refresh) {
                    Text("Retry")
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    state.isInitialLoading -> item {
                        LoadingRow()
                    }

                    state.exams.isEmpty() -> item {
                        EmptyState(state = state, onRetry = viewModel::refresh)
                    }

                    else -> items(state.exams, key = { it.exam.id }) { item ->
                        ExamCard(
                            item = item,
                            download = state.downloads[item.exam.id],
                            onDownload = { viewModel.download(item.exam.id) },
                            onRetrySync = viewModel::retrySync,
                            onClick = { onExamClick(item.exam.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator()
        Text(
            text = "Loading exams…",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

@Composable
private fun EmptyState(state: ExamListUiState, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = when {
                state.isOffline ->
                    "No connection. Connect to load your exams. Exams saved " +
                        "on this phone still appear here."

                state.error != null -> state.error.orEmpty()

                else -> "No published exams yet. Pull down to refresh."
            },
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        if (state.isOffline || state.error != null) {
            Button(
                onClick = onRetry,
                modifier = Modifier.padding(top = 16.dp),
            ) {
                Text("Try again")
            }
        }
    }
}

@Composable
private fun ExamCard(
    item: ExamListItem,
    download: ExamDownloadUi?,
    onDownload: () -> Unit,
    onRetrySync: (String) -> Unit,
    onClick: () -> Unit,
) {
    val exam = item.exam
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = exam.courseCode,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                StatusChip(item.status)
            }
            Text(
                text = exam.title,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = exam.courseTitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(
                text = "${formatStartTime(exam.startAt)} · " +
                    formatDuration(exam.durationMinutes),
                style = MaterialTheme.typography.bodyMedium,
            )
            item.startsInMillis?.let { remaining ->
                Text(
                    text = "Starts in ${formatCountdown(remaining)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            item.sync?.let { sync ->
                SyncBadge(
                    sync = sync,
                    onRetry = { onRetrySync(sync.sessionId) },
                )
            }

            if (download?.inProgress == true) {
                DownloadProgress(download)
            } else if (exam.canDownload(item.status)) {
                Button(
                    onClick = onDownload,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                ) {
                    Text(if (exam.isDownloaded) "Update package" else "Download")
                }
            }

            download?.error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun ExamEntity.canDownload(status: ExamUiStatus): Boolean =
    status == ExamUiStatus.READY_TO_DOWNLOAD ||
        (isDownloaded && serverPackageVersion > packageVersion)

@Composable
private fun DownloadProgress(download: ExamDownloadUi) {
    val fraction = download.fraction
    if (fraction != null) {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = "Downloading… ${(fraction * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            text = "Downloading…",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SyncBadge(sync: SessionSyncUi, onRetry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when (sync.status) {
        SyncStatus.SYNCED ->
            Triple("Synced", colors.primaryContainer, colors.onPrimaryContainer)

        SyncStatus.FAILED ->
            Triple("Upload failed", colors.errorContainer, colors.onErrorContainer)

        else ->
            Triple("Pending upload", colors.tertiaryContainer, colors.onTertiaryContainer)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            shape = RoundedCornerShape(50),
            color = container,
            contentColor = content,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        if (sync.status == SyncStatus.FAILED) {
            Text(
                text = sync.error
                    ?: "The server rejected this upload. Try again.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
            TextButton(onClick = onRetry) {
                Text("Retry")
            }
        }
    }
}

@Composable
private fun StatusChip(status: ExamUiStatus) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when (status) {
        ExamUiStatus.UPCOMING ->
            Triple("Upcoming", colors.secondaryContainer, colors.onSecondaryContainer)

        ExamUiStatus.READY_TO_DOWNLOAD ->
            Triple("Ready to download", colors.tertiaryContainer, colors.onTertiaryContainer)

        ExamUiStatus.DOWNLOADED ->
            Triple("Downloaded", colors.primaryContainer, colors.onPrimaryContainer)

        ExamUiStatus.IN_PROGRESS ->
            Triple("In progress", colors.errorContainer, colors.onErrorContainer)

        ExamUiStatus.SUBMITTED ->
            Triple("Submitted", colors.surfaceVariant, colors.onSurfaceVariant)

        ExamUiStatus.SYNCED ->
            Triple("Synced", colors.primaryContainer, colors.onPrimaryContainer)

        ExamUiStatus.CLOSED ->
            Triple("Closed", colors.surfaceVariant, colors.onSurfaceVariant)
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = content,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
