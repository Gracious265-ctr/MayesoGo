package com.mayesogo.app.ui.start

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.ui.exams.formatDuration
import com.mayesogo.app.ui.exams.formatStartTime

/**
 * The start sequence: preconditions, venue location and the invigilator's
 * unlock QR. It works entirely offline; nothing here calls the network.
 */
@Composable
fun StartExamScreen(
    onBack: () -> Unit,
    onStarted: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: StartExamViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var fineGranted by remember {
        mutableStateOf(context.hasFineLocation())
    }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        fineGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (fineGranted) {
            viewModel.checkLocation()
        } else {
            viewModel.onLocationPermissionDenied()
        }
    }

    LaunchedEffect(state.navigateToSessionId) {
        val sessionId = state.navigateToSessionId ?: return@LaunchedEffect
        viewModel.onNavigationHandled()
        onStarted(sessionId)
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text("Back")
            }
            Spacer(Modifier.weight(1f))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                state.loading -> Loading()
                state.loadError != null -> LoadError(
                    message = state.loadError.orEmpty(),
                    onRetry = viewModel::retry,
                )

                state.exam != null -> {
                    val exam = state.exam!!
                    ExamSummary(exam)
                    state.windowMessage?.let { message -> Notice(message) }
                    state.preconditionError?.let { message -> Notice(message) }
                    state.sessionError?.let { error ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }

                    if (state.preconditionError != null) {
                        // The notice above explains how to download the package.
                    } else if (state.isWindowOpen) {
                        LocationStep(
                            state = state,
                            exam = exam,
                            onCheck = {
                                if (fineGranted) {
                                    viewModel.checkLocation()
                                } else {
                                    locationPermission.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                        )
                                    )
                                }
                            },
                            onContinueWithoutLocation =
                                viewModel::continueWithoutLocation,
                        )

                        if (state.canScanQr) {
                            QrStep(
                                state = state,
                                onCode = viewModel::onQrScanned,
                                onRetryScan = viewModel::retryScan,
                            )
                        }
                    } else {
                        Text(
                            text = "The unlock code can be scanned once the " +
                                "start window opens.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                else -> LoadError(
                    message = "This exam could not be loaded.",
                    onRetry = viewModel::retry,
                )
            }
        }
    }
}

@Composable
private fun Loading() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun LoadError(message: String, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
        OutlinedButton(onClick = onRetry) {
            Text("Try again")
        }
    }
}

@Composable
private fun Notice(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun ExamSummary(exam: ExamEntity) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = exam.title,
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "${exam.courseCode} - ${exam.courseTitle}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "${formatStartTime(exam.startAt)} to " +
                    "${formatStartTime(exam.endAt)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Duration: ${formatDuration(exam.durationMinutes)} " +
                    "(${exam.graceMinutes} min grace)",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (exam.instructions.isNotBlank()) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(
                    text = exam.instructions,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun LocationStep(
    state: StartExamUiState,
    exam: ExamEntity,
    onCheck: () -> Unit,
    onContinueWithoutLocation: () -> Unit,
) {
    val location = state.location
    if (location == LocationUiState.NotRequired) {
        Notice(
            "This exam does not check your location. Go straight to the " +
                "invigilator's QR code."
        )
        return
    }

    Text(
        text = "Step 1: check your location",
        style = MaterialTheme.typography.titleMedium,
    )
    val radius = exam.radiusM

    when (location) {
        LocationUiState.Ready -> {
            Text(
                text = "MayesoGo uses your location only to confirm that you " +
                    "are at the exam venue" +
                    if (radius != null) " (within ${radius} m)." else ".",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onCheck) {
                Text("Check my location")
            }
        }

        LocationUiState.Checking -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                Text(
                    text = "Finding your location. This can take up to a minute.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        LocationUiState.NotRequired -> Unit

        is LocationUiState.Passed -> {
            Text(
                text = "You are within ${location.distanceM.roundM()} m of the " +
                    "venue. Location confirmed.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        is LocationUiState.Outside -> {
            Text(
                text = "You are ${location.distanceM.roundM()} m from the " +
                    "venue. Move within ${location.radiusM} m and try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(onClick = onCheck) {
                Text("Retry location")
            }
        }

        is LocationUiState.NoFix -> {
            if (location.overrideAllowed) {
                Text(
                    text = "No location fix was available. You can continue " +
                        "to the QR scan; this will be recorded as a location " +
                        "override for the invigilator.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = onContinueWithoutLocation,
                    enabled = !location.overrideUsed,
                ) {
                    Text(
                        if (location.overrideUsed) {
                            "Override recorded"
                        } else {
                            "Continue to QR scan"
                        }
                    )
                }
            } else {
                Text(
                    text = "Location is required for this exam and no fix was " +
                        "available. Move to the venue or ask the invigilator " +
                        "for help.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(onClick = onCheck) {
                    Text("Retry location")
                }
            }
        }

        is LocationUiState.Blocked -> {
            Text(
                text = location.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(onClick = onCheck) {
                Text("Try location again")
            }
        }
    }
}

@Composable
private fun QrStep(
    state: StartExamUiState,
    onCode: (String) -> Unit,
    onRetryScan: () -> Unit,
) {
    HorizontalDivider()
    Text(
        text = "Step 2: scan the invigilator's QR code",
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text = "The code unlocks this exam's questions. Point the camera at " +
            "the code on the invigilator's screen.",
        style = MaterialTheme.typography.bodyMedium,
    )

    state.qrError?.let { error ->
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                TextButton(onClick = onRetryScan) {
                    Text("Scan again")
                }
            }
        }
    }

    if (state.starting) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            text = "Checking the code and starting your session...",
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        key(state.scanGeneration) {
            QrScanner(onCode = onCode)
        }
    }
}

private fun Context.hasFineLocation(): Boolean =
    ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

private fun Double.roundM(): String = "${Math.round(this)}"
