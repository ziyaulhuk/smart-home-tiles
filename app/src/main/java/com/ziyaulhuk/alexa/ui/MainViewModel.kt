package com.ziyaulhuk.alexa.ui

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ziyaulhuk.alexa.AlexaMarketplace
import com.ziyaulhuk.alexa.BuildConfig
import com.ziyaulhuk.alexa.api.AlexaApi
import com.ziyaulhuk.alexa.api.CapabilitySnapshot
import com.ziyaulhuk.alexa.api.Endpoint
import com.ziyaulhuk.alexa.api.FeatureCommand
import com.ziyaulhuk.alexa.auth.AlexaSession
import com.ziyaulhuk.alexa.auth.Secrets
import com.ziyaulhuk.alexa.auth.SecureSessionStore
import com.ziyaulhuk.alexa.backup.BackupManager
import com.ziyaulhuk.alexa.update.UpdateChecker
import com.ziyaulhuk.alexa.widget.WidgetData
import com.ziyaulhuk.alexa.widget.WidgetRepository
import com.ziyaulhuk.alexa.widget.WidgetScheduler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

enum class DiagnosticTab { LOG, DISCOVERY, STATE, COMMAND, PHOENIX }

data class LogEntry(val time: String, val tag: String, val message: String)

data class Confirmation(val success: Boolean, val message: String)

