package com.ziyaulhuk.alexa.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.ziyaulhuk.alexa.api.AlexaApi
import com.ziyaulhuk.alexa.api.CapabilitySnapshot
import com.ziyaulhuk.alexa.api.Endpoint
import com.ziyaulhuk.alexa.api.FeatureCommand
import com.ziyaulhuk.alexa.api.endpointKind
import kotlin.math.abs
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Everything the widget needs, without depending on the Compose ViewModel.
 *
 * Rules kept from the app UI:
 *  - a command is only reflected after Amazon acknowledges it and a subsequent
 *    read returns the expected value;
 *  - state is always last-confirmed Amazon state, never a local guess;
 *  - only the final, confirmed state is pushed to the launcher: One UI
 *    applies the first push after a quiet period and drops the rest of a
 *    burst, so intermediate "Updating…" pushes would starve the real update.
 */
class WidgetRepository(context: Context) {

    private val appContext = context.applicationContext
    private val store = WidgetStore(appContext)
    private val api = AlexaApi(appContext)

    suspend fun load(): WidgetViewState {
        val data = store.read()
        return WidgetViewState(data = data, signedIn = api.currentSession() != null)
    }

    /** Favorites in their stored (user-chosen) display order. */
    suspend fun favoriteIdList(): List<String> = store.read().favoriteIdList

    /**
     * Persist a new favorite order. Any favorite missing from [orderedIds]
     * (e.g. just removed elsewhere) is kept at the end so nothing is lost.
     */
    suspend fun reorderFavorites(orderedIds: List<String>) {
        store.update { data ->
            val byId = data.devices.associateBy { it.endpointId }
            val reordered = orderedIds.mapNotNull { byId[it] }
            val kept = data.devices.filter { it.endpointId !in orderedIds.toSet() }
            data.copy(devices = reordered + kept, lastError = null)
        }
        updateWidgets()
    }

    /** Redraw the widget after sign-in/sign-out changes; no network call is made. */
    suspend fun notifySessionChanged() {
        updateWidgets()
    }

    /**
     * Replace the stored widget data wholesale (backup restore). The stored
     * last-confirmed states come from the backup, so no network call is made;
     * the widget is redrawn and the next scheduled refresh re-confirms state.
     */
    suspend fun restoreWidgetData(data: WidgetData) {
        store.update { data }
        updateWidgets()
    }

    suspend fun setFavorite(endpoint: Endpoint, favorite: Boolean) {
        val id = endpoint.id ?: return
        val updated = store.update { data ->
            val already = data.devices.any { it.endpointId == id }
            when {
                favorite && !already -> data.copy(
                    devices = data.devices + WidgetDevice(
                        endpointId = id,
                        name = endpoint.friendlyName,
                        kind = endpointKind(endpoint),
                        supportsBrightness = endpoint.supportsBrightnessByMetadata,
                    ),
                    lastError = null,
                )

                !favorite && already -> data.copy(
                    devices = data.devices.filterNot { it.endpointId == id },
                    lastError = null,
                )

                else -> data
            }
        }
        if (favorite && updated.favoriteIds.contains(id)) {
            // Seed the new tile with a real state so it does not show a blank.
            readStatesFor(listOf(id))
        } else {
            updateWidgets()
        }
    }

    /**
     * Bulk favorite change from the Devices screen: appends [add] to the end
     * of the stored order and removes [remove], in a single store update. The
     * new tiles are seeded with one combined state read so none of them show
     * a blank, and the widget is pushed exactly once.
     */
    suspend fun setFavoritesBulk(add: List<Endpoint>, remove: List<String>) {
        if (add.isEmpty() && remove.isEmpty()) return
        val removed = remove.toSet()
        store.update { data ->
            val kept = data.devices.filterNot { it.endpointId in removed }
            val additions = add.mapNotNull { endpoint ->
                endpoint.id?.let { id ->
                    if (kept.any { it.endpointId == id }) null
                    else WidgetDevice(
                        endpointId = id,
                        name = endpoint.friendlyName,
                        kind = endpointKind(endpoint),
                        supportsBrightness = endpoint.supportsBrightnessByMetadata,
                    )
                }
            }
            data.copy(devices = kept + additions, lastError = null)
        }
        val newIds = add.mapNotNull { it.id }
        if (newIds.isNotEmpty()) readStatesFor(newIds) else updateWidgets()
    }

