package com.example

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.agent.AgentOrchestrator
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.AgentRepository
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.firebase.configureAppCheck
import com.example.model.AppLanguage
import com.example.ui.AuthScreen
import com.example.ui.ChatWorkspaceScreen
import com.example.ui.MemoryVaultScreen
import com.example.ui.theme.GenieTheme
import com.example.viewmodel.GenieViewModel
import com.example.voice.VoiceCoordinator
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

const val ROUTE_CHAT = "chat"
const val ROUTE_MEMORY = "memory"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any Compose UI or ViewModels.
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        setContent {
            GenieTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val preferencesRepository = remember(context) { UserPreferencesRepository(context) }
    val preferences by preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(
        initialValue = UserPreferences()
    )

    val user = currentUser
    if (user == null) {
        AuthScreen(
            language = preferences.language,
            onToggleLanguage = {
                scope.launch {
                    val next = if (preferences.language == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR
                    preferencesRepository.setLanguage(next)
                }
            },
            onAuthSuccess = { /* AuthStateListener drives navigation reactively */ }
        )
    } else {
        val uid = user.uid
        key(uid) {
            val viewModel: GenieViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as Application
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        val repository = AgentRepository(db)
                        val prefsRepo = UserPreferencesRepository(app)
                        val orchestrator = AgentOrchestrator(repository)
                        GenieViewModel(
                            repository = repository,
                            preferencesRepository = prefsRepo,
                            orchestrator = orchestrator,
                            currentUserId = uid
                        )
                    }
                }
            )

            val voiceCoordinator = remember(context) { VoiceCoordinator(context) }
            DisposableEffect(voiceCoordinator) {
                onDispose { voiceCoordinator.release() }
            }

            val credentialManager = remember(context) { CredentialManager.create(context) }
            val navController = rememberNavController()
            var signingOut by remember { mutableStateOf(false) }

            NavHost(
                navController = navController,
                startDestination = ROUTE_CHAT
            ) {
                composable(ROUTE_CHAT) {
                    ChatWorkspaceScreen(
                        viewModel = viewModel,
                        voiceCoordinator = voiceCoordinator,
                        onOpenMemoryVault = { navController.navigate(ROUTE_MEMORY) },
                        onSignOut = {
                            if (!signingOut) {
                                signingOut = true
                                voiceCoordinator.stopListening()
                                voiceCoordinator.stopSpeaking()
                                signOut(credentialManager, scope) {
                                    signingOut = false
                                }
                            }
                        }
                    )
                }
                composable(ROUTE_MEMORY) {
                    val memoriesState by viewModel.memoriesState.collectAsStateWithLifecycle()
                    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
                    MemoryVaultScreen(
                        language = prefs.language,
                        memoriesState = memoriesState,
                        onAddMemory = { content, category -> viewModel.addMemory(content, category) },
                        onDeleteMemory = { memoryId -> viewModel.deleteMemory(memoryId) },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
