package com.example.tasama.domain.model

enum class AppTheme {
    SYSTEM, LIGHT, DARK
}

enum class BankNotificationSource(val id: String, val displayName: String) {
    MY_BCA("mybca", "myBCA"),
    BCA_MOBILE("bca_mobile", "BCA mobile"),
    BLU("blu", "blu")
}

data class AppSettings(
    val theme: AppTheme = AppTheme.SYSTEM,
    val currency: String = "IDR",
    val notificationsEnabled: Boolean = true,
    
    val weatherWidgetEnabled: Boolean = true,
    val dashboardEnabled: Boolean = true,
    val placesEnabled: Boolean = true,

    // AI Undo persistent state
    val undoTransactionId: String? = null,
    val undoSpaceId: String? = null,
    val undoMessageId: String? = null,
    val undoCreatedAt: Long? = null,

    // AI Selected Space
    val lastAiSelectedSpaceId: String? = null,

    // Optional Android bank notification import
    val bankNotificationImportEnabled: Boolean = false,
    val bankNotificationSavingsSpaceId: String? = null,
    val bankNotificationSavingsSpaceIds: Map<String, String> = emptyMap(),
    val bankNotificationSourcesEnabled: Map<String, Boolean> = emptyMap()
)
