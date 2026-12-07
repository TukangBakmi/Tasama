package com.example.tasama.presentation.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tasama.domain.model.AppSettings
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.ChatRepository
import com.example.tasama.domain.repository.PresenceRepository
import com.example.tasama.domain.repository.SavingsRepository
import com.example.tasama.domain.repository.SettingsRepository
import com.example.tasama.presentation.components.TransientFeedback
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class AuthState {
    data object Loading : AuthState()
    data class Authenticated(val isGuest: Boolean) : AuthState()
    data object Unauthenticated : AuthState()
}

class MainViewModel(
    private val authRepository: AuthRepository,
    private val chatRepository: ChatRepository,
    private val savingsRepository: SavingsRepository,
    private val presenceRepository: PresenceRepository,
    private val aiChatRepository: com.example.tasama.domain.repository.AIChatRepository,
    settingsRepository: SettingsRepository
) : ViewModel() {
    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    init {
        observeAuthState()
    }

    fun setForeground(isForeground: Boolean) {
        val uid = authRepository.getCurrentUserId()
        if (uid != null) {
            presenceRepository.setForeground(uid, isForeground)
        }
    }

    private fun observeAuthState() {
        viewModelScope.launch {
            authRepository.userId.collectLatest { uid ->
                if (uid != null) {
                    presenceRepository.startMonitoring(uid)
                } else {
                    presenceRepository.stopMonitoring()
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val authState: StateFlow<AuthState> = authRepository.userId
        .mapLatest { uid ->
            if (uid != null) {
                AuthState.Authenticated(isGuest = authRepository.isGuest())
            } else {
                AuthState.Unauthenticated
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AuthState.Loading
        )

    val hasPendingSavingsInvitations: StateFlow<Boolean> = savingsRepository.getMyInvitations()
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _transientFeedback = MutableStateFlow<TransientFeedback?>(null)
    val transientFeedback: StateFlow<TransientFeedback?> = _transientFeedback.asStateFlow()

    private var feedbackJob: Job? = null

    fun showTransientFeedback(feedback: TransientFeedback) {
        feedbackJob?.cancel()
        _transientFeedback.value = feedback
        feedbackJob = viewModelScope.launch {
            delay(3000)
            _transientFeedback.value = null
        }
    }

    fun hideTransientFeedback() {
        feedbackJob?.cancel()
        _transientFeedback.value = null
    }

    fun restoreMessages(feedback: TransientFeedback.UndoDelete) {
        viewModelScope.launch {
            try {
                if (feedback.channelId != null) {
                    // Regular Chat
                    chatRepository.restoreMessages(feedback.channelId, feedback.messageIds)
                } else {
                    // AI Chat
                    if (feedback.messages.isNotEmpty()) {
                        aiChatRepository.restoreMessages(feedback.messages)
                    }
                }
                hideTransientFeedback()
            } catch (_: Exception) {
            }
        }
    }
}