    suspend fun applyStates(states: Map<String, CapabilitySnapshot>) {
        if (states.isEmpty()) return
        val updated = store.update { data ->
            if (data.devices.none { it.endpointId in states }) return@update data
            data.copy(
                devices = data.devices.map { favorite ->
                    val snapshot = states[favorite.endpointId] ?: return@map favorite
                    favorite.copy(
                        power = snapshot.power ?: favorite.power,
                        brightness = snapshot.brightness ?: favorite.brightness,
                        supportsBrightness = favorite.supportsBrightness ||
                            snapshot.brightness != null,
                        timeOfSample = snapshot.powerTimeOfSample ?: favorite.timeOfSample,
                        lastError = null,
                    )
                },
                updatedAtEpochMs = System.currentTimeMillis(),
                lastError = null,
            )
        }
        if (updated.devices.any { it.endpointId in states }) updateWidgets()
    }

    suspend fun refreshFromAmazon() {
        val ids = store.read().favoriteIds.toList()
        if (ids.isEmpty()) return
        if (api.currentSession() == null) {
            markSessionProblem("Session expired. Open Smart Home Tiles to sign in.")
            return
        }
        readStatesFor(ids)
    }

    suspend fun setPower(endpointId: String, turnOn: Boolean) {
        runCommand(
            endpointId = endpointId,
            send = {
                api.setFeatures(
                    listOf(
                        FeatureCommand(
                            endpointId = endpointId,
                            featureName = "power",
                            operation = if (turnOn) "turnOn" else "turnOff",
                        ),
                    ),
                )
            },
            predicate = { snapshot ->
                snapshot.power.equals(if (turnOn) "ON" else "OFF", ignoreCase = true)
            },
        )
    }

    suspend fun setBrightness(endpointId: String, level: Int) {
        val target = level.coerceIn(0, 100)
        runCommand(
            endpointId = endpointId,
            send = {
                api.setFeatures(
                    listOf(
                        FeatureCommand(
                            endpointId = endpointId,
                            featureName = "brightness",
                            operation = "setBrightness",
                            payload = JSONObject().put("brightness", target),
                        ),
                    ),
                )
            },
            predicate = { snapshot ->
                snapshot.brightness?.let { abs(it - target) <= 2 } == true
            },
        )
    }

    private suspend fun runCommand(
        endpointId: String,
        send: suspend () -> com.ziyaulhuk.alexa.api.ApiOutcome<com.ziyaulhuk.alexa.api.CommandAck>,
        predicate: suspend (CapabilitySnapshot) -> Boolean,
    ) {
        // Record pending in the store but do not push it: the confirmed-state
        // push at the end of this function must be the first push of the
        // command so the launcher renders it promptly.
        setDevice(endpointId) { it.copy(pending = true, lastError = null) }

        try {
            if (api.currentSession() == null) {
                setDevice(endpointId) {
                    it.copy(pending = false, lastError = "Sign in again")
                }
                return
            }

            val outcome = send()
            val ack = outcome.value
            if (outcome.error != null || ack == null) {
                setDevice(endpointId) {
                    it.copy(
                        pending = false,
                        lastError = shortError(outcome.error ?: "No acknowledgement"),
                    )
                }
                return
            }
            if (!ack.accepted) {
                setDevice(endpointId) {
                    it.copy(
                        pending = false,
                        lastError = shortError(ack.reason ?: "Not acknowledged"),
                    )
                }
                return
            }

            // No optimistic update: sample the real state until it matches.
            val waits = longArrayOf(0L, 800L, 1_500L, 3_000L, 5_000L)
            for ((index, wait) in waits.withIndex()) {
                if (index > 0) delay(wait)
                val read = api.readStates(listOf(endpointId)).value ?: continue
                val snapshot = read.states[endpointId] ?: continue
                // Store-only update: pushing here would consume the launcher's
                // first-push slot before the confirmed state is known.
                applyState(endpointId, snapshot, push = false)
                if (predicate(snapshot)) {
                    setDevice(endpointId) { it.copy(pending = false, lastError = null) }
                    return
                }
            }
            setDevice(endpointId) {
                it.copy(pending = false, lastError = "Not confirmed yet")
            }
        } finally {
            setDevice(endpointId) { it.copy(pending = false) }
            updateWidgets()
        }
    }

