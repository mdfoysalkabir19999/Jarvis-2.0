package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.ActionBrief
import com.example.data.repository.AiRepository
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

sealed interface BriefsUiState {
    data object Loading : BriefsUiState
    data class Success(val briefs: List<ActionBrief>) : BriefsUiState
    data class Error(val message: String) : BriefsUiState
}

data class BriefGeneratorState(
    val isGenerating: Boolean = false,
    val errorMessage: String? = null
)

class BriefsViewModel(
    private val repository: OpenJarvisRepository,
    private val aiRepository: AiRepository,
    private val currentUserId: String
) : ViewModel() {

    private companion object {
        const val TAG = "BriefsViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }

    private val _generatorState = MutableStateFlow(BriefGeneratorState())
    val generatorState: StateFlow<BriefGeneratorState> = _generatorState.asStateFlow()

    val briefsState: StateFlow<BriefsUiState> =
        repository.observeBriefs(currentUserId)
            .map<List<ActionBrief>, BriefsUiState> { BriefsUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing briefs", rootError)
                emit(BriefsUiState.Error(rootError.message ?: "Failed to load action briefs."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = BriefsUiState.Loading
            )

    fun generateAndSaveBrief(goalOrNotes: String, imageBitmap: Bitmap? = null, onSuccess: () -> Unit) {
        val trimmed = goalOrNotes.trim()
        if (trimmed.isEmpty() && imageBitmap == null) {
            _generatorState.update { it.copy(errorMessage = "Enter a goal, notes, or attach a photo first.") }
            return
        }
        val effectiveInput = trimmed.ifEmpty { "Extract an actionable plan from this image." }

        viewModelScope.launch {
            _generatorState.value = BriefGeneratorState(isGenerating = true)
            val generated = aiRepository.generateStructuredBrief(effectiveInput, imageBitmap)
            generated.fold(
                onSuccess = { payload ->
                    val saved = repository.createBrief(
                        title = payload.title,
                        summary = payload.summary,
                        priority = payload.priority,
                        steps = payload.steps
                    )
                    saved.fold(
                        onSuccess = {
                            _generatorState.value = BriefGeneratorState(isGenerating = false)
                            onSuccess()
                        },
                        onFailure = { err ->
                            _generatorState.value = BriefGeneratorState(
                                isGenerating = false,
                                errorMessage = err.localizedMessage ?: "Failed to save brief."
                            )
                        }
                    )
                },
                onFailure = { err ->
                    _generatorState.value = BriefGeneratorState(
                        isGenerating = false,
                        errorMessage = err.localizedMessage ?: "Brief generation failed."
                    )
                }
            )
        }
    }

    fun toggleStep(brief: ActionBrief, stepIndex: Int) {
        val target = stepIndex.toLong()
        val updated = if (target in brief.completedIndices) {
            brief.completedIndices - target
        } else {
            brief.completedIndices + target
        }
        viewModelScope.launch {
            repository.updateBriefCompletedSteps(brief.id, updated).onFailure { err ->
                _generatorState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Failed to update step.")
                }
            }
        }
    }

    fun deleteBrief(briefId: String) {
        viewModelScope.launch {
            repository.deleteBrief(briefId).onFailure { err ->
                _generatorState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Failed to delete brief.")
                }
            }
        }
    }

    fun dismissError() {
        _generatorState.update { it.copy(errorMessage = null) }
    }
}