data class UiState(
    val session: AlexaSession? = null,
    val marketplace: AlexaMarketplace = AlexaMarketplace.US,
    val devices: List<Endpoint> = emptyList(),
    val states: Map<String, CapabilitySnapshot> = emptyMap(),
    val busy: Boolean = false,
    val status: String = "Not signed in.",
    val logs: List<LogEntry> = emptyList(),
    val discoveryRaw: String = "",
    val stateRaw: String = "",
    val commandRaw: String = "",
    val phoenixRaw: String = "",
    val usedLegacyDiscovery: Boolean = false,
    val pending: Set<String> = emptySet(),
    val confirmations: Map<String, Confirmation> = emptyMap(),
    val favorites: List<String> = emptyList(),
    val diagnosticTab: DiagnosticTab = DiagnosticTab.LOG,
    val userAgent: String = "",
    val expandedDevice: String? = null,
    val lastUpdatedEpochMs: Long = 0,
    val updateAvailable: UpdateChecker.UpdateInfo? = null,
    val updateCheckMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val api = AlexaApi(application)
    private val widgetRepository = WidgetRepository(application)
    private val _state = MutableStateFlow(UiState(userAgent = api.currentUserAgent()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        WidgetScheduler.ensureScheduled(application)
        viewModelScope.launch {
            val favorites = runCatching { widgetRepository.favoriteIdList() }.getOrDefault(emptyList())
            _state.update { it.copy(favorites = favorites) }
        }
        if (BuildConfig.DEBUG) {
            // Startup health check: proves the Keystore cipher works on this
            // device even before an Amazon account is connected.
            runKeystoreSelfTest()
        }
        val stored = api.reloadSession()
        if (stored != null) {
            _state.update {
                it.copy(
                    session = stored,
                    marketplace = stored.marketplace,
                    status = "Stored session loaded. Refreshing devices…",
                )
            }
            refreshDevices()
        }
        checkForUpdates()
    }

    fun selectMarketplace(marketplace: AlexaMarketplace) {
        _state.update { it.copy(marketplace = marketplace) }
    }

    fun onLoginComplete() {
        val stored = api.reloadSession()
        if (stored == null) {
            _state.update { it.copy(status = "Login finished, but no encrypted session was found.") }
            return
        }
        log("AUTH", "Session stored for ${stored.marketplace.domain}; cookies=${stored.cookies.size}")
        WidgetScheduler.ensureScheduled(getApplication<Application>())
        _state.update {
            it.copy(
                session = stored,
                marketplace = stored.marketplace,
                status = "Signed in to ${stored.marketplace.domain}.",
            )
        }
        refreshDevices()
        viewModelScope.launch { widgetRepository.notifySessionChanged() }
    }

    fun signOut() {
        api.clearSession()
        WidgetScheduler.cancelAll(getApplication<Application>())
        _state.value = UiState(
            marketplace = _state.value.marketplace,
            status = "Signed out. The encrypted session was removed.",
            userAgent = api.currentUserAgent(),
            favorites = _state.value.favorites,
        )
        viewModelScope.launch { widgetRepository.notifySessionChanged() }
    }

    /**
     * Adds/removes a device from the home-screen widget. Adding a favorite
     * immediately reads its real state so the new tile is never fabricated.
     */
    fun toggleFavorite(endpoint: Endpoint) {
        val id = endpoint.id
        if (id == null) {
            _state.update {
                it.copy(status = "Only devices with a modern endpoint ID can be pinned to the widget.")
            }
            return
        }
        val makeFavorite = id !in _state.value.favorites
        viewModelScope.launch {
            widgetRepository.setFavorite(endpoint, makeFavorite)
            val favorites = runCatching { widgetRepository.favoriteIdList() }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    favorites = favorites,
                    status = if (makeFavorite) {
                        "Added “${endpoint.friendlyName}” to the widget."
                    } else {
                        "Removed “${endpoint.friendlyName}” from the widget."
                    },
                )
            }
        }
    }

    /**
     * Bulk favorite change from the Devices screen: adds [add] and removes
     * [remove] in one shot, then syncs the in-memory list from the store.
     */
    fun updateFavoritesBulk(add: List<Endpoint>, remove: List<Endpoint>) {
        if (add.isEmpty() && remove.isEmpty()) return
        viewModelScope.launch {
            widgetRepository.setFavoritesBulk(add, remove.mapNotNull { it.id })
            val favorites = runCatching { widgetRepository.favoriteIdList() }.getOrDefault(emptyList())
            val parts = mutableListOf<String>()
            if (add.isNotEmpty()) parts += "Added ${add.size} to the widget."
            if (remove.isNotEmpty()) parts += "Removed ${remove.size} from the widget."
            _state.update { it.copy(favorites = favorites, status = parts.joinToString(" ")) }
        }
    }

    /**
     * Persist a new favorite order (from the Edit screen). The list is the
     * full, ordered set of favorite endpoint IDs.
     */
    fun reorderFavorites(orderedIds: List<String>) {
        viewModelScope.launch {
            widgetRepository.reorderFavorites(orderedIds)
            _state.update { it.copy(favorites = orderedIds) }
        }
    }

    fun refreshDevices() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = "Discovering smart-home endpoints…") }

            val outcome = api.discover()
            val discovery = outcome.value
            if (discovery == null) {
                log("DISCOVERY", outcome.error ?: "Unknown discovery failure")
                _state.update {
                    it.copy(
                        busy = false,
                        status = outcome.error ?: "Discovery failed.",
                        discoveryRaw = pretty(outcome.raw),
                        session = api.currentSession(),
                    )
                }
                return@launch
            }

            val usable = discovery.endpoints.count { it.id != null }
            log(
                "DISCOVERY",
                "Found ${discovery.endpoints.size} endpoints ($usable with modern IDs)" +
                    if (discovery.usedLegacyQuery) "; expanded query was rejected" else "",
            )
            if (!discovery.graphqlErrors.isNullOrBlank()) {
                log("DISCOVERY", "GraphQL warnings: ${discovery.graphqlErrors}")
            }

            _state.update {
                it.copy(
                    devices = discovery.endpoints,
                    discoveryRaw = pretty(outcome.raw),
                    usedLegacyDiscovery = discovery.usedLegacyQuery,
                    busy = false,
                    status = "Found ${discovery.endpoints.size} endpoints. Reading confirmed state…",
                    session = api.currentSession(),
                )
            }

            if (usable > 0) readAllStates()
        }
    }

    fun readAllStates() {
        val ids = _state.value.devices.mapNotNull { it.id }
        if (ids.isEmpty()) {
            _state.update {
                it.copy(
                    status = "No endpoint exposes a modern endpoint ID; GraphQL state/control is unavailable.",
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = "Reading state from Amazon…") }
            val outcome = api.readStates(ids)
            val read = outcome.value
            if (read == null) {
                log("STATE", outcome.error ?: "Unknown state read failure")
                _state.update {
                    it.copy(
                        busy = false,
                        status = outcome.error ?: "State read failed.",
                        stateRaw = pretty(outcome.raw),
                        session = api.currentSession(),
                    )
                }
                return@launch
            }

            log(
                "STATE",
                "Read ${read.states.size}/${ids.size} endpoints" +
                    if (!read.graphqlErrors.isNullOrBlank()) " (with GraphQL warnings)" else "",
            )
            _state.update {
                it.copy(
                    states = it.states + read.states,
                    stateRaw = pretty(outcome.raw),
                    busy = false,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    status = "State read at ${clockTime()}. Values below were returned by Amazon.",
                    session = api.currentSession(),
                )
            }
            widgetRepository.applyStates(read.states)
        }
    }

    fun readEndpoint(endpoint: Endpoint) {
        val id = endpoint.id
        if (id == null) {
            _state.update { it.copy(status = "This endpoint has no modern endpoint ID.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(status = "Reading “${endpoint.friendlyName}”…") }
            val outcome = api.readStates(listOf(id))
            val snapshot = outcome.value?.states?.get(id)
            if (outcome.error != null) {
                log("STATE", outcome.error)
                _state.update {
                    it.copy(
                        status = outcome.error,
                        stateRaw = pretty(outcome.raw),
                        session = api.currentSession(),
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    states = if (snapshot != null) it.states + (id to snapshot) else it.states,
                    stateRaw = pretty(outcome.raw),
                    lastUpdatedEpochMs = if (snapshot != null) System.currentTimeMillis() else it.lastUpdatedEpochMs,
                    status = if (snapshot != null) {
                        "Read at ${clockTime()}."
                    } else {
                        "Amazon returned no state for this endpoint."
                    },
                    session = api.currentSession(),
                )
            }
            if (snapshot != null) widgetRepository.applyStates(mapOf(id to snapshot))
        }
    }

    fun setPower(endpoint: Endpoint, turnOn: Boolean) {
        val id = endpoint.id
        if (id == null) {
            _state.update {
                it.copy(status = "“${endpoint.friendlyName}” has no modern endpoint ID; enable it in Alexa and refresh discovery.")
            }
            return
        }
        val label = if (turnOn) "ON" else "OFF"
        executeCommand(
            endpoint = endpoint,
            label = "power $label",
            commands = listOf(
                FeatureCommand(
                    endpointId = id,
                    featureName = "power",
                    operation = if (turnOn) "turnOn" else "turnOff",
                ),
            ),
            predicate = { snapshot ->
                snapshot.power.equals(if (turnOn) "ON" else "OFF", ignoreCase = true)
            },
        )
    }

    fun setBrightness(endpoint: Endpoint, level: Int) {
        val id = endpoint.id
        if (id == null) {
            _state.update { it.copy(status = "“${endpoint.friendlyName}” has no modern endpoint ID.") }
            return
        }
        val target = level.coerceIn(0, 100)
        executeCommand(
            endpoint = endpoint,
            label = "brightness $target%",
            commands = listOf(
                FeatureCommand(
                    endpointId = id,
                    featureName = "brightness",
                    operation = "setBrightness",
                    payload = JSONObject().put("brightness", target),
                ),
            ),
            predicate = { snapshot ->
                snapshot.brightness?.let { abs(it - target) <= 2 } == true
            },
        )
    }

    private fun executeCommand(
        endpoint: Endpoint,
        label: String,
        commands: List<FeatureCommand>,
        predicate: (CapabilitySnapshot) -> Boolean,
    ) {
        val id = endpoint.id ?: return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    pending = it.pending + id,
                    confirmations = it.confirmations - id,
                    status = "Sending $label to “${endpoint.friendlyName}”…",
                )
            }

            val outcome = api.setFeatures(commands)
            val ack = outcome.value
            if (outcome.error != null || ack == null) {
                val message = outcome.error ?: "No acknowledgement returned."
                log("COMMAND", "$label: $message")
                _state.update {
                    it.copy(
                        pending = it.pending - id,
                        commandRaw = pretty(outcome.raw),
                        status = "Command failed: $message",
                        confirmations = it.confirmations + (id to Confirmation(false, message)),
                        session = api.currentSession(),
                    )
                }
                return@launch
            }

            log(
                "COMMAND",
                "$label acknowledged=${ack.accepted}" +
                    (ack.reason?.let { " ($it)" } ?: ""),
            )
            _state.update { it.copy(commandRaw = pretty(outcome.raw)) }

            if (!ack.accepted) {
                val once = confirm(id, predicate, attempts = 1)
                _state.update {
                    it.copy(
                        pending = it.pending - id,
                        confirmations = it.confirmations + (
                            id to Confirmation(
                                false,
                                "Not acknowledged: ${ack.reason ?: "unknown"}. ${once.message}",
                            )
                            ),
                        status = "Command was not acknowledged; state was read back.",
                        session = api.currentSession(),
                    )
                }
                return@launch
            }

            _state.update { it.copy(status = "Acknowledged. Waiting for Amazon to report the new state…") }
            val confirmation = confirm(id, predicate)
            _state.update {
                it.copy(
                    pending = it.pending - id,
                    confirmations = it.confirmations + (id to confirmation),
                    status = confirmation.message,
                    session = api.currentSession(),
                )
            }
        }
    }

    /**
     * No optimistic state: every attempt is a fresh read. Amazon may need a
     * moment to reflect a command, so this samples with a bounded backoff.
     */
    private suspend fun confirm(
        endpointId: String,
        predicate: (CapabilitySnapshot) -> Boolean,
        attempts: Int = 5,
    ): Confirmation {
        val delays = listOf(0L, 750L, 1_500L, 3_000L, 5_000L).take(attempts)
        val started = SystemClock.elapsedRealtime()
        var last: CapabilitySnapshot? = null

        for ((index, wait) in delays.withIndex()) {
            if (index > 0 && wait > 0) delay(wait)
            val outcome = api.readStates(listOf(endpointId))
            val read = outcome.value
            if (!outcome.raw.isBlank()) {
                _state.update {
                    it.copy(
                        stateRaw = pretty(outcome.raw),
                        session = api.currentSession(),
                    )
                }
            }
            val snapshot = read?.states?.get(endpointId)
            if (snapshot != null) {
                last = snapshot
                _state.update {
                    it.copy(
                        states = it.states + (endpointId to snapshot),
                        session = api.currentSession(),
                    )
                }
                widgetRepository.applyStates(mapOf(endpointId to snapshot))
                if (predicate(snapshot)) {
                    val elapsed = SystemClock.elapsedRealtime() - started
                    return Confirmation(
                        true,
                        "Confirmed after $elapsed ms. Amazon sample: ${snapshot.powerTimeOfSample ?: "no timestamp"}.",
                    )
                }
            }
            if (outcome.error != null) {
                log("CONFIRM", outcome.error)
            }
        }

        val elapsed = SystemClock.elapsedRealtime() - started
        val lastText = last?.let {
            "Last read: power=${it.power ?: "?"}, brightness=${it.brightness?.toString() ?: "?"}."
        } ?: "No state was returned."
        return Confirmation(false, "Not confirmed after $elapsed ms. $lastText")
    }

    fun comparePhoenix(endpoint: Endpoint) {
        val entityId = endpoint.entityId
        if (entityId == null) {
            _state.update { it.copy(status = "This endpoint has no legacy entityId.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = "Reading legacy Phoenix state…") }
            val outcome = api.readPhoenix(listOf(entityId))
            log("PHOENIX", if (outcome.ok) "Read OK" else outcome.error ?: "Read failed")
            _state.update {
                it.copy(
                    busy = false,
                    phoenixRaw = pretty(outcome.raw),
                    diagnosticTab = DiagnosticTab.PHOENIX,
                    status = if (outcome.ok) "Phoenix read complete." else outcome.error ?: "Phoenix read failed.",
                    session = api.currentSession(),
                )
            }
        }
    }

    /** Explicit diagnostic: the legacy command path that is reported to 403. */
    fun tryPhoenixCommand(endpoint: Endpoint, turnOn: Boolean) {
        val entityId = endpoint.entityId
        if (entityId == null) {
            _state.update { it.copy(status = "This endpoint has no legacy entityId.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = "Sending legacy Phoenix command…") }
            val outcome = api.commandPhoenix(entityId, turnOn)
            log(
                "PHOENIX",
                if (outcome.ok) "Legacy PUT accepted" else outcome.error ?: "Legacy PUT failed",
            )
            _state.update {
                it.copy(
                    busy = false,
                    phoenixRaw = pretty(outcome.raw),
                    diagnosticTab = DiagnosticTab.PHOENIX,
                    status = if (outcome.ok) {
                        "Legacy PUT returned success. Reading state back…"
                    } else {
                        outcome.error ?: "Legacy PUT failed."
                    },
                    session = api.currentSession(),
                )
            }
            if (outcome.ok) readAllStates()
        }
    }

    fun selectDiagnosticTab(tab: DiagnosticTab) {
        _state.update { it.copy(diagnosticTab = tab) }
    }

    fun saveUserAgent(value: String) {
        api.setUserAgentOverride(value)
        val effective = api.currentUserAgent()
        _state.update {
            it.copy(
                userAgent = effective,
                status = "API user agent updated for the next request.",
            )
        }
        log("SETTINGS", "API user agent set to: $effective")
    }

    /**
     * Builds the password-protected backup file content: session, favorites
     * and the user-agent override. Returns null when not signed in.
     */
    suspend fun exportBackup(password: String): String? {
        val session = api.currentSession() ?: return null
        val data = runCatching { widgetRepository.load() }.getOrNull()?.data ?: WidgetData()
        return BackupManager.export(session, data, api.currentUserAgent(), password)
    }

    /**
     * Restores a backup file. The backup must belong to the currently signed-in
     * Amazon account; on success the session is re-encrypted for this install
     * (which is what makes it work across debug/release signing keys), the
     * favorites and user-agent override are written back, and devices refresh.
     */
    suspend fun restoreBackup(fileText: String, password: String): BackupManager.RestoreResult {
        val current = api.currentSession()
            ?: return BackupManager.RestoreResult.Failed(
                "Not signed in. Sign in to the matching Amazon account first, then restore.",
            )
        return when (val result = BackupManager.restore(fileText, password, current)) {
            is BackupManager.RestoreResult.Ok -> {
                if (!api.restoreSession(result.session)) {
                    return BackupManager.RestoreResult.Failed(
                        "The session could not be re-encrypted for this install (Keystore error).",
                    )
                }
                api.setUserAgentOverride(result.userAgentOverride)
                widgetRepository.restoreWidgetData(result.widgetData)
                _state.update {
                    it.copy(
                        session = result.session,
                        marketplace = result.session.marketplace,
                        userAgent = api.currentUserAgent(),
                        // The UI star state must be refreshed in place too,
                        // otherwise favorites only appear after a restart.
                        favorites = result.widgetData.favoriteIdList,
                        status = "Backup restored. Refreshing devices…",
                    )
                }
                log("BACKUP", "Backup restored; session re-encrypted for this install")
                refreshDevices()
                result
            }

            else -> result
        }
    }

    // ---- Update checking -------------------------------------------------

    private val updatePrefs = getApplication<Application>()
        .getSharedPreferences("update_checker", android.content.Context.MODE_PRIVATE)

    /** "Later" is a cooldown, not a permanent dismissal: remind again after this. */
    private val updateReminderIntervalMs = 24 * 60 * 60 * 1000L

    /**
     * Asks GitHub whether a newer versioned release exists. Runs once per app
     * launch; failures are silent. A version the user dismissed is offered
     * again after [updateReminderIntervalMs] so the update isn't forgotten.
     */
    fun checkForUpdates() {
        if (_state.value.updateAvailable != null) return
        viewModelScope.launch {
            val update = UpdateChecker.checkForUpdate() ?: return@launch
            val dismissed = updatePrefs.getString("dismissed_version", null)
            val dismissedAt = updatePrefs.getLong("dismissed_at", 0L)
            val inCooldown = update.version == dismissed &&
                System.currentTimeMillis() - dismissedAt < updateReminderIntervalMs
            if (inCooldown) return@launch
            log("UPDATE", "New version available: ${update.version}")
            _state.update { it.copy(updateAvailable = update) }
        }
    }

    /**
     * Dismisses the update prompt. The same version is offered again after
     * [updateReminderIntervalMs] — "Later" delays the reminder, it doesn't
     * kill it.
     */
    fun dismissUpdate() {
        _state.value.updateAvailable?.let {
            updatePrefs.edit()
                .putString("dismissed_version", it.version)
                .putLong("dismissed_at", System.currentTimeMillis())
                .apply()
        }
        _state.update { it.copy(updateAvailable = null) }
    }

    /**
     * Manual check from Settings: always offers an available update (no
     * cooldown), and reports "up to date" through [UiState.updateCheckMessage].
     */
    fun manualUpdateCheck() {
        viewModelScope.launch {
            _state.update { it.copy(updateCheckMessage = "Checking for updates…") }
            val update = UpdateChecker.checkForUpdate()
            if (update == null) {
                _state.update {
                    it.copy(
                        updateCheckMessage = "You're up to date (v${BuildConfig.VERSION_NAME}).",
                        updateAvailable = null,
                    )
                }
            } else {
                _state.update { it.copy(updateCheckMessage = null, updateAvailable = update) }
            }
        }
    }

    fun clearUpdateCheckMessage() {
        _state.update { it.copy(updateCheckMessage = null) }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    fun toggleExpandedDevice(key: String) {
        _state.update { it.copy(expandedDevice = if (it.expandedDevice == key) null else key) }
    }

    /**
     * Debug-only check of the Android Keystore cipher path, independent of any
     * Amazon session. It must round-trip a dummy session and then remove it.
     */
    fun runKeystoreSelfTest() {
        viewModelScope.launch {
            val testStore = SecureSessionStore(getApplication(), "session_selftest_v1")
            val probe = AlexaSession(
                marketplace = _state.value.marketplace,
                accessToken = "self-test-access",
                refreshToken = "self-test-refresh",
                accessExpiresAtEpochSeconds = System.currentTimeMillis() / 1000L + 60,
                deviceId = "self-test-device",
                deviceSerial = "self-test-serial",
                frc = "self-test-frc",
                mapMd = "self-test-map",
                cookies = mapOf("session-id" to "self-test-cookie"),
                csrf = "self-test-csrf",
                apiBase = null,
                userAgent = "self-test-agent",
            )
            testStore.clear()
            val saved = testStore.save(probe)
            val loaded = testStore.load()
            testStore.clear()
            val ok = saved &&
                loaded?.refreshToken == probe.refreshToken &&
                loaded.cookies["session-id"] == "self-test-cookie" &&
                loaded.csrf == probe.csrf
            val message = if (ok) {
                "Keystore self-test passed: AES-GCM encrypt/decrypt round-trip succeeded."
            } else {
                "Keystore self-test FAILED (saved=$saved, loaded=${loaded != null})."
            }
            Log.i(LOG_TAG, message)
            log("KEYSTORE", message)
        }
    }

    fun diagnosticText(current: UiState): String = when (current.diagnosticTab) {
        DiagnosticTab.LOG -> current.logs.joinToString("\n") {
            "[${it.time}] ${it.tag}: ${it.message}"
        }.ifBlank { "No diagnostic entries yet." }

        DiagnosticTab.DISCOVERY -> current.discoveryRaw.ifBlank { "No discovery response yet." }
        DiagnosticTab.STATE -> current.stateRaw.ifBlank { "No state response yet." }
        DiagnosticTab.COMMAND -> current.commandRaw.ifBlank { "No command response yet." }
        DiagnosticTab.PHOENIX -> current.phoenixRaw.ifBlank { "No Phoenix response yet." }
    }

    private fun log(tag: String, message: String) {
        val entry = LogEntry(clockTime(), tag, Secrets.redact(message))
        _state.update { it.copy(logs = (listOf(entry) + it.logs).take(250)) }
    }

    private fun clockTime(): String =
        TIME_FORMAT.format(Instant.now().atZone(ZoneId.systemDefault()))

    private fun pretty(raw: String): String {
        if (raw.isBlank()) return ""
        val trimmed = raw.trim()
        return runCatching {
            if (trimmed.startsWith("[")) JSONArray(trimmed).toString(2)
            else JSONObject(trimmed).toString(2)
        }.getOrDefault(Secrets.redact(raw))
    }

    private companion object {
        const val LOG_TAG = "AlexaHome"
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
