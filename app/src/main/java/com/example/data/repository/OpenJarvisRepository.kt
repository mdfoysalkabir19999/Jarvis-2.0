package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.model.ActionBrief
import com.example.data.model.BriefPriority
import com.example.data.model.ChatMessage
import com.example.data.model.Conversation
import com.example.data.model.GeminiModelOption
import com.example.data.model.JarvisMode
import com.example.data.model.ModeCategory
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class OpenJarvisRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun <T> Flow<T>.handleSnapshotErrors(uid: String, path: String): Flow<T> = catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
        }
        throw error
    }

    // --- Conversations ---

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val path = "users/$userId/conversations"
        emitAll(
            db.collection("users").document(userId).collection("conversations")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .handleSnapshotErrors(userId, path)
        )
    }

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> = flow {
        val path = "users/$userId/conversations/$conversationId/messages"
        emitAll(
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
                .handleSnapshotErrors(userId, path)
        )
    }

    suspend fun createConversation(
        title: String,
        model: GeminiModelOption,
        modeName: String,
        systemPrompt: String
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations"
        return try {
            val uid = requireUserId()
            val safeTitle = title.trim().ifBlank { "New Conversation" }.take(120)
            val safeMode = modeName.trim().ifBlank { "Jarvis Core" }.take(60)
            val safePrompt = systemPrompt.trim().take(2000)

            val docRef = db.collection("users").document(uid)
                .collection("conversations").document()
            docPath = docRef.path

            val payload = mapOf(
                "title" to safeTitle,
                "modelName" to model.modelId,
                "modeName" to safeMode,
                "systemPrompt" to safePrompt,
                "lastMessagePreview" to "",
                "messageCount" to 0L,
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

    suspend fun appendMessage(
        conversationId: String,
        role: String,
        text: String,
        hasImage: Boolean,
        modelName: String,
        updatedTitle: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            val safeText = text.trim().ifBlank { " " }.take(30000)
            val safeRole = if (role == "model") "model" else "user"
            val safeModel = modelName.trim().ifBlank { GeminiModelOption.FLASH_3_8.modelId }.take(60)

            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document()
            docPath = msgRef.path

            val msgPayload = mapOf(
                "role" to safeRole,
                "text" to safeText,
                "hasImage" to hasImage,
                "modelName" to safeModel,
                "createdAt" to FieldValue.serverTimestamp()
            )

            val convUpdates = buildMap<String, Any> {
                put("lastMessagePreview", safeText.replace('\n', ' ').take(160))
                put("messageCount", FieldValue.increment(1L))
                put("modelName", safeModel)
                put("updatedAt", FieldValue.serverTimestamp())
                if (!updatedTitle.isNullOrBlank()) {
                    put("title", updatedTitle.trim().take(120))
                }
            }

            db.runBatch { batch ->
                batch.set(msgRef, msgPayload)
                batch.update(convRef, convUpdates)
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationTitle(conversationId: String, title: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            val safeTitle = title.trim().ifBlank { "New Conversation" }.take(120)
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            docPath = convRef.path
            convRef.update(
                mapOf(
                    "title" to safeTitle,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationModel(conversationId: String, model: GeminiModelOption): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            docPath = convRef.path
            convRef.update(
                mapOf(
                    "modelName" to model.modelId,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(conversationId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank." }
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            docPath = convRef.path

            val messagesSnap = convRef.collection("messages").get().await()
            val messageRefs = messagesSnap.documents.map { it.reference }
            messageRefs.chunked(400).forEach { chunk ->
                db.runBatch { batch ->
                    chunk.forEach { batch.delete(it) }
                }.await()
            }
            convRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Jarvis Modes ---

    fun observeModes(userId: String): Flow<List<JarvisMode>> = flow {
        val path = "users/$userId/modes"
        emitAll(
            db.collection("users").document(userId).collection("modes")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        JarvisMode::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .handleSnapshotErrors(userId, path)
        )
    }

    suspend fun saveMode(
        modeId: String? = null,
        name: String,
        description: String,
        systemPrompt: String,
        category: ModeCategory
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/modes"
        return try {
            val uid = requireUserId()
            val safeName = name.trim()
            val safePrompt = systemPrompt.trim()
            require(safeName.isNotEmpty() && safeName.length <= 60) {
                "Mode name must be between 1 and 60 characters."
            }
            require(safePrompt.isNotEmpty() && safePrompt.length <= 2000) {
                "System prompt must be between 1 and 2000 characters."
            }
            val safeDesc = description.trim().take(200)

            val modesCollection = db.collection("users").document(uid).collection("modes")
            if (modeId.isNullOrBlank()) {
                val docRef = modesCollection.document()
                docPath = docRef.path
                docRef.set(
                    mapOf(
                        "name" to safeName,
                        "description" to safeDesc,
                        "systemPrompt" to safePrompt,
                        "category" to category.name,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val docRef = modesCollection.document(modeId)
                docPath = docRef.path
                docRef.update(
                    mapOf(
                        "name" to safeName,
                        "description" to safeDesc,
                        "systemPrompt" to safePrompt,
                        "category" to category.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, if (modeId.isNullOrBlank()) OperationType.CREATE else OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMode(modeId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/modes/$modeId"
        return try {
            val uid = requireUserId()
            require(modeId.isNotBlank()) { "Mode ID cannot be blank." }
            val docRef = db.collection("users").document(uid).collection("modes").document(modeId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Action Briefs ---

    fun observeBriefs(userId: String): Flow<List<ActionBrief>> = flow {
        val path = "users/$userId/briefs"
        emitAll(
            db.collection("users").document(userId).collection("briefs")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ActionBrief::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .handleSnapshotErrors(userId, path)
        )
    }

    suspend fun createBrief(
        title: String,
        summary: String,
        priority: BriefPriority,
        steps: List<String>
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/briefs"
        return try {
            val uid = requireUserId()
            val safeTitle = title.trim().ifBlank { "Action Brief" }.take(120)
            val safeSummary = summary.trim().ifBlank { "Generated action plan" }.take(1500)
            val safeSteps = steps.map { it.trim().take(240) }.filter { it.isNotEmpty() }.take(20)
            require(safeSteps.isNotEmpty()) { "Brief must contain at least one action step." }

            val docRef = db.collection("users").document(uid).collection("briefs").document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "title" to safeTitle,
                    "summary" to safeSummary,
                    "priority" to priority.name,
                    "steps" to safeSteps,
                    "completedIndices" to emptyList<Long>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateBriefCompletedSteps(briefId: String, completedIndices: List<Long>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/briefs/$briefId"
        return try {
            val uid = requireUserId()
            require(briefId.isNotBlank()) { "Brief ID cannot be blank." }
            val docRef = db.collection("users").document(uid).collection("briefs").document(briefId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "completedIndices" to completedIndices.distinct().sorted().take(20),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteBrief(briefId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/briefs/$briefId"
        return try {
            val uid = requireUserId()
            require(briefId.isNotBlank()) { "Brief ID cannot be blank." }
            val docRef = db.collection("users").document(uid).collection("briefs").document(briefId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
