package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.GeminiModelOption
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UserPreferences()
    )

    fun setDefaultModel(model: GeminiModelOption) {
        viewModelScope.launch {
            preferencesRepository.setDefaultModel(model)
        }
    }

    fun setAutoSpeakReplies(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoSpeakReplies(enabled)
        }
    }
}
