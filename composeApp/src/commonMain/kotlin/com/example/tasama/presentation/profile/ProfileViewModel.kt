package com.example.tasama.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tasama.domain.model.AppTheme
import com.example.tasama.domain.model.BankNotificationSource
import com.example.tasama.domain.model.Transaction
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.SettingsRepository
import com.example.tasama.domain.repository.SavingsRepository
import com.example.tasama.domain.service.ExportService
import com.example.tasama.domain.service.FileService
import kotlinx.coroutines.flow.*
import com.example.tasama.presentation.components.TransientFeedback
import kotlinx.coroutines.launch

class ProfileViewModel(
    private val authRepository: AuthRepository,
    private val savingsRepository: SavingsRepository,
    private val settingsRepository: SettingsRepository,
    private val exportService: ExportService,
    private val fileService: FileService
) : ViewModel() {
    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState = _uiState.asStateFlow()

    init {
        observeUser()
        observeSettings()
        observeSavingsSpaces()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeUser() {
        viewModelScope.launch {
            authRepository.userId.flatMapLatest { uid ->
                if (uid != null) {
                    authRepository.getUserFlow(uid).map { user -> uid to user }
                } else {
                    flowOf(null to null)
                }
            }.collect { (uid, user) ->
                if (uid != null) {
                    val isGuest = authRepository.isGuest()
                    _uiState.update {
                        it.copy(
                            userName = user?.name ?: "Guest",
                            userEmail = user?.email ?: "Guest session",
                            userId = uid,
                            userShortId = user?.shortId ?: "",
                            profilePictureUrl = user?.avatarUrl,
                            isLoading = false,
                            isGuest = isGuest
                        )
                    }
                } else {
                    // Reset state on logout
                    _uiState.update {
                        ProfileUiState(
                            theme = it.theme,
                            currency = it.currency
                        )
                    }
                }
            }
        }
    }

    private fun observeSavingsSpaces() {
        viewModelScope.launch {
            savingsRepository.getSavingsSpaces().collect { spaces ->
                _uiState.update { it.copy(savingsSpaces = spaces) }
            }
        }
    }

    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { it.copy(
                    theme = settings.theme,
                    currency = settings.currency,
                    bankNotificationImportEnabled = settings.bankNotificationImportEnabled,
                    bankNotificationSavingsSpaceId = settings.bankNotificationSavingsSpaceId,
                    bankNotificationSavingsSpaceIds = settings.bankNotificationSavingsSpaceIds,
                    bankNotificationSourcesEnabled = BankNotificationSource.entries.associate { source ->
                        source.id to (
                            settings.bankNotificationImportEnabled &&
                                (settings.bankNotificationSourcesEnabled[source.id] ?: true)
                            )
                    }
                ) }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun updateProfilePicture(url: String?, onFeedback: (TransientFeedback) -> Unit) {
        val uid = authRepository.getCurrentUserId() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdating = true) }
            authRepository.updateProfilePicture(uid, url)
            _uiState.update { it.copy(isUpdating = false) }
            onFeedback(TransientFeedback.Info(if (url == null) "Profile picture removed" else "Profile picture updated"))
        }
    }

    fun deleteProfilePicture(onFeedback: (TransientFeedback) -> Unit) {
        updateProfilePicture(null, onFeedback)
    }

    fun uploadProfilePicture(bytes: ByteArray, onFeedback: (TransientFeedback) -> Unit) {
        val uid = authRepository.getCurrentUserId() ?: return
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isUpdating = true) }
                val url = authRepository.uploadProfilePicture(uid, bytes)
                authRepository.updateProfilePicture(uid, url)
                _uiState.update { it.copy(isUpdating = false) }
                onFeedback(TransientFeedback.Info("Profile picture updated"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isUpdating = false) }
                onFeedback(TransientFeedback.Info("Failed to upload: ${e.message}"))
            }
        }
    }

    fun updateDisplayName(name: String, onFeedback: (TransientFeedback) -> Unit) {
        val uid = authRepository.getCurrentUserId() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdating = true) }
            authRepository.updateDisplayName(uid, name)
            _uiState.update { it.copy(isUpdating = false) }
            onFeedback(TransientFeedback.Info("Display name updated"))
        }
    }

    fun logout() {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            authRepository.signOut()
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun exportToExcel(onFeedback: (TransientFeedback) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val transactions = savingsRepository.getGlobalTransactions().first().map { tx ->
                Transaction(tx.id, tx.userId, tx.amount, tx.type, tx.category, tx.note, tx.timestamp)
            }
            val bytes = exportService.exportToExcel(transactions)
            
            fileService.saveAndShareFile(
                fileName = "tasama_export_excel.xlsx",
                content = bytes,
                mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            )
            
            _uiState.update { it.copy(isExporting = false) }
            onFeedback(TransientFeedback.Info("Excel exported successfully"))
        }
    }

    fun exportToPdf(onFeedback: (TransientFeedback) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            try {
                val transactions = savingsRepository.getGlobalTransactions().first().map { tx ->
                    Transaction(tx.id, tx.userId, tx.amount, tx.type, tx.category, tx.note, tx.timestamp)
                }
                val bytes = exportService.exportToPdf(transactions)
                
                fileService.saveAndShareFile(
                    fileName = "tasama_export_pdf.pdf",
                    content = bytes,
                    mimeType = "application/pdf"
                )
                _uiState.update { it.copy(isExporting = false) }
                onFeedback(TransientFeedback.Info("PDF exported successfully"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isExporting = false) }
                onFeedback(TransientFeedback.Info("Error exporting PDF: ${e.message}"))
            }
        }
    }

    fun onIdCopied(onFeedback: (TransientFeedback) -> Unit) {
        onFeedback(TransientFeedback.Copy("User ID copied"))
    }

    fun updateTheme(theme: AppTheme) {
        viewModelScope.launch {
            settingsRepository.updateTheme(theme)
            
            // Re-apply night mode if on Android to ensure window backgrounds update
            // However, the App.kt is responsible for Compose UI recomposition.
            // On Android, we might need to signal the Activity to recreate or update its UI mode
            // if we want the system status bars etc. to change immediately when switching to/from SYSTEM.
        }
    }

    fun updateCurrency(currency: String) {
        viewModelScope.launch {
            settingsRepository.updateCurrency(currency)
        }
    }

    fun updateBankNotificationImport(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val idrSpaces = _uiState.value.savingsSpaces.filter { it.currency == "IDR" }
                val selectedSpace = idrSpaces.firstOrNull {
                    it.id == _uiState.value.bankNotificationSavingsSpaceId
                } ?: idrSpaces.firstOrNull { it.isDefault }
                    ?: idrSpaces.firstOrNull()
                    ?: return@launch
                if (selectedSpace.id != _uiState.value.bankNotificationSavingsSpaceId) {
                    settingsRepository.updateBankNotificationSavingsSpaceId(selectedSpace.id)
                }
            }
            settingsRepository.updateBankNotificationImport(enabled)
        }
    }

    fun updateBankNotificationSavingsSpaceId(spaceId: String) {
        viewModelScope.launch {
            settingsRepository.updateBankNotificationSavingsSpaceId(spaceId)
        }
    }

    fun updateBankNotificationSavingsSpaceId(sourceId: String, spaceId: String) {
        viewModelScope.launch {
            settingsRepository.updateBankNotificationSavingsSpaceId(sourceId, spaceId)
        }
    }

    fun updateBankNotificationSourceEnabled(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val idrSpaces = _uiState.value.savingsSpaces.filter { it.currency == "IDR" }
                val fallbackSpace = idrSpaces.firstOrNull {
                    it.id == _uiState.value.bankNotificationSavingsSpaceId
                } ?: idrSpaces.firstOrNull { it.isDefault }
                    ?: idrSpaces.firstOrNull()
                    ?: return@launch
                if (fallbackSpace.id != _uiState.value.bankNotificationSavingsSpaceId) {
                    settingsRepository.updateBankNotificationSavingsSpaceId(fallbackSpace.id)
                }
            }
            settingsRepository.updateBankNotificationSourceEnabled(sourceId, enabled)
        }
    }
}
