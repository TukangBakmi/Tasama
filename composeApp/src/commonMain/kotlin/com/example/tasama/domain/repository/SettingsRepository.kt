package com.example.tasama.domain.repository

import com.example.tasama.domain.model.AppSettings
import com.example.tasama.domain.model.AppTheme
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun updateTheme(theme: AppTheme)
    suspend fun updateCurrency(currency: String)
    suspend fun updateNotifications(enabled: Boolean)
    suspend fun updateBankNotificationImport(enabled: Boolean)
    suspend fun updateBankNotificationSavingsSpaceId(spaceId: String?)
    suspend fun updateBankNotificationSavingsSpaceId(sourceId: String, spaceId: String?)
    suspend fun updateBankNotificationSourceEnabled(sourceId: String, enabled: Boolean)

    suspend fun updateWeatherWidgetEnabled(enabled: Boolean)
    suspend fun updateDashboardEnabled(enabled: Boolean)
    suspend fun updatePlacesEnabled(enabled: Boolean)

    // AI Undo persistent state
    suspend fun setUndoTransaction(transactionId: String?, spaceId: String?, messageId: String?, createdAt: Long?)

    // AI Selected Space
    suspend fun updateLastAiSelectedSpaceId(spaceId: String?)

    // Device ID for presence
    suspend fun getDeviceId(): String
}
