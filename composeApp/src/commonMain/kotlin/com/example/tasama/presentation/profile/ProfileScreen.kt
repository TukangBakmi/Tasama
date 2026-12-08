package com.example.tasama.presentation.profile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import com.example.tasama.domain.model.AppTheme
import com.example.tasama.domain.model.BankNotificationSource
import com.example.tasama.domain.model.SavingsSpace
import com.example.tasama.domain.model.User
import com.example.tasama.presentation.components.UserAvatar
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.viewmodel.koinViewModel
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import io.github.vinceglb.filekit.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.compose.PickerResultLauncher
import io.github.vinceglb.filekit.core.PickerType
import io.github.vinceglb.filekit.core.PlatformFile
import com.example.tasama.presentation.components.LocalTransientFeedbackHandler
import com.example.tasama.presentation.components.TransientFeedback
import com.example.tasama.presentation.main.LocalSnackbarHostState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import com.example.tasama.util.cropImage
import com.example.tasama.util.decodeImageBitmap
import tasama.composeapp.generated.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel = koinViewModel(),
    notificationListenerAccessGranted: Boolean = false,
    onOpenNotificationListenerSettings: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = com.example.tasama.presentation.main.LocalSnackbarHostState.current
    val feedbackHandler = LocalTransientFeedbackHandler.current
    val clipboardManager = LocalClipboardManager.current
    rememberCoroutineScope()

    var pickedFile by remember { mutableStateOf<PlatformFile?>(null) }
    var showCropper by remember { mutableStateOf(false) }

    val pickerLauncher = rememberFilePickerLauncher(
        type = PickerType.Image,
        title = "Select Profile Picture",
        onResult = { file: PlatformFile? ->
            if (file != null) {
                pickedFile = file
                showCropper = true
            }
        }
    )

    // Side effect handlers using snapshotFlow to prevent cancellation when state is cleared
    LaunchedEffect(Unit) {
        launch {
            snapshotFlow { uiState.error }
                .filterNotNull()
                .collect { error ->
                    viewModel.clearError()
                    snackbarHostState.showSnackbar(error)
                }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text("Profile") })
            },
            contentWindowInsets = WindowInsets(0)
        ) { padding ->
            var showThemeDialog by remember { mutableStateOf(false) }
            var showCurrencyDialog by remember { mutableStateOf(false) }
            var showEditNameDialog by remember { mutableStateOf(false) }
            var showAvatarSelectionDialog by remember { mutableStateOf(false) }
            var showLogoutConfirmDialog by remember { mutableStateOf(false) }
            var showBankImportDisclosure by remember { mutableStateOf(false) }
            var bankSpaceSource by remember { mutableStateOf<BankNotificationSource?>(null) }
            var pendingBankSource by remember { mutableStateOf<BankNotificationSource?>(null) }
            var waitingForNotificationAccess by remember { mutableStateOf(false) }

            LaunchedEffect(
                notificationListenerAccessGranted,
                waitingForNotificationAccess,
                pendingBankSource
            ) {
                if (notificationListenerAccessGranted && waitingForNotificationAccess) {
                    pendingBankSource?.let {
                        viewModel.updateBankNotificationSourceEnabled(it.id, true)
                    }
                    pendingBankSource = null
                    waitingForNotificationAccess = false
                }
            }

            ProfileContent(
                uiState = uiState,
                onExportExcel = { viewModel.exportToExcel(feedbackHandler) },
                onExportPdf = { viewModel.exportToPdf(feedbackHandler) },
                onLogout = { showLogoutConfirmDialog = true },
                onCopyId = { id ->
                    clipboardManager.setText(AnnotatedString(id))
                    viewModel.onIdCopied(feedbackHandler)
                },
                onEditName = { showEditNameDialog = true },
                onEditAvatar = { showAvatarSelectionDialog = true },
                onThemeClick = { showThemeDialog = true },
                onCurrencyClick = { showCurrencyDialog = true },
                onBankSourceToggle = { source, enabled ->
                    if (!enabled) {
                        viewModel.updateBankNotificationSourceEnabled(source.id, false)
                    } else if (
                        notificationListenerAccessGranted &&
                        uiState.bankNotificationImportEnabled
                    ) {
                        viewModel.updateBankNotificationSourceEnabled(source.id, true)
                    } else {
                        pendingBankSource = source
                        showBankImportDisclosure = true
                    }
                },
                onBankDestinationClick = { source -> bankSpaceSource = source },
                onRequestNotificationAccess = {
                    pendingBankSource = null
                    showBankImportDisclosure = true
                },
                notificationListenerAccessGranted = notificationListenerAccessGranted,
                modifier = Modifier.padding(padding)
            )

            if (showEditNameDialog) {
                EditNameDialog(
                    currentName = uiState.userName,
                    onDismiss = { showEditNameDialog = false },
                    onConfirm = { newName ->
                        viewModel.updateDisplayName(newName, feedbackHandler)
                        showEditNameDialog = false
                    }
                )
            }

            if (showAvatarSelectionDialog) {
                AvatarSelectionDialog(
                    onDismiss = { showAvatarSelectionDialog = false },
                    onAvatarSelected = { avatarRes ->
                        // Since updateProfilePicture expects a URL (string),
                        // we'll store the resource name or a specific convention.
                        // For now, let's pass the resource name as the "URL".
                        viewModel.updateProfilePicture(avatarRes, feedbackHandler)
                        showAvatarSelectionDialog = false
                    },
                    onDeleteAvatar = {
                        viewModel.deleteProfilePicture(feedbackHandler)
                        showAvatarSelectionDialog = false
                    },
                    pickerLauncher = pickerLauncher,
                    showDeleteOption = uiState.profilePictureUrl != null
                )
            }

            if (showLogoutConfirmDialog) {
                AlertDialog(
                    onDismissRequest = { showLogoutConfirmDialog = false },
                    title = { Text("Log out?") },
                    text = { Text("Are you sure you want to log out of your account?") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.logout()
                                showLogoutConfirmDialog = false
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Log out")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showLogoutConfirmDialog = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            if (showBankImportDisclosure) {
                AlertDialog(
                    onDismissRequest = {
                        showBankImportDisclosure = false
                        pendingBankSource = null
                    },
                    title = { Text("Enable bank imports") },
                    text = {
                        Text(
                            "Tasama reads transaction alerts from the bank you enable and saves " +
                                "the parsed details to that bank's selected IDR Savings space. " +
                                "Notification text is not stored. Allow Tasama notifications to " +
                                "see import results."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showBankImportDisclosure = false
                            if (notificationListenerAccessGranted) {
                                pendingBankSource?.let {
                                    viewModel.updateBankNotificationSourceEnabled(it.id, true)
                                }
                                pendingBankSource = null
                            } else {
                                waitingForNotificationAccess = true
                                onOpenNotificationListenerSettings()
                            }
                        }) {
                            Text(
                                if (notificationListenerAccessGranted) {
                                    "Enable selected bank"
                                } else {
                                    "Open Android settings"
                                }
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            showBankImportDisclosure = false
                            pendingBankSource = null
                        }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            bankSpaceSource?.let { source ->
                val spaces = uiState.savingsSpaces.filter { it.currency == "IDR" }
                val selectedId = uiState.bankNotificationSavingsSpaceIds[source.id]
                    ?: uiState.bankNotificationSavingsSpaceId
                    ?: spaces.firstOrNull { it.isDefault }?.id
                    ?: spaces.firstOrNull()?.id
                if (spaces.isNotEmpty()) {
                    SettingsSelectionDialog(
                        title = "Save ${source.displayName} transactions to",
                        options = spaces.map { it.name },
                        selectedIndex = spaces.indexOfFirst { it.id == selectedId },
                        onDismiss = { bankSpaceSource = null },
                        onSelect = { index ->
                            spaces.getOrNull(index)?.let {
                                viewModel.updateBankNotificationSavingsSpaceId(source.id, it.id)
                            }
                            bankSpaceSource = null
                        }
                    )
                } else {
                    LaunchedEffect(source) { bankSpaceSource = null }
                }
            }

            if (showThemeDialog) {
                SettingsSelectionDialog(
                    title = "Select Theme",
                    options = AppTheme.entries.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } },
                    selectedIndex = AppTheme.entries.indexOf(uiState.theme),
                    onDismiss = { showThemeDialog = false },
                    onSelect = { index ->
                        viewModel.updateTheme(AppTheme.entries[index])
                        showThemeDialog = false
                    }
                )
            }

            if (showCurrencyDialog) {
                val currencies = listOf("IDR", "USD", "EUR", "GBP", "JPY")
                SettingsSelectionDialog(
                    title = "Select Currency",
                    options = currencies,
                    selectedIndex = currencies.indexOf(uiState.currency).coerceAtLeast(0),
                    onDismiss = { showCurrencyDialog = false },
                    onSelect = { index ->
                        viewModel.updateCurrency(currencies[index])
                        showCurrencyDialog = false
                    }
                )
            }

            if (showCropper && pickedFile != null) {
                ImageCropperDialog(
                    file = pickedFile!!,
                    onDismiss = {
                        showCropper = false
                        pickedFile = null
                    },
                    onConfirm = { croppedBytes ->
                        viewModel.uploadProfilePicture(croppedBytes, feedbackHandler)
                        showCropper = false
                        pickedFile = null
                    }
                )
            }
        }

        if (uiState.isExporting || uiState.isLoading || uiState.isUpdating) {
            LoadingOverlay(
                message = when {
                    uiState.isExporting -> "Exporting data..."
                    uiState.isUpdating -> "Updating profile..."
                    else -> "Loading..."
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageCropperDialog(
    file: PlatformFile,
    onDismiss: () -> Unit,
    onConfirm: (ByteArray) -> Unit
) {
    var imageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imageSize by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    var isProcessing by remember { mutableStateOf(false) }

    LaunchedEffect(file) {
        val bytes = file.readBytes()
        val bitmap = decodeImageBitmap(bytes)
        imageBitmap = bitmap
        if (bitmap != null) {
            imageSize = IntSize(bitmap.width, bitmap.height)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Crop Photo") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    isProcessing = true
                                    try {
                                        val bytes = file.readBytes()
                                        val croppedBytes = withContext(Dispatchers.Default) {
                                            cropImage(
                                                bytes,
                                                scale,
                                                offset,
                                                containerSize,
                                                imageSize
                                            )
                                        }
                                        if (croppedBytes != null) {
                                            onConfirm(croppedBytes)
                                        }
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            }
                        ) {
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                    }
                )
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .background(Color.Black)
                    .onSizeChanged { containerSize = it },
                contentAlignment = Alignment.Center
            ) {
                if (imageBitmap != null) {
                    val boxSize = with(androidx.compose.ui.platform.LocalDensity.current) {
                        minOf(containerSize.width, containerSize.height).toDp()
                    }

                    Box(
                        modifier = Modifier
                            .size(boxSize)
                            .clip(RectangleShape)
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(0.5f, 5f)
                                    offset += pan
                                }
                            }
                    ) {
                        Image(
                            bitmap = imageBitmap!!,
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                ),
                            contentScale = ContentScale.Fit
                        )
                    }

                    // Overlay for the 1:1 crop area
                    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                        val minDim = minOf(size.width, size.height)
                        val left = (size.width - minDim) / 2
                        val top = (size.height - minDim) / 2

                        // Draw dimmed background outside crop area
                        drawRect(
                            color = Color.Black.copy(alpha = 0.5f),
                            size = Size(size.width, top)
                        )
                        drawRect(
                            color = Color.Black.copy(alpha = 0.5f),
                            topLeft = Offset(0f, top + minDim),
                            size = Size(size.width, size.height - (top + minDim))
                        )
                        drawRect(
                            color = Color.Black.copy(alpha = 0.5f),
                            topLeft = Offset(0f, top),
                            size = Size(left, minDim)
                        )
                        drawRect(
                            color = Color.Black.copy(alpha = 0.5f),
                            topLeft = Offset(left + minDim, top),
                            size = Size(size.width - (left + minDim), minDim)
                        )

                        drawRect(
                            color = Color.White,
                            topLeft = Offset(left, top),
                            size = Size(minDim, minDim),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                        )
                    }
                }

                if (isProcessing) {
                    LoadingOverlay(message = "Processing image...")
                }
            }
        }
    }
}

