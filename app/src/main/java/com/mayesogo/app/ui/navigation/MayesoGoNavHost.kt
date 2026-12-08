package com.mayesogo.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mayesogo.app.ui.screens.ExamDetailScreen
import com.mayesogo.app.ui.screens.ExamListScreen
import com.mayesogo.app.ui.screens.LoginScreen

@Composable
fun MayesoGoNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(
        navController = navController,
        startDestination = Routes.LOGIN,
        modifier = modifier,
    ) {
        composable(Routes.LOGIN) {
            LoginScreen(
                onPreviewExams = {
                    navController.navigate(Routes.EXAMS) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.EXAMS) {
            ExamListScreen(
                onExamClick = { examId ->
                    navController.navigate(Routes.exam(examId))
                },
            )
        }
        composable(
            route = Routes.EXAM,
            arguments = listOf(
                navArgument("id") { type = NavType.LongType },
            ),
        ) { backStackEntry ->
            val examId = backStackEntry.arguments?.getLong("id") ?: 0L
            ExamDetailScreen(
                examId = examId,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
