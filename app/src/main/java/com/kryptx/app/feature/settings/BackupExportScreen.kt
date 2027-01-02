package com.kryptx.app.feature.settings

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.kryptx.app.core.crypto.SecureMemory
import com.kryptx.app.core.crypto.ShamirShare
import com.kryptx.app.core.designsystem.components.AnimatedQrScanner
import com.kryptx.app.core.designsystem.components.KryptxCard
import com.kryptx.app.core.designsystem.components.KryptxOutlinedButton
import com.kryptx.app.core.designsystem.components.KryptxPrimaryButton
import com.kryptx.app.core.designsystem.components.KryptxTextField
import com.kryptx.app.core.designsystem.components.SecureTextField
import com.kryptx.app.core.designsystem.components.KryptxTopBar
import com.kryptx.app.core.designsystem.components.atmosphericTopGlow
import com.kryptx.app.core.designsystem.theme.KryptxBlue
import com.kryptx.app.core.designsystem.theme.KryptxCyan
import com.kryptx.app.core.designsystem.theme.KryptxEmerald
import com.kryptx.app.core.designsystem.theme.KryptxPurple
import com.kryptx.app.core.designsystem.theme.KryptxRed
import com.kryptx.app.core.migration.AirGapQrFountainCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupExportScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Dialogs
    var exportType by remember { mutableStateOf<ProtectedExport?>(null) }
    var showPlaintextWarningDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showAirGapTransmitterDialog by remember { mutableStateOf(false) }
    var airGapFrames by remember { mutableStateOf<List<String>>(emptyList()) }
    var showAirGapReceiverDialog by remember { mutableStateOf(false) }

    // Distributed Shamir Secret Sharing state
    var showShamirSplitDialog by remember { mutableStateOf(false) }
    var showShamirRestoreDialog by remember { mutableStateOf(false) }
    var shamirThreshold by remember { mutableIntStateOf(2) }
    var shamirTotalShares by remember { mutableIntStateOf(3) }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    val app = remember(context) { context.applicationContext as? com.kryptx.app.KryptxApplication }
    DisposableEffect(Unit) {
        onDispose {
            SecureMemory.wipe(pendingImportBytes)
        }
    }

    val saveHtml = rememberBackupSaver(app, snackbarHostState, "text/html", "Offline web vault saved.")
    val saveKpqc = rememberBackupSaver(app, snackbarHostState, "application/octet-stream", "Signed archive saved.")
    val saveEncrypted = rememberBackupSaver(app, snackbarHostState, "application/json", "Encrypted backup saved.")
    val saveCsv = rememberBackupSaver(app, snackbarHostState, "text/csv", "CSV exported.")
    val savePdf = rememberBackupSaver(app, snackbarHostState, "application/pdf", "Emergency kit saved.")
    val saveShamir = rememberBackupSaver(app, snackbarHostState, "application/pdf", "Recovery cards saved.")

    // Import: user picks any backup file (JSON, CSV, .kryptx)
    val openImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        app?.sessionManager?.setPickerActive(false)
        if (uri != null) {
            scope.launch {
                var bytes: ByteArray? = null
                try {
                    withContext(Dispatchers.IO) {
                        bytes = readBackup(context.contentResolver.openInputStream(uri))
                    }
                    if (bytes == null) {
                        snackbarHostState.showSnackbar("Choose a nonempty backup up to 50 MB.")
                    } else {
                        pendingImportBytes = bytes
                        bytes = null
                        showImportDialog = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    snackbarHostState.showSnackbar("Could not read the selected file.")
                } finally {
                    SecureMemory.wipe(bytes)
                }
            }
        }
    }

    // ── Screen layout ──────────────────────────────────────────────────────────

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .atmosphericTopGlow(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                com.kryptx.app.core.designsystem.components.KryptxSnackbar(data)
            }
        },
        topBar = {
            KryptxTopBar(
                title = "Backup & Migration",
                showBackButton = true,
                onBackClick = onNavigateBack
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "ENCRYPTED EXPORT (RECOMMENDED)",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            KryptxCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = KryptxBlue,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Encrypted Kryptx Archive",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Create an encrypted .kryptx file. Store it separately and keep the export passphrase safe.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    KryptxPrimaryButton(
                        text = "Export Encrypted Vault",
                        containerColor = KryptxBlue,
                        contentColor = Color.White,
                        onClick = { exportType = ProtectedExport.BACKUP }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Post-Quantum Signed Vault Archive (.kpqc)
            KryptxCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = KryptxPurple,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Post-Quantum Signed Archive (.kpqc)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "This signed archive needs the original vault keys. Use a passphrase backup to move to a new device.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    KryptxPrimaryButton(
                        text = "Export Post-Quantum Archive (.kpqc)",
                        containerColor = KryptxPurple,
                        contentColor = Color.White,
                        onClick = {
                            scope.launch {
                                val bytes = viewModel.exportSignedPostQuantumArchive()
                                if (bytes != null) {
                                    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                    saveKpqc("Kryptx_Vault_PQC_$timestamp.kpqc", BackupDocument(bytes))
                                } else {
                                    snackbarHostState.showSnackbar("Export failed — vault may be locked.")
                                }
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Emergency Kit PDF
            KryptxCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.FileDownload,
                            contentDescription = null,
                            tint = KryptxEmerald,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Printable Emergency Recovery Kit (PDF)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Print a reference sheet with setup details. It cannot reset your password or restore your data.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    KryptxOutlinedButton(
                        text = "Generate Emergency Kit (PDF)",
                        borderColor = KryptxEmerald,
                        textColor = KryptxEmerald,
                        onClick = {
                            val timestamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                            if (app != null) {
                                savePdf("Kryptx_EmergencyKit_$timestamp.pdf", recoveryDocument(app, viewModel))
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Offline Web Vault Companion (.html)
            KryptxCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Language,
                            contentDescription = null,
                            tint = KryptxEmerald,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Offline Web Vault Companion (.html)",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Self-contained single-file HTML vault with client-side WebCrypto AES-GCM. Opens offline in any desktop browser (PC/Mac).",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    KryptxOutlinedButton(
                        text = "Export Offline Web Vault (.html)",
                        borderColor = KryptxEmerald,
                        textColor = KryptxEmerald,
                        onClick = { exportType = ProtectedExport.HTML }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Distributed Recovery Shards (Shamir SSS)
            KryptxCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = KryptxCyan,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Printed recovery cards",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Split setup details across printed cards. You still need your password and an encrypted backup to restore your data.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KryptxOutlinedButton(
                            text = "Print cards",
                            borderColor = KryptxCyan,
                            textColor = KryptxCyan,
                            modifier = Modifier.weight(1f),
                            onClick = { showShamirSplitDialog = true }
                        )
                        KryptxOutlinedButton(
                            text = "Read cards",
                            borderColor = KryptxEmerald,
                            textColor = KryptxEmerald,
                            modifier = Modifier.weight(1f),
                            onClick = { showShamirRestoreDialog = true }
                        )
                    }
                }
            }



            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "IMPORT & MIGRATION",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            KryptxCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.FileOpen,
                            contentDescription = null,
                            tint = KryptxBlue,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Import External Vault",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Open a file from Bitwarden, 1Password, Google, or Kryptx backup.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    KryptxOutlinedButton(
                        text = "Open Backup File",
                        borderColor = KryptxBlue,
                        textColor = KryptxBlue,
                        onClick = {
                            app?.sessionManager?.setPickerActive(true)
                            try {
                                openImportLauncher.launch(
                                    arrayOf(
                                        "application/json",
                                        "text/csv",
                                        "text/comma-separated-values",
                                        "application/octet-stream",
                                        "*/*"
                                    )
                                )
                            } catch (e: Throwable) {
                                app?.sessionManager?.setPickerActive(false)
                                scope.launch {
                                    snackbarHostState.showSnackbar("Unable to open file selector: ${e.message}")
                                }
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "OFFLINE QR TRANSFER",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = KryptxCyan,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            KryptxCard(borderColor = KryptxCyan.copy(alpha = 0.5f)) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = KryptxCyan,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Zero-Network Air-Gapped Fountain Sync",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Stream or receive encrypted vault archives via animated QR sequences between devices without Wi-Fi, Bluetooth, or cables.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        KryptxOutlinedButton(
                            text = "Transmit via QR",
                            borderColor = KryptxCyan,
                            textColor = KryptxCyan,
                            modifier = Modifier.weight(1f),
                            onClick = { exportType = ProtectedExport.QR }
                        )
                        KryptxOutlinedButton(
                            text = "Receive via Camera",
                            borderColor = KryptxEmerald,
                            textColor = KryptxEmerald,
                            modifier = Modifier.weight(1f),
                            onClick = { showAirGapReceiverDialog = true }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "UNENCRYPTED EXPORT (HIGH RISK)",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = KryptxRed,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            KryptxCard(borderColor = KryptxRed.copy(alpha = 0.4f)) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = KryptxRed,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Export Plaintext CSV",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Warning: Exported CSV contains your passwords in readable form.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    KryptxOutlinedButton(
                        text = "Export Plaintext CSV",
                        borderColor = KryptxRed,
                        textColor = KryptxRed,
                        onClick = { showPlaintextWarningDialog = true }
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    exportType?.let { type ->
        ExportPassphraseDialog(
            type = type,
            dismiss = { exportType = null },
            confirm = { pass ->
                exportType = null
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    val bytes = try {
                        if (type == ProtectedExport.HTML) viewModel.exportOfflineWebVault(pass)
                        else viewModel.exportEncryptedBackup(pass)
                    } finally {
                        SecureMemory.wipe(pass)
                    }
                    if (bytes == null) {
                        snackbarHostState.showSnackbar("Could not export the vault. Check that it is unlocked.")
                        return@launch
                    }
                    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    when (type) {
                        ProtectedExport.BACKUP -> saveEncrypted("Kryptx_Backup_$timestamp.kryptx", BackupDocument(bytes))
                        ProtectedExport.HTML -> saveHtml("Kryptx_OfflineVault_$timestamp.html", BackupDocument(bytes))
                        ProtectedExport.QR -> {
                            val frames = try {
                                withContext(Dispatchers.Default) { AirGapQrFountainCodec.encodeFountain(bytes) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                emptyList()
                            } finally {
                                SecureMemory.wipe(bytes)
                            }
                            if (frames.isEmpty()) {
                                snackbarHostState.showSnackbar("Unable to prepare the QR transfer.")
                            } else {
                                airGapFrames = frames
                                showAirGapTransmitterDialog = true
                            }
                        }
                    }
                }
            }
        )
    }

    // ── Plaintext CSV warning dialog ──────────────────────────────────────────
    if (showPlaintextWarningDialog) {
        AlertDialog(
            onDismissRequest = { showPlaintextWarningDialog = false },
            title = { Text("CRITICAL SECURITY WARNING", color = KryptxRed) },
            text = {
                Text(
                    text = "Exporting to plaintext CSV stores every password in unencrypted text. " +
                            "Anyone with the file can read them. CSV omits some fields and cannot transfer passkeys. " +
                            "Delete the file from your device when you are finished.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPlaintextWarningDialog = false
                        scope.launch {
                            val bytes = viewModel.exportPlaintextCsv()
                            if (bytes != null) {
                                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                saveCsv("Kryptx_Export_$timestamp.csv", BackupDocument(bytes))
                            } else {
                                snackbarHostState.showSnackbar("Export failed — vault may be locked.")
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = KryptxRed)
                ) {
                    Text("I Understand, Export CSV", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPlaintextWarningDialog = false }) { Text("Cancel") }
            }
        )
    }

    // ── Import dialog (after file is opened) ──────────────────────────────────
    if (showImportDialog) {
        var importPasswordChars by remember { mutableStateOf(CharArray(0)) }
        DisposableEffect(Unit) { onDispose { SecureMemory.wipe(importPasswordChars) } }
        AlertDialog(
            onDismissRequest = {
                showImportDialog = false
                pendingImportBytes?.let { SecureMemory.wipe(it) }
                pendingImportBytes = null
                SecureMemory.wipe(importPasswordChars)
                importPasswordChars = CharArray(0)
            },
            title = { Text("Import Credentials") },
            text = {
                Column {
                    Text(
                        text = "If this is an encrypted Kryptx backup, enter the export passphrase. Leave blank for plain CSV/JSON.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SecureTextField(
                        value = importPasswordChars,
                        onValueChange = { SecureMemory.wipe(importPasswordChars); importPasswordChars = it },
                        label = "Backup Password (if encrypted)",
                        isPassword = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val bytes = pendingImportBytes
                        showImportDialog = false
                        pendingImportBytes = null
                        if (bytes != null) {
                            viewModel.importFromBytes(bytes, importPasswordChars) { count ->
                                scope.launch {
                                    if (count > 0) {
                                        snackbarHostState.showSnackbar("Successfully imported $count credentials.")
                                    } else {
                                        snackbarHostState.showSnackbar("Import failed — wrong password or unsupported format.")
                                    }
                                }
                            }
                        }
                    }
                ) {
                    Text("Import", color = KryptxBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImportDialog = false
                    pendingImportBytes?.let { SecureMemory.wipe(it) }
                    pendingImportBytes = null
                    SecureMemory.wipe(importPasswordChars)
                    importPasswordChars = CharArray(0)
                }) { Text("Cancel") }
            }
        )
    }

    if (showAirGapTransmitterDialog && airGapFrames.isNotEmpty()) {
        var activeFrameIndex by remember { mutableIntStateOf(0) }
        var currentBitmap by remember { mutableStateOf<Bitmap?>(null) }

        // Dismissing the dialog can clear airGapFrames while a frame is being rendered.
        val frames = airGapFrames
        LaunchedEffect(frames) {
            var index = 0
            while (isActive) {
                val bmp = withContext(Dispatchers.Default) {
                    generateQrBitmap(frames[index], 380)
                }
                if (bmp == null) {
                    showAirGapTransmitterDialog = false
                    airGapFrames = emptyList()
                    scope.launch { snackbarHostState.showSnackbar("Unable to display the QR transfer.") }
                    break
                }
                currentBitmap = bmp
                activeFrameIndex = index
                delay(180L)
                index = (index + 1) % frames.size
            }
        }

        // Release the old image only after Compose has replaced it.
        DisposableEffect(currentBitmap) {
            val displayed = currentBitmap
            onDispose { displayed?.recycle() }
        }

        val dismissTransfer = {
            showAirGapTransmitterDialog = false
            airGapFrames = emptyList()
        }
        AlertDialog(
            onDismissRequest = dismissTransfer,
            title = { Text("Air-Gap Fountain Transmitter") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val bmp = currentBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Animated QR Frame",
                            modifier = Modifier
                                .size(260.dp)
                                .padding(8.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Frame ${activeFrameIndex + 1} of ${frames.size}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = KryptxCyan
                        )
                        Text(
                            text = "Hold receiving device camera steady in front of screen.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        CircularProgressIndicator(
                            color = KryptxCyan,
                            modifier = Modifier
                                .size(48.dp)
                                .padding(8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = dismissTransfer) {
                    Text("Done", color = KryptxCyan)
                }
            }
        )
    }

    if (showAirGapReceiverDialog) {
        val reassembler = remember { AirGapQrFountainCodec.FountainReassembler() }
        DisposableEffect(Unit) {
            onDispose { reassembler.reset() }
        }
        var receiverStatus by remember { mutableStateOf("Point camera at transmitting device...") }

        AlertDialog(
            onDismissRequest = { showAirGapReceiverDialog = false },
            title = { Text("Air-Gap Camera Scanner") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AnimatedQrScanner(
                        onFrameScanned = { frame ->
                            when (val result = reassembler.feedFrame(frame)) {
                                is AirGapQrFountainCodec.FountainReassembler.Result.Progress -> {
                                    receiverStatus = "Received ${result.receivedParts} / ${result.totalParts} frames (${result.receivedParts * 100 / result.totalParts}%)"
                                }
                                is AirGapQrFountainCodec.FountainReassembler.Result.Complete -> {
                                    showAirGapReceiverDialog = false
                                    pendingImportBytes = result.payload
                                    showImportDialog = true
                                }
                                is AirGapQrFountainCodec.FountainReassembler.Result.Corrupted -> {
                                    receiverStatus = "Corrupted frame detected: ${result.reason}"
                                }
                                is AirGapQrFountainCodec.FountainReassembler.Result.Ignored -> {}
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = receiverStatus,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAirGapReceiverDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // ── Shamir Secret Sharing Dialogs ─────────────────────────────────────────

    if (showShamirSplitDialog) {
        AlertDialog(
            onDismissRequest = { showShamirSplitDialog = false },
            title = {
                Text(
                    text = "Create recovery cards",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = "Choose how many cards are needed to reconstruct your vault setup details. These cards cannot unlock the vault or replace an encrypted backup.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "CHOOSE SCHEME",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = KryptxCyan
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    val presets = listOf(
                        Triple(2, 3, "2 of 3 (Standard — Recommended)"),
                        Triple(3, 5, "3 of 5 (High Resilience)"),
                        Triple(2, 4, "2 of 4 (Multi-Custodian)")
                    )

                    presets.forEach { (k, n, label) ->
                        val isSelected = (shamirThreshold == k && shamirTotalShares == n)
                        KryptxCard(
                            backgroundColor = if (isSelected) KryptxCyan.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) KryptxCyan else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "$k shards required to reconstruct backup, $n shards generated",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                KryptxOutlinedButton(
                                    text = if (isSelected) "Selected" else "Select",
                                    borderColor = if (isSelected) KryptxCyan else MaterialTheme.colorScheme.outline,
                                    textColor = if (isSelected) KryptxCyan else MaterialTheme.colorScheme.onSurface,
                                    onClick = {
                                        shamirThreshold = k
                                        shamirTotalShares = n
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "The PDF contains every card. Print it, store the cards separately and delete the file when finished.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                KryptxPrimaryButton(
                    text = "Save cards as PDF",
                    onClick = {
                        if (app != null) {
                            showShamirSplitDialog = false
                            saveShamir(
                                "Kryptx_Recovery_Cards.pdf",
                                recoveryDocument(app, viewModel, shamirThreshold, shamirTotalShares)
                            )
                        }
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showShamirSplitDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showShamirRestoreDialog) {
        var collectedShamirShares by remember { mutableStateOf<List<ShamirShare>>(emptyList()) }
        var currentShardInput by remember { mutableStateOf("") }
        var shamirShardError by remember { mutableStateOf<String?>(null) }
        var shamirRestoreSuccessMessage by remember { mutableStateOf<String?>(null) }
        DisposableEffect(Unit) {
            onDispose { collectedShamirShares.forEach { SecureMemory.wipe(it.data) } }
        }
        AlertDialog(
            onDismissRequest = { showShamirRestoreDialog = false },
            title = {
                Text(
                    text = "Read recovery cards",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = "Enter one KSS1 token at a time from the same set of cards.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    val requiredThreshold = collectedShamirShares.firstOrNull()?.threshold ?: 0
                    if (collectedShamirShares.isNotEmpty()) {
                        Text(
                            text = "COLLECTED SHARDS (${collectedShamirShares.size} / ${if (requiredThreshold > 0) requiredThreshold else "?"})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (requiredThreshold > 0 && collectedShamirShares.size >= requiredThreshold) KryptxEmerald else KryptxCyan
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        collectedShamirShares.forEach { share ->
                            val idHex = share.identifier.joinToString("") { "%02X".format(it) }
                            Text(
                                text = "• Shard #${share.index} (Threshold: ${share.threshold}/${share.totalShares}, ID: $idHex)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = KryptxEmerald
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    if (shamirRestoreSuccessMessage != null) {
                        KryptxCard(backgroundColor = KryptxEmerald.copy(alpha = 0.15f)) {
                            Column {
                                Text(
                                    text = "Setup details reconstructed",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = KryptxEmerald
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = shamirRestoreSuccessMessage ?: "",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    } else {
                        KryptxTextField(
                            value = currentShardInput,
                            onValueChange = {
                                currentShardInput = it
                                shamirShardError = null
                            },
                            label = "Enter card token (KSS1-...)",
                            modifier = Modifier.fillMaxWidth()
                        )

                        shamirShardError?.let { err ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = err,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    val token = currentShardInput.filterNot { it.isWhitespace() }
                                    if (token.isEmpty()) {
                                        shamirShardError = "Enter a card token"
                                        return@TextButton
                                    }
                                    val decoded = try {
                                        com.kryptx.app.core.crypto.ShamirShare.fromEncodedString(token)
                                    } catch (e: Exception) {
                                        null
                                    }
                                    if (decoded == null) {
                                        shamirShardError = "Invalid card token. Check the characters and try again."
                                        return@TextButton
                                    }
                                    if (collectedShamirShares.any { it.index == decoded.index }) {
                                        SecureMemory.wipe(decoded.data)
                                        shamirShardError = "Shard #${decoded.index} is already added"
                                        return@TextButton
                                    }
                                    if (collectedShamirShares.isNotEmpty()) {
                                        val first = collectedShamirShares.first()
                                        if (!first.identifier.contentEquals(decoded.identifier) || first.threshold != decoded.threshold ||
                                            first.totalShares != decoded.totalShares || first.data.size != decoded.data.size) {
                                            SecureMemory.wipe(decoded.data)
                                            shamirShardError = "Use cards from the same recovery kit."
                                            return@TextButton
                                        }
                                    }
                                    collectedShamirShares = collectedShamirShares + decoded
                                    currentShardInput = ""
                                    shamirShardError = null
                                }
                            ) {
                                Text("Add card")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                val requiredThreshold = collectedShamirShares.firstOrNull()?.threshold ?: 2
                val canReconstruct = collectedShamirShares.size >= requiredThreshold && shamirRestoreSuccessMessage == null
                if (canReconstruct) {
                    KryptxPrimaryButton(
                        text = "Reconstruct Token",
                        onClick = {
                            try {
                                shamirRestoreSuccessMessage = viewModel.reconstructRecoveryPayloadFromShards(collectedShamirShares)
                            } catch (e: Exception) {
                                shamirShardError = "Reconstruction error: ${e.message}"
                            }
                        }
                    )
                } else if (shamirRestoreSuccessMessage != null) {
                    KryptxPrimaryButton(
                        text = "Done",
                        onClick = {
                            showShamirRestoreDialog = false
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showShamirRestoreDialog = false
                }) {
                    Text("Close")
                }
            }
        )
    }
}

private enum class ProtectedExport(val title: String, val description: String, val action: String) {
    BACKUP("Set Export Passphrase", "You will need this passphrase to restore the backup.", "Export"),
    HTML("Offline Web Vault Companion", "Use this passphrase to open the HTML vault in your browser.", "Export HTML"),
    QR("Transmit via Animated QR", "Use this passphrase on the receiving device to open the transferred backup.", "Start Streaming")
}

@Composable
private fun ExportPassphraseDialog(
    type: ProtectedExport,
    dismiss: () -> Unit,
    confirm: (CharArray) -> Unit
) {
    var passphrase by remember(type) { mutableStateOf(CharArray(0)) }
    DisposableEffect(type) { onDispose { SecureMemory.wipe(passphrase) } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(type.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(type.description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(12.dp))
                SecureTextField(
                    value = passphrase,
                    onValueChange = {
                        SecureMemory.wipe(passphrase)
                        passphrase = it
                    },
                    label = "Export Passphrase",
                    isPassword = true
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = passphrase.any { !it.isWhitespace() },
                onClick = { confirm(passphrase.copyOf()) }
            ) {
                Text(type.action, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }
    )
}

private fun generateQrBitmap(content: String, size: Int): Bitmap? {
    return try {
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val offset = y * size
            for (x in 0 until size) {
                pixels[offset + x] = if (bitMatrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
        }
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
        bitmap
    } catch (_: Exception) {
        null
    }
}
