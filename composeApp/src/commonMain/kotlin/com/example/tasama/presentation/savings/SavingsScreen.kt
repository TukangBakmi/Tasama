package com.example.tasama.presentation.savings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tasama.domain.model.*
import com.example.tasama.presentation.components.CurrencyVisualTransformation
import com.example.tasama.presentation.components.LocalTransientFeedbackHandler
import com.example.tasama.presentation.components.UserAvatar
import com.example.tasama.presentation.main.LocalSnackbarHostState
import com.example.tasama.util.formatCurrency
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.datetime.*
import kotlin.time.Clock
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsScreen(
    viewModel: SavingsViewModel = koinViewModel(),
    onNavigateToDetail: (String) -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = LocalSnackbarHostState.current
    val feedbackHandler = LocalTransientFeedbackHandler.current

    LaunchedEffect(uiState.selectedSpaceId) {
        if (uiState.selectedSpaceId != null && !uiState.showSpaceDetails) {
            println("DEBUG: [Savings] List screen displayed")
            onNavigateToDetail(uiState.selectedSpaceId!!)
            viewModel.onSpaceHandled()
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { uiState.error }
            .filterNotNull()
            .collect { error ->
                viewModel.clearError()
                snackbarHostState.showSnackbar(error)
            }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Savings Spaces", fontWeight = FontWeight.Bold) },
                    actions = {
                        IconButton(onClick = { viewModel.onAddSpaceClick() }) {
                            Icon(Icons.Default.Add, contentDescription = "Add Space")
                        }
                    }
                )
            },
            contentWindowInsets = WindowInsets(0)
        ) { paddingValues ->
            Box(modifier = Modifier.padding(paddingValues)) {
                SavingsContent(
                    uiState = uiState,
                    onSpaceClick = { viewModel.onSpaceClick(it) },
                    onAcceptInvite = { viewModel.acceptInvitation(it) },
                    onDeclineInvite = { viewModel.declineInvitation(it) }
                )
            }

            if (uiState.showAddSpaceDialog) {
                AddSpaceDialog(
                    userCurrency = uiState.userCurrency,
                    onDismiss = { viewModel.onDismissAddSpace() },
                    onConfirm = { name, target, date, icon, type, desc, currency ->
                        viewModel.addSpace(
                            SavingsSpace(
                                name = name,
                                targetAmount = target,
                                targetDate = date,
                                icon = icon,
                                type = type,
                                description = desc,
                                currency = currency
                            )
                        )
                        viewModel.onDismissAddSpace()
                    }
                )
            }

            if (uiState.showInviteMemberDialog) {
                InviteMemberDialog(
                    uiState = uiState,
                    onDismiss = { viewModel.onDismissInvite() },
                    onQueryChange = { viewModel.onSearchQueryChange(it) },
                    onInvite = { viewModel.inviteMember(it, feedbackHandler) }
                )
            }

            if (uiState.showAddTransactionDialog) {
                val space = uiState.selectedSpace
                if (space != null) {
                    AddTransactionDialog(
                        currency = space.currency,
                        onDismiss = { viewModel.onDismissAddTransaction() },
                        isSaving = uiState.isSavingTransaction,
                        onConfirm = { amount, type, note, category, date ->
                            viewModel.addTransaction(amount, type, note, category, date)
                        }
                    )
                }
            }

            if (uiState.showRemovedFromSpaceDialog) {
                // The dialog is being phased out in favor of the notification/toast
                // but we keep the logic here for now to ensure no compile errors if it's still referenced
            }
        }
    }
}

@Composable
fun RemovedFromSpaceDialog(onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = { }, // Force confirmation
        title = { Text("Removed from Savings Space") },
        text = { Text("You no longer have access to this Savings Space.") },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("OK")
            }
        }
    )
}

