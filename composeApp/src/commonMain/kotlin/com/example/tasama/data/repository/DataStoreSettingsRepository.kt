package com.example.tasama.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import com.example.tasama.domain.model.AppSettings
import com.example.tasama.domain.model.AppTheme
import com.example.tasama.domain.model.BankNotificationSource
import com.example.tasama.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>
) : SettingsRepository {

    private object PreferencesKeys {
        val THEME = stringPreferencesKey("theme")
        val CURRENCY = stringPreferencesKey("currency")
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        
        val WEATHER_WIDGET_ENABLED = booleanPreferencesKey("weather_widget_enabled")
        val DASHBOARD_ENABLED = booleanPreferencesKey("dashboard_enabled")
        val PLACES_ENABLED = booleanPreferencesKey("places_enabled")
        
        val UNDO_TRANSACTION_ID = stringPreferencesKey("undo_transaction_id")
        val UNDO_SPACE_ID = stringPreferencesKey("undo_space_id")
        val UNDO_MESSAGE_ID = stringPreferencesKey("undo_message_id")
        val UNDO_CREATED_AT = longPreferencesKey("undo_created_at")
        val LAST_AI_SELECTED_SPACE_ID = stringPreferencesKey("last_ai_selected_space_id")
        val BANK_NOTIFICATION_IMPORT_ENABLED = booleanPreferencesKey("bank_notification_import_enabled")
        val BANK_NOTIFICATION_SAVINGS_SPACE_ID = stringPreferencesKey("bank_notification_savings_space_id")
        fun bankNotificationSavingsSpaceKey(sourceId: String) =
            stringPreferencesKey("bank_notification_savings_space_$sourceId")
        fun bankNotificationSourceEnabledKey(sourceId: String) =
            booleanPreferencesKey("bank_notification_source_enabled_$sourceId")
        val DEVICE_ID = stringPreferencesKey("device_id")
    }

    override val settings: Flow<AppSettings> = dataStore.data.map { preferences ->
        AppSettings(
            theme = AppTheme.valueOf(preferences[PreferencesKeys.THEME] ?: AppTheme.SYSTEM.name),
            currency = preferences[PreferencesKeys.CURRENCY] ?: "IDR",
            notificationsEnabled = preferences[PreferencesKeys.NOTIFICATIONS] ?: true,
            weatherWidgetEnabled = preferences[PreferencesKeys.WEATHER_WIDGET_ENABLED] ?: true,
            dashboardEnabled = preferences[PreferencesKeys.DASHBOARD_ENABLED] ?: true,
            placesEnabled = preferences[PreferencesKeys.PLACES_ENABLED] ?: true,
            undoTransactionId = preferences[PreferencesKeys.UNDO_TRANSACTION_ID],
            undoSpaceId = preferences[PreferencesKeys.UNDO_SPACE_ID],
            undoMessageId = preferences[PreferencesKeys.UNDO_MESSAGE_ID],
            undoCreatedAt = preferences[PreferencesKeys.UNDO_CREATED_AT],
            lastAiSelectedSpaceId = preferences[PreferencesKeys.LAST_AI_SELECTED_SPACE_ID],
            bankNotificationImportEnabled = preferences[PreferencesKeys.BANK_NOTIFICATION_IMPORT_ENABLED] ?: false,
            bankNotificationSavingsSpaceId = preferences[PreferencesKeys.BANK_NOTIFICATION_SAVINGS_SPACE_ID],
            bankNotificationSavingsSpaceIds = BankNotificationSource.entries.mapNotNull { source ->
                preferences[PreferencesKeys.bankNotificationSavingsSpaceKey(source.id)]
                    ?.let { source.id to it }
            }.toMap(),
            bankNotificationSourcesEnabled = BankNotificationSource.entries.mapNotNull { source ->
                preferences[PreferencesKeys.bankNotificationSourceEnabledKey(source.id)]
                    ?.let { source.id to it }
            }.toMap()
        )
    }

    override suspend fun updateTheme(theme: AppTheme) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME] = theme.name
        }
    }

    override suspend fun updateCurrency(currency: String) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CURRENCY] = currency
        }
    }

    override suspend fun updateNotifications(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.NOTIFICATIONS] = enabled
        }
    }

    override suspend fun updateBankNotificationImport(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.BANK_NOTIFICATION_IMPORT_ENABLED] = enabled }
    }

    override suspend fun updateBankNotificationSavingsSpaceId(spaceId: String?) {
        dataStore.edit { preferences ->
            if (spaceId == null) preferences.remove(PreferencesKeys.BANK_NOTIFICATION_SAVINGS_SPACE_ID)
            else preferences[PreferencesKeys.BANK_NOTIFICATION_SAVINGS_SPACE_ID] = spaceId
        }
    }

    override suspend fun updateBankNotificationSavingsSpaceId(sourceId: String, spaceId: String?) {
        if (BankNotificationSource.entries.none { it.id == sourceId }) return
        val key = PreferencesKeys.bankNotificationSavingsSpaceKey(sourceId)
        dataStore.edit { preferences ->
            if (spaceId == null) preferences.remove(key)
            else preferences[key] = spaceId
        }
    }

    override suspend fun updateBankNotificationSourceEnabled(sourceId: String, enabled: Boolean) {
        if (BankNotificationSource.entries.none { it.id == sourceId }) return
        dataStore.edit { preferences ->
            val previousGlobalState =
                preferences[PreferencesKeys.BANK_NOTIFICATION_IMPORT_ENABLED] ?: false
            BankNotificationSource.entries.forEach { source ->
                val sourceKey = PreferencesKeys.bankNotificationSourceEnabledKey(source.id)
                if (preferences[sourceKey] == null) {
                    preferences[sourceKey] = previousGlobalState
                }
            }

            preferences[PreferencesKeys.bankNotificationSourceEnabledKey(sourceId)] = enabled
            preferences[PreferencesKeys.BANK_NOTIFICATION_IMPORT_ENABLED] =
                BankNotificationSource.entries.any { source ->
                    preferences[PreferencesKeys.bankNotificationSourceEnabledKey(source.id)] == true
                }
        }
    }

    override suspend fun updateWeatherWidgetEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.WEATHER_WIDGET_ENABLED] = enabled }
    }

    override suspend fun updateDashboardEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.DASHBOARD_ENABLED] = enabled }
    }

    override suspend fun updatePlacesEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.PLACES_ENABLED] = enabled }
    }

    override suspend fun setUndoTransaction(
        transactionId: String?,
        spaceId: String?,
        messageId: String?,
        createdAt: Long?
    ) {
        dataStore.edit { preferences ->
            if (transactionId == null) preferences.remove(PreferencesKeys.UNDO_TRANSACTION_ID)
            else preferences[PreferencesKeys.UNDO_TRANSACTION_ID] = transactionId

            if (spaceId == null) preferences.remove(PreferencesKeys.UNDO_SPACE_ID)
            else preferences[PreferencesKeys.UNDO_SPACE_ID] = spaceId

            if (messageId == null) preferences.remove(PreferencesKeys.UNDO_MESSAGE_ID)
            else preferences[PreferencesKeys.UNDO_MESSAGE_ID] = messageId

            if (createdAt == null) preferences.remove(PreferencesKeys.UNDO_CREATED_AT)
            else preferences[PreferencesKeys.UNDO_CREATED_AT] = createdAt
        }
    }

    override suspend fun updateLastAiSelectedSpaceId(spaceId: String?) {
        dataStore.edit { preferences ->
            if (spaceId == null) preferences.remove(PreferencesKeys.LAST_AI_SELECTED_SPACE_ID)
            else preferences[PreferencesKeys.LAST_AI_SELECTED_SPACE_ID] = spaceId
        }
    }

    override suspend fun getDeviceId(): String {
        return dataStore.edit { preferences ->
            if (preferences[PreferencesKeys.DEVICE_ID] == null) {
                preferences[PreferencesKeys.DEVICE_ID] =
                    (1..16).map { "0123456789abcdef".random() }.joinToString("")
            }
        }.let { it[PreferencesKeys.DEVICE_ID] ?: "" }
    }
}
