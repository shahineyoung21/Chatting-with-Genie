package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.AgentOrchestrator
import com.example.data.AgentRepository
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.model.AgentMemory
import com.example.model.AgentRunStatus
import com.example.model.AppLanguage
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.MemoryCategory
import com.example.model.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class GenieViewModel(
    private val repository: AgentRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val orchestrator: AgentOrchestrator,
    private val currentUserId: String
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UserPreferences()
        )

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _agentStatus = MutableStateFlow<AgentRunStatus>(AgentRunStatus.Idle)
    val agentStatus: StateFlow<AgentRunStatus> = _agentStatus.asStateFlow()

    private val _bannerError = MutableStateFlow<String?>(null)
    val bannerError: StateFlow<String?> = _bannerError.asStateFlow()

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        repository.observeConversations(currentUserId)
            .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing conversations", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load conversations."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> =
        _activeConversationId.flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf(UiState.Success(emptyList()))
            } else {
                repository.observeMessages(currentUserId, convId)
                    .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                    .catch { error ->
                        val firestoreError = unwrapFirestoreError(error)
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        Log.w(TAG, "Error observing messages", root)
                        emit(UiState.Error(root.localizedMessage ?: "Failed to load messages."))
                    }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Success(emptyList())
        )

    val memoriesState: StateFlow<UiState<List<AgentMemory>>> =
        repository.observeMemories(currentUserId)
            .map<List<AgentMemory>, UiState<List<AgentMemory>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing memories", root)
                emit(UiState.Error(root.localizedMessage ?: "Failed to load memories."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    fun toggleLanguage() {
        viewModelScope.launch {
            val next = if (preferences.value.language == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR
            preferencesRepository.setLanguage(next)
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            preferencesRepository.setLanguage(language)
        }
    }

    fun toggleAutoSpeak() {
        viewModelScope.launch {
            preferencesRepository.setAutoSpeak(!preferences.value.autoSpeak)
        }
    }

    fun startNewConversation() {
        _activeConversationId.value = null
        _bannerError.value = null
    }

    fun selectConversation(conversationId: String) {
        _activeConversationId.value = conversationId
        _bannerError.value = null
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            val res = repository.deleteConversation(currentUserId, conversationId)
            if (res.isSuccess) {
                if (_activeConversationId.value == conversationId) {
                    _activeConversationId.value = null
                }
            } else {
                _bannerError.value = res.exceptionOrNull()?.localizedMessage ?: "Delete failed."
            }
        }
    }

    fun sendUserMessage(
        rawText: String,
        onAssistantReplyReady: (messageId: String, replyText: String, language: AppLanguage) -> Unit
    ) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        if (_agentStatus.value is AgentRunStatus.Thinking) return

        val language = preferences.value.language
        viewModelScope.launch {
            _bannerError.value = null
            _agentStatus.value = AgentRunStatus.Thinking(stepNumber = 1, toolName = "thinking")

            try {
                // Ensure a parent conversation document exists before writing messages
                val convId = _activeConversationId.value ?: run {
                    val title = text.take(48)
                    val createRes = repository.createConversation(
                        userId = currentUserId,
                        title = title,
                        language = language,
                        initialPreview = text
                    )
                    createRes.getOrElse { err ->
                        val msg = err.localizedMessage ?: "Could not create conversation."
                        _agentStatus.value = AgentRunStatus.Error(msg)
                        _bannerError.value = msg
                        return@launch
                    }.also { newId ->
                        _activeConversationId.value = newId
                    }
                }

                val currentMessages = (messagesState.value as? UiState.Success)?.data.orEmpty()

                // Save user message first
                val addUserRes = repository.addMessage(
                    userId = currentUserId,
                    conversationId = convId,
                    role = "user",
                    text = text
                )
                if (addUserRes.isFailure) {
                    val msg = addUserRes.exceptionOrNull()?.localizedMessage ?: "Failed to save message."
                    _agentStatus.value = AgentRunStatus.Error(msg)
                    _bannerError.value = msg
                    return@launch
                }

                // Fetch persistent long-term memories
                val memories = repository.getRecentMemories(currentUserId).getOrElse { emptyList() }

                // Run autonomous multi-step AI agent loop
                val result = orchestrator.runAgent(
                    userId = currentUserId,
                    userPrompt = text,
                    language = language,
                    history = currentMessages,
                    memories = memories,
                    onStepUpdate = { stepNum, toolName, detail ->
                        _agentStatus.value = AgentRunStatus.Thinking(stepNum, toolName, detail)
                    }
                )

                result.fold(
                    onSuccess = { execution ->
                        val assistantSaveRes = repository.addMessage(
                            userId = currentUserId,
                            conversationId = convId,
                            role = "assistant",
                            text = execution.finalAnswer,
                            steps = execution.steps
                        )
                        repository.updateConversationMeta(
                            userId = currentUserId,
                            conversationId = convId,
                            language = language,
                            lastMessagePreview = execution.finalAnswer
                        )
                        _agentStatus.value = AgentRunStatus.Idle
                        val msgId = assistantSaveRes.getOrNull().orEmpty()
                        if (preferences.value.autoSpeak && msgId.isNotBlank()) {
                            onAssistantReplyReady(msgId, execution.finalAnswer, language)
                        }
                    },
                    onFailure = { err ->
                        val msg = err.localizedMessage ?: "AI request failed."
                        _agentStatus.value = AgentRunStatus.Error(msg)
                        _bannerError.value = msg
                    }
                )
            } catch (e: CancellationException) {
                _agentStatus.value = AgentRunStatus.Idle
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error in sendUserMessage", e)
                val msg = e.localizedMessage ?: "Unexpected error."
                _agentStatus.value = AgentRunStatus.Error(msg)
                _bannerError.value = msg
            }
        }
    }

    fun addMemory(content: String, category: MemoryCategory) {
        viewModelScope.launch {
            val res = repository.saveMemory(
                userId = currentUserId,
                content = content,
                category = category,
                source = "user"
            )
            if (res.isFailure) {
                _bannerError.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to save memory."
            }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            val res = repository.deleteMemory(currentUserId, memoryId)
            if (res.isFailure) {
                _bannerError.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to delete memory."
            }
        }
    }

    fun showError(message: String) {
        _bannerError.value = message
    }

    fun dismissError() {
        _bannerError.value = null
        if (_agentStatus.value is AgentRunStatus.Error) {
            _agentStatus.value = AgentRunStatus.Idle
        }
    }

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private companion object {
        const val TAG = "GenieViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
