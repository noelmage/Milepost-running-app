package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.auth.authStateFlow
import com.example.auth.signOutUser
import com.example.data.MilepostRepository
import com.example.data.PendingSplitQueue
import com.example.data.SplitSyncState
import com.example.data.SplitSyncWorker
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CreatePlanScreen
import com.example.ui.screens.PlansHubScreen
import com.example.ui.screens.RaceDayCommandScreen
import com.example.ui.theme.MilepostTheme
import com.example.viewmodel.PlansHubViewModel
import com.example.viewmodel.RaceDayViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ROUTE_PLANS_HUB = "plans_hub"
private const val ROUTE_CREATE_PLAN = "create_plan"
private const val ROUTE_RACE_DAY = "race_day/{planId}"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MilepostTheme {
                MilepostRootApp()
            }
        }
    }
}

@Composable
private fun MilepostRootApp() {
    val auth = Firebase.auth
    val authFlow = remember(auth) { auth.authStateFlow() }
    val currentUser by authFlow.collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = { /* authStateFlow automatically transitions to authenticated UI */ })
    } else {
        val uid = user.uid
        val displayName = user.displayName?.takeIf { it.isNotBlank() }
            ?: user.email?.substringBefore("@")
            ?: "Supporter"
        key(uid) {
            AuthenticatedMilepostNav(
                currentUserId = uid,
                userDisplayName = displayName
            )
        }
    }
}

@Composable
private fun AuthenticatedMilepostNav(
    currentUserId: String,
    userDisplayName: String
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    LaunchedEffect(currentUserId) {
        withContext(Dispatchers.IO) {
            if (PendingSplitQueue.get(context).splits.value.any {
                    it.userId == currentUserId && it.state == SplitSyncState.WAITING
                }) {
                SplitSyncWorker.schedule(context, currentUserId)
            }
        }
    }

    val plansViewModel: PlansHubViewModel = viewModel(
        key = "plans_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                PlansHubViewModel(MilepostRepository(db), currentUserId, app.cacheDir)
            }
        }
    )

    NavHost(
        navController = navController,
        startDestination = ROUTE_PLANS_HUB
    ) {
        composable(ROUTE_PLANS_HUB) {
            PlansHubScreen(
                viewModel = plansViewModel,
                currentUserId = currentUserId,
                userDisplayName = userDisplayName,
                onCreateNewPlan = {
                    plansViewModel.resetBuilder()
                    navController.navigate(ROUTE_CREATE_PLAN)
                },
                onOpenPlan = { planId ->
                    navController.navigate("race_day/$planId")
                },
                onSignOut = {
                    signOutUser(credentialManager, scope)
                }
            )
        }

        composable(ROUTE_CREATE_PLAN) {
            CreatePlanScreen(
                viewModel = plansViewModel,
                onNavigateBack = { navController.popBackStack() },
                onPlanCreated = { planId ->
                    navController.navigate("race_day/$planId") {
                        popUpTo(ROUTE_PLANS_HUB) { inclusive = false }
                    }
                }
            )
        }

        composable(
            route = ROUTE_RACE_DAY,
            arguments = listOf(navArgument("planId") { type = NavType.StringType })
        ) { backStackEntry ->
            val planId = backStackEntry.arguments?.getString("planId").orEmpty()
            val raceViewModel: RaceDayViewModel = viewModel(
                key = "race_${currentUserId}_$planId",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                        RaceDayViewModel(
                            MilepostRepository(db),
                            PendingSplitQueue.get(app),
                            { SplitSyncWorker.schedule(app, currentUserId, newlyQueued = true) },
                            planId,
                            currentUserId
                        )
                    }
                }
            )
            RaceDayCommandScreen(
                viewModel = raceViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
