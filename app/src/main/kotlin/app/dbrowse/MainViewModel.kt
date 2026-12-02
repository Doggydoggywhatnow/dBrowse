package app.dbrowse

import android.annotation.SuppressLint
import android.app.Application
import android.os.Process
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.dbrowse.shell.CommandResult
import app.dbrowse.shell.IShellService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RestoreKind { REMOVED, DISABLED }

data class RestorableApp(val packageName: String, val kind: RestoreKind)

data class UiState(
    val loading: Boolean = true,
    val browsers: List<BrowserApp> = emptyList(),
    val removed: List<RestorableApp> = emptyList(),
    val shizuku: ShizukuStatus = ShizukuStatus.NotRunning,
    val busyPackage: String? = null,
)

sealed interface UiEvent {
    class Message(@param:StringRes val resId: Int, vararg val args: Any) : UiEvent
    class LaunchSystemUninstall(val packageName: String) : UiEvent
    /** [disablePackage] is set when disabling the app is offered as an alternative to removal. */
    class Error(val title: String, val details: String, val disablePackage: String? = null) : UiEvent
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    // Application context only (never an Activity), so holding it cannot leak anything.
    @SuppressLint("StaticFieldLeak")
    private val context = app.applicationContext
    private val scanner = BrowserScanner(context.packageManager, context.packageName)
    private val store = RemovedStore(context, "packages")
    private val disabledStore = RemovedStore(context, "disabled")
    val shizuku = ShizukuController(context)

