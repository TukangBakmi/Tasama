package com.example.tasama.presentation.transaction

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tasama.domain.model.Transaction
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.TransactionRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class TransactionViewModel(
    private val repository: TransactionRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(TransactionUiState())
    val uiState: StateFlow<TransactionUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val events: SharedFlow<String> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.getTransactionsFlow()
                .catch { error ->
                    _uiState.value = _uiState.value.copy(error = error.message ?: "Could not load transactions")
                }
                .collect { transactions ->
                    _uiState.value = _uiState.value.copy(
                        transactions = transactions.sortedByDescending { it.createdAt },
                        error = null
                    )
                }
        }
    }

    fun saveTransaction(transaction: Transaction) {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true, error = null)
            try {
                if (transaction.id.isBlank()) repository.addTransaction(transaction)
                else repository.updateTransaction(transaction)
                _events.emit("Transaction saved")
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(error = error.message ?: "Could not save transaction")
            } finally {
                _uiState.value = _uiState.value.copy(isSaving = false)
            }
        }
    }

    fun deleteTransaction(transactionId: String) {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true, error = null)
            try {
                repository.deleteTransaction(transactionId)
                _events.emit("Transaction deleted")
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(error = error.message ?: "Could not delete transaction")
            } finally {
                _uiState.value = _uiState.value.copy(isSaving = false)
            }
        }
    }
}
