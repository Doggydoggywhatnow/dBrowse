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

data class UiState(
    val loading: Boolean = true,
    val browsers: List<BrowserApp> = emptyList(),
    val removed: List<String> = emptyList(),
    val shizuku: ShizukuStatus = ShizukuStatus.NotRunning,
    val busyPackage: String? = null,
)

sealed interface UiEvent {
    class Message(@param:StringRes val resId: Int, vararg val args: Any) : UiEvent
    class LaunchSystemUninstall(val packageName: String) : UiEvent
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    // Application context only (never an Activity), so holding it cannot leak anything.
    @SuppressLint("StaticFieldLeak")
    private val context = app.applicationContext
    private val scanner = BrowserScanner(context.packageManager, context.packageName)
    private val store = RemovedStore(context)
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
                    if (outcome.isSuccess) UiEvent.Message(R.string.msg_removed, browser.label)
                    else UiEvent.Message(R.string.msg_remove_failed, browser.label, outcome.output.lineSequence().firstOrNull().orEmpty()),
                )
                refresh()
            }
        }
    }

    fun restore(packageName: String) {
        if (_state.value.busyPackage != null) return
        viewModelScope.launch {
            val svc = shizuku.service
            if (svc == null) {
                _events.trySend(UiEvent.Message(R.string.msg_shizuku_not_ready))
                return@launch
            }
            _state.update { it.copy(busyPackage = packageName) }
            val result = withContext(Dispatchers.IO) { call { svc.installExisting(packageName, userId) } }
            _state.update { it.copy(busyPackage = null) }
            if (result.isSuccess && result.output.contains("installed for user")) {
                store.remove(packageName)
                _events.trySend(UiEvent.Message(R.string.msg_restored, packageName))
            } else {
                _events.trySend(UiEvent.Message(R.string.msg_restore_failed, packageName, result.output.lineSequence().firstOrNull().orEmpty()))
            }
            refresh()
        }
    }

    /** Uninstalls for the current user. An updated system app first reverts to its factory version, so retry once. */
    private fun uninstall(svc: IShellService, packageName: String): CommandResult {
        var last = CommandResult(-1, "")
        repeat(2) {
            last = call { svc.uninstallForUser(packageName, userId) }
            if (!last.isSuccess || !last.output.contains("Success")) return last
            if (packageName !in installedPackages(svc)) {
                store.add(packageName)
                return last
            }
        }
        return CommandResult(-1, "still installed after removing updates")
    }

    private fun installedPackages(svc: IShellService): Set<String> =
        PackageListParser.parse(call { svc.listPackages(userId, false) }.output)

    /** Removed-for-this-user packages we can offer to restore: ones we removed, plus known browsers removed elsewhere. */
    private fun loadRemoved(): List<String> {
        val recorded = store.all()
        val svc = shizuku.service ?: return recorded.sorted()
        val all = call { svc.listPackages(userId, true) }
        val installed = call { svc.listPackages(userId, false) }
        if (!all.isSuccess || !installed.isSuccess) return recorded.sorted()
        val uninstalled = PackageListParser.parse(all.output) - PackageListParser.parse(installed.output)
        val relevant = uninstalled.filter { it in recorded || it in KnownBrowsers.PACKAGES }.toSet()
        store.retainOnly(relevant)
        return relevant.sorted()
    }

    private inline fun call(block: () -> String?): CommandResult =
        try {
            CommandResult.decode(block())
        } catch (e: Exception) {
            CommandResult(-1, e.javaClass.simpleName)
        }
}
