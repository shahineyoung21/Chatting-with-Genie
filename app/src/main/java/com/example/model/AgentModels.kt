package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AppLanguage(val code: String, val speechLocale: String) {
    AR("ar", "ar-SA"),
    EN("en", "en-US");

    companion object {
        fun fromCode(raw: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(raw, ignoreCase = true) } ?: AR
    }
}

enum class MemoryCategory(val key: String) {
    PREFERENCE("preference"),
    FACT("fact"),
    TASK("task"),
    GENERAL("general");

    companion object {
        fun fromKey(raw: String?): MemoryCategory =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: GENERAL
    }
}

@Keep
@IgnoreExtraProperties
data class AgentStep(
    val thought: String = "",
    val toolName: String = "",
    val toolInput: String = "",
    val toolOutput: String = ""
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val language: String = "ar",
    val lastMessagePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = "user",
    val text: String = "",
    val steps: List<AgentStep> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AgentMemory(
    @DocumentId val id: String = "",
    val userId: String = "",
    val content: String = "",
    val category: String = "general",
    val source: String = "user",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface AgentRunStatus {
    data object Idle : AgentRunStatus
    data class Listening(val partialTranscript: String = "") : AgentRunStatus
    data class Thinking(val stepNumber: Int, val toolName: String, val detail: String = "") : AgentRunStatus
    data class Speaking(val messageId: String) : AgentRunStatus
    data class Error(val message: String) : AgentRunStatus
}
