package com.example.tasama.presentation.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tasama.domain.model.ActivityCategory
import com.example.tasama.domain.model.InvitationStatus
import com.example.tasama.domain.model.SavingsInvitation
import com.example.tasama.domain.model.SavingsSpace
import com.example.tasama.domain.model.SavingsTransaction
import com.example.tasama.domain.model.Transaction
import com.example.tasama.domain.model.TransactionType
import com.example.tasama.domain.repository.ActivityRepository
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.SavingsRepository
import com.example.tasama.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

class DashboardViewModel(
    private val authRepository: AuthRepository,
    private val savingsRepository: SavingsRepository,
    private val activityRepository: ActivityRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private var dataJob: Job? = null

    init {
        observeUserSession()
    }

    private fun observeUserSession() {
        viewModelScope.launch {
            authRepository.userId.collect { uid ->
                if (uid == null) {
                    dataJob?.cancel()
                    _uiState.value = DashboardUiState()
                } else {
                    val user = authRepository.getUser(uid)
                    _uiState.update { it.copy(userName = user?.name) }
                    observeData()
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeData() {
        dataJob?.cancel()
        dataJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            
            // Separate flows to reduce massive combine re-execution frequency
            val spacesFlow = savingsRepository.getSavingsSpaces().distinctUntilChanged()
            val invitationsFlow = savingsRepository.getMyInvitations().distinctUntilChanged()
            val savingsTransactionsFlow = savingsRepository.getGlobalTransactions().distinctUntilChanged()
            val settingsFlow = settingsRepository.settings.distinctUntilChanged()
            val unifiedActivitiesFlow = activityRepository.getActivities(ActivityCategory.SAVINGS).distinctUntilChanged()

            combine(
                spacesFlow,
                invitationsFlow,
                savingsTransactionsFlow,
                settingsFlow,
                unifiedActivitiesFlow
            ) { args: Array<Any?> ->
                val spaces = args[0] as List<SavingsSpace>
                val invitations = args[1] as List<SavingsInvitation>
                val savingsTransactions = args[2] as List<SavingsTransaction>
                val settings = args[3] as com.example.tasama.domain.model.AppSettings
                val unifiedSavingsActivities = args[4] as List<com.example.tasama.domain.model.Activity>

                DataSnapshot(spaces, invitations, savingsTransactions, settings, unifiedSavingsActivities)
            }
            .flowOn(Dispatchers.Default)
            .collect { snapshot ->
                updateDashboardWith(snapshot)
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    private data class DataSnapshot(
        val spaces: List<SavingsSpace>,
        val invitations: List<SavingsInvitation>,
        val savingsTransactions: List<SavingsTransaction>,
        val settings: com.example.tasama.domain.model.AppSettings,
        val unifiedSavingsActivities: List<com.example.tasama.domain.model.Activity>
    )

    private suspend fun updateDashboardWith(snapshot: DataSnapshot) {
        val currentSpaceId = _uiState.value.selectedSpaceId
        val currentPeriod = _uiState.value.selectedPeriod

        withContext(Dispatchers.Default) {
            // Home defaults to the protected personal space; selecting a space scopes the chart to it.
            val defaultSpaceId = snapshot.spaces.firstOrNull { it.isDefault }?.id
            val selectedTransactions = if (currentSpaceId == null) {
                snapshot.savingsTransactions.filter { it.spaceId == defaultSpaceId }
            } else {
                snapshot.savingsTransactions.filter { it.spaceId == currentSpaceId }
            }

            val periodFiltered = filterByPeriod(selectedTransactions, currentPeriod)
            
            val income = periodFiltered.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }
            val expense = periodFiltered.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }

            val totalSavingsBalance = snapshot.spaces
                .filter { it.currency == snapshot.settings.currency }
                .sumOf { it.balance }
            val pendingInvitations = snapshot.invitations.filter { it.status == InvitationStatus.PENDING }

            val currentUid = authRepository.getCurrentUserId()

            val unreadSavingsCount = snapshot.unifiedSavingsActivities.count { activity ->
                currentUid != null && activity.userId != currentUid && activity.isUnreadFor(currentUid)
            } + pendingInvitations.size

            val trendChartData = calculateTrendData(selectedTransactions, currentPeriod)

            _uiState.update { it.copy(
                recentSavingsSpaces = snapshot.spaces, // Update all spaces for the filter
                financialSummary = FinancialSummary(income, expense, income - expense),
                trendChartData = trendChartData,
                totalSavingsBalance = totalSavingsBalance,
                pendingInvitations = pendingInvitations,
                hasUnreadNotifications = unreadSavingsCount > 0,
                unreadNotificationsCount = unreadSavingsCount,
                currency = snapshot.settings.currency
            ) }
        }
    }

    private fun filterByPeriod(transactions: List<SavingsTransaction>, period: FinancialPeriod): List<SavingsTransaction> {
        val now = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val today = now.date
        
        return transactions.filter {
            val date = Instant.fromEpochMilliseconds(it.timestamp).toLocalDateTime(TimeZone.currentSystemDefault()).date
            when (period) {
                FinancialPeriod.THIS_WEEK -> {
                    val daysSinceMonday = (date.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal + 7) % 7
                    val monday = today.minus(daysSinceMonday, DateTimeUnit.DAY)
                    date >= monday
                }
                FinancialPeriod.THIS_MONTH -> date.month == today.month && date.year == today.year
                FinancialPeriod.LAST_MONTH -> {
                    val lastMonthDate = today.minus(1, DateTimeUnit.MONTH)
                    date.month == lastMonthDate.month && date.year == lastMonthDate.year
                }
                FinancialPeriod.LAST_3_MONTHS -> {
                    val threeMonthsAgo = today.minus(3, DateTimeUnit.MONTH)
                    date >= threeMonthsAgo
                }
                FinancialPeriod.THIS_YEAR -> date.year == today.year
            }
        }
    }

    private fun calculateTrendData(transactions: List<SavingsTransaction>, period: FinancialPeriod): List<MonthlyTrend> {
        val now = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val today = now.date

        return when (period) {
            FinancialPeriod.THIS_WEEK -> {
                val daysSinceMonday = (today.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal + 7) % 7
                val monday = today.minus(daysSinceMonday, DateTimeUnit.DAY)
                (0..6).map { i ->
                    val date = monday.plus(i, DateTimeUnit.DAY)
                    val dayTransactions = transactions.filter {
                        Instant.fromEpochMilliseconds(it.timestamp).toLocalDateTime(TimeZone.currentSystemDefault()).date == date
                    }
                    MonthlyTrend(
                        label = date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() },
                        income = dayTransactions.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
                        expense = dayTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                    )
                }
            }
            FinancialPeriod.THIS_MONTH -> {
                val daysInMonth = 30 // Simplified or could use Month.length(leapYear)
                (0 until 6).map { i ->
                    val startDay = i * 5 + 1
                    val endDay = (startDay + 4).coerceAtMost(daysInMonth)
                    val periodTransactions = transactions.filter {
                        val d = Instant.fromEpochMilliseconds(it.timestamp).toLocalDateTime(TimeZone.currentSystemDefault()).date
                        d.month == today.month && d.year == today.year && d.day in startDay..endDay
                    }
                    MonthlyTrend(
                        label = "$startDay", // Start day of the bracket
                        income = periodTransactions.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
                        expense = periodTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                    )
                }
            }
            FinancialPeriod.LAST_MONTH -> {
                val lastMonthDate = today.minus(1, DateTimeUnit.MONTH)
                val daysInMonth = 30
                (0 until 6).map { i ->
                    val startDay = i * 5 + 1
                    val endDay = (startDay + 4).coerceAtMost(daysInMonth)
                    val periodTransactions = transactions.filter {
                        val d = Instant.fromEpochMilliseconds(it.timestamp).toLocalDateTime(TimeZone.currentSystemDefault()).date
                        d.month == lastMonthDate.month && d.year == lastMonthDate.year && d.day in startDay..endDay
                    }
                    MonthlyTrend(
                        label = "$startDay",
                        income = periodTransactions.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
                        expense = periodTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                    )
                }
            }
            FinancialPeriod.LAST_3_MONTHS -> {
                (0..2).reversed().map { i ->
                    val monthDate = today.minus(i, DateTimeUnit.MONTH)
                    val monthTransactions = transactions.filter {
                        val d = Instant.fromEpochMilliseconds(it.timestamp).toLocalDateTime(TimeZone.currentSystemDefault()).date
                        d.month == monthDate.month && d.year == monthDate.year
                    }
                    MonthlyTrend(
                        label = monthDate.month.name.take(3),
                        income = monthTransactions.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
                        expense = monthTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                    )
                }
            }
            FinancialPeriod.THIS_YEAR -> {
                (1..12).map { monthIdx ->
                    val month = Month(monthIdx)
                    val monthTransactions = transactions.filter {
                        val d = Instant.fromEpochMilliseconds(it.timestamp).toLocalDateTime(TimeZone.currentSystemDefault()).date
                        d.month == month && d.year == today.year
                    }
                    MonthlyTrend(
                        label = month.name.take(3),
                        income = monthTransactions.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
                        expense = monthTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                    )
                }
            }
        }
    }

    fun onSpaceFilterSelected(spaceId: String?) {
        _uiState.update { it.copy(selectedSpaceId = spaceId) }
        // The observeData combine will naturally pick this up if it references _uiState,
        // but here it doesn't. We need to manually refresh or make combine react to selection.
        refreshData()
    }

    fun onPeriodFilterSelected(period: FinancialPeriod) {
        _uiState.update { it.copy(selectedPeriod = period) }
        refreshData()
    }

    private fun refreshData() {
        // We can just call observeData again or use a StateFlow for filters and combine it.
        // For simplicity, let's just trigger a data update.
        observeData()
    }

    fun addTransaction(transaction: Transaction, onSaved: () -> Unit = {}) {
        if (_uiState.value.isSavingTransaction) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingTransaction = true, error = null) }
            try {
                val defaultSpace = savingsRepository.ensureDefaultPersonalSavings()
                savingsRepository.addTransaction(
                    defaultSpace.id,
                    SavingsTransaction(
                        id = "manual_${transaction.createdAt}_${kotlin.random.Random.nextLong()}",
                        spaceId = defaultSpace.id,
                        userId = authRepository.getCurrentUserId() ?: return@launch,
                        userName = authRepository.getUserName(authRepository.getCurrentUserId() ?: "") ?: "You",
                        amount = transaction.amount,
                        currency = defaultSpace.currency,
                        type = transaction.type,
                        note = transaction.note,
                        category = transaction.category,
                        timestamp = transaction.createdAt
                    )
                )
                onSaved()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed to add transaction") }
            } finally {
                _uiState.update { it.copy(isSavingTransaction = false) }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
