package com.mayesogo.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mayesogo.app.ui.screens.ExamDetailScreen
import com.mayesogo.app.ui.screens.ExamListScreen
import com.mayesogo.app.ui.screens.ExamSessionScreen
import com.mayesogo.app.ui.screens.LoginScreen
import com.mayesogo.app.ui.screens.ReceiptScreen
import com.mayesogo.app.ui.screens.ResultsScreen
import com.mayesogo.app.ui.session.SessionViewModel
import com.mayesogo.app.ui.start.StartExamScreen

@Composable
fun MayesoGoNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    sessionViewModel: SessionViewModel = hiltViewModel(),
) {
    val session by sessionViewModel.session.collectAsState()
    val startDestination = remember {
        if (sessionViewModel.session.value != null) Routes.EXAMS else Routes.LOGIN
    }

    // The token store is the single source of truth: signing in or out, or a
    // failed refresh, moves the whole navigation stack.
    LaunchedEffect(session) {
        val route = navController.currentDestination?.route
        when {
            session == null && route != null && route != Routes.LOGIN -> {
                navController.navigate(Routes.LOGIN) {
                    popUpTo(Routes.EXAMS) { inclusive = true }
                    launchSingleTop = true
                }
            }

            session != null && route == Routes.LOGIN -> {
                navController.navigate(Routes.EXAMS) {
                    popUpTo(Routes.LOGIN) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
    ) {
        composable(Routes.LOGIN) {
            LoginScreen()
        }
        composable(Routes.EXAMS) {
            ExamListScreen(
                onExamClick = { examId ->
                    navController.navigate(Routes.exam(examId))
                },
                onResults = {
                    navController.navigate(Routes.RESULTS)
                },
                onSignOut = sessionViewModel::logout,
                studentId = session?.studentId,
            )
        }
        composable(Routes.RESULTS) {
            ResultsScreen(
                onBack = { navController.popBackStack() },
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
                onStart = {
                    navController.navigate(Routes.start(examId))
                },
            )
        }
        composable(
            route = Routes.START,
            arguments = listOf(
                navArgument("id") { type = NavType.LongType },
            ),
        ) {
            StartExamScreen(
                onBack = { navController.popBackStack() },
                onStarted = { sessionId ->
                    navController.navigate(Routes.session(sessionId)) {
                        popUpTo(Routes.START) { inclusive = true }
                    }
                },
            )
        }
        composable(
            route = Routes.SESSION,
            arguments = listOf(
                navArgument("sessionId") { type = NavType.StringType },
            ),
        ) { backStackEntry ->
            val sessionId =
                backStackEntry.arguments?.getString("sessionId").orEmpty()
            ExamSessionScreen(
                sessionId = sessionId,
                onLeave = {
                    navController.popBackStack(Routes.EXAMS, inclusive = false)
                },
                onSubmitted = { submittedSessionId ->
                    navController.navigate(Routes.receipt(submittedSessionId)) {
                        popUpTo(Routes.SESSION) { inclusive = true }
                    }
                },
            )
        }
        composable(
            route = Routes.RECEIPT,
            arguments = listOf(
                navArgument("sessionId") { type = NavType.StringType },
            ),
        ) { backStackEntry ->
            val sessionId =
                backStackEntry.arguments?.getString("sessionId").orEmpty()
            ReceiptScreen(
                sessionId = sessionId,
                onDone = {
                    navController.popBackStack(Routes.EXAMS, inclusive = false)
                },
            )
        }
    }
}
