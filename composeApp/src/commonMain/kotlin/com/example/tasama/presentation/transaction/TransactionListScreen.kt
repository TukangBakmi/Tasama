package com.example.tasama.presentation.transaction

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.tooling.preview.Preview
import com.example.tasama.domain.model.Transaction
import com.example.tasama.domain.model.TransactionType
import com.example.tasama.presentation.components.CurrencyVisualTransformation
import com.example.tasama.util.formatCurrency
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
fun TransactionListScreen(
    viewModel: TransactionViewModel = koinViewModel(),
    currency: String = "IDR"
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbar = com.example.tasama.presentation.main.LocalSnackbarHostState.current
    var editing by remember { mutableStateOf<Transaction?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Transaction?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(uiState.error) {
        uiState.error?.let { snackbar.showSnackbar(it) }
    }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = null; showEditor = true },
                icon = { Text("+") },
                text = { Text("Add transaction") }
            )
        },
        contentWindowInsets = WindowInsets.statusBars
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Text(
                "Transactions",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 20.dp, bottom = 16.dp)
            )
            if (uiState.transactions.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Your transactions will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.transactions, key = { it.id }) { transaction ->
                        TransactionRow(
                            transaction = transaction,
                            currency = currency,
                            onClick = { editing = transaction; showEditor = true },
                            onDelete = { pendingDelete = transaction }
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        TransactionEditorDialog(
            initial = editing,
            currency = currency,
            saving = uiState.isSaving,
            onDismiss = { showEditor = false },
            onSave = { transaction ->
                viewModel.saveTransaction(transaction)
                showEditor = false
            }
        )
    }
    pendingDelete?.let { transaction ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete transaction?") },
            text = { Text("This transaction will be removed from your history.") },
            confirmButton = {
                TextButton(
                    enabled = !uiState.isSaving,
                    onClick = { viewModel.deleteTransaction(transaction.id); pendingDelete = null }
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TransactionRow(
    transaction: Transaction,
    currency: String,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val color = if (transaction.type == TransactionType.INCOME) MaterialTheme.colorScheme.tertiary
    else MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(transaction.note.ifBlank { transaction.category }, style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium)
                Text(
                    "${transaction.category} · ${transaction.createdAt.transactionDate()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "${if (transaction.type == TransactionType.INCOME) "+" else "−"}${transaction.amount.formatCurrency(currency)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = color
            )
            IconButton(onClick = onDelete) {
                Text("×", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransactionEditorDialog(
    initial: Transaction?,
    currency: String,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (Transaction) -> Unit
) {
    var type by remember(initial) { mutableStateOf(initial?.type ?: TransactionType.EXPENSE) }
    var amount by remember(initial) { mutableStateOf(initial?.amount?.toString().orEmpty()) }
    var category by remember(initial) { mutableStateOf(initial?.category ?: "Food") }
    var note by remember(initial) { mutableStateOf(initial?.note.orEmpty()) }
    var dateMillis by remember(initial) {
        mutableLongStateOf(initial?.createdAt?.takeIf { it > 0L } ?: Clock.System.now().toEpochMilliseconds())
    }
    var datePickerOpen by remember { mutableStateOf(false) }
    val categories = if (type == TransactionType.EXPENSE)
        listOf("Food", "Transport", "Shopping", "Bills", "Entertainment", "Health", "Other")
    else listOf("Salary", "Investment", "Gift", "Other")

    Dialog(onDismissRequest = { if (!saving) onDismiss() }) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    if (initial == null) "Add transaction" else "Edit transaction",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = type == TransactionType.EXPENSE,
                        onClick = { type = TransactionType.EXPENSE; category = "Food" },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)
                    ) { Text("Expense") }
                    SegmentedButton(
                        selected = type == TransactionType.INCOME,
                        onClick = { type = TransactionType.INCOME; category = "Salary" },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)
                    ) { Text("Income") }
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { value -> if (value.all(Char::isDigit)) amount = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Amount") },
                    prefix = { Text(currency) },
                    visualTransformation = CurrencyVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    singleLine = true
                )
                Text("Category", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { item ->
                        FilterChip(selected = category == item, onClick = { category = item }, label = { Text(item) })
                    }
                }
                OutlinedButton(onClick = { datePickerOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Date · ${dateMillis.transactionDate()}")
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Note (optional)") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    singleLine = true
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val value = amount.toLongOrNull() ?: return@Button
                            val updated = initial?.copy(
                                amount = value, type = type, category = category, note = note.trim(), createdAt = dateMillis
                            ) ?: Transaction(
                                amount = value, type = type, category = category, note = note.trim(), createdAt = dateMillis
                            )
                            onSave(updated)
                        },
                        enabled = !saving && (amount.toLongOrNull() ?: 0L) > 0L && category.isNotBlank()
                    ) {
                        if (saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Save")
                    }
                }
            }
        }
    }

    if (datePickerOpen) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = dateMillis)
        DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { dateMillis = it }
                    datePickerOpen = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { datePickerOpen = false }) { Text("Cancel") } }
        ) { DatePicker(state = pickerState) }
    }
}

private fun Long.transactionDate(): String = try {
    Instant.fromEpochMilliseconds(this)
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date.toString()
} catch (_: Exception) { "—" }

@Preview
@Composable
fun TransactionListPreview() {
    MaterialTheme {
        TransactionRow(
            transaction = Transaction(id = "preview", note = "Lunch", category = "Food", amount = 12000),
            currency = "IDR",
            onClick = {},
            onDelete = {}
        )
    }
}
