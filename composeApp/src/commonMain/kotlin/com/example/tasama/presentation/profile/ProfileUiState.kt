package com.example.tasama.presentation.profile

import com.example.tasama.domain.model.AppTheme
import com.example.tasama.domain.model.SavingsSpace

data class ProfileUiState(
    val userName: String = "",
    val userEmail: String = "",
    val userId: String = "",
    val userShortId: String = "",
    val profilePictureUrl: String? = null,
    val currency: String = "IDR",
    val theme: AppTheme = AppTheme.SYSTEM,
    val isExporting: Boolean = false,
    val isLoading: Boolean = false,
    val isUpdating: Boolean = false,
    val error: String? = null,
    val isGuest: Boolean = false,
    val savingsSpaces: List<SavingsSpace> = emptyList(),
    val bankNotificationImportEnabled: Boolean = false,
    val bankNotificationSavingsSpaceId: String? = null,
    val bankNotificationSavingsSpaceIds: Map<String, String> = emptyMap(),
    val bankNotificationSourcesEnabled: Map<String, Boolean> = emptyMap()
)