@Composable
fun SavingsContent(
    uiState: SavingsUiState,
    onSpaceClick: (String) -> Unit,
    onAcceptInvite: (String) -> Unit,
    onDeclineInvite: (String) -> Unit
) {
    val personalSpaces = remember(uiState.savingsSpaces) {
        uiState.savingsSpaces.filter { it.type == SavingsSpaceType.PERSONAL }
    }
    val groupSpaces = remember(uiState.savingsSpaces) {
        uiState.savingsSpaces.filter { it.type != SavingsSpaceType.PERSONAL }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (uiState.myInvitations.isNotEmpty()) {
            item {
                Text(
                    "Pending Invitations",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            items(uiState.myInvitations) { invitation ->
                InvitationItem(
                    invitation = invitation,
                    onAccept = { onAcceptInvite(invitation.id) },
                    onDecline = { onDeclineInvite(invitation.id) }
                )
            }
        }

        if (uiState.savingsSpaces.isEmpty() && !uiState.isLoading) {
            item {
                Text(
                    "Your Spaces",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No savings spaces yet. Create one!", color = Color.Gray)
                }
            }
        } else {
            listOf("Personal" to personalSpaces, "Group" to groupSpaces).forEach { (typeName, spacesOfType) ->
                if (spacesOfType.isNotEmpty()) {
                    item(key = "header_$typeName") {
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            Text(
                                text = typeName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                letterSpacing = 1.2.sp
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(top = 4.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                            )
                        }
                    }
                    items(spacesOfType, key = { it.id }) { space ->
                        SavingsSpaceItem(
                            space = space,
                            onClick = { onSpaceClick(space.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun InvitationItem(
    invitation: SavingsInvitation,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("📩", fontSize = 20.sp)
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = invitation.spaceName,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text("Invited by ${invitation.inviterName}", style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onAccept) {
                Icon(Icons.Default.Check, contentDescription = "Accept", tint = Color(0xFF2E7D32))
            }
            IconButton(onClick = onDecline) {
                Icon(Icons.Default.Close, contentDescription = "Decline", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun SavingsSpaceItem(
    space: SavingsSpace,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(space.icon, fontSize = 24.sp)
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(
                            text = space.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            space.balance.formatCurrency(space.currency),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = Color.Gray)
            }

            if (space.targetAmount != null && space.targetAmount > 0) {
                val progress = (space.balance.toDouble() / space.targetAmount).toFloat().coerceIn(0f, 1f)
                Spacer(Modifier.height(20.dp))
                Column {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${(progress * 100).toInt()}% of ${space.targetAmount.formatCurrency(space.currency)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray
                        )
                        if (progress >= 1f) {
                            Text("Goal Reached! 🎉", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color(0xFF2E7D32))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceDetailsScreen(
    uiState: SavingsUiState,
    isOwner: Boolean,
    currentUserId: String,
    onBack: () -> Unit,
    onAddTransaction: (String) -> Unit,
    onConfirmAddTransaction: (Long, TransactionType, String, String, Long) -> Unit,
    onConfirmEditTransaction: (SavingsTransaction) -> Unit = {},
    isSavingTransaction: Boolean = false,
    onDismissAddTransaction: () -> Unit,
    onInvite: (String) -> Unit,
    onEdit: (SavingsSpace) -> Unit,
    onDelete: (String) -> Unit,
    onLeave: () -> Unit,
    onRemoveMember: (String) -> Unit,
    onTransferOwnership: (String) -> Unit,
    onCancelInvitation: (String) -> Unit,
    onDeleteTransaction: (SavingsTransaction) -> Unit,
    onConvertToGroup: () -> Unit = {},
    onDismissConvertToGroup: () -> Unit = {},
    onConfirmConvertToGroup: () -> Unit = {},
    onMemberClick: (SavingsMember) -> Unit = {},
    onDismissMemberProfile: () -> Unit = {},
    onOpenChat: (String) -> Unit = {},
    onCopyUserId: (String) -> Unit = {},
    onExportCsv: () -> Unit = {}
) {
    val space = uiState.selectedSpace ?: run {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                if (uiState.isLoading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
            }
        }
        return
    }
    val isPersonal = space.type == SavingsSpaceType.PERSONAL
    
    val tabs = remember(isPersonal) {
        if (isPersonal) listOf("Overview", "History")
        else listOf("Overview", "History", "Members")
    }
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val coroutineScope = rememberCoroutineScope()

    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var showDeleteTransactionConfirm by remember { mutableStateOf(false) }
    var transactionToDelete by remember { mutableStateOf<SavingsTransaction?>(null) }
    var transactionToEdit by remember { mutableStateOf<SavingsTransaction?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = space.targetDate
    )

    val effectiveIsOwner = isOwner

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(space.icon)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = space.name,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (effectiveIsOwner) {
                        var showMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More")
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false }
                            ) {
                                if (!space.isDefault) {
                                    DropdownMenuItem(
                                        text = { Text("Edit Space") },
                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            showEditDialog = true
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Export Report (CSV/Excel)") },
                                    leadingIcon = { Icon(Icons.Default.TableChart, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onExportCsv()
                                    }
                                )
                                if (isPersonal && !space.isDefault) {
                                    DropdownMenuItem(
                                        text = { Text("Convert to Group") },
                                        leadingIcon = { Icon(Icons.Default.Group, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            onConvertToGroup()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 2.dp,
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp).navigationBarsPadding(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (!space.isDefault && effectiveIsOwner) {
                        OutlinedButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Delete")
                        }
                    } else if (!space.isDefault) {
                        OutlinedButton(
                            onClick = { showLeaveConfirm = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Leave")
                        }
                    }

                    Button(
                        onClick = { onAddTransaction(space.id) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add transaction")
                    }
                }
            }
        },
        contentWindowInsets = WindowInsets(0)
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            Column(modifier = Modifier.fillMaxSize()) {
                SecondaryTabRow(
                    selectedTabIndex = pagerState.currentPage,
                    containerColor = Color.Transparent
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = pagerState.currentPage == index,
                            onClick = {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(index)
                                }
                            },
                            text = { Text(title) }
                        )
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f),
                    beyondViewportPageCount = 0
                ) { page ->
                    when (page) {
                        0 -> OverviewTab(
                            space = space,
                            transactions = uiState.transactions,
                            canManageTransactions = effectiveIsOwner,
                            onDeleteTransaction = { tx ->
                                transactionToDelete = tx
                                showDeleteTransactionConfirm = true
                            },
                            onEditTransaction = { tx -> transactionToEdit = tx },
                            onExportCsv = onExportCsv
                        )
                        1 -> HistoryTab(uiState.activityHistory)
                        2 -> {
                            if (!isPersonal) {
                                MembersTab(
                                    space = space,
                                    isOwner = effectiveIsOwner,
                                    currentUserId = currentUserId,
                                    pendingInvitations = uiState.pendingInvitations,
                                    onInvite = { onInvite(space.id) },
                                    onRemove = onRemoveMember,
                                    onTransfer = onTransferOwnership,
                                    onCancelInvitation = onCancelInvitation,
                                    onMemberClick = onMemberClick
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.showAddTransactionDialog || transactionToEdit != null) {
                AddTransactionDialog(
                    currency = space.currency,
                    initialTransaction = transactionToEdit,
                    isSaving = isSavingTransaction,
                    onDismiss = {
                        transactionToEdit = null
                        onDismissAddTransaction()
                    },
                    onConfirm = { amount, type, note, category, date ->
                        val editing = transactionToEdit
                        if (editing == null) onConfirmAddTransaction(amount, type, note, category, date)
                        else {
                            onConfirmEditTransaction(
                                editing.copy(
                                    amount = amount,
                                    type = type,
                                    note = note,
                                    category = category,
                                    timestamp = date
                                )
                            )
                            transactionToEdit = null
                        }
                    }
                )
            }
        }

        if (uiState.selectedMember != null) {
            MemberProfileBottomSheet(
                member = uiState.selectedMember,
                onDismiss = onDismissMemberProfile,
                onOpenChat = onOpenChat,
                onCopyUserId = onCopyUserId
            )
        }
    }

    if (showDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let {
                        onEdit(space.copy(targetDate = it))
                    }
                    showDatePicker = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showEditDialog) {
        AddSpaceDialog(
            initialSpace = space,
            userCurrency = space.currency,
            onDismiss = { showEditDialog = false },
            onConfirm = { name, target, date, icon, spaceType, desc, currency ->
                onEdit(
                    space.copy(
                        name = name,
                        targetAmount = target,
                        targetDate = date,
                        icon = icon,
                        type = spaceType,
                        description = desc,
                        currency = currency
                    )
                )
                showEditDialog = false
            }
        )
    }

    if (showDeleteConfirm) {
        val isGroup = space.type != SavingsSpaceType.PERSONAL
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Savings Space?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This action will permanently delete this Savings Space and all its contribution history.")
                    if (isGroup) {
                        Text(
                            "Warning: This will also remove access and history for all other members.",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onDelete(space.id); showDeleteConfirm = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete Permanently")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirm = false },
            title = { Text("Leave Savings Space?") },
            text = { Text("You will no longer be able to see or contribute to this space.") },
            confirmButton = {
                Button(onClick = { onLeave(); showLeaveConfirm = false }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text("Leave")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteTransactionConfirm && transactionToDelete != null) {
        AlertDialog(
            onDismissRequest = { 
                showDeleteTransactionConfirm = false
                transactionToDelete = null
            },
            title = { Text("Delete Contribution?") },
            text = {
                Column {
                    Text("Are you sure you want to delete this contribution of ${transactionToDelete!!.amount.formatCurrency(transactionToDelete!!.currency)}?")
                    if (transactionToDelete!!.note.isNotBlank()) {
                        Text("Note: ${transactionToDelete!!.note}", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("This will reduce the space balance.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteTransaction(transactionToDelete!!)
                        showDeleteTransactionConfirm = false
                        transactionToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { 
                    showDeleteTransactionConfirm = false
                    transactionToDelete = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (uiState.showConvertToGroupDialog) {
        AlertDialog(
            onDismissRequest = { onDismissConvertToGroup() },
            title = { Text("Convert to Group Savings?") },
            text = { Text("Your existing savings balance, contribution history, target, due date, and other Savings Space data will be preserved. After conversion, you can invite other members to this Savings Space.") },
            confirmButton = {
                Button(onClick = onConfirmConvertToGroup) {
                    Text("Convert")
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissConvertToGroup() }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun OverviewTab(
    space: SavingsSpace,
    transactions: List<SavingsTransaction>,
    onDeleteTransaction: (SavingsTransaction) -> Unit,
    canManageTransactions: Boolean = false,
    onEditTransaction: (SavingsTransaction) -> Unit = {},
    onExportCsv: () -> Unit = {}
) {
    val deposits = remember(transactions) { transactions.filter { it.type == TransactionType.INCOME } }
    val withdrawals = remember(transactions) { transactions.filter { it.type == TransactionType.EXPENSE } }
    val totalDeposits = remember(deposits) { deposits.sumOf { it.amount } }
    val totalWithdrawals = remember(withdrawals) { withdrawals.sumOf { it.amount } }
    val contributions = remember(deposits) {
        deposits.groupBy { it.userName.ifEmpty { "Member" } }
            .mapValues { (_, txs) -> txs.sumOf { it.amount } }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Goal Progress
        if (space.targetAmount != null && space.targetAmount > 0) {
            item {
                val progress = (space.balance.toDouble() / space.targetAmount).toFloat().coerceIn(0f, 1f)
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text("Goal Progress", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        
                        if (space.targetDate != null) {
                            val now = Clock.System.now().toEpochMilliseconds()
                            val remaining: Long = space.targetDate - now
                            val daysRemaining: Long = if (remaining > 0L) remaining / (1000L * 60 * 60 * 24) else 0L
                            
                            Surface(
                                color = if (daysRemaining < 7) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        Icons.Default.DateRange,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (daysRemaining < 7) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (daysRemaining > 0) "$daysRemaining days left" else "Deadline reached",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (daysRemaining < 7) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(12.dp).clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = space.balance.formatCurrency(space.currency),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Target: ${space.targetAmount.formatCurrency(space.currency)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.Gray
                        )
                    }
                }
            }
        }

        // Summary Cards: Total Savings vs Total Spent
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Total Deposits (Income)
                Card(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Total Savings", style = MaterialTheme.typography.labelSmall, color = Color(0xFF2E7D32), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(totalDeposits.toLong().formatCurrency(space.currency), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFF1B5E20))
                    }
                }

                // Total Withdrawals (Expenses)
                Card(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = Color(0xFFC62828), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Total Spent", style = MaterialTheme.typography.labelSmall, color = Color(0xFFC62828), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(totalWithdrawals.toLong().formatCurrency(space.currency), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color(0xFFB71C1C))
                    }
                }
            }
        }

        // Group member contribution summary
        if (contributions.isNotEmpty() && totalDeposits > 0) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Member Contributions",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "${contributions.size} Contributors",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }

                        // Multi-color segmented ratio bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            val colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary,
                                MaterialTheme.colorScheme.secondary,
                                Color(0xFF4CAF50),
                                Color(0xFFFF9800)
                            )
                            contributions.entries.forEachIndexed { index, entry ->
                                val shareRatio = (entry.value.toDouble() / totalDeposits).toFloat().coerceIn(0f, 1f)
                                if (shareRatio > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .weight(shareRatio)
                                            .fillMaxHeight()
                                            .background(colors[index % colors.size])
                                    )
                                }
                            }
                        }

                        // Individual contributor breakdown list
                        val colors = listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.tertiary,
                            MaterialTheme.colorScheme.secondary,
                            Color(0xFF4CAF50),
                            Color(0xFFFF9800)
                        )
                        contributions.entries.forEachIndexed { index, (name, amount) ->
                            val percent = ((amount.toDouble() / totalDeposits) * 100).toInt()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(colors[index % colors.size])
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = amount.toLong().formatCurrency(space.currency),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "($percent%)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Export Report Button
        item {
            OutlinedButton(
                onClick = onExportCsv,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Export Report to Excel / CSV", fontWeight = FontWeight.Bold)
            }
        }

        if (space.description.isNotEmpty()) {
            item {
                Column {
                    Text("Description", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(space.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        item {
            Text("Recent Contributions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (transactions.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    Text("No transactions yet", color = Color.Gray)
                }
            }
        } else {
            items(transactions, key = { it.id }) { tx ->
                TransactionListItem(
                    tx,
                    canManage = canManageTransactions,
                    onEdit = { onEditTransaction(tx) },
                    onDelete = { onDeleteTransaction(tx) }
                )
            }
        }
    }
}

@Composable
fun HistoryTab(activities: List<SavingsActivity>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (activities.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    Text("No activity yet", color = Color.Gray)
                }
            }
        } else {
            items(activities, key = { it.id }) { activity ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = getHistoryActivityIcon(activity.type),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = getHistoryActivityTitle(activity.type),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = getHistoryActivityDetails(activity),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    
                    val formatted = formatTimestamp(activity.timestamp)
                    val timeParts = formatted.split(", ")
                    val dateStr = timeParts.getOrNull(0) ?: ""
                    val timeStr = timeParts.getOrNull(1) ?: ""

                    Column(
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = dateStr,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                        Text(
                            text = timeStr,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun getHistoryActivityIcon(type: SavingsActivityType): androidx.compose.ui.graphics.vector.ImageVector {
    return when (type) {
        SavingsActivityType.TRANSACTION_ADDED -> Icons.Default.Add
        SavingsActivityType.TRANSACTION_UPDATED -> Icons.Default.Edit
        SavingsActivityType.TRANSACTION_DELETED -> Icons.Default.Delete
        SavingsActivityType.MEMBER_JOINED,
        SavingsActivityType.INVITATION_ACCEPTED -> Icons.Default.Person
        SavingsActivityType.MEMBER_LEFT,
        SavingsActivityType.MEMBER_REMOVED -> Icons.Default.PersonRemove
        SavingsActivityType.INVITATION_SENT -> Icons.Default.PersonAdd
        SavingsActivityType.INVITATION_DECLINED -> Icons.Default.Close
        SavingsActivityType.SPACE_CREATED -> Icons.Default.AddCircle
        SavingsActivityType.SPACE_UPDATED -> Icons.Default.Edit
        SavingsActivityType.SPACE_DELETED -> Icons.Default.Delete
        SavingsActivityType.OWNERSHIP_TRANSFERRED -> Icons.Default.SwapHoriz
        SavingsActivityType.TARGET_DATE_UPDATED,
        SavingsActivityType.DUE_DATE_UPDATED -> Icons.Default.Event
        SavingsActivityType.TARGET_AMOUNT_UPDATED -> Icons.Default.Flag
        else -> Icons.Default.History
    }
}

private fun getHistoryActivityTitle(type: SavingsActivityType): String {
    return when (type) {
        SavingsActivityType.TRANSACTION_ADDED -> "Contribution added"
        SavingsActivityType.TRANSACTION_UPDATED -> "Contribution updated"
        SavingsActivityType.TRANSACTION_DELETED -> "Contribution removed"
        SavingsActivityType.MEMBER_JOINED,
        SavingsActivityType.INVITATION_ACCEPTED -> "Member joined"
        SavingsActivityType.MEMBER_LEFT -> "Member left"
        SavingsActivityType.MEMBER_REMOVED -> "Member removed"
        SavingsActivityType.INVITATION_SENT -> "Invitation sent"
        SavingsActivityType.INVITATION_DECLINED -> "Invitation declined"
        SavingsActivityType.SPACE_CREATED -> "Space created"
        SavingsActivityType.SPACE_UPDATED -> "Space details updated"
        SavingsActivityType.SPACE_DELETED -> "Space deleted"
        SavingsActivityType.OWNERSHIP_TRANSFERRED -> "Ownership transferred"
        SavingsActivityType.TARGET_DATE_UPDATED,
        SavingsActivityType.DUE_DATE_UPDATED -> "Due date updated"
        SavingsActivityType.TARGET_AMOUNT_UPDATED -> "Target amount updated"
        else -> "Savings update"
    }
}

private fun getHistoryActivityDetails(activity: SavingsActivity): String {
    return when (activity.type) {
        SavingsActivityType.TRANSACTION_ADDED,
        SavingsActivityType.TRANSACTION_UPDATED -> {
            val details = activity.details
                .replace("Added contribution: ", "")
                .replace("Edited contribution: ", "")
            "${activity.userName} · $details"
        }
        SavingsActivityType.TRANSACTION_DELETED -> {
            "${activity.userName} · Removed a contribution"
        }
        SavingsActivityType.MEMBER_JOINED,
        SavingsActivityType.INVITATION_ACCEPTED -> {
            activity.userName
        }
        SavingsActivityType.MEMBER_LEFT -> {
            activity.userName
        }
        SavingsActivityType.MEMBER_REMOVED -> {
            activity.details
        }
        SavingsActivityType.INVITATION_SENT -> {
            activity.details
        }
        else -> activity.details
    }
}

@Composable
fun MembersTab(
    space: SavingsSpace,
    isOwner: Boolean,
    currentUserId: String,
    pendingInvitations: List<SavingsInvitation>,
    onInvite: () -> Unit,
    onRemove: (String) -> Unit,
    onTransfer: (String) -> Unit,
    onCancelInvitation: (String) -> Unit,
    onMemberClick: (SavingsMember) -> Unit = {}
) {


    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (isOwner) {
            item {
                Button(
                    onClick = onInvite,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Person, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Invite Member")
                }
            }
        }

        if (pendingInvitations.isNotEmpty()) {
            item {
                Text("Pending Invitations", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(pendingInvitations) { inv ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(inv.inviteeName.ifBlank { "User ${inv.inviteeId.takeLast(4)}" }, fontWeight = FontWeight.Medium)
                        Text("Pending", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (isOwner) {
                        TextButton(onClick = { onCancelInvitation(inv.id) }) {
                            Text("Cancel", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        item {
            Text("Members", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        items(space.members, key = { it.userId }) { member ->
            val isCurrentUser = member.userId == currentUserId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isCurrentUser) { onMemberClick(member) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(
                        user = User(name = member.name, avatarUrl = member.avatarUrl),
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(member.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (member.userId == space.ownerId) "Owner" else "Member",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray
                        )
                    }
                }
                
                if (isOwner && member.userId != currentUserId && member.userId != space.ownerId) {
                    var showMemberOptions by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { showMemberOptions = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = showMemberOptions,
                            onDismissRequest = { showMemberOptions = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Transfer Ownership") },
                                onClick = {
                                    onTransfer(member.userId)
                                    showMemberOptions = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Remove Member", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    onRemove(member.userId)
                                    showMemberOptions = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TransactionListItem(
    tx: SavingsTransaction,
    canManage: Boolean = false,
    onEdit: () -> Unit = {},
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Text(if (tx.type == TransactionType.INCOME) "+" else "-", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(tx.note.ifBlank { "Contribution" }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("by ${tx.userName}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${if (tx.type == TransactionType.INCOME) "" else "-"} ${tx.amount.formatCurrency(tx.currency)}",
                fontWeight = FontWeight.Bold,
                color = if (tx.type == TransactionType.INCOME) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error
            )
            if (canManage) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit transaction", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete transaction", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSpaceDialog(
    initialSpace: SavingsSpace? = null,
    userCurrency: String,
    onDismiss: () -> Unit,
    onConfirm: (String, Long?, Long?, String, SavingsSpaceType, String, String) -> Unit
) {
    var name by remember { mutableStateOf(initialSpace?.name ?: "") }
    var description by remember { mutableStateOf(initialSpace?.description ?: "") }
    var targetText by remember { mutableStateOf(initialSpace?.targetAmount?.toString() ?: "") }
    var icon by remember { mutableStateOf(initialSpace?.icon ?: "💰") }
    var type by remember {
        mutableStateOf(
            if (initialSpace?.type == SavingsSpaceType.COUPLE) SavingsSpaceType.GROUP
            else initialSpace?.type ?: SavingsSpaceType.PERSONAL
        )
    }
    var currency by remember { mutableStateOf(initialSpace?.currency ?: userCurrency) }

    var targetDate by remember { mutableStateOf(initialSpace?.targetDate) }
    var showDatePicker by remember { mutableStateOf(false) }

    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = targetDate)

    val targetAmount = parseNumericInput(targetText)
    val showDueDate = targetAmount != null && targetAmount > 0

    LaunchedEffect(showDueDate) {
        if (!showDueDate) {
            targetDate = null
        }
    }

    val icons = listOf("💰", "🏠", "🚗", "✈️", "🎓", "💍", "🏖️", "🎁", "📱", "💻", "☕", "🎮")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initialSpace == null) "Create Savings Space" else "Edit Savings Space",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                // =========================
                // ICON SELECTOR
                // =========================
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        icons.take(6).forEach { emoji ->
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (icon == emoji)
                                            MaterialTheme.colorScheme.primaryContainer
                                        else
                                            Color.Transparent
                                    )
                                    .border(
                                        1.dp,
                                        if (icon == emoji)
                                            MaterialTheme.colorScheme.primary
                                        else
                                            Color.Gray.copy(alpha = 0.3f),
                                        CircleShape
                                    )
                                    .clickable {
                                        icon = emoji
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = emoji,
                                    fontSize = 17.sp
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        icons.drop(6).forEach { emoji ->
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (icon == emoji)
                                            MaterialTheme.colorScheme.primaryContainer
                                        else
                                            Color.Transparent
                                    )
                                    .border(
                                        1.dp,
                                        if (icon == emoji)
                                            MaterialTheme.colorScheme.primary
                                        else
                                            Color.Gray.copy(alpha = 0.3f),
                                        CircleShape
                                    )
                                    .clickable {
                                        icon = emoji
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = emoji,
                                    fontSize = 17.sp
                                )
                            }
                        }
                    }
                }

                // =========================
                // NAME
                // =========================
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = {
                        Text(
                            text = "Name",
                            fontSize = 12.sp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(
                        fontSize = 14.sp
                    )
                )

                // =========================
                // TARGET AMOUNT
                // =========================
                OutlinedTextField(
                    value = targetText,
                    onValueChange = {
                        targetText = it.filter { c -> c.isDigit() }
                    },
                    label = {
                        Text(
                            text = "Target Amount (Optional)",
                            fontSize = 12.sp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                    ),
                    visualTransformation = CurrencyVisualTransformation(),
                    textStyle = LocalTextStyle.current.copy(
                        fontSize = 14.sp
                    ),
                    trailingIcon = {
                        Row(
                            modifier = Modifier.padding(end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (targetDate != null && showDueDate) {
                                val date = Instant.fromEpochMilliseconds(targetDate!!)
                                    .toLocalDateTime(TimeZone.currentSystemDefault())
                                    .date

                                Text(
                                    text = "${date.day.toString().padStart(2, '0')}/" +
                                            "${date.month.number.toString().padStart(2, '0')}/" +
                                            date.year.toString().takeLast(2),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(end = 2.dp)
                                )
                            }

                            IconButton(
                                onClick = { showDatePicker = true },
                                enabled = showDueDate,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DateRange,
                                    contentDescription = "Set due date",
                                    modifier = Modifier.size(20.dp),
                                    tint = if (showDueDate)
                                        MaterialTheme.colorScheme.primary
                                    else
                                        Color.Gray.copy(alpha = 0.5f)
                                )
                            }
                        }
                    }
                )

                // =========================
                // DESCRIPTION
                // =========================
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = {
                        Text(
                            text = "Description (Optional)",
                            fontSize = 12.sp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(
                        fontSize = 14.sp
                    )
                )

                // =========================
                // SPACE TYPE
                // =========================
                if (initialSpace == null) {

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(SavingsSpaceType.PERSONAL, SavingsSpaceType.GROUP).forEach { spaceType ->
                            val selected = type == spaceType

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected)
                                            MaterialTheme.colorScheme.primary
                                        else
                                            Color.Transparent
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (selected)
                                            MaterialTheme.colorScheme.primary
                                        else
                                            MaterialTheme.colorScheme.outline.copy(
                                                alpha = 0.5f
                                            ),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        type = spaceType
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (spaceType == SavingsSpaceType.PERSONAL) "Personal" else "Group",
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    color = when {
                                        selected ->
                                            MaterialTheme.colorScheme.onPrimary

                                        else ->
                                            MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }


                }
            }
        },

        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onConfirm(
                            name.trim(),
                            targetAmount,
                            targetDate,
                            icon,
                            type,
                            description.trim(),
                            currency
                        )
                    }
                },
                modifier = Modifier.height(40.dp)
            ) {
                Text(
                    text = if (initialSpace == null) "Create" else "Save",
                    fontSize = 13.sp
                )
            }
        },

        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(40.dp)
            ) {
                Text(
                    text = "Cancel",
                    fontSize = 13.sp
                )
            }
        }
    )

    if (showDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    targetDate = datePickerState.selectedDateMillis
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(
                state = datePickerState,
                title = {
                    Text(
                        "Set Due Date",
                        modifier = Modifier.padding(start = 24.dp, top = 24.dp),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            )
        }
    }
}

@Composable
fun InviteMemberDialog(
    uiState: SavingsUiState,
    onDismiss: () -> Unit,
    onQueryChange: (String) -> Unit,
    onInvite: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Invite Member") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onQueryChange,
                    label = { Text("Search by name or ID") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                if (uiState.isSearching) {
                    Box(modifier = Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }

                if (uiState.searchedUser != null && !uiState.filteredContacts.any { it.id == uiState.searchedUser.id }) {
                    Text("Found User", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    UserSelectionItem(user = uiState.searchedUser, onSelect = { onInvite(uiState.searchedUser.id) })
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                }

                if (uiState.filteredContacts.isNotEmpty()) {
                    Text("Suggested Contacts", style = MaterialTheme.typography.labelMedium, color = Color.Gray)
                    LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                        items(uiState.filteredContacts) { contact ->
                            UserSelectionItem(user = contact, onSelect = { onInvite(contact.id) })
                        }
                    }
                } else if (!uiState.isSearching && uiState.searchQuery.isNotEmpty() && uiState.searchedUser == null) {
                    Text("No users found", style = MaterialTheme.typography.bodySmall, color = Color.Gray, modifier = Modifier.padding(8.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun UserSelectionItem(user: User, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onSelect() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        UserAvatar(
            user = user,
            modifier = Modifier.size(40.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(user.name, fontWeight = FontWeight.Medium)
            Text("ID: ${user.shortId}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
        Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTransactionDialog(
    currency: String,
    initialTransaction: SavingsTransaction? = null,
    isSaving: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (Long, TransactionType, String, String, Long) -> Unit
) {
    var amountText by remember { mutableStateOf(initialTransaction?.amount?.toString().orEmpty()) }
    var type by remember { mutableStateOf(initialTransaction?.type ?: TransactionType.EXPENSE) }
    var note by remember { mutableStateOf(initialTransaction?.note.orEmpty()) }
    var category by remember { mutableStateOf(initialTransaction?.category ?: "Food") }
    var dateMillis by remember {
        mutableLongStateOf(initialTransaction?.timestamp ?: Clock.System.now().toEpochMilliseconds())
    }
    var showDatePicker by remember { mutableStateOf(false) }
    val categories = if (type == TransactionType.EXPENSE) {
        listOf("Food", "Transport", "Shopping", "Bills", "Entertainment", "Health", "Other")
    } else {
        listOf("Salary", "Investment", "Gift", "Other")
    }
    val displayedDate = remember(dateMillis) {
        Instant.fromEpochMilliseconds(dateMillis).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(if (initialTransaction == null) "Add transaction" else "Edit transaction") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = type == TransactionType.EXPENSE,
                        onClick = { type = TransactionType.EXPENSE; category = "Food" },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                    ) { Text("Expense") }
                    SegmentedButton(
                        selected = type == TransactionType.INCOME,
                        onClick = { type = TransactionType.INCOME; category = "Salary" },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                    ) { Text("Income") }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { if (it.all(Char::isDigit)) amountText = it },
                    label = { Text("Amount") },
                    modifier = Modifier.fillMaxWidth(),
                    prefix = { Text("$currency ") },
                    visualTransformation = CurrencyVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Next
                    ),
                    singleLine = true
                )
                Text("Category", style = MaterialTheme.typography.labelMedium)
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(categories.size) { index ->
                        val option = categories[index]
                        FilterChip(
                            selected = category == option,
                            onClick = { category = option },
                            label = { Text(option) }
                        )
                    }
                }
                OutlinedButton(onClick = { showDatePicker = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Date · $displayedDate")
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done
                    ),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amount = amountText.toLongOrNull()
                    if (amount != null && amount > 0L) onConfirm(amount, type, note.trim(), category, dateMillis)
                },
                enabled = !isSaving && (amountText.toLongOrNull() ?: 0L) > 0L
            ) {
                if (isSaving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(if (initialTransaction == null) "Save" else "Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") }
        }
    )

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = dateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { dateMillis = it }
                    showDatePicker = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } }
        ) { DatePicker(state = pickerState) }
    }
}



private fun formatTimestamp(timestamp: Long): String {
    val instant = Instant.fromEpochMilliseconds(timestamp)
    val timeZone = TimeZone.currentSystemDefault()
    val dateTime = instant.toLocalDateTime(timeZone)
    val now = Clock.System.now().toLocalDateTime(timeZone)
    val today = now.date
    val yesterday = today.minus(1, DateTimeUnit.DAY)

    val timeStr = "${dateTime.hour.toString().padStart(2, '0')}:${dateTime.minute.toString().padStart(2, '0')}"

    return when {
        dateTime.date == today -> "Today, $timeStr"
        dateTime.date == yesterday -> "Yesterday, $timeStr"
        else -> {
            val monthStr = when (dateTime.month) {
                Month.JANUARY -> "Jan"
                Month.FEBRUARY -> "Feb"
                Month.MARCH -> "Mar"
                Month.APRIL -> "Apr"
                Month.MAY -> "May"
                Month.JUNE -> "Jun"
                Month.JULY -> "Jul"
                Month.AUGUST -> "Aug"
                Month.SEPTEMBER -> "Sep"
                Month.OCTOBER -> "Oct"
                Month.NOVEMBER -> "Nov"
                Month.DECEMBER -> "Dec"
                else -> ""
            }
            "$monthStr ${dateTime.dayOfMonth}, $timeStr"
        }
    }
}

private fun parseNumericInput(input: String): Long? {
    return input.filter { it.isDigit() }.toLongOrNull()
}
