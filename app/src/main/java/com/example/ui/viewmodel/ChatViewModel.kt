package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.ChatMessage
import com.example.data.model.Conversation
import com.example.data.model.GeminiModelOption
import com.example.data.model.ModePreset
import com.example.data.model.StarterModes
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiRepository
import com.example.data.repository.OpenJarvisRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ConversationsUiState {
    data object Loading : ConversationsUiState
    data class Success(val conversations: List<Conversation>) : ConversationsUiState
    data class Error(val message: String) : ConversationsUiState
}

sealed interface MessagesUiState {
    data object Idle : MessagesUiState
    data object Loading : MessagesUiState
    data class Success(val messages: List<ChatMessage>) : MessagesUiState
    data class Error(val message: String) : MessagesUiState
}

data class ActiveSessionConfig(
    val conversationId: String? = null,
    val model: GeminiModelOption = GeminiModelOption.FLASH_3_8,
    val modeName: String = "Jarvis Core",
    val systemPrompt: String = StarterModes.DEFAULT_SYSTEM_PROMPT
)

data class ChatComposerState(
    val isStreaming: Boolean = false,
    val streamingText: String = "",
    val errorMessage: String? = null,
    val latestCompletedReply: String? = null
)

class ChatViewModel(
    private val repository: OpenJarvisRepository,
    private val aiRepository: AiRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val currentUserId: String
) : ViewModel() {

    private companion object {
        const val TAG = "ChatViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }

    private val _sessionConfig = MutableStateFlow(ActiveSessionConfig())
    val sessionConfig: StateFlow<ActiveSessionConfig> = _sessionConfig.asStateFlow()

    private val _composerState = MutableStateFlow(ChatComposerState())
    val composerState: StateFlow<ChatComposerState> = _composerState.asStateFlow()

    private var activeGenerationJob: Job? = null

    val userPreferences = preferencesRepository.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = com.example.data.preferences.UserPreferences()
    )

    init {
        viewModelScope.launch {
            preferencesRepository.preferencesFlow.collect { prefs ->
                if (_sessionConfig.value.conversationId == null) {
                    _sessionConfig.update { it.copy(model = prefs.defaultModel) }
                }
            }
        }
    }

    val conversationsState: StateFlow<ConversationsUiState> =
        repository.observeConversations(currentUserId)
            .map<List<Conversation>, ConversationsUiState> { ConversationsUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing conversations", rootError)
                emit(ConversationsUiState.Error(rootError.message ?: "Failed to load conversations."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = ConversationsUiState.Loading
            )

    @OptIn(ExperimentalCoroutinesApi::class)
    val messagesState: StateFlow<MessagesUiState> =
        _sessionConfig
            .map { it.conversationId }
            .flatMapLatest { convId ->
                if (convId.isNullOrBlank()) {
                    flowOf(MessagesUiState.Idle)
                } else {
                    repository.observeMessages(currentUserId, convId)
                        .map<List<ChatMessage>, MessagesUiState> { MessagesUiState.Success(it) }
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val rootError = firestoreError ?: error
                            Log.w(TAG, "Error observing messages", rootError)
                            emit(MessagesUiState.Error(rootError.message ?: "Failed to load messages."))
                        }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = MessagesUiState.Idle
            )

    fun startNewChat(
        modeName: String = "Jarvis Core",
        systemPrompt: String = StarterModes.DEFAULT_SYSTEM_PROMPT
    ) {
        activeGenerationJob?.cancel()
        _composerState.value = ChatComposerState()
        _sessionConfig.value = ActiveSessionConfig(
            conversationId = null,
            model = userPreferences.value.defaultModel,
            modeName = modeName,
            systemPrompt = systemPrompt
        )
    }

    fun selectConversation(conversation: Conversation) {
        activeGenerationJob?.cancel()
        _composerState.value = ChatComposerState()
        _sessionConfig.value = ActiveSessionConfig(
            conversationId = conversation.id,
            model = GeminiModelOption.fromModelId(conversation.modelName),
            modeName = conversation.modeName.ifBlank { "Jarvis Core" },
            systemPrompt = conversation.systemPrompt.ifBlank { StarterModes.DEFAULT_SYSTEM_PROMPT }
        )
    }

    fun applyModePreset(preset: ModePreset) {
        startNewChat(modeName = preset.name, systemPrompt = preset.systemPrompt)
    }

    fun selectModel(model: GeminiModelOption) {
        val convId = _sessionConfig.value.conversationId
        _sessionConfig.update { it.copy(model = model) }
        if (!convId.isNullOrBlank()) {
            viewModelScope.launch {
                repository.updateConversationModel(convId, model)
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            val result = repository.deleteConversation(conversationId)
            result.onFailure { err ->
                _composerState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Failed to delete conversation.")
                }
            }
            if (_sessionConfig.value.conversationId == conversationId) {
                startNewChat()
            }
        }
    }

    fun dismissError() {
        _composerState.update { it.copy(errorMessage = null) }
    }

    fun clearCompletedReplyEvent() {
        _composerState.update { it.copy(latestCompletedReply = null) }
    }

    fun sendMessage(prompt: String, imageBitmap: Bitmap? = null) {
        val trimmedPrompt = prompt.trim()
        if (trimmedPrompt.isEmpty() && imageBitmap == null) return
        if (_composerState.value.isStreaming) return

        val effectivePrompt = trimmedPrompt.ifEmpty { "Analyze this image and highlight key details." }
        val currentConfig = _sessionConfig.value
        val existingHistory = (messagesState.value as? MessagesUiState.Success)?.messages.orEmpty()

        activeGenerationJob = viewModelScope.launch {
            _composerState.value = ChatComposerState(isStreaming = true, streamingText = "")

            try {
                var convId = currentConfig.conversationId
                var isFirstTurn = false

                if (convId.isNullOrBlank()) {
                    isFirstTurn = true
                    val initialTitle = effectivePrompt.replace('\n', ' ').take(48)
                    val createResult = repository.createConversation(
                        title = initialTitle,
                        model = currentConfig.model,
                        modeName = currentConfig.modeName,
                        systemPrompt = currentConfig.systemPrompt
                    )
                    convId = createResult.getOrElse { err ->
                        _composerState.value = ChatComposerState(
                            errorMessage = err.localizedMessage ?: "Could not create conversation."
                        )
                        return@launch
                    }
                    _sessionConfig.update { it.copy(conversationId = convId) }
                }

                val appendUserResult = repository.appendMessage(
                    conversationId = convId,
                    role = "user",
                    text = effectivePrompt,
                    hasImage = imageBitmap != null,
                    modelName = currentConfig.model.modelId,
                    updatedTitle = if (isFirstTurn) effectivePrompt.replace('\n', ' ').take(48) else null
                )
                appendUserResult.onFailure { err ->
                    Log.w(TAG, "Failed to persist user message", err)
                }

                var finalReply = ""
                aiRepository.streamAssistantReply(
                    modelOption = currentConfig.model,
                    systemPrompt = currentConfig.systemPrompt,
                    history = existingHistory,
                    userPrompt = effectivePrompt,
                    imageBitmap = imageBitmap
                ).collect { partial ->
                    finalReply = partial
                    _composerState.update {
                        it.copy(isStreaming = true, streamingText = partial)
                    }
                }

                if (finalReply.isNotBlank()) {
                    repository.appendMessage(
                        conversationId = convId,
                        role = "model",
                        text = finalReply,
                        hasImage = false,
                        modelName = currentConfig.model.modelId
                    ).onFailure { err ->
                        _composerState.update {
                            it.copy(errorMessage = err.localizedMessage ?: "Failed to save reply.")
                        }
                    }
                    _composerState.value = ChatComposerState(
                        isStreaming = false,
                        streamingText = "",
                        latestCompletedReply = finalReply
                    )
                } else {
                    _composerState.value = ChatComposerState(
                        errorMessage = "Gemini returned an empty response."
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat streaming timed out", e)
                _composerState.value = ChatComposerState(
                    errorMessage = "Request timed out after 60 seconds. Please try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat generation failed", e)
                _composerState.value = ChatComposerState(
                    errorMessage = e.localizedMessage ?: "Failed to get response from Gemini."
                )
            }
        }
    }

    fun stopStreaming() {
        activeGenerationJob?.cancel()
        _composerState.update { it.copy(isStreaming = false) }
    }
}
