package com.example.tasama.presentation.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tasama.data.remote.GroqService
import com.example.tasama.domain.model.ChatMessage
import com.example.tasama.domain.model.MessageSender
import com.example.tasama.domain.model.SavingsTransaction
import com.example.tasama.domain.model.TransactionType
import com.example.tasama.domain.repository.AIChatRepository
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.SavingsRepository
import com.example.tasama.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.example.tasama.util.formatCurrency
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.tasama.data.remote.GroqException
import com.example.tasama.presentation.components.TransientFeedback
import kotlin.time.Instant
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock

class AIViewModel(
    private val savingsRepository: SavingsRepository,
    private val aiChatRepository: AIChatRepository,
    private val groqService: GroqService,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AIUiState())
    val uiState: StateFlow<AIUiState> = _uiState.asStateFlow()

    private var dataJob: Job? = null
    private var lastTxJob: Job? = null
    private var undoTimerJob: Job? = null
    private var settingsJob: Job? = null
    private var spacesJob: Job? = null

    init {
        observeUserSession()
        observeSettings()
        observeSavingsSpaces()
    }

    private fun observeSettings() {
        settingsJob?.cancel()
        settingsJob = viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                val createdAt = settings.undoCreatedAt
                val now = Clock.System.now().toEpochMilliseconds()
                
                if (createdAt != null && (now - createdAt) < 60000L) {
                    println("DEBUG: Setting undoableTransaction: ${settings.undoTransactionId}, msg: ${settings.undoMessageId}")
                    _uiState.update { 
                        it.copy(
                            undoableTransaction = UndoableTransaction(
                                transactionId = settings.undoTransactionId ?: "",
                                spaceId = settings.undoSpaceId ?: "",
                                messageId = settings.undoMessageId ?: "",
                                expiryTime = createdAt + 60000L
                            )
                        )
                    }
                    startUndoExpiryTimer(createdAt)
                } else {
                    if (createdAt != null) {
                        settingsRepository.setUndoTransaction(null, null, null, null)
                    }
                    _uiState.update { it.copy(undoableTransaction = null) }
                }
            }
        }
    }

    private fun startUndoExpiryTimer(createdAt: Long) {
        undoTimerJob?.cancel()
        val now = Clock.System.now().toEpochMilliseconds()
        val remaining = 60000L - (now - createdAt)
        
        if (remaining > 0L) {
            undoTimerJob = viewModelScope.launch {
                delay(remaining)
                settingsRepository.setUndoTransaction(null, null, null, null)
                _uiState.update { it.copy(undoableTransaction = null) }
            }
        }
    }

    private fun observeUserSession() {
        viewModelScope.launch {
            authRepository.userId.collect { uid ->
                if (uid == null) {
                    dataJob?.cancel()
                    _uiState.value = AIUiState()
                } else {
                    observeMessages()
                    observeSavingsSpaces()
                    fetchCurrentUserName(uid)
                }
            }
        }
    }

    private fun fetchCurrentUserName(uid: String) {
        viewModelScope.launch {
            val name = authRepository.getUserName(uid) ?: "User"
            _uiState.update { it.copy(currentUserName = name) }
        }
    }

    private fun observeSavingsSpaces() {
        spacesJob?.cancel()
        spacesJob = viewModelScope.launch {
            combine(
                savingsRepository.getSavingsSpaces(),
                settingsRepository.settings
            ) { spaces, settings ->
                val lastSelectedId = settings.lastAiSelectedSpaceId
                val resolvedActiveSpaceId = when {
                    spaces.isEmpty() -> null
                    lastSelectedId != null && spaces.any { it.id == lastSelectedId } -> lastSelectedId
                    else -> {
                        if (lastSelectedId != null) {
                            viewModelScope.launch {
                                settingsRepository.updateLastAiSelectedSpaceId(null)
                            }
                        }
                        spaces.firstOrNull { it.isDefault }?.id ?: spaces.firstOrNull()?.id
                    }
                }
                Pair(spaces, resolvedActiveSpaceId)
            }.collect { (spaces, resolvedActiveSpaceId) ->
                _uiState.update { state ->
                    if (resolvedActiveSpaceId != state.activeSpaceId && resolvedActiveSpaceId != null) {
                        observeLastTransaction(resolvedActiveSpaceId)
                    }

                    state.copy(
                        savingsSpaces = spaces,
                        activeSpaceId = resolvedActiveSpaceId
                    )
                }
            }
        }
    }

    fun setActiveSpace(spaceId: String) {
        viewModelScope.launch {
            settingsRepository.updateLastAiSelectedSpaceId(spaceId)
        }
        _uiState.update { it.copy(activeSpaceId = spaceId) }
        observeLastTransaction(spaceId)
    }

    private fun observeLastTransaction(spaceId: String) {
        lastTxJob?.cancel()
        lastTxJob = viewModelScope.launch {
            savingsRepository.getTransactions(spaceId).collect { transactions ->
                val last = transactions.sortedByDescending { it.timestamp }.firstOrNull()
                _uiState.update { it.copy(lastTransaction = last) }
            }
        }
    }

    private fun observeMessages() {
        dataJob?.cancel()
        dataJob = viewModelScope.launch {
            aiChatRepository.getMessages().collect { messages ->
                if (messages.isEmpty()) {
                    // Only save welcome if we are sure there is no history (after initial check)
                    // and not because of a Firestore error
                        val welcomeMessage = ChatMessage(
                        id = "welcome",
                        text = "Halo! Saya adalah Sir Quack. Saya bisa membantu mencatat keuangan Anda di Tasama. Coba ketik 'Budi nabung 100k' atau 'Makan siang 50k'.",
                        sender = MessageSender.AI,
                        timestamp = Clock.System.now().toEpochMilliseconds()
                    )
                    aiChatRepository.saveMessage(welcomeMessage)
                } else {
                    _uiState.update { state ->
                        // Merge logic: Keep paged messages (older than the latest batch)
                        // but replace the latest batch with the new data from the flow
                        val latestOldestTimestamp = messages.firstOrNull()?.timestamp ?: 0L
                        val pagedMessages = state.messages.filter { it.timestamp < latestOldestTimestamp }
                        
                        val combined = (pagedMessages + messages)
                            .distinctBy { it.id }
                            .sortedBy { it.timestamp }
                        state.copy(messages = combined)
                    }
                }
            }
        }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun loadMoreMessages() {
        if (_uiState.value.isLoadingMore || !_uiState.value.hasMoreMessages) return

        val oldestMessage = _uiState.value.messages.firstOrNull { it.id != "welcome" } ?: return
        
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoadingMore = true) }
                
                val moreMessages = aiChatRepository.getMoreMessages(
                    limit = 20,
                    beforeTimestamp = oldestMessage.timestamp
                )
                
                if (moreMessages.isEmpty()) {
                    _uiState.update { it.copy(isLoadingMore = false, hasMoreMessages = false) }
                } else {
                    _uiState.update { state ->
                        val combined = (moreMessages + state.messages)
                            .distinctBy { it.id }
                            .sortedBy { it.timestamp }
                        state.copy(
                            messages = combined,
                            isLoadingMore = false,
                            hasMoreMessages = moreMessages.size >= 20
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingMore = false, error = e.message ?: "Failed to load messages") }
            }
        }
    }

    fun sendMessage() {
        val trimmedText = _uiState.value.inputText.trim()
        if (trimmedText.isEmpty() || _uiState.value.isTyping) return

        _uiState.update { it.copy(isTyping = true) }
        val now = Clock.System.now().toEpochMilliseconds()
        val userMessage = ChatMessage(
            id = "user_$now",
            text = trimmedText,
            sender = MessageSender.USER,
            timestamp = now,
            isFromMe = true
        )

        viewModelScope.launch {
            try {
                aiChatRepository.saveMessage(userMessage)
                _uiState.update { it.copy(inputText = "") }
                processAIResponse(trimmedText, userMessage.id)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isTyping = false, error = e.message ?: "Failed to send message")
                }
            }
        }
    }

    private fun processAIResponse(userText: String, userMessageId: String) {
        val activeSpace = _uiState.value.savingsSpaces.find { it.id == _uiState.value.activeSpaceId }
        val spaceName = activeSpace?.name ?: "Personal"
        val membersList = activeSpace?.members?.joinToString(", ") { it.name } ?: "Anda"
        val allSpaces = _uiState.value.savingsSpaces.joinToString(", ") { it.name }

        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            val timeZone = TimeZone.currentSystemDefault()
            val today = Clock.System.now().toLocalDateTime(timeZone).date
            val savingsTransactions = savingsRepository.getGlobalTransactions().first()
            val spaceNames = _uiState.value.savingsSpaces.associate { it.id to it.name }
            val personalFinanceContext = withContext(Dispatchers.Default) {
                val monthTransactions = savingsTransactions.filter { transaction ->
                    val date = Instant.fromEpochMilliseconds(transaction.timestamp).toLocalDateTime(timeZone).date
                    date.year == today.year && date.month == today.month
                }
                val monthlyTotals = savingsTransactions
                    .groupBy { transaction ->
                        val date = Instant.fromEpochMilliseconds(transaction.timestamp).toLocalDateTime(timeZone).date
                        "${date.year}-${date.month.number.toString().padStart(2, '0')} · ${transaction.currency}"
                    }
                    .entries.sortedBy { it.key }
                    .map { entry ->
                        val income = entry.value.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }
                        val expenses = entry.value.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                        "${entry.key}: pemasukan ${income.formatCurrency(entry.value.first().currency)}, pengeluaran ${expenses.formatCurrency(entry.value.first().currency)}"
                    }
                    .joinToString("\n")
                    .ifBlank { "Belum ada transaksi" }
                val monthlyCategories = monthTransactions
                    .filter { it.type == TransactionType.EXPENSE }
                    .groupBy { it.category to it.currency }
                    .entries
                    .map { entry ->
                        "${entry.key.first} (${entry.key.second}): ${entry.value.sumOf { it.amount }.formatCurrency(entry.key.second)}"
                    }
                    .joinToString()
                    .ifBlank { "Belum ada pengeluaran bulan ini" }
                val latestTransactions = savingsTransactions
                    .sortedByDescending { it.timestamp }
                    .take(60)
                    .joinToString("\n") { transaction ->
                        val date = Instant.fromEpochMilliseconds(transaction.timestamp).toLocalDateTime(timeZone).date
                        val spaceLabel = spaceNames[transaction.spaceId] ?: "Savings"
                        "- $date | $spaceLabel | ${transaction.type} | ${transaction.amount.formatCurrency(transaction.currency)} | ${transaction.category} | ${transaction.note}"
                    }
                    .ifBlank { "Belum ada transaksi" }
                val monthlyIncomeByCurrency = monthTransactions.filter { it.type == TransactionType.INCOME }
                    .groupBy { it.currency }
                    .map { (currency, items) -> "${items.sumOf { it.amount }.formatCurrency(currency)} $currency" }
                    .joinToString()
                    .ifBlank { "0" }
                val monthlyExpenseByCurrency = monthTransactions.filter { it.type == TransactionType.EXPENSE }
                    .groupBy { it.currency }
                    .map { (currency, items) -> "${items.sumOf { it.amount }.formatCurrency(currency)} $currency" }
                    .joinToString()
                    .ifBlank { "0" }
                listOf(
                    "Bulan ini: pemasukan $monthlyIncomeByCurrency, pengeluaran $monthlyExpenseByCurrency.",
                    "Pengeluaran bulan ini per kategori: $monthlyCategories",
                    "Ringkasan transaksi per bulan dan mata uang: $monthlyTotals",
                    "Maksimal 60 transaksi terbaru, tanggal | space | jenis | nominal | kategori | catatan:",
                    latestTransactions
                ).joinToString("\n")
            }
            val savingsSummary = _uiState.value.savingsSpaces.joinToString("\n") { space ->
                val target = space.targetAmount?.formatCurrency(space.currency) ?: "belum ditentukan"
                val progress = space.targetAmount?.takeIf { it > 0L }
                    ?.let { "${(space.balance.toDouble() * 100.0 / it).toInt().coerceIn(0, 100)}%" } ?: "tanpa target"
                "- ${space.name}: saldo ${space.balance.formatCurrency(space.currency)}, target $target, progres $progress"
            }.ifBlank { "Belum ada Savings Space" }
            val activeSpaceTransactions = activeSpace?.let { savingsRepository.getTransactions(it.id).first() }.orEmpty()
            val recentSavingsActivity = activeSpaceTransactions
                .sortedByDescending { it.timestamp }
                .take(20)
                .joinToString("\n") { transaction ->
                    val date = Instant.fromEpochMilliseconds(transaction.timestamp).toLocalDateTime(timeZone).date
                    "- $date | ${transaction.type} | ${transaction.amount.formatCurrency(transaction.currency)} | ${transaction.note}"
                }
                .ifBlank { "Belum ada kontribusi di Savings Space ini" }

            val prompt = """
                Anda adalah Sir Quack, asisten keuangan pribadi yang cerdas dan ramah dalam aplikasi Tasama. 
                Anda saat ini berada di dalam Savings Space: "$spaceName".
                Anggota yang ada di space ini: $membersList.

                Daftar semua Savings Space yang tersedia untuk pengguna: $allSpaces.

                DATA KEUANGAN AKTUAL DAN ATURAN:
                - Gunakan hanya angka dan transaksi yang disediakan. Jangan mengarang saldo, transaksi, jumlah, kategori, atau tren.
                - Untuk periode yang tidak bisa dihitung dari data yang tersedia, jelaskan batas datanya dan jangan menebak.
                - Semua transaksi, pemasukan, dan pengeluaran harus dicatat ke Savings Space, bukan ke koleksi data terpisah.
                - Gunakan CREATE_PERSONAL_TRANSACTION untuk catatan pribadi di My Savings.
                - Gunakan CREATE_TRANSACTION saat pengguna menyebut atau sedang memakai Savings Space lain.
                - Anggota boleh menambahkan catatan. Hanya owner yang boleh mengubah atau menghapus catatan yang sudah ada.
                - Jika pengguna bukan owner, jangan pilih DELETE_TRANSACTION atau UPDATE_TRANSACTION.
                - Tanggal tanpa tanggal eksplisit adalah hari ini. Tanggal eksplisit harus dikeluarkan sebagai YYYY-MM-DD.
                - Jika nominal, jenis, atau tanggal transaksi ambigu, gunakan action NONE dan tanyakan detail yang diperlukan.
                - Pilih kategori pengeluaran dari Food, Transport, Shopping, Bills, Entertainment, Health, Other.
                - Pilih kategori pemasukan dari Salary, Investment, Gift, Other.
                - Konversi nominal: "k" = 1.000 dan "jt" = 1.000.000.
                - Jawab pertanyaan ringkasan, kategori, periode, progres tabungan, dan anggaran dari konteks data aktual.

                PENTING: Gunakan JSON mode. Kembalikan data dalam format JSON yang valid.
                
                DATA TRANSAKSI AKTUAL DARI SELURUH SAVINGS SPACE:
                Tanggal: $today. Mata uang tampilan: ${settings.currency}. Setiap transaksi menampilkan mata uang space-nya.
                $personalFinanceContext
                Savings Space dan progres aktual:
                $savingsSummary
                20 transaksi terbaru di space aktif:
                $recentSavingsActivity

                OUTPUT FORMAT (JSON VALID):
                {
                  "action": "CREATE_PERSONAL_TRANSACTION" | "CREATE_TRANSACTION" | "UPDATE_TRANSACTION" | "DELETE_TRANSACTION" | "NONE",
                  "target_space_name": "nama Savings Space atau null",
                  "transactions": [
                    { "type": "INCOME"|"EXPENSE", "amount": number, "category": "string", "note": "string", "date": "YYYY-MM-DD" }
                  ],
                  "correction_data": { "amount": number, "note": "string" },
                  "reply": "balasan untuk pengguna"
                }

                INFO TRANSAKSI TERAKHIR (Gunakan jika action adalah UPDATE_TRANSACTION atau DELETE_TRANSACTION):
                ${_uiState.value.lastTransaction?.let { "ID: ${it.id}, Amount: ${it.amount}, Note: ${it.note}" } ?: "Tidak ada transaksi terbaru"}
                
                INPUT USER: "$userText"
            """.trimIndent()

            var retryCount = 0
            val maxRetries = 2
            var lastException: Exception? = null

            while (retryCount <= maxRetries) {
                try {
                    val responseText = groqService.generateContent(prompt, jsonMode = true)
                    handleAIResponse(responseText, userMessageId)
                    return@launch
                } catch (e: GroqException) {
                    lastException = e
                    println("SirQuack: GroqException (Attempt ${retryCount + 1}) - ${e.message}")
                    
                    if (e is GroqException.RateLimit || e is GroqException.Server || e is GroqException.Network) {
                        retryCount++
                        if (retryCount <= maxRetries) {
                            delay(1000L * retryCount) // Simple backoff
                            continue
                        }
                    }
                    break
                } catch (e: Exception) {
                    lastException = e
                    println("SirQuack: Unexpected Error - ${e.message}")
                    break
                }
            }

            val errorMessage = when (lastException) {
                is GroqException.RateLimit -> "Sir Quack sedang sangat sibuk. Coba lagi sebentar lagi ya, kwek! (Rate Limit)"
                is GroqException.Timeout -> "Koneksi ke Sir Quack terputus. Pastikan internetmu lancar, kwek!"
                is GroqException.Auth -> "Kwek! Sir Quack sepertinya kehilangan kunci aksesnya. (Masalah Autentikasi)"
                is GroqException.Network -> "Sir Quack tidak bisa menjangkau kolam data. Periksa koneksi internetmu, kwek!"
                is GroqException.Server -> "Sir Quack sedang kurang enak badan di server. Coba lagi nanti ya!"
                else -> "Ups, ada gangguan teknis saat menghubungi Sir Quack. Coba lagi ya, kwek!"
            }
            saveAiMessage(errorMessage)
            _uiState.update { it.copy(isTyping = false) }
        }
    }

    private suspend fun handleAIResponse(response: String, userMessageId: String) {
        val activeSpaceId = _uiState.value.activeSpaceId
        val userId = authRepository.getCurrentUserId() ?: ""
        val activeSpace = _uiState.value.savingsSpaces.firstOrNull { it.id == activeSpaceId }
        val canManageTransactions = activeSpace?.ownerId == userId
        val lastTx = _uiState.value.lastTransaction

        try {
            val jsonElement = Json.parseToJsonElement(response).jsonObject
            val action = jsonElement["action"]?.jsonPrimitive?.content ?: "NONE"
            val aiReplyRaw = jsonElement["reply"]?.jsonPrimitive?.content ?: "Kwek! Ada yang bisa Sir Quack bantu?"
            val targetSpaceName = jsonElement["target_space_name"]?.let {
                if (it is JsonNull) null else it.jsonPrimitive.content
            }
            
            val aiReply = if (targetSpaceName != null && targetSpaceName != "null") {
                "$aiReplyRaw (Space: $targetSpaceName)"
            } else {
                aiReplyRaw
            }

            when (action) {
                "CREATE_PERSONAL_TRANSACTION" -> {
                    val transactionsArray = jsonElement["transactions"]?.jsonArray.orEmpty()
                    if (transactionsArray.isEmpty()) {
                        saveAiMessage("Bisa sebutkan nominal, jenis transaksi (pemasukan atau pengeluaran), dan tanggalnya?")
                        _uiState.update { it.copy(isTyping = false) }
                        return
                    }
                    if (userId.isBlank()) {
                        saveAiMessage("Silakan masuk kembali sebelum mencatat transaksi.")
                        _uiState.update { it.copy(isTyping = false) }
                        return
                    }

                    val timeZone = TimeZone.currentSystemDefault()
                    val today = Clock.System.now().toLocalDateTime(timeZone).date
                    val defaultSpace = savingsRepository.ensureDefaultPersonalSavings()
                    val userName = authRepository.getUserName(userId) ?: "You"
                    val transactionsToCreate = mutableListOf<SavingsTransaction>()
                    for ((index, item) in transactionsArray.withIndex()) {
                        val data = item.jsonObject
                        val type = when (data["type"]?.jsonPrimitive?.content?.uppercase()) {
                            "INCOME" -> TransactionType.INCOME
                            "EXPENSE" -> TransactionType.EXPENSE
                            else -> null
                        }
                        val amount = data["amount"]?.jsonPrimitive?.content?.let {
                            it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong()
                        } ?: 0L
                        if (type == null || amount <= 0L) {
                            saveAiMessage("Nominal atau jenis transaksinya belum jelas. Berapa jumlahnya, dan apakah ini pemasukan atau pengeluaran?")
                            _uiState.update { it.copy(isTyping = false) }
                            return
                        }

                        val categoryOptions = if (type == TransactionType.EXPENSE) {
                            listOf("Food", "Transport", "Shopping", "Bills", "Entertainment", "Health", "Other")
                        } else {
                            listOf("Salary", "Investment", "Gift", "Other")
                        }
                        val requestedCategory = data["category"]?.jsonPrimitive?.content.orEmpty()
                        val category = categoryOptions.firstOrNull { it.equals(requestedCategory, ignoreCase = true) } ?: "Other"
                        val note = data["note"]?.jsonPrimitive?.content.orEmpty()
                        val dateText = data["date"]?.jsonPrimitive?.content.orEmpty()
                        val date = if (dateText.isBlank()) today else runCatching { kotlinx.datetime.LocalDate.parse(dateText) }.getOrNull()
                        if (date == null) {
                            saveAiMessage("Tanggal transaksinya belum jelas. Tanggal berapa yang ingin dicatat?")
                            _uiState.update { it.copy(isTyping = false) }
                            return
                        }
                        val createdAt = date.atStartOfDayIn(timeZone).toEpochMilliseconds()
                        transactionsToCreate += SavingsTransaction(
                            id = "ai_${userMessageId}_$index",
                            spaceId = defaultSpace.id,
                            userId = userId,
                            userName = userName,
                            amount = amount,
                            currency = defaultSpace.currency,
                            type = type,
                            note = note,
                            category = category,
                            timestamp = createdAt
                        )
                    }

                    try {
                        transactionsToCreate.forEach { savingsRepository.addTransaction(defaultSpace.id, it) }
                        val summary = transactionsToCreate.joinToString("\n") { transaction ->
                            val kind = if (transaction.type == TransactionType.INCOME) "Pemasukan" else "Pengeluaran"
                            val date = Instant.fromEpochMilliseconds(transaction.timestamp).toLocalDateTime(timeZone).date
                            "$kind ${transaction.amount.formatCurrency(transaction.currency)} · ${transaction.category} · $date"
                        }
                        saveAiMessage("Tercatat di My Savings:\n$summary")
                    } catch (_: Exception) {
                        saveAiMessage("Transaksi belum berhasil disimpan. Silakan coba lagi.")
                    }
                }
                "DELETE_TRANSACTION" -> {
                    if (!canManageTransactions) {
                        saveAiMessage("Only the owner can edit or delete transactions in this group savings space. You can still add a new record.")
                        _uiState.update { it.copy(isTyping = false) }
                        return
                    }
                    if (activeSpaceId != null && lastTx != null) {
                        try {
                            savingsRepository.deleteTransaction(activeSpaceId, lastTx.id)
                            saveAiMessage(aiReply)
                            _uiState.update { state ->
                                if (state.undoableTransaction?.transactionId == lastTx.id) {
                                    state.copy(undoableTransaction = null, isTyping = false)
                                } else state.copy(isTyping = false)
                            }
                            return
                        } catch (e: Exception) {
                            println("SirQuack: Delete Failed - ${e.message}")
                            saveAiMessage("Maaf kwek, Sir Quack gagal menghapus transaksinya. Coba hapus manual ya.")
                        }
                    } else {
                        saveAiMessage("Kwek? Sir Quack tidak menemukan transaksi terakhir untuk dibatalkan.")
                    }
                }
                "UPDATE_TRANSACTION" -> {
                    if (!canManageTransactions) {
                        saveAiMessage("Only the owner can edit or delete transactions in this group savings space. You can still add a new record.")
                        _uiState.update { it.copy(isTyping = false) }
                        return
                    }
                    if (activeSpaceId != null && lastTx != null) {
                        val correctionData = jsonElement["correction_data"]?.jsonObject
                        val newAmount: Long = correctionData?.get("amount")?.jsonPrimitive?.content?.let { 
                            it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong()
                        } ?: lastTx.amount
                        val newNote = correctionData?.get("note")?.jsonPrimitive?.content ?: lastTx.note
                        
                        val newTx = lastTx.copy(amount = newAmount, note = newNote)
                        
                        _uiState.update { it.copy(
                            pendingCorrection = PendingCorrection(lastTx, newTx, aiReply),
                            isTyping = false
                        ) }
                        
                        saveAiMessage(aiReply)
                        return 
                    } else {
                        saveAiMessage("Tidak ada transaksi yang bisa diperbaiki saat ini, kwek!")
                    }
                }
                "CREATE_TRANSACTION" -> {
                    val targetSpace = if (targetSpaceName != null && targetSpaceName != "null") {
                        _uiState.value.savingsSpaces.find { 
                            it.name.equals(targetSpaceName, ignoreCase = true) 
                        }
                    } else null

                    // If user mentioned a space that doesn't exist
                    if (targetSpaceName != null && targetSpaceName != "null" && targetSpace == null) {
                        saveAiMessage("Kwek! Sir Quack tidak bisa menemukan Savings Space bernama \"$targetSpaceName\". Pastikan namanya benar ya!")
                        _uiState.update { it.copy(isTyping = false) }
                        return
                    }

                    val finalSpaceId = targetSpace?.id ?: activeSpaceId
                    val finalSpaceName = targetSpace?.name ?: (_uiState.value.savingsSpaces.find { it.id == activeSpaceId }?.name ?: "Unknown")

                    if (finalSpaceId != null) {
                        val transactionsArray = jsonElement["transactions"]?.jsonArray
                        val txsToCreate = mutableListOf<SavingsTransaction>()
                        
                        transactionsArray?.forEachIndexed { index, item ->
                            try {
                                val data = item.jsonObject
                                val typeStr = data["type"]?.jsonPrimitive?.content?.uppercase()
                                val type = when (typeStr) {
                                    "INCOME" -> TransactionType.INCOME
                                    "EXPENSE" -> TransactionType.EXPENSE
                                    else -> null
                                } ?: return@forEachIndexed
                                val amount: Long = data["amount"]?.jsonPrimitive?.content?.let {
                                    it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong()
                                }?.takeIf { it > 0L } ?: return@forEachIndexed
                                val categoryOptions = if (type == TransactionType.EXPENSE) {
                                    listOf("Food", "Transport", "Shopping", "Bills", "Entertainment", "Health", "Other")
                                } else {
                                    listOf("Salary", "Investment", "Gift", "Other")
                                }
                                val requestedCategory = data["category"]?.jsonPrimitive?.content.orEmpty()
                                val category = categoryOptions.firstOrNull { it.equals(requestedCategory, ignoreCase = true) } ?: "Other"
                                val note = data["note"]?.jsonPrimitive?.content.orEmpty()
                                val dateText = data["date"]?.jsonPrimitive?.content.orEmpty()
                                val localDate = if (dateText.isBlank()) {
                                    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
                                } else {
                                    runCatching { kotlinx.datetime.LocalDate.parse(dateText) }.getOrNull()
                                        ?: return@forEachIndexed
                                }
                                val transactionTimestamp = localDate
                                    .atStartOfDayIn(TimeZone.currentSystemDefault())
                                    .toEpochMilliseconds()
                                val txId = "ai_${userMessageId}_$index"
                                
                                txsToCreate.add(
                                    SavingsTransaction(
                                        id = txId,
                                        spaceId = finalSpaceId,
                                        userId = userId,
                                        userName = authRepository.getUserName(userId) ?: "You",
                                        amount = amount,
                                        currency = targetSpace?.currency
                                            ?: _uiState.value.savingsSpaces.firstOrNull { it.id == finalSpaceId }?.currency
                                            ?: "IDR",
                                        type = type,
                                        note = note,
                                        category = category,
                                        timestamp = transactionTimestamp
                                    )
                                )
                            } catch (e: Exception) {
                                println("SirQuack: Transaction Parsing Failed - ${e.message}")
                            }
                        }
                        
                        if (txsToCreate.isNotEmpty()) {
                            // CASE: Explicit space mentioned AND it's different from active space
                            if (targetSpace != null && targetSpace.id != activeSpaceId) {
                                val confirmationText = "Kwek! Kamu sedang di space ${_uiState.value.savingsSpaces.find { it.id == activeSpaceId }?.name}, tapi transaksi ini sepertinya untuk $finalSpaceName. Catat ke $finalSpaceName?"
                                _uiState.update { it.copy(
                                    pendingSpaceTransaction = PendingSpaceTransaction(
                                        spaceId = finalSpaceId,
                                        spaceName = finalSpaceName,
                                        transactions = txsToCreate,
                                        confirmationText = confirmationText
                                    ),
                                    isTyping = false
                                ) }
                                saveAiMessage(confirmationText)
                                return
                            }

                            // CASE: Same space or no explicit space mentioned -> Execute immediately
                            val successfulTxs = mutableListOf<String>()
                            txsToCreate.forEach { tx ->
                                try {
                                    savingsRepository.addTransaction(finalSpaceId, tx)
                                    successfulTxs.add(tx.id)
                                } catch (e: Exception) {
                                    println("SirQuack: Transaction Save Failed - ${e.message}")
                                }
                            }

                            if (successfulTxs.isNotEmpty()) {
                                val aiMsgId = saveAiMessage(aiReply)
                                startUndoTimer(successfulTxs.last(), finalSpaceId, aiMsgId)
                                _uiState.update { it.copy(isTyping = false) }
                                return
                            }
                        }
                        
                        saveAiMessage("Sir Quack gagal mencatat transaksi. Pastikan format nominalnya benar ya, kwek!")
                    }
                }
                else -> {
                    saveAiMessage(aiReply)
                }
            }
        } catch (e: Exception) {
            println("SirQuack: Response Parsing Failed - ${e.message}")
            saveAiMessage(response.takeIf { it.isNotBlank() } ?: "Kwek! Sir Quack sedikit bingung. Bisa diulangi?")
        }

        _uiState.update { it.copy(isTyping = false) }
    }

    private suspend fun saveAiMessage(text: String): String {
        val now = Clock.System.now().toEpochMilliseconds()
        val id = "ai_$now"
        val aiMessage = ChatMessage(
            id = id,
            text = text,
            sender = MessageSender.AI,
            timestamp = now
        )
        aiChatRepository.saveMessage(aiMessage)
        return id
    }

    private fun startUndoTimer(transactionId: String, spaceId: String, messageId: String) {
        val now = Clock.System.now().toEpochMilliseconds()
        println("DEBUG: startUndoTimer for msg: $messageId")
        viewModelScope.launch {
            settingsRepository.setUndoTransaction(transactionId, spaceId, messageId, now)
        }
    }

    fun undoTransaction(spaceId: String, transactionId: String) {
        viewModelScope.launch {
            try {
                // Check if transaction still exists before deleting
                // The repository's deleteTransaction might fail if it doesn't exist, which is fine
                savingsRepository.deleteTransaction(spaceId, transactionId)
                
                settingsRepository.setUndoTransaction(null, null, null, null)
                _uiState.update { it.copy(undoableTransaction = null) }
                
                saveAiMessage("Transaksi berhasil dibatalkan!")
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Gagal membatalkan: ${e.message}") }
            }
        }
    }

    fun confirmCorrection() {
        val pending = _uiState.value.pendingCorrection ?: return
        val spaceId = _uiState.value.activeSpaceId ?: return
        
        viewModelScope.launch {
            try {
                savingsRepository.updateTransaction(spaceId, pending.newTransaction)
                _uiState.update { it.copy(pendingCorrection = null) }
                
                val formattedAmount = pending.newTransaction.amount.formatCurrency(pending.newTransaction.currency)
                saveAiMessage("Berhasil diperbarui! Transaksi sekarang menjadi $formattedAmount.")
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed to update transaction") }
            }
        }
    }

    fun confirmSpaceTransaction() {
        val pending = _uiState.value.pendingSpaceTransaction ?: return
        val userId = authRepository.getCurrentUserId() ?: ""
        
        viewModelScope.launch {
            try {
                pending.transactions.forEach { tx ->
                    savingsRepository.addTransaction(pending.spaceId, tx.copy(userId = userId))
                }
                
                // Switch active space
                setActiveSpace(pending.spaceId)
                
                _uiState.update { it.copy(pendingSpaceTransaction = null) }
                
                saveAiMessage("Kwek! Transaksi berhasil dicatat ke ${pending.spaceName}. Sekarang Sir Quack juga sudah pindah ke space ini!")
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Gagal mencatat transaksi: ${e.message}") }
            }
        }
    }

    fun cancelSpaceTransaction() {
        _uiState.update { it.copy(pendingSpaceTransaction = null) }
        viewModelScope.launch {
            saveAiMessage("Oke kwek! Transaksi dibatalkan.")
        }
    }

    fun cancelCorrection() {
        _uiState.update { it.copy(pendingCorrection = null) }
        viewModelScope.launch {
            val now = Clock.System.now().toEpochMilliseconds()
            val aiMessage = ChatMessage(
                id = "ai_$now",
                text = "Oke, perubahan dibatalkan.",
                sender = MessageSender.AI,
                timestamp = now
            )
            aiChatRepository.saveMessage(aiMessage)
        }
    }

    fun toggleMessageSelection(messageId: String) {
        _uiState.update { state ->
            val newSelection = state.selectedMessageIds.toMutableSet()
            if (newSelection.contains(messageId)) {
                newSelection.remove(messageId)
            } else {
                newSelection.add(messageId)
            }
            state.copy(selectedMessageIds = newSelection)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedMessageIds = emptySet()) }
    }

    fun deleteSelectedMessages(onFeedback: (TransientFeedback) -> Unit) {
        val selectedIds = _uiState.value.selectedMessageIds.toList()
        if (selectedIds.isEmpty()) return
        val messagesToDelete = _uiState.value.messages.filter { it.id in selectedIds }

        viewModelScope.launch {
            try {
                aiChatRepository.deleteMessages(selectedIds)
                val count = selectedIds.size
                val text = if (count == 1) "Message deleted for me" else "$count messages deleted for me"
                onFeedback(TransientFeedback.UndoDelete(text, null, selectedIds, messagesToDelete))
                _uiState.update { it.copy(selectedMessageIds = emptySet()) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed to delete messages") }
            }
        }
    }

    fun restoreMessages(messages: List<ChatMessage>) {
        viewModelScope.launch {
            try {
                aiChatRepository.restoreMessages(messages)
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed to restore messages") }
            }
        }
    }

    fun getSelectedMessagesText(): String {
        val state = _uiState.value
        val selectedIds = state.selectedMessageIds
        if (selectedIds.isEmpty()) return ""

        return state.messages
            .filter { it.id in selectedIds }
            .sortedBy { it.timestamp }
            .joinToString("\n") { message ->
                val instant = Instant.fromEpochMilliseconds(message.timestamp)
                val localDateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
                val month = localDateTime.month.number
                val day = localDateTime.day
                val hour = localDateTime.hour.toString().padStart(2, '0')
                val minute = localDateTime.minute.toString().padStart(2, '0')

                val senderName = if (message.sender == MessageSender.AI) "Sir Quack" else state.currentUserName
                "[$month/$day, $hour:$minute] $senderName: ${message.text}"
            }
    }

    fun clearHistory() {
        viewModelScope.launch {
            aiChatRepository.clearHistory()
        }
    }
}
