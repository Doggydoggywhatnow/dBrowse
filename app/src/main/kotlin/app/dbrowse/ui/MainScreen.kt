package app.dbrowse.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dbrowse.BrowserApp
import app.dbrowse.MainViewModel
import app.dbrowse.Policy
import app.dbrowse.ProtectionReason
import app.dbrowse.R
import app.dbrowse.RemoveMethod
import app.dbrowse.RestorableApp
import app.dbrowse.RestoreKind
import app.dbrowse.ShizukuController
import app.dbrowse.ShizukuStatus
import app.dbrowse.UiEvent

private const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<BrowserApp?>(null) }
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiEvent.Error?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.Message -> snackbar.showSnackbar(resources.getString(event.resId, *event.args))
                is UiEvent.Error -> error = event
                is UiEvent.LaunchSystemUninstall -> context.startActivity(
                    Intent(Intent.ACTION_DELETE, Uri.parse("package:${event.packageName}")),
                )
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = { TextButton(onClick = { showPrivacy = true }) { Text(stringResource(R.string.action_privacy)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.tab_browsers)) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.tab_removed)) })
            }
            if (tab == 0) {
                BrowsersTab(
                    state = state,
                    userId = viewModel.userId,
                    onGrant = { viewModel.shizuku.requestPermission() },
                    onRemove = { pending = it },
                )
            } else {
                RemovedTab(
                    items = state.removed,
                    ready = state.shizuku is ShizukuStatus.Ready,
                    busy = state.busyPackage,
                    userId = viewModel.userId,
                    onRestore = viewModel::restore,
                )
            }
        }
    }

    pending?.let { browser ->
        ConfirmRemoveDialog(
            browser = browser,
            isLastBrowser = state.browsers.size <= 1,
            onConfirm = {
                pending = null
                viewModel.remove(browser)
            },
            onDismiss = { pending = null },
        )
    }

    error?.let { e ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(e.title) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    e.disablePackage?.let { pkg ->
                        Text(stringResource(R.string.error_disable_hint), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = {
                            error = null
                            viewModel.disable(pkg)
                        }) { Text(stringResource(R.string.action_disable_instead)) }
                    }
                    Text(stringResource(R.string.error_hint), style = MaterialTheme.typography.bodySmall)
                    SelectionContainer {
                        Text(e.details, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.action_close)) } },
            dismissButton = {
                TextButton(onClick = {
                    copyToClipboard(context, e.details)
                    toastLike(context, R.string.msg_error_copied)
                }) { Text(stringResource(R.string.action_copy)) }
            },
        )
    }

    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text(stringResource(R.string.privacy_title)) },
            text = { Text(stringResource(R.string.privacy_body)) },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text(stringResource(R.string.action_close)) } },
        )
    }
}

@Composable
private fun BrowsersTab(
    state: app.dbrowse.UiState,
    userId: Int,
    onGrant: () -> Unit,
    onRemove: (BrowserApp) -> Unit,
) {
    val context = LocalContext.current
    val shizukuReady = state.shizuku is ShizukuStatus.Ready
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ShizukuCard(state.shizuku, onGrant) }
        if (state.loading) {
            item { Text(stringResource(R.string.loading)) }
        } else if (state.browsers.isEmpty()) {
            item { Text(stringResource(R.string.no_browsers)) }
        }
        items(state.browsers, key = { it.packageName }) { browser ->
            BrowserCard(
                browser = browser,
                busy = state.busyPackage == browser.packageName,
                enabled = state.busyPackage == null,
                shizukuReady = shizukuReady,
                onRemove = { onRemove(browser) },
                onCopyAdb = {
                    Policy.adbUninstallCommand(browser.packageName, userId)?.let {
                        copyToClipboard(context, it)
                        toastLike(context, R.string.msg_adb_copied)
                    }
                },
            )
        }
    }
}

@Composable
private fun ShizukuCard(status: ShizukuStatus, onGrant: () -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.shizuku_title), style = MaterialTheme.typography.titleMedium)
            val message = when (status) {
                ShizukuStatus.NotInstalled -> R.string.shizuku_not_installed
                ShizukuStatus.NotRunning -> R.string.shizuku_not_running
                ShizukuStatus.Unsupported -> R.string.shizuku_unsupported
                is ShizukuStatus.NeedsPermission ->
                    if (status.deniedPermanently) R.string.shizuku_denied else R.string.shizuku_needs_permission
                ShizukuStatus.Connecting -> R.string.shizuku_connecting
                is ShizukuStatus.Ready -> if (status.runningAsRoot) R.string.shizuku_ready_root else R.string.shizuku_ready
            }
            Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
            when (status) {
                ShizukuStatus.NotInstalled -> Button(onClick = { openShizukuDownload(context) }) {
                    Text(stringResource(R.string.action_get_shizuku))
                }
                ShizukuStatus.NotRunning, ShizukuStatus.Unsupported, is ShizukuStatus.NeedsPermission -> {
                    if (status is ShizukuStatus.NeedsPermission && !status.deniedPermanently) {
                        Button(onClick = onGrant) { Text(stringResource(R.string.action_grant)) }
                    } else {
                        Button(onClick = { launchShizuku(context) }) { Text(stringResource(R.string.action_open_shizuku)) }
                    }
                }
                ShizukuStatus.Connecting -> CircularProgressIndicator(Modifier.size(24.dp))
                is ShizukuStatus.Ready -> Unit
            }
        }
    }
}

