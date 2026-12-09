package com.mayesogo.app.ui.exam

import com.mayesogo.app.data.exams.ExamOrdering
import com.mayesogo.app.data.exams.PackageOption
import com.mayesogo.app.data.exams.PackageQuestion
import com.mayesogo.app.data.exams.PackageQuestionType
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ExamOrderingTest {
    @Test
    fun theSameSeedAlwaysProducesTheSameQuestionAndOptionOrder() {
        val questions = questions()

        val first = ExamOrdering.order(questions, randomize = true, seed = 42L)
        val second = ExamOrdering.order(
            questions.reversed(),
            randomize = true,
            seed = 42L,
        )

        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(
            first.map { question -> question.options.map { it.id } },
            second.map { question -> question.options.map { it.id } },
        )
    }

    @Test
    fun aDifferentSeedProducesADifferentOrder() {
        val questions = questions()

        val first = ExamOrdering.order(questions, randomize = true, seed = 7L)
        val second = ExamOrdering.order(questions, randomize = true, seed = 8L)

        assertNotEquals(first.map { it.id }, second.map { it.id })
    }

    @Test
    fun randomizeOffKeepsThePackageOrder() {
        val questions = questions().reversed()

        val ordered = ExamOrdering.order(questions, randomize = false, seed = 42L)

        assertEquals(
            listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L),
            ordered.map { it.id },
        )
        assertEquals(
            listOf(21L, 22L, 23L),
            ordered.first().options.map { it.id },
        )
    }

    @Test
    fun optionsAreShuffledWithAStablePerQuestionSeed() {
        val questions = questions()

        val first = ExamOrdering.order(questions, randomize = true, seed = 99L)
        val second = ExamOrdering.order(questions, randomize = true, seed = 99L)

        for (question in first) {
            val other = second.first { it.id == question.id }
            assertEquals(
                question.options.map { it.id },
                other.options.map { it.id },
            )
        }
    }

    private fun questions(): List<PackageQuestion> = (1L..8L).map { id ->
        PackageQuestion(
            id = id,
            position = id.toInt(),
            type = PackageQuestionType.MCQ,
            text = "Question $id",
            marks = BigDecimal("1.00"),
            options = (11L..13L).map { optionId ->
                PackageOption(
                    id = id * 10 + optionId,
                    position = (optionId - 11).toInt(),
                    text = "Option $optionId",
                )
            },
        )
    }
}
