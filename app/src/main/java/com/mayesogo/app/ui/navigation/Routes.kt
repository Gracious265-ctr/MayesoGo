package com.mayesogo.app.ui.navigation

object Routes {
    const val LOGIN = "login"
    const val EXAMS = "exams"
    const val EXAM = "exam/{id}"

    fun exam(examId: Long): String = "exam/$examId"
}