@Composable
private fun BrowserCard(
    browser: BrowserApp,
    busy: Boolean,
    enabled: Boolean,
    shizukuReady: Boolean,
    onRemove: () -> Unit,
    onCopyAdb: () -> Unit,
) {
    val context = LocalContext.current
    val icon = remember(browser.packageName) {
        runCatching { context.packageManager.getApplicationIcon(browser.packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(44.dp))
                } else {
                    Spacer(Modifier.size(44.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(browser.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        browser.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                    browser.versionName?.let {
                        Text(stringResource(R.string.version_format, it), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (browser.isSystemApp) Badge(stringResource(R.string.badge_system))
                if (browser.isDefault) Badge(stringResource(R.string.badge_default))
                if (browser.isProtected) Badge(stringResource(R.string.badge_protected))
            }
            browser.protection?.let {
                Text(
                    stringResource(
                        when (it) {
                            ProtectionReason.SELF -> R.string.protected_self
                            ProtectionReason.WEBVIEW_PROVIDER -> R.string.protected_webview
                            ProtectionReason.CRITICAL -> R.string.protected_critical
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (!browser.isProtected) {
                val needsShizuku = browser.removeMethod == RemoveMethod.SHIZUKU
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onRemove,
                        enabled = enabled && (!needsShizuku || shizukuReady),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Text(stringResource(if (busy) R.string.action_removing else R.string.action_remove))
                    }
                    if (needsShizuku && !shizukuReady) {
                        OutlinedButton(onClick = onCopyAdb) { Text(stringResource(R.string.action_copy_adb)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun RemovedTab(
    items: List<RestorableApp>,
    ready: Boolean,
    busy: String?,
    userId: Int,
    onRestore: (RestorableApp) -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.removed_note), style = MaterialTheme.typography.bodySmall) }
        if (items.isEmpty()) {
            item { Text(stringResource(R.string.removed_empty)) }
        }
        items(items, key = { it.packageName }) { item ->
            val removed = item.kind == RestoreKind.REMOVED
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.packageName, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    Row {
                        Badge(stringResource(if (removed) R.string.state_removed else R.string.state_disabled))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onRestore(item) }, enabled = ready && busy == null) {
                            val label = when {
                                busy == item.packageName -> if (removed) R.string.action_restoring else R.string.action_enabling
                                removed -> R.string.action_restore
                                else -> R.string.action_enable
                            }
                            Text(stringResource(label))
                        }
                        if (!ready) {
                            OutlinedButton(onClick = {
                                val command = if (removed) Policy.adbRestoreCommand(item.packageName, userId)
                                else Policy.adbEnableCommand(item.packageName, userId)
                                command?.let {
                                    copyToClipboard(context, it)
                                    toastLike(context, R.string.msg_adb_copied)
                                }
                            }) { Text(stringResource(R.string.action_copy_restore_adb)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmRemoveDialog(
    browser: BrowserApp,
    isLastBrowser: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var understood by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.confirm_title, browser.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(
                        if (browser.removeMethod == RemoveMethod.SHIZUKU) R.string.confirm_system else R.string.confirm_user,
                    ),
                )
                if (browser.isDefault) Text(stringResource(R.string.confirm_default))
                if (isLastBrowser) {
                    Text(
                        stringResource(R.string.confirm_last),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.toggleable(
                            value = understood,
                            role = Role.Checkbox,
                            onValueChange = { understood = it },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = understood, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.confirm_last_check))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !isLastBrowser || understood) {
                Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun copyToClipboard(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("dBrowse", text))
}

private fun toastLike(context: Context, resId: Int) {
    android.widget.Toast.makeText(context, resId, android.widget.Toast.LENGTH_LONG).show()
}

private fun launchShizuku(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(ShizukuController.SHIZUKU_PACKAGE) ?: return
    runCatching { context.startActivity(intent) }
}

private fun openShizukuDownload(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_DOWNLOAD_URL)))
    } catch (_: ActivityNotFoundException) {
        copyToClipboard(context, SHIZUKU_DOWNLOAD_URL)
        toastLike(context, R.string.msg_shizuku_url_copied)
    }
}