    private suspend fun readStatesFor(ids: List<String>) {
        val outcome = api.readStates(ids)
        val read = outcome.value
        if (read == null) {
            markSessionProblem(
                if (api.currentSession() == null) {
                    "Session expired. Open Smart Home Tiles to sign in."
                } else {
                    shortError(outcome.error ?: "Refresh failed")
                },
            )
            return
        }
        if (read.states.isEmpty()) {
            markSessionProblem(shortError(outcome.error ?: "Amazon returned no state"))
            return
        }
        applyStates(read.states)
    }

    private suspend fun applyState(
        endpointId: String,
        snapshot: CapabilitySnapshot,
        push: Boolean = true,
    ) {
        store.update { data ->
            data.copy(
                devices = data.devices.map { favorite ->
                    if (favorite.endpointId != endpointId) favorite
                    else favorite.copy(
                        power = snapshot.power ?: favorite.power,
                        brightness = snapshot.brightness ?: favorite.brightness,
                        supportsBrightness = favorite.supportsBrightness ||
                            snapshot.brightness != null,
                        timeOfSample = snapshot.powerTimeOfSample ?: favorite.timeOfSample,
                    )
                },
                updatedAtEpochMs = System.currentTimeMillis(),
            )
        }
        if (push) updateWidgets()
    }

    private suspend fun setDevice(
        endpointId: String,
        transform: (WidgetDevice) -> WidgetDevice,
    ) {
        store.update { data ->
            data.copy(
                devices = data.devices.map { device ->
                    if (device.endpointId == endpointId) transform(device) else device
                },
            )
        }
    }

    private suspend fun markSessionProblem(message: String) {
        store.update { it.copy(lastError = message) }
        updateWidgets()
    }

    private suspend fun updateWidgets() {
        val appWidgetManager = AppWidgetManager.getInstance(appContext)
        updateWidgetType(
            widget = FavoritesWidget(),
            receiverClass = FavoritesWidgetReceiver::class.java,
            widgetClass = FavoritesWidget::class.java,
            appWidgetManager = appWidgetManager,
        )
        updateWidgetType(
            widget = OnNowWidget(),
            receiverClass = OnNowWidgetReceiver::class.java,
            widgetClass = OnNowWidget::class.java,
            appWidgetManager = appWidgetManager,
        )
    }

    /**
     * Redraw every placed instance of one widget type.
     *
     * Two delivery paths, kept from the favorites widget: a direct Glance
     * update per instance, plus the classic provider broadcast carrying the
     * framework's authoritative id list (some launchers only re-render on
     * that one).
     */
    private suspend fun updateWidgetType(
        widget: GlanceAppWidget,
        receiverClass: Class<*>,
        widgetClass: Class<out GlanceAppWidget>,
        appWidgetManager: AppWidgetManager,
    ) {
        val frameworkIds = appWidgetManager
            .getAppWidgetIds(ComponentName(appContext, receiverClass))
            .toList()
        val glanceIds = GlanceAppWidgetManager(appContext)
            .getGlanceIds(widgetClass)
        Log.d(TAG, "updateWidgets(${widgetClass.simpleName}): frameworkIds=$frameworkIds glanceIds=${glanceIds.size}")
        if (frameworkIds.isEmpty() && glanceIds.isEmpty()) {
            Log.d(TAG, "No ${widgetClass.simpleName} instances to update.")
            return
        }
        // Primary path: render and push each known Glance instance directly.
        runCatching {
            glanceIds.forEach { id -> widget.update(appContext, id) }
            Log.d(TAG, "Direct ${widgetClass.simpleName} updates sent for ${glanceIds.size} instance(s)")
        }.onFailure { error ->
            Log.w(TAG, "Direct ${widgetClass.simpleName} update failed", error)
        }
        // Secondary path: the classic provider broadcast.
        runCatching {
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                setPackage(appContext.packageName)
                component = ComponentName(appContext, receiverClass)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, frameworkIds.toIntArray())
            }
            appContext.sendBroadcast(intent)
            Log.d(TAG, "${widgetClass.simpleName} provider broadcast sent for ids=$frameworkIds")
        }.onFailure { error ->
            Log.w(TAG, "${widgetClass.simpleName} provider broadcast failed", error)
        }
    }

    private fun shortError(message: String): String {
        val clean = message.replace(Regex("\\s+"), " ").trim()
        return when {
            clean.isEmpty() -> "Failed"
            clean.length <= 120 -> clean
            else -> clean.take(117) + "…"
        }
    }

    private companion object {
        const val TAG = "AlexaWidget"
    }
}
