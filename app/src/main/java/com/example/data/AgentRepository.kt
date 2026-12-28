package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.AgentMemory
import com.example.model.AgentStep
import com.example.model.AppLanguage
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.MemoryCategory
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AgentRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {

    private fun verifyUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user operation." }
        return uid
    }

    fun observeConversations(userId: String): Flow<List<Conversation>> =
        db.collection("users").document(userId)
            .collection("conversations")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    Conversation::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> =
        db.collection("users").document(userId)
            .collection("conversations").document(conversationId)
            .collection("messages")
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    ChatMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    fun observeMemories(userId: String): Flow<List<AgentMemory>> =
        db.collection("users").document(userId)
            .collection("memories")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    AgentMemory::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }

    suspend fun getRecentMemories(userId: String, limit: Long = 20L): Result<List<AgentMemory>> {
        val path = "users/$userId/memories"
        return try {
            verifyUserId(userId)
            val snapshot = db.collection("users").document(userId)
                .collection("memories")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(limit)
                .get()
                .await()
            val items = snapshot.toObjects(
                AgentMemory::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            Result.success(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun createConversation(
        userId: String,
        title: String,
        language: AppLanguage,
        initialPreview: String = ""
    ): Result<String> {
        var docPath = "users/$userId/conversations"
        return try {
            val uid = verifyUserId(userId)
            val cleanTitle = title.trim().ifBlank {
                if (language == AppLanguage.AR) "محادثة جديدة" else "New Chat"
            }.take(120)
            val cleanPreview = initialPreview.trim().take(300)
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "language" to language.code,
                "lastMessagePreview" to cleanPreview,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationMeta(
        userId: String,
        conversationId: String,
        title: String? = null,
        language: AppLanguage? = null,
        lastMessagePreview: String? = null
    ): Result<Unit> {
        val docPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = verifyUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            title?.trim()?.takeIf { it.isNotEmpty() }?.let { updates["title"] = it.take(120) }
            language?.let { updates["language"] = it.code }
            lastMessagePreview?.let { updates["lastMessagePreview"] = it.trim().take(300) }
            db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
        val docPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = verifyUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            val messages = convRef.collection("messages").get().await()
            val batch = db.batch()
            for (msg in messages.documents) {
                batch.delete(msg.reference)
            }
            batch.delete(convRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addMessage(
        userId: String,
        conversationId: String,
        role: String,
        text: String,
        steps: List<AgentStep> = emptyList()
    ): Result<String> {
        var docPath = "users/$userId/conversations/$conversationId/messages"
        return try {
            val uid = verifyUserId(userId)
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            require(role == "user" || role == "assistant") { "Invalid role: $role" }
            val cleanText = text.trim().take(20000)
            require(cleanText.isNotEmpty()) { "Message text cannot be empty." }

            val boundedSteps = steps.take(10).map { step ->
                mapOf(
                    "thought" to step.thought.take(1000),
                    "toolName" to step.toolName.take(64),
                    "toolInput" to step.toolInput.take(1000),
                    "toolOutput" to step.toolOutput.take(2000)
                )
            }

            val docRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
                .collection("messages").document()
            docPath = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "conversationId" to conversationId,
                "role" to role,
                "text" to cleanText,
                "steps" to boundedSteps,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveMemory(
        userId: String,
        content: String,
        category: MemoryCategory = MemoryCategory.GENERAL,
        source: String = "user"
    ): Result<String> {
        var docPath = "users/$userId/memories"
        return try {
            val uid = verifyUserId(userId)
            val cleanContent = content.trim().take(1000)
            require(cleanContent.isNotEmpty()) { "Memory content cannot be empty." }
            val validSource = if (source == "agent") "agent" else "user"

            val docRef = db.collection("users").document(uid)
                .collection("memories").document()
            docPath = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "content" to cleanContent,
                "category" to category.key,
                "source" to validSource,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMemory(
        userId: String,
        memoryId: String,
        content: String,
        category: MemoryCategory
    ): Result<Unit> {
        val docPath = "users/$userId/memories/$memoryId"
        return try {
            val uid = verifyUserId(userId)
            require(memoryId.isNotBlank()) { "Memory ID cannot be blank." }
            val cleanContent = content.trim().take(1000)
            require(cleanContent.isNotEmpty()) { "Memory content cannot be empty." }

            db.collection("users").document(uid)
                .collection("memories").document(memoryId)
                .update(
                    mapOf(
                        "content" to cleanContent,
                        "category" to category.key,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
        val docPath = "users/$userId/memories/$memoryId"
        return try {
            val uid = verifyUserId(userId)
            require(memoryId.isNotBlank()) { "Memory ID cannot be blank." }
            db.collection("users").document(uid)
                .collection("memories").document(memoryId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