    /** Android user this app runs in (0 for the owner profile). */
    val userId: Int = Policy.userIdFromUid(Process.myUid())

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            shizuku.status.collect { status ->
                _state.update { it.copy(shizuku = status) }
                refresh()
            }
        }
        shizuku.start()
    }

    override fun onCleared() {
        shizuku.stop()
    }

    fun refresh() {
        viewModelScope.launch {
            val (browsers, removed) = withContext(Dispatchers.IO) { scanner.scan() to loadRemoved() }
            _state.update { it.copy(loading = false, browsers = browsers, removed = removed) }
        }
    }

    fun remove(browser: BrowserApp) {
        if (browser.isProtected || _state.value.busyPackage != null) return
        when (browser.removeMethod) {
            RemoveMethod.SYSTEM_DIALOG -> _events.trySend(UiEvent.LaunchSystemUninstall(browser.packageName))
            RemoveMethod.SHIZUKU -> viewModelScope.launch {
                val svc = shizuku.service
                if (svc == null) {
                    _events.trySend(UiEvent.Message(R.string.msg_shizuku_not_ready))
                    return@launch
                }
                _state.update { it.copy(busyPackage = browser.packageName) }
                val outcome = withContext(Dispatchers.IO) { uninstall(svc, browser.packageName) }
                _state.update { it.copy(busyPackage = null) }
                _events.trySend(
                    when {
                        !outcome.success -> UiEvent.Error(
                            context.getString(R.string.error_remove_title, browser.label),
                            outcome.details,
                            disablePackage = browser.packageName,
                        )
                        outcome.keptData -> UiEvent.Message(R.string.msg_removed_kept, browser.label)
                        else -> UiEvent.Message(R.string.msg_removed, browser.label)
                    },
                )
                refresh()
            }
        }
    }

    /**
     * Fallback when the system refuses removal (e.g. "only root can delete system app for a particular
     * user"): `pm disable-user` hides the app and stops it handling links, and is reversible.
     */
    fun disable(packageName: String) {
        if (_state.value.busyPackage != null) return
        viewModelScope.launch {
            val svc = shizuku.service
            if (svc == null) {
                _events.trySend(UiEvent.Message(R.string.msg_shizuku_not_ready))
                return@launch
            }
            _state.update { it.copy(busyPackage = packageName) }
            val result = withContext(Dispatchers.IO) { call { svc.disableForUser(packageName, userId) } }
            _state.update { it.copy(busyPackage = null) }
            if (result.isSuccess && result.output.contains("disabled")) {
                disabledStore.add(packageName)
                _events.trySend(UiEvent.Message(R.string.msg_disabled, packageName))
            } else {
                _events.trySend(
                    UiEvent.Error(
                        context.getString(R.string.error_disable_title, packageName),
                        "$ pm disable-user --user $userId $packageName\nexit ${result.exitCode}: ${result.output.ifBlank { "(no output)" }}",
                    ),
                )
            }
            refresh()
        }
    }

    fun restore(item: RestorableApp) {
        if (_state.value.busyPackage != null) return
        val packageName = item.packageName
        viewModelScope.launch {
            val svc = shizuku.service
            if (svc == null) {
                _events.trySend(UiEvent.Message(R.string.msg_shizuku_not_ready))
                return@launch
            }
            _state.update { it.copy(busyPackage = packageName) }
            val result = withContext(Dispatchers.IO) {
                call {
                    when (item.kind) {
                        RestoreKind.REMOVED -> svc.installExisting(packageName, userId)
                        RestoreKind.DISABLED -> svc.enableForUser(packageName, userId)
                    }
                }
            }
            _state.update { it.copy(busyPackage = null) }
            val ok = result.isSuccess && when (item.kind) {
                RestoreKind.REMOVED -> result.output.contains("installed for user")
                RestoreKind.DISABLED -> result.output.contains("enabled")
            }
            if (ok) {
                if (item.kind == RestoreKind.REMOVED) store.remove(packageName) else disabledStore.remove(packageName)
                _events.trySend(UiEvent.Message(R.string.msg_restored, packageName))
            } else {
                _events.trySend(UiEvent.Message(R.string.msg_restore_failed, packageName, result.output.lineSequence().firstOrNull().orEmpty()))
            }
            refresh()
        }
    }

    private class Outcome(val success: Boolean, val keptData: Boolean, val details: String)

    /**
     * Removes the package for the current user. First the normal way (app data is deleted); if the
     * system refuses, once more with `-k` (data kept), the form commonly documented for GrapheneOS.
     * The full output of every attempt is returned so a failure can be diagnosed.
     */
    private fun uninstall(svc: IShellService, packageName: String): Outcome {
        val log = StringBuilder()
        val uid = shizuku.serverUid()
        log.appendLine("Android user: $userId")
        log.appendLine("Shizuku server uid: ${uid ?: "unknown"}${if (uid == 0) " (root)" else if (uid == 2000) " (adb shell)" else ""}")
        log.appendLine("Package: $packageName")
        log.appendLine()
        if (attemptUninstall(svc, packageName, keepData = false, log)) {
            store.add(packageName)
            return Outcome(success = true, keptData = false, details = "")
        }
        if (attemptUninstall(svc, packageName, keepData = true, log)) {
            store.add(packageName)
            return Outcome(success = true, keptData = true, details = log.toString())
        }
        return Outcome(success = false, keptData = false, details = log.toString().trim())
    }

    /** One removal mode. An updated system app first reverts to its factory version, so allow a second pass. */
    private fun attemptUninstall(svc: IShellService, packageName: String, keepData: Boolean, log: StringBuilder): Boolean {
        val command = "pm uninstall ${if (keepData) "-k " else ""}--user $userId $packageName"
        repeat(2) {
            val r = call { svc.uninstallForUser(packageName, userId, keepData) }
            log.appendLine("$ $command")
            log.appendLine("exit ${r.exitCode}: ${r.output.ifBlank { "(no output)" }}")
            log.appendLine()
            if (!r.isSuccess || !r.output.contains("Success")) return false
            if (packageName !in installedPackages(svc)) return true
        }
        log.appendLine("Still installed after removing updates.")
        return false
    }

    private fun installedPackages(svc: IShellService): Set<String> =
        PackageListParser.parse(call { svc.listPackages(userId, false) }.output)

    /** Apps we can offer to bring back: removed for this user, or disabled, that we recorded or recognise as browsers. */
    private fun loadRemoved(): List<RestorableApp> {
        val recordedRemoved = store.all()
        val recordedDisabled = disabledStore.all()
        fun fallback() =
            (recordedRemoved.map { RestorableApp(it, RestoreKind.REMOVED) } +
                recordedDisabled.map { RestorableApp(it, RestoreKind.DISABLED) }).sortedBy { it.packageName }
        val svc = shizuku.service ?: return fallback()

        val all = call { svc.listPackages(userId, true) }
        val installed = call { svc.listPackages(userId, false) }
        val disabledResult = call { svc.listDisabledPackages(userId) }
        if (!all.isSuccess || !installed.isSuccess || !disabledResult.isSuccess) return fallback()

        val removed = (PackageListParser.parse(all.output) - PackageListParser.parse(installed.output))
            .filter { it in recordedRemoved || it in KnownBrowsers.PACKAGES }.toSet()
        val disabled = PackageListParser.parse(disabledResult.output)
            .filter { it in recordedDisabled || it in KnownBrowsers.PACKAGES }.toSet()
        store.retainOnly(removed)
        disabledStore.retainOnly(disabled)
        return (removed.map { RestorableApp(it, RestoreKind.REMOVED) } +
            disabled.map { RestorableApp(it, RestoreKind.DISABLED) }).sortedBy { it.packageName }
    }

    private inline fun call(block: () -> String?): CommandResult =
        try {
            CommandResult.decode(block())
        } catch (e: Exception) {
            CommandResult(-1, e.javaClass.simpleName)
        }
}
