package com.mayesogo.app.data.exams

import java.util.Random

/**
 * Deterministic question and option order for one attempt.
 *
 * The session seed is the only input besides the package, so the same attempt
 * always shows the same order after a restart or process death. A plain
 * [Random] plus an explicit Fisher-Yates loop is used instead of Kotlin's
 * `shuffled` so the algorithm stays stable across library versions.
 */
object ExamOrdering {
    fun order(
        questions: List<PackageQuestion>,
        randomize: Boolean,
        seed: Long,
    ): List<PackageQuestion> {
        val base = questions.sortedWith(
            compareBy<PackageQuestion> { it.position }.thenBy { it.id }
        )
        val ordered = if (randomize) base.shuffledWith(seed) else base
        return ordered.map { question ->
            val options = question.options.sortedWith(
                compareBy<PackageOption> { it.position }.thenBy { it.id }
            )
            question.copy(
                options = if (randomize) {
                    options.shuffledWith(optionSeed(seed, question.id))
                } else {
                    options
                }
            )
        }
    }

    private fun optionSeed(seed: Long, questionId: Long): Long =
        seed xor (questionId * GOLDEN_GAMMA)

    private fun <T> List<T>.shuffledWith(seed: Long): List<T> {
        val result = toMutableList()
        val random = Random(seed)
        for (index in result.lastIndex downTo 1) {
            val swapWith = random.nextInt(index + 1)
            val value = result[index]
            result[index] = result[swapWith]
            result[swapWith] = value
        }
        return result
    }

    private const val GOLDEN_GAMMA = -7046029254386353131L
}
