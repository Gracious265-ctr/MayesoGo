package com.mayesogo.app.ui.navigation

object Routes {
    const val LOGIN = "login"
    const val EXAMS = "exams"
    const val EXAM = "exam/{id}"
    const val START = "exam/{id}/start"
    const val SESSION = "session/{sessionId}"
    const val RECEIPT = "session/{sessionId}/receipt"
    const val RESULTS = "results"

    fun exam(examId: Long): String = "exam/$examId"

    fun start(examId: Long): String = "exam/$examId/start"

    fun session(sessionId: String): String = "session/$sessionId"

    fun receipt(sessionId: String): String = "session/$sessionId/receipt"
}
