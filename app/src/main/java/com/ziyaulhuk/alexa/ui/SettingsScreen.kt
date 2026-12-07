package com.ziyaulhuk.alexa.ui

import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ziyaulhuk.alexa.BuildConfig
import com.ziyaulhuk.alexa.backup.BackupManager
import com.ziyaulhuk.alexa.widget.FavoritesWidgetReceiver
import com.ziyaulhuk.alexa.widget.OnNowWidgetReceiver
import kotlinx.coroutines.launch

/** Settings tab: account, widget, and the advanced/diagnostic surface. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(state: UiState, viewModel: MainViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var userAgent by remember(state.userAgent) { mutableStateOf(state.userAgent) }

    // Surface the manual update-check result as a toast, then clear it.
    LaunchedEffect(state.updateCheckMessage) {
        state.updateCheckMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.clearUpdateCheckMessage()
        }
    }

    // Backup & restore
    var exportPassword by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    var importFile by remember { mutableStateOf<Pair<String, String>?>(null) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var backupMessageIsError by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val content = viewModel.exportBackup(exportPassword)
            if (content == null) {
                backupMessage = "Not signed in — nothing to export."
                backupMessageIsError = true
                Toast.makeText(context, "Backup failed: not signed in.", Toast.LENGTH_LONG).show()
            } else {
                val written = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(content.toByteArray(Charsets.UTF_8))
                    }
                }.isSuccess
                backupMessage = if (written) {
                    "Backup written. You'll need the password to restore it — " +
                        "if you forget it, the backup can't be recovered."
                } else {
                    "Could not write the backup file."
                }
                backupMessageIsError = !written
                Toast.makeText(
                    context,
                    if (written) {
                        "Backup saved. Remember the password — it's the only way to restore this file."
                    } else {
                        "Backup failed: could not write the file."
                    },
                    Toast.LENGTH_LONG,
                ).show()
                exportPassword = ""
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val selected = runCatching {
            val text = context.contentResolver.openInputStream(uri)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: return@runCatching null
            // lastPathSegment is often a provider id (e.g. "document/1401");
            // query the real file name from the content resolver instead.
            (context.queryDisplayName(uri) ?: uri.lastPathSegment ?: "backup file") to text
        }.getOrNull()
        if (selected == null) {
            backupMessage = "Could not read the selected file."
            backupMessageIsError = true
        } else {
            importFile = selected
            backupMessage = "Selected ${selected.first}. Enter the backup password and tap Restore."
            backupMessageIsError = false
        }
    }

    val diagnosticsSummary = buildString {
        appendLine("Smart Home Tiles diagnostics")
        state.session?.let { session ->
            appendLine("marketplace=${session.marketplace.domain}")
            appendLine("accessTokenExpires=${expiryLabel(session.accessExpiresAtEpochSeconds)}")
            appendLine("cookies=${session.cookies.size}")
            appendLine("csrf=${if (session.csrf.isNullOrBlank()) "missing" else "present"}")
            appendLine("apiBase=${session.apiBase ?: "not discovered"}")
            appendLine("userAgent=${state.userAgent}")
        }
        appendLine("status=${state.status}")
        appendLine()
        appendLine(viewModel.diagnosticText(state))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Settings",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        item {
            val session = state.session
            if (session != null) {
                Card(
                modifier = Modifier.fillMaxWidth(),
                shape = CardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Account", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Signed in · ${session.marketplace.domain}",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            "Marketplace ${session.marketplace.displayName} · " +
                                "token ${expiryLabel(session.accessExpiresAtEpochSeconds)} · " +
                                "cookies ${session.cookies.size} · " +
                                "CSRF ${if (session.csrf.isNullOrBlank()) "pending" else "ready"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.usedLegacyDiscovery) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Amazon rejected the expanded discovery query. Devices " +
                                    "may not expose modern endpoint IDs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = viewModel::signOut, modifier = Modifier.fillMaxWidth()) {
                            Text("Sign out")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = CardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Home-screen widget", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Show your favorites on the launcher. Favorites are managed " +
                            "from the star on each device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    PinWidgetButton(
                        label = "Add favorites widget",
                        subtitle = "3×4 grid of your favorite lights and switches.",
                        receiverClass = FavoritesWidgetReceiver::class.java,
                        context = context,
                    )
                    Spacer(Modifier.height(8.dp))
                    PinWidgetButton(
                        label = "Add “On now” widget",
                        subtitle = "2×1 pill showing how many favorites are on.",
                        receiverClass = OnNowWidgetReceiver::class.java,
                        context = context,
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = CardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Backup & restore", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Move your session, favorites and settings between installs — " +
                            "for example when switching between debug and release builds. " +
                            "The file is encrypted with your password and bound to your " +
                            "Amazon account: it only restores into the same account.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))

                    Text("Export", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = exportPassword,
                        onValueChange = { exportPassword = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Backup password") },
                        supportingText = {
                            Text("Encrypts the backup. You will need it to restore.")
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { exportLauncher.launch("smart-home-tiles-backup.json") },
                        enabled = state.session != null && exportPassword.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Export backup")
                    }

                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(16.dp))

                    Text("Import", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Choose backup file")
                    }
                    if (importFile != null) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                importFile?.first.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    importFile = null
                                    backupMessage = null
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear selected file",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = importPassword,
                        onValueChange = { importPassword = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Backup password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val (name, text) = importFile ?: return@launch
                                val result = viewModel.restoreBackup(text, importPassword)
                                when (result) {
                                    is BackupManager.RestoreResult.Ok -> {
                                        backupMessage = "Backup restored: " +
                                            "${result.widgetData.devices.size} favorites, " +
                                            "session active for this install."
                                        backupMessageIsError = false
                                        importPassword = ""
                                        importFile = null
                                        Toast.makeText(
                                            context,
                                            "Backup restored: session and favorites are back.",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }

                                    is BackupManager.RestoreResult.AccountMismatch -> {
                                        backupMessage =
                                            "This backup belongs to a different Amazon " +
                                                "account. Sign in to the matching account " +
                                                "and try again."
                                        backupMessageIsError = true
                                        Toast.makeText(
                                            context,
                                            "Restore failed: backup belongs to a different Amazon account.",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }

                                    is BackupManager.RestoreResult.Failed -> {
                                        backupMessage = result.reason
                                        backupMessageIsError = true
                                        Toast.makeText(
                                            context,
                                            "Restore failed: ${result.reason}",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }
                            }
                        },
                        enabled = state.session != null &&
                            importFile != null && importPassword.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Restore backup")
                    }

                    backupMessage?.let { message ->
                        Spacer(Modifier.height(10.dp))
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (backupMessageIsError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = CardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Advanced", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))

                    Text("API user-agent override", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = userAgent,
                        onValueChange = { userAgent = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("User-Agent") },
                        supportingText = {
                            Text("Keep this current if Amazon blocks the default. Used for Alexa API calls only.")
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { viewModel.saveUserAgent(userAgent) }) {
                        Text("Save user agent")
                    }

                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(16.dp))

                    Text("Diagnostics", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        DiagnosticTab.entries.forEach { tab ->
                            TextButton(onClick = { viewModel.selectDiagnosticTab(tab) }) {
                                Text(
                                    tab.name,
                                    fontWeight = if (state.diagnosticTab == tab) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 340.dp)
                            .background(Color(0xFF101613), RoundedCornerShape(8.dp))
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        SelectionContainer {
                            Text(
                                viewModel.diagnosticText(state),
                                color = Color(0xFFD6F5E2),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipEntry(
                                            ClipData.newPlainText(
                                                "Smart Home Tiles diagnostics",
                                                diagnosticsSummary,
                                            ),
                                        ),
                                    )
                                }
                            },
                        ) {
                            Text("Copy diagnostics")
                        }
                        OutlinedButton(
                            onClick = viewModel::clearLogs,
                            enabled = state.diagnosticTab == DiagnosticTab.LOG,
                        ) {
                            Text("Clear log")
                        }
                    }
                    if (BuildConfig.DEBUG) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = viewModel::runKeystoreSelfTest) {
                            Text("Keystore self-test (debug)")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = CardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("About", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Unofficial integration, not an Amazon product. It talks " +
                            "directly to Amazon's Alexa smart-home API using undocumented " +
                            "endpoints that Amazon can change at any time. Public " +
                            "distribution requires a separate legal and policy review.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Version ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.manualUpdateCheck() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Check for updates")
                    }
                }
            }
        }
    }
}

/**
 * Pins the given widget to the home screen. Uses the platform pin request when
 * the launcher supports it; otherwise falls back to manual-add guidance.
 */
@Composable
private fun PinWidgetButton(
    label: String,
    subtitle: String,
    receiverClass: Class<*>,
    context: Context,
) {
    OutlinedButton(
        onClick = {
            val manager = context.getSystemService(AppWidgetManager::class.java)
            val provider = ComponentName(context, receiverClass)
            if (manager?.isRequestPinAppWidgetSupported == true) {
                manager.requestPinAppWidget(provider, null, null)
            } else {
                Toast.makeText(
                    context,
                    "Long-press the home screen and choose Widgets → Smart Home Tiles.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        },
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.align(Alignment.CenterVertically)) {
            Text(label)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Resolves the human-readable file name for a content URI. SAF pickers often
 * expose only a provider id in [Uri.lastPathSegment] (e.g. "document/1401"),
 * so the display name is queried from the content resolver instead.
 */
private fun Context.queryDisplayName(uri: Uri): String? = runCatching {
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index != -1 && cursor.moveToFirst()) cursor.getString(index) else null
    }
}.getOrNull()
