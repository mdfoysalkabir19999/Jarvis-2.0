package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.JarvisMode
import com.example.data.model.ModeCategory
import com.example.data.repository.OpenJarvisRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ModesUiState {
    data object Loading : ModesUiState
    data class Success(val modes: List<JarvisMode>) : ModesUiState
    data class Error(val message: String) : ModesUiState
}

data class ModesActionState(
    val isSaving: Boolean = false,
    val errorMessage: String? = null
)

class ModesViewModel(
    private val repository: OpenJarvisRepository,
    private val currentUserId: String
) : ViewModel() {

    private companion object {
        const val TAG = "ModesViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }

    private val _actionState = MutableStateFlow(ModesActionState())
    val actionState: StateFlow<ModesActionState> = _actionState.asStateFlow()

    val modesState: StateFlow<ModesUiState> =
        repository.observeModes(currentUserId)
            .map<List<JarvisMode>, ModesUiState> { ModesUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing modes", rootError)
                emit(ModesUiState.Error(rootError.message ?: "Failed to load custom modes."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = ModesUiState.Loading
            )

    fun saveMode(
        modeId: String? = null,
        name: String,
        description: String,
        systemPrompt: String,
        category: ModeCategory,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _actionState.update { it.copy(isSaving = true, errorMessage = null) }
            val result = repository.saveMode(
                modeId = modeId,
                name = name,
                description = description,
                systemPrompt = systemPrompt,
                category = category
            )
            result.fold(
                onSuccess = {
                    _actionState.update { it.copy(isSaving = false) }
                    onSuccess()
                },
                onFailure = { err ->
                    _actionState.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = err.localizedMessage ?: "Could not save mode."
                        )
                    }
                }
            )
        }
    }

    fun deleteMode(modeId: String) {
        viewModelScope.launch {
            repository.deleteMode(modeId).onFailure { err ->
                _actionState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Failed to delete mode.")
                }
            }
        }
    }

    fun dismissError() {
        _actionState.update { it.copy(errorMessage = null) }
    }
}
