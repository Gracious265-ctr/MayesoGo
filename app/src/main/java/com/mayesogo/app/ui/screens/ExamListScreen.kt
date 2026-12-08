package com.mayesogo.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ExamListScreen(
    onExamClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Text(
            text = "Exams",
            style = MaterialTheme.typography.headlineLarge,
        )
        Text(
            text = "Published exams for your courses will be cached here and " +
                "will stay readable offline.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = "The exam list arrives in the next development step.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 24.dp),
        )
    }
}
