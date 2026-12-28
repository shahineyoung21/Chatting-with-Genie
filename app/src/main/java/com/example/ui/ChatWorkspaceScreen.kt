package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AgentRunStatus
import com.example.model.AppLanguage
import com.example.model.UiState
import com.example.ui.strings.StringsProvider
import com.example.ui.theme.CoralError
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.LuminousCyan
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SoftViolet
import com.example.ui.theme.SubtleBorder
import com.example.viewmodel.GenieViewModel
import com.example.voice.VoiceCoordinator
import kotlinx.coroutines.launch

@Composable
fun ChatWorkspaceScreen(
    viewModel: GenieViewModel,
    voiceCoordinator: VoiceCoordinator,
    onOpenMemoryVault: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val agentStatus by viewModel.agentStatus.collectAsStateWithLifecycle()
    val bannerError by viewModel.bannerError.collectAsStateWithLifecycle()

    val isListening by voiceCoordinator.isListening.collectAsStateWithLifecycle()
    val partialTranscript by voiceCoordinator.partialTranscript.collectAsStateWithLifecycle()
    val speakingMessageId by voiceCoordinator.speakingMessageId.collectAsStateWithLifecycle()

    var inputText by rememberSaveable { mutableStateOf("") }

    val language = preferences.language
    val strings = StringsProvider.forLanguage(language)
    val layoutDirection = if (language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr

    val startVoiceCapture: () -> Unit = {
        voiceCoordinator.startListening(
            language = language,
            onFinalResult = { transcript ->
                viewModel.sendUserMessage(transcript) { msgId, replyText, replyLang ->
                    voiceCoordinator.speak(msgId, replyText, replyLang)
                }
            },
            onError = { msg ->
                viewModel.showError(msg)
            }
        )
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceCapture()
        } else {
            viewModel.showError(strings.micPermissionDenied)
        }
    }

    val handleMicClick: () -> Unit = {
        if (isListening) {
            voiceCoordinator.stopListening()
        } else {
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPermission) {
                startVoiceCapture()
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val handleSendPrompt: (String) -> Unit = { prompt ->
        if (prompt.isNotBlank()) {
            inputText = ""
            viewModel.sendUserMessage(prompt) { msgId, replyText, replyLang ->
                voiceCoordinator.speak(msgId, replyText, replyLang)
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideScreen = maxWidth >= 840.dp
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

            if (isWideScreen) {
                Row(modifier = Modifier.fillMaxSize()) {
                    ConversationsSidebarContent(
                        conversationsState = conversationsState,
                        activeConversationId = activeConversationId,
                        strings = strings,
                        onNewChat = { viewModel.startNewConversation() },
                        onSelectConversation = { viewModel.selectConversation(it) },
                        onDeleteConversation = { viewModel.deleteConversation(it) },
                        onOpenMemoryVault = onOpenMemoryVault,
                        onSignOut = onSignOut,
                        modifier = Modifier.width(300.dp)
                    )
                    VerticalDivider(color = SubtleBorder, modifier = Modifier.fillMaxHeight())
                    ChatPaneScaffold(
                        showMenuButton = false,
                        onOpenMenu = {},
                        language = language,
                        strings = strings,
                        messagesState = messagesState,
                        agentStatus = agentStatus,
                        bannerError = bannerError,
                        isListening = isListening,
                        partialTranscript = partialTranscript,
                        speakingMessageId = speakingMessageId,
                        autoSpeak = preferences.autoSpeak,
                        inputText = inputText,
                        onInputTextChange = { inputText = it },
                        onToggleLanguage = { viewModel.toggleLanguage() },
                        onToggleAutoSpeak = { viewModel.toggleAutoSpeak() },
                        onOpenMemoryVault = onOpenMemoryVault,
                        onMicClick = handleMicClick,
                        onSendClick = { handleSendPrompt(inputText) },
                        onSuggestionClick = { handleSendPrompt(it) },
                        onSpeakMessage = { msgId, text -> voiceCoordinator.speak(msgId, text, language) },
                        onStopSpeak = { voiceCoordinator.stopSpeaking() },
                        onDismissError = { viewModel.dismissError() },
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerContainerColor = SlateSurface,
                            modifier = Modifier.width(300.dp)
                        ) {
                            ConversationsSidebarContent(
                                conversationsState = conversationsState,
                                activeConversationId = activeConversationId,
                                strings = strings,
                                onNewChat = {
                                    viewModel.startNewConversation()
                                    scope.launch { drawerState.close() }
                                },
                                onSelectConversation = { id ->
                                    viewModel.selectConversation(id)
                                    scope.launch { drawerState.close() }
                                },
                                onDeleteConversation = { viewModel.deleteConversation(it) },
                                onOpenMemoryVault = {
                                    scope.launch { drawerState.close() }
                                    onOpenMemoryVault()
                                },
                                onSignOut = {
                                    scope.launch { drawerState.close() }
                                    onSignOut()
                                }
                            )
                        }
                    }
                ) {
                    ChatPaneScaffold(
                        showMenuButton = true,
                        onOpenMenu = { scope.launch { drawerState.open() } },
                        language = language,
                        strings = strings,
                        messagesState = messagesState,
                        agentStatus = agentStatus,
                        bannerError = bannerError,
                        isListening = isListening,
                        partialTranscript = partialTranscript,
                        speakingMessageId = speakingMessageId,
                        autoSpeak = preferences.autoSpeak,
                        inputText = inputText,
                        onInputTextChange = { inputText = it },
                        onToggleLanguage = { viewModel.toggleLanguage() },
                        onToggleAutoSpeak = { viewModel.toggleAutoSpeak() },
                        onOpenMemoryVault = onOpenMemoryVault,
                        onMicClick = handleMicClick,
                        onSendClick = { handleSendPrompt(inputText) },
                        onSuggestionClick = { handleSendPrompt(it) },
                        onSpeakMessage = { msgId, text -> voiceCoordinator.speak(msgId, text, language) },
                        onStopSpeak = { voiceCoordinator.stopSpeaking() },
                        onDismissError = { viewModel.dismissError() },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatPaneScaffold(
    showMenuButton: Boolean,
    onOpenMenu: () -> Unit,
    language: AppLanguage,
    strings: com.example.ui.strings.AppStrings,
    messagesState: UiState<List<com.example.model.ChatMessage>>,
    agentStatus: AgentRunStatus,
    bannerError: String?,
    isListening: Boolean,
    partialTranscript: String,
    speakingMessageId: String?,
    autoSpeak: Boolean,
    inputText: String,
    onInputTextChange: (String) -> Unit,
    onToggleLanguage: () -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onOpenMemoryVault: () -> Unit,
    onMicClick: () -> Unit,
    onSendClick: () -> Unit,
    onSuggestionClick: (String) -> Unit,
    onSpeakMessage: (String, String) -> Unit,
    onStopSpeak: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val messages = (messagesState as? UiState.Success)?.data.orEmpty()
    val isBusy = agentStatus is AgentRunStatus.Thinking

    LaunchedEffect(messages.size, isBusy) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Scaffold(
        modifier = modifier,
        containerColor = ObsidianBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SlateSurface),
                navigationIcon = {
                    if (showMenuButton) {
                        IconButton(
                            onClick = onOpenMenu,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_drawer_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Menu,
                                contentDescription = strings.openDrawerLabel,
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = strings.appTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = strings.appSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = LuminousCyan
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenMemoryVault,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("topbar_memory_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Psychology,
                            contentDescription = strings.memoryVaultTitle,
                            tint = SoftViolet
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleLanguage,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .testTag("language_toggle_button"),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, SubtleBorder),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Language,
                            contentDescription = strings.languagePill,
                            tint = LuminousCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.languagePill,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            )
        },
        bottomBar = {
            VoiceOrbComposerBar(
                inputText = inputText,
                onInputTextChange = onInputTextChange,
                isListening = isListening,
                partialTranscript = partialTranscript,
                isBusy = isBusy,
                autoSpeak = autoSpeak,
                strings = strings,
                onMicClick = onMicClick,
                onSendClick = onSendClick,
                onToggleAutoSpeak = onToggleAutoSpeak
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(ObsidianBackground),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!bannerError.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = bannerError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissError) {
                            Text(strings.dismissLabel, color = CoralError)
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
            ) {
                when (messagesState) {
                    is UiState.Loading -> {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center),
                            color = ElectricIndigo
                        )
                    }
                    is UiState.Error -> {
                        Text(
                            text = messagesState.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = CoralError,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }
                    is UiState.Success -> {
                        if (messages.isEmpty() && agentStatus !is AgentRunStatus.Thinking) {
                            EmptyChatWorkspace(
                                strings = strings,
                                onSuggestionClick = onSuggestionClick
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(messages, key = { it.id }) { msg ->
                                    MessageBubble(
                                        message = msg,
                                        strings = strings,
                                        isSpeakingThis = speakingMessageId == msg.id,
                                        onSpeakClick = { onSpeakMessage(msg.id, msg.text) },
                                        onStopSpeakClick = onStopSpeak
                                    )
                                }
                                if (agentStatus is AgentRunStatus.Thinking) {
                                    item(key = "thinking_indicator") {
                                        ThinkingIndicatorBubble(
                                            status = agentStatus,
                                            strings = strings
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