@Composable
fun EditNameDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Name") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Display Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun AvatarSelectionDialog(
    onDismiss: () -> Unit,
    onAvatarSelected: (String) -> Unit,
    onDeleteAvatar: () -> Unit,
    pickerLauncher: PickerResultLauncher,
    showDeleteOption: Boolean
) {
    val avatars = listOf(
        Res.drawable.Avatar1, Res.drawable.Avatar2, Res.drawable.Avatar3,
        Res.drawable.Avatar4, Res.drawable.Avatar5, Res.drawable.Avatar6,
        Res.drawable.Avatar7, Res.drawable.Avatar8, Res.drawable.Avatar9
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose Avatar") },
        text = {
            Column {
                Text("Select an avatar or pick from your phone.")
                Spacer(modifier = Modifier.height(16.dp))
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.height(240.dp)
                ) {
                    items(avatars.size) { index ->
                        val avatarRes = avatars[index]
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(CircleShape)
                                .clickable {
                                    // Extract resource name to store it
                                    onAvatarSelected("avatar_${index + 1}")
                                }
                        ) {
                            Image(
                                painter = painterResource(avatarRes),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            pickerLauncher.launch()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Gallery")
                    }

                    if (showDeleteOption) {
                        OutlinedButton(
                            onClick = {
                                onDeleteAvatar()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Delete")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun SettingsSelectionDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEachIndexed { index, option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(index) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = index == selectedIndex,
                            onClick = { onSelect(index) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(option)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ProfileContent(
    uiState: ProfileUiState,
    onExportExcel: () -> Unit,
    onExportPdf: () -> Unit,
    onLogout: () -> Unit,
    onCopyId: (String) -> Unit,
    onEditName: () -> Unit,
    onEditAvatar: () -> Unit,
    onThemeClick: () -> Unit,
    onCurrencyClick: () -> Unit,
    onBankSourceToggle: (BankNotificationSource, Boolean) -> Unit = { _, _ -> },
    onBankDestinationClick: (BankNotificationSource) -> Unit = {},
    onRequestNotificationAccess: () -> Unit = {},
    notificationListenerAccessGranted: Boolean = false,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ProfileHeader(
                name = uiState.userName,
                email = uiState.userEmail,
                shortId = uiState.userShortId,
                profilePictureUrl = uiState.profilePictureUrl,
                isGuest = uiState.isGuest,
                onCopyId = onCopyId,
                onEditName = onEditName,
                onEditAvatar = onEditAvatar
            )
        }

        if (uiState.isGuest) {
            item {
                GuestWarningCard(onLogin = onLogout)
            }
        } else {
            item {
                SectionTitle("Data Export")
            }
            item {
                ProfileMenuItem(
                    icon = Icons.Default.Share,
                    title = "Export to Excel",
                    onClick = onExportExcel
                )
            }
            item {
                ProfileMenuItem(
                    icon = Icons.Default.PictureAsPdf,
                    title = "Export to PDF",
                    onClick = onExportPdf
                )
            }
        }

        item {
            SectionTitle("Settings")
        }
        item {
            ProfileMenuItem(
                icon = Icons.Default.Palette,
                title = "Theme",
                subtitle = uiState.theme.name.lowercase().replaceFirstChar { it.uppercase() },
                onClick = onThemeClick
            )
        }
        item {
            ProfileMenuItem(
                icon = Icons.Default.AttachMoney,
                title = "Currency",
                subtitle = uiState.currency,
                onClick = onCurrencyClick
            )
        }
        val idrSpaces = uiState.savingsSpaces.filter { it.currency == "IDR" }
        val enabledBankCount = BankNotificationSource.entries.count {
            uiState.bankNotificationSourcesEnabled[it.id] == true
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Bank notifications",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Turn bank alerts into transactions automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = enabledBankCount.toString() + " of " +
                                    BankNotificationSource.entries.size + " active",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
                Text(
                    text = "Choose a bank and the Savings space that should receive its transactions.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (idrSpaces.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Savings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Set up a Savings space",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Create an IDR Savings space before connecting a bank.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            if (!notificationListenerAccessGranted) {
                item {
                    NotificationAccessCard(onClick = onRequestNotificationAccess)
                }
            }

            BankNotificationSource.entries.forEach { source ->
                val configuredSpaceId = uiState.bankNotificationSavingsSpaceIds[source.id]
                val selectedId = configuredSpaceId ?: uiState.bankNotificationSavingsSpaceId
                val selectedSpace = idrSpaces.firstOrNull { it.id == selectedId }
                    ?: if (configuredSpaceId == null) {
                        idrSpaces.firstOrNull { it.isDefault } ?: idrSpaces.firstOrNull()
                    } else {
                        null
                    }
                val destinationName = selectedSpace?.name
                    ?: if (configuredSpaceId != null) {
                        "Selected space unavailable"
                    } else {
                        "Choose an IDR Savings space"
                    }

                item(key = "bank_import_" + source.id) {
                    BankImportSourceCard(
                        source = source,
                        enabled = uiState.bankNotificationSourcesEnabled[source.id] == true,
                        destinationName = destinationName,
                        onEnabledChange = { enabled -> onBankSourceToggle(source, enabled) },
                        onDestinationClick = { onBankDestinationClick(source) }
                    )
                }
            }
        }
        item {
            ProfileMenuItem(
                icon = Icons.AutoMirrored.Filled.ExitToApp,
                title = "Logout",
                titleColor = MaterialTheme.colorScheme.error,
                onClick = onLogout
            )
        }
    }
}

@Composable
private fun NotificationAccessCard(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            colors.outlineVariant.copy(alpha = 0.55f)
        ),
        colors = CardDefaults.cardColors(
            containerColor = colors.secondaryContainer.copy(alpha = 0.65f)
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.surface.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = colors.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "Connect bank alerts",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSecondaryContainer
                )
                Text(
                    text = "Allow notification access to start automatic imports.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(onClick = onClick) {
                Text("Set up")
            }
        }
    }
}

@Composable
private fun BankImportSourceCard(
    source: BankNotificationSource,
    enabled: Boolean,
    destinationName: String,
    onEnabledChange: (Boolean) -> Unit,
    onDestinationClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val (mark, markBackground, markContent) = when (source) {
        BankNotificationSource.MY_BCA ->
            Triple("mB", colorScheme.primaryContainer, colorScheme.onPrimaryContainer)
        BankNotificationSource.BCA_MOBILE ->
            Triple("BCA", colorScheme.secondaryContainer, colorScheme.onSecondaryContainer)
        BankNotificationSource.BLU ->
            Triple("blu", colorScheme.tertiaryContainer, colorScheme.onTertiaryContainer)
    }
    val statusContainer = if (enabled) colorScheme.primaryContainer else colorScheme.surfaceVariant
    val statusContent = if (enabled) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            colorScheme.outlineVariant.copy(alpha = if (enabled) 0.35f else 0.55f)
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (enabled) {
                colorScheme.surface
            } else {
                colorScheme.surfaceVariant.copy(alpha = 0.22f)
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (enabled) 1.dp else 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(markBackground),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mark,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = markContent
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = source.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (enabled) "Automatic import is on" else "Paused",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange
                )
            }

            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.6f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colorScheme.surfaceVariant.copy(alpha = 0.38f))
                    .clickable(onClick = onDestinationClick)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(statusContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Savings,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = statusContent
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Savings destination",
                        style = MaterialTheme.typography.labelMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = destinationName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Choose Savings space",
                    tint = colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun LoadingOverlay(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(message)
            }
        }
    }
}

@Composable
fun ProfileHeader(
    name: String,
    email: String,
    shortId: String,
    profilePictureUrl: String?,
    isGuest: Boolean,
    onCopyId: (String) -> Unit,
    onEditName: () -> Unit,
    onEditAvatar: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(80.dp)
        ) {
            UserAvatar(
                user = User(name = name, avatarUrl = profilePictureUrl),
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!isGuest) {
                            Modifier.clickable { onEditAvatar() }
                        } else Modifier
                    ),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )

            if (!isGuest) {
                // Add a small edit icon
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable { onEditAvatar() }
                        .padding(4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit Profile Picture",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(20.dp))
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(enabled = !isGuest) { onEditName() }
            ) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                if (!isGuest) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Edit Name",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = email,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (shortId.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { onCopyId(shortId) }
                        .padding(vertical = 2.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ID: $shortId",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy ID",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
fun GuestWarningCard(onLogin: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Guest Account",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "You are currently logged in as a guest. Your data is temporary. Sign in to sync your data across devices and link with a partner.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onLogin,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Login / Sign Up")
            }
        }
    }
}

@Composable
fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
fun ProfileMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (titleColor == MaterialTheme.colorScheme.onSurface) MaterialTheme.colorScheme.primary else titleColor
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = titleColor,
                    fontWeight = FontWeight.Medium
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
        }
    }
}

@Preview
@Composable
fun ProfilePreview() {
    MaterialTheme {
        ProfileContent(
            uiState = ProfileUiState(
                userName = "Albert",
                userEmail = "albert@example.com",
                savingsSpaces = listOf(
                    SavingsSpace(
                        id = "personal",
                        name = "Personal Savings",
                        currency = "IDR",
                        isDefault = true
                    )
                ),
                bankNotificationSourcesEnabled = mapOf(
                    BankNotificationSource.BCA_MOBILE.id to true
                )
            ),
            onExportExcel = {},
            onExportPdf = {},
            onLogout = {},
            onCopyId = {},
            onEditName = {},
            onEditAvatar = {},
            onThemeClick = {},
            onCurrencyClick = {},
            notificationListenerAccessGranted = true
        )
    }
}
