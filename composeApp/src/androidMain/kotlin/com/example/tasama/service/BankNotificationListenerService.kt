package com.example.tasama.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.tasama.domain.model.SavingsTransaction
import com.example.tasama.domain.model.TransactionType
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.SavingsRepository
import com.example.tasama.domain.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.security.MessageDigest

class BankNotificationListenerService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in SUPPORTED_BANK_PACKAGES) return

        val extras = sbn.notification.extras ?: return
        val text = listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        ).filterNotNull().joinToString(" ")
        val parsed = parseSuccessfulTransaction(text) ?: return
        val transactionId = createTransactionId(sbn)

        scope.launch {
            try {
                val settingsRepository = GlobalContext.get().get<SettingsRepository>()
                val savingsRepository = GlobalContext.get().get<SavingsRepository>()
                val authRepository = GlobalContext.get().get<AuthRepository>()
                val settings = settingsRepository.settings.first()
                if (!settings.bankNotificationImportEnabled) return@launch
                val uid = authRepository.getCurrentUserId() ?: return@launch
                val targetId = settings.bankNotificationSavingsSpaceId ?: return@launch
                val targetSpace = savingsRepository.getSavingsSpaces().first()
                    .firstOrNull { it.id == targetId && it.currency == "IDR" }
                    ?: return@launch

                savingsRepository.addTransaction(
                    targetSpace.id,
                    SavingsTransaction(
                        id = transactionId,
                        spaceId = targetSpace.id,
                        userId = uid,
                        userName = authRepository.getUserName(uid) ?: "You",
                        amount = parsed.amount,
                        currency = "IDR",
                        type = parsed.type,
                        note = "Imported from ${BANK_DISPLAY_NAMES[sbn.packageName] ?: "bank"}",
                        category = "Other",
                        sourcePackage = sbn.packageName,
                        timestamp = sbn.postTime
                    )
                )
            } catch (error: Exception) {
                // Do not log notification contents; they can contain sensitive account details.
                Log.w(TAG, "Could not import a bank notification", error)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun createTransactionId(sbn: StatusBarNotification): String {
        val input = "${sbn.packageName}|${sbn.key}|${sbn.postTime}"
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray())
            .take(16)
            .joinToString("") { byte -> "%02x".format(byte) }
        return "bank_$hash"
    }

    private fun parseSuccessfulTransaction(text: String): ParsedTransaction? {
        val normalized = text.lowercase()
        if (FAILURE_WORDS.any { it in normalized } || OTP_WORDS.any { it in normalized }) return null
        if (SUCCESS_WORDS.none { it in normalized }) return null

        val amountText = RUPIAH_AMOUNT.find(text)?.groupValues?.getOrNull(1) ?: return null
        val amount = amountText.filter(Char::isDigit).toLongOrNull()?.takeIf { it > 0L } ?: return null

        val incoming = INCOMING_WORDS.any { it.containsMatchIn(normalized) }
        val outgoing = OUTGOING_WORDS.any { it.containsMatchIn(normalized) }
        if (incoming == outgoing) return null

        return ParsedTransaction(
            amount = amount,
            type = if (incoming) TransactionType.INCOME else TransactionType.EXPENSE
        )
    }

    private data class ParsedTransaction(
        val amount: Long,
        val type: TransactionType
    )

    private companion object {
        const val TAG = "TasamaBankImport"
        val SUPPORTED_BANK_PACKAGES = setOf("com.bca", "com.bcadigital.blu")
        val BANK_DISPLAY_NAMES = mapOf(
            "com.bca" to "BCA mobile",
            "com.bcadigital.blu" to "blu"
        )
        val SUCCESS_WORDS = listOf("berhasil", "sukses", "success", "completed")
        val FAILURE_WORDS = listOf("gagal", "failed", "failure", "pending", "dibatalkan", "cancelled")
        val OTP_WORDS = listOf("otp", "kode verifikasi", "verification code")
        val RUPIAH_AMOUNT = Regex("(?i)rp\\.?\\s*([0-9][0-9.,]*)")
        val INCOMING_WORDS = listOf(
            Regex("\\bmasuk\\b"),
            Regex("\\bditerima\\b"),
            Regex("\\bmenerima\\b"),
            Regex("\\bkredit\\b"),
            Regex("\\bcredit\\b"),
            Regex("\\breceived\\b"),
            Regex("\\bincoming\\b"),
            Regex("\\bcr\\b")
        )
        val OUTGOING_WORDS = listOf(
            Regex("\\bkeluar\\b"),
            Regex("\\bdebit\\b"),
            Regex("\\bdebet\\b"),
            Regex("\\bpembayaran\\b"),
            Regex("\\bpembelian\\b"),
            Regex("\\bbayar\\b"),
            Regex("\\bpurchase\\b"),
            Regex("\\bpaid\\b"),
            Regex("\\bwithdrawal\\b"),
            Regex("\\btransfer ke\\b"),
            Regex("\\bdr\\b"),
            Regex("\\bdb\\b")
        )
    }
}
