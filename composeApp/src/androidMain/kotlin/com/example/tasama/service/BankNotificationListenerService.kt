package com.example.tasama.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.tasama.MainActivity
import com.example.tasama.R
import com.example.tasama.domain.model.BankNotificationSource
import com.example.tasama.domain.model.SavingsTransaction
import com.example.tasama.domain.model.TransactionType
import com.example.tasama.domain.repository.AddTransactionResult
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.SavingsRepository
import com.example.tasama.domain.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.security.MessageDigest

class BankNotificationListenerService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var importSettingsJob: Job? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
        importSettingsJob?.cancel()
        importSettingsJob = scope.launch {
            try {
                val settingsRepository = GlobalContext.get().get<SettingsRepository>()
                settingsRepository.settings
                    .map { it.bankNotificationImportEnabled }
                    .distinctUntilChanged()
                    .collect { enabled ->
                        if (enabled) importRecentActiveNotifications()
                    }
            } catch (error: Exception) {
                Log.w(TAG, "Could not watch bank import setting", error)
            }
        }
    }

    private fun importRecentActiveNotifications() {
        val now = System.currentTimeMillis()
        val notifications = try {
            activeNotifications.orEmpty()
        } catch (error: Exception) {
            Log.w(TAG, "Could not inspect active notifications", error)
            return
        }

        // Replay only recent visible bank alerts after the user enables import.
        notifications
            .asSequence()
            .filter { it.packageName in SUPPORTED_BANK_PACKAGES }
            .filter { (now - it.postTime) in 0L..MAX_ACTIVE_NOTIFICATION_AGE_MS }
            .forEach(::processNotification)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        processNotification(sbn)
    }

    private fun processNotification(sbn: StatusBarNotification) {
        if (sbn.packageName !in SUPPORTED_BANK_PACKAGES) return
        val bankName = BANK_DISPLAY_NAMES[sbn.packageName] ?: "bank"
        Log.d(TAG, "Received a supported notification from " + bankName)

        scope.launch {
            val settings = try {
                GlobalContext.get().get<SettingsRepository>().settings.first()
            } catch (error: Exception) {
                Log.e(TAG, "Could not read bank import settings", error)
                return@launch
            }
            if (!settings.bankNotificationImportEnabled) {
                Log.d(TAG, "Skipped bank alert because imports are switched off")
                return@launch
            }

            val sourceId = BANK_SOURCE_IDS[sbn.packageName] ?: return@launch
            if (settings.bankNotificationSourcesEnabled[sourceId] == false) {
                Log.d(TAG, "Skipped bank alert because this bank is disabled")
                return@launch
            }

            val messages = notificationTexts(sbn.notification)
            val notificationTransactions = messages
                .mapNotNull { message ->
                    parseSuccessfulTransaction(message)?.let { message to it }
                }
                .distinctBy { (message, _) -> createTransactionId(sbn, message) }
            Log.d(
                TAG,
                "Read " + messages.size + " text fields and parsed " +
                    notificationTransactions.size + " transaction(s)"
            )

            if (notificationTransactions.isEmpty()) {
                val unrecognized = messages.firstOrNull(::looksLikeBankTransaction)
                if (unrecognized != null) {
                    Log.w(TAG, "Could not parse a transaction notification from " + bankName)
                    showImportResult(
                                transactionId = createTransactionId(sbn, unrecognized),
                        success = false,
                        message = "Format transaksi dari " + bankName +
                            " belum dikenali. Catat transaksi ini secara manual di Savings."
                    )
                }
                return@launch
            }

            val savingsRepository = try {
                GlobalContext.get().get<SavingsRepository>()
            } catch (error: Exception) {
                Log.e(TAG, "Could not access the savings repository", error)
                notifyFailureForTransactions(
                    sbn,
                    notificationTransactions,
                    "Tasama gagal mengakses Savings. Buka kembali aplikasi lalu coba lagi."
                )
                return@launch
            }
            val authRepository = GlobalContext.get().get<AuthRepository>()
            val uid = try {
                authRepository.getCurrentUserId()
            } catch (_: Exception) {
                null
            }
            if (uid == null) {
                notifyFailureForTransactions(
                    sbn,
                    notificationTransactions,
                    "Masuk kembali ke Tasama untuk menyimpan transaksi dari " + bankName + "."
                )
                return@launch
            }

            val targetId = settings.bankNotificationSavingsSpaceIds[sourceId]
                ?: settings.bankNotificationSavingsSpaceId
            if (targetId == null) {
                notifyFailureForTransactions(
                    sbn,
                    notificationTransactions,
                    "Pilih Savings ber-IDR di Profile sebagai tujuan impor."
                )
                return@launch
            }

            val targetSpace = try {
                savingsRepository.getSavingsSpaces().first()
                    .firstOrNull { it.id == targetId && it.currency == "IDR" }
            } catch (error: Exception) {
                Log.e(TAG, "Could not find the selected savings space", error)
                null
            }
            if (targetSpace == null) {
                notifyFailureForTransactions(
                    sbn,
                    notificationTransactions,
                    "Tujuan Savings IDR tidak ditemukan. Pilih ulang tujuan impor di Profile."
                )
                return@launch
            }

            val userName = try {
                authRepository.getUserName(uid)
            } catch (_: Exception) {
                null
            } ?: "You"

            notificationTransactions.forEach { (message, parsed) ->
                val transactionId = createTransactionId(sbn, message)
                val transactionKind = if (parsed.type == TransactionType.INCOME) {
                    "Pemasukan"
                } else {
                    "Pengeluaran"
                }
                val addResult = try {
                    savingsRepository.addTransaction(
                        targetSpace.id,
                        SavingsTransaction(
                            id = transactionId,
                            spaceId = targetSpace.id,
                            userId = uid,
                            userName = userName,
                            amount = parsed.amount,
                            currency = "IDR",
                            type = parsed.type,
                            note = "Imported from " + bankName,
                            category = parsed.category,
                            sourcePackage = sbn.packageName,
                            timestamp = sbn.postTime
                        )
                    )
                } catch (error: Exception) {
                    Log.e(TAG, "Could not save a bank transaction from " + bankName, error)
                    showImportResult(
                        transactionId = transactionId,
                        success = false,
                        message = "Transaksi dari " + bankName +
                            " gagal disimpan. Periksa koneksi dan tujuan Savings."
                    )
                    return@forEach
                }

                when (addResult) {
                    AddTransactionResult.ADDED -> {
                        Log.i(TAG, "Recorded a bank transaction from " + bankName)
                        showImportResult(
                            transactionId = transactionId,
                            success = true,
                            message = transactionKind + " dari " + bankName +
                                " berhasil disimpan ke " + targetSpace.name + "."
                        )
                    }
                    AddTransactionResult.ALREADY_EXISTS -> {
                        Log.i(TAG, "Skipped an already recorded bank transaction")
                        showImportResult(
                            transactionId = transactionId,
                            success = true,
                            message = "Transaksi ini sudah tercatat di " + targetSpace.name +
                                "; tidak ada duplikasi yang dibuat.",
                            title = "Transaksi sudah tercatat"
                        )
                    }
                    AddTransactionResult.NOT_AUTHENTICATED -> {
                        showImportResult(
                            transactionId = transactionId,
                            success = false,
                            message = "Masuk kembali ke Tasama untuk menyimpan transaksi dari " +
                                bankName + "."
                        )
                    }
                }
            }
        }
    }

    private fun notifyFailureForTransactions(
        sbn: StatusBarNotification,
        transactions: List<Pair<String, ParsedTransaction>>,
        message: String
    ) {
        transactions.forEach { (notificationText, _) ->
            showImportResult(
                transactionId = createTransactionId(sbn, notificationText),
                success = false,
                message = message
            )
        }
    }

    private fun showImportResult(
        transactionId: String,
        success: Boolean,
        message: String,
        title: String? = null
    ) {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Cannot show import result because Tasama notifications are not allowed")
            return
        }

        val notificationManager = getSystemService(NotificationManager::class.java)
        if (!notificationManager.areNotificationsEnabled()) {
            Log.w(TAG, "Cannot show import result because app notifications are disabled")
            return
        }

        if (notificationManager.getNotificationChannel(BANK_IMPORT_CHANNEL_ID) == null) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    BANK_IMPORT_CHANNEL_ID,
                    "Status impor transaksi",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Hasil pencatatan transaksi dari notifikasi bank"
                    enableVibration(false)
                    setSound(null, null)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
            )
        }

        val notificationId = (transactionId.hashCode() and Int.MAX_VALUE).coerceAtLeast(1)
        val openSavingsIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("navigate_to", "savings")
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            notificationId,
            openSavingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, BANK_IMPORT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(
                title ?: if (success) "Transaksi berhasil dicatat" else "Transaksi gagal dicatat"
            )
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_STATUS)
            .setShowWhen(false)
            .build()
        notificationManager.notify(TAG, notificationId, notification)
    }

    private fun looksLikeBankTransaction(text: String): Boolean {
        val normalized = text.lowercase()
        if (OTP_WORDS.any(normalized::contains)) return false
        if (FAILURE_WORDS.any(normalized::contains)) return false
        val hasTransactionHint =
            INCOMING_WORDS.any { it.containsMatchIn(normalized) } ||
                OUTGOING_WORDS.any { it.containsMatchIn(normalized) } ||
                TRANSFER_WORD.containsMatchIn(normalized)
        return RUPIAH_AMOUNT.containsMatchIn(text) && hasTransactionHint
    }

    private fun notificationTexts(notification: Notification): List<String> {
        val extras = notification.extras ?: return emptyList()
        val title = (
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)
            )?.toString()?.takeIf { it.isNotBlank() }

        val bodies = mutableListOf<CharSequence>()
        extras.getCharSequence(Notification.EXTRA_TEXT)?.let(bodies::add)
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let(bodies::add)
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach(bodies::add)

        return bodies
            .map { body ->
                listOfNotNull(title, body.toString().takeIf { it.isNotBlank() })
                    .joinToString(" ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
            .filter { it.isNotBlank() }
            .distinct()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun createTransactionId(sbn: StatusBarNotification, message: String): String {
        val normalizedMessage = message.lowercase().replace(Regex("\\s+"), " ").trim()
        val input = sbn.packageName + "|" + sbn.key + "|" + sbn.postTime + "|" + normalizedMessage
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray())
            .take(16)
            .joinToString("") { byte -> "%02x".format(byte) }
        return "bank_$hash"
    }

    private fun parseSuccessfulTransaction(text: String): ParsedTransaction? {
        val normalized = text.lowercase()
        if (FAILURE_WORDS.any { normalized.contains(it) } || OTP_WORDS.any { normalized.contains(it) }) return null

        val amountText = RUPIAH_AMOUNT.find(text)?.groupValues?.getOrNull(1) ?: return null
        val amount = parseAmount(amountText)?.takeIf { it > 0L } ?: return null

        val incoming = INCOMING_WORDS.any { it.containsMatchIn(normalized) }
        val outgoing = OUTGOING_WORDS.any { it.containsMatchIn(normalized) }
        if (incoming == outgoing) return null

        return ParsedTransaction(
            amount = amount,
            type = if (incoming) TransactionType.INCOME else TransactionType.EXPENSE,
            category = parseCategory(text)
        )
    }

    private fun parseAmount(input: String): Long? {
        val lastDot = input.lastIndexOf('.')
        val lastComma = input.lastIndexOf(',')
        val decimalSeparator = when {
            lastDot >= 0 && lastComma >= 0 -> if (lastDot > lastComma) '.' else ','
            lastDot >= 0 && input.length - lastDot - 1 in 1..2 -> '.'
            lastComma >= 0 && input.length - lastComma - 1 in 1..2 -> ','
            else -> null
        }
        val integerPart = decimalSeparator?.let { input.substringBeforeLast(it) } ?: input
        return integerPart.filter(Char::isDigit).toLongOrNull()
    }

    private fun parseCategory(text: String): String {
        val category = CATEGORY_AFTER_LABEL.find(text)?.groupValues?.getOrNull(1)
            ?: CATEGORY_BEFORE_LABEL.find(text)?.groupValues?.getOrNull(1)
            ?: CATEGORY_AT_END.find(text)?.groupValues?.getOrNull(1)
        return category?.trim()?.take(48)?.takeIf { it.isNotBlank() } ?: "Other"
    }

    private data class ParsedTransaction(
        val amount: Long,
        val type: TransactionType,
        val category: String
    )

    private companion object {
        const val TAG = "TasamaBankImport"
        const val BANK_IMPORT_CHANNEL_ID = "bank_import_status"
        const val MAX_ACTIVE_NOTIFICATION_AGE_MS = 24 * 60 * 60 * 1000L
        val TRANSFER_WORD = Regex("\\btransfer\\b")
        val SUPPORTED_BANK_PACKAGES = setOf(
            "com.bca",
            "com.bca.mybca.omni.android",
            "com.bcadigital.blu"
        )
        val BANK_DISPLAY_NAMES = mapOf(
            "com.bca" to "BCA mobile",
            "com.bca.mybca.omni.android" to "myBCA",
            "com.bcadigital.blu" to "blu"
        )
        val BANK_SOURCE_IDS = mapOf(
            "com.bca" to BankNotificationSource.BCA_MOBILE.id,
            "com.bca.mybca.omni.android" to BankNotificationSource.MY_BCA.id,
            "com.bcadigital.blu" to BankNotificationSource.BLU.id
        )
        val FAILURE_WORDS = listOf(
            "gagal", "failed", "failure", "pending", "dibatalkan",
            "cancelled", "canceled", "ditolak", "rejected"
        )
        val OTP_WORDS = listOf("otp", "kode verifikasi", "verification code")
        val RUPIAH_AMOUNT = Regex("(?i)(?:\\bIDR\\b|\\bRP\\b\\.?)\\s*([0-9][0-9.,]*)")
        val CATEGORY_AFTER_LABEL = Regex("(?i)\\b(?:kategori|category)\\b\\s*[:\\-]?\\s*([^.,\\n]+)")
        val CATEGORY_BEFORE_LABEL = Regex("(?i)\\b(?:at|di)\\s+([^.,\\n]+?)\\s+(?:category|kategori)\\b")
        val CATEGORY_AT_END = Regex("(?i)\\bat\\s+([^.,\\n]+)\\.?$")
        val INCOMING_WORDS = listOf(
            Regex("\\bpemasukan\\b"),
            Regex("\\bpenerimaan\\b"),
            Regex("\\bmasuk\\b"),
            Regex("\\bditerima\\b"),
            Regex("\\bmenerima\\b"),
            Regex("\\breceived\\b"),
            Regex("\\breceive\\b"),
            Regex("\\bincoming\\b"),
            Regex("\\bkredit\\b"),
            Regex("\\bcredit(?:ed)?\\b"),
            Regex("\\bcr\\b"),
            Regex("\\btransfer\\s+(?:masuk|dari|from)\\b")
        )
        val OUTGOING_WORDS = listOf(
            Regex("\\bpengeluaran\\b"),
            Regex("\\bspent\\b"),
            Regex("\\bkeluar\\b"),
            Regex("\\bdebit\\b"),
            Regex("\\bdebet\\b"),
            Regex("\\bpembayaran\\b"),
            Regex("\\bpembelian\\b"),
            Regex("\\bbayar\\b"),
            Regex("\\bpurchase\\b"),
            Regex("\\bpaid\\b"),
            Regex("\\bwithdraw(?:al)?\\b"),
            Regex("\\bmenarik\\b"),
            Regex("\\btransfer\\b.{0,80}\\bke\\b"),
            Regex("\\b(?:mengirim|mengirimkan|kirim|kirimkan)\\b"),
            Regex("\\bdr\\b"),
            Regex("\\bdb\\b")
        )
    }
}
