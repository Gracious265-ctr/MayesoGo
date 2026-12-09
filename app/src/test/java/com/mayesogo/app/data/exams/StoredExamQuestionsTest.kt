package com.mayesogo.app.data.exams

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class StoredExamQuestionsTest {
    @Test
    fun aPackageQuestionSurvivesTheRoundTripThroughRoom() {
        val original = PackageQuestion(
            id = 7,
            position = 3,
            type = PackageQuestionType.ESSAY,
            text = "Explain diffusion.",
            marks = BigDecimal("12.50"),
            options = listOf(
                PackageOption(id = 71, position = 0, text = "First"),
                PackageOption(id = 72, position = 1, text = "Second"),
            ),
        )

        val restored = StoredExamQuestions.toQuestion(
            StoredExamQuestions.toEntity(examId = 1, question = original)
        )

        assertEquals(original, restored)
    }
}
