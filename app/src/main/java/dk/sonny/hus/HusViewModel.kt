package dk.sonny.hus

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dk.sonny.hus.providers.Airthings
import dk.sonny.hus.providers.Bsk
import dk.sonny.hus.providers.HomeConnect
import dk.sonny.hus.providers.LgThinq
import dk.sonny.hus.providers.Tuya
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HusViewModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    private val homeConnect = HomeConnect(store)
    private val providers: List<Provider> = listOf(LgThinq(store), homeConnect, Airthings(store), Tuya(store), Bsk(store))

    var devices by mutableStateOf<List<Device>>(emptyList())
        private set
    var errors by mutableStateOf<Map<Source, String>>(emptyMap())
        private set
    var loading by mutableStateOf(false)
        private set
    var homeConnectStatus by mutableStateOf<String?>(null)
        private set

    fun anyConfigured() = providers.any { it.configured() }
    fun homeConnectConnected() = homeConnect.configured()

    fun refresh() {
        if (loading) return
        viewModelScope.launch {
            loading = true
            val results = providers.filter { it.configured() }.map { p ->
                async(Dispatchers.IO) { p.source to runCatching { p.devices() } }
            }.awaitAll()
            devices = results.flatMap { it.second.getOrDefault(emptyList()) }
            errors = results.mapNotNull { (src, r) -> r.exceptionOrNull()?.let { src to (it.message ?: it.toString()) } }.toMap()
            loading = false
        }
    }

    fun toggle(device: Device) {
        val t = device.toggle ?: return
        val provider = providers.firstOrNull { it.source == device.source } ?: return
        // Show the change right away, then confirm with the cloud
        devices = devices.map {
            if (it.id == device.id && it.source == device.source) it.copy(
                toggle = t.copy(on = !t.on),
                kind = if (it.readings.isNotEmpty()) (if (!t.on) "On" else "Off") else it.kind,
                lines = if (it.readings.isEmpty()) listOf(if (!t.on) "On" else "Off") + it.lines.drop(1) else it.lines,
            ) else it
        }
        viewModelScope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { provider.setSwitch(device.id, t.code, !t.on) } }
            r.exceptionOrNull()?.let { errors = errors + (device.source to "Couldn't switch ${device.name}: ${it.message}") }
            delay(1500)
            refresh()
        }
    }

    var update by mutableStateOf<Updater.Release?>(null)
        private set
    var updateStatus by mutableStateOf<String?>(null)
        private set

    /** quiet = automatic check on start: no message unless there's a new build. */
    fun checkForUpdate(quiet: Boolean) {
        viewModelScope.launch {
            if (!quiet) updateStatus = "Checking…"
            val current = Updater.currentBuild(getApplication())
            val r = runCatching { withContext(Dispatchers.IO) { Updater.latest(store) } }
            r.onSuccess { rel ->
                update = rel?.takeIf { it.build > current }
                if (!quiet) updateStatus = if (update != null) "Build ${rel!!.build} is available" else "You have the newest version (build $current)"
            }.onFailure { if (!quiet) updateStatus = it.message }
        }
    }

    fun installUpdate() {
        val rel = update ?: return
        viewModelScope.launch {
            updateStatus = "Downloading build ${rel.build}…"
            val app = getApplication<Application>()
            runCatching {
                val file = withContext(Dispatchers.IO) { Updater.download(store, rel, app.cacheDir) }
                Updater.install(app, file)
            }.onSuccess { updateStatus = null }
                .onFailure { updateStatus = it.message }
        }
    }

    /** Starts the Home Connect login. openUrl opens the approval page in the browser. */
    fun loginHomeConnect(openUrl: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val login = withContext(Dispatchers.IO) { homeConnect.startLogin() }
                homeConnectStatus = "Approve code ${login.userCode} in the browser, then come back here"
                openUrl(login.url)
                while (System.currentTimeMillis() < login.expiresAt) {
                    delay(login.intervalSec * 1000L)
                    if (withContext(Dispatchers.IO) { homeConnect.pollLogin(login) }) {
                        homeConnectStatus = "Connected"
                        return@launch
                    }
                }
                homeConnectStatus = "The code expired. Try again."
            } catch (e: Exception) {
                homeConnectStatus = e.message ?: "Login failed"
            }
        }
    }
}
