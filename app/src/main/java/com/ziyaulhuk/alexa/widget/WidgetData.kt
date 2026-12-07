package com.ziyaulhuk.alexa.widget

import org.json.JSONArray
import org.json.JSONObject

/**
 * One favorite as shown in the widget. Only the last state that Amazon actually
 * returned is stored; null means "never confirmed yet", never an assumption.
 */
data class WidgetDevice(
    val endpointId: String,
    val name: String,
    val kind: String = "light",
    val power: String? = null,
    val brightness: Int? = null,
    val supportsBrightness: Boolean = false,
    val timeOfSample: String? = null,
    val pending: Boolean = false,
    val lastError: String? = null,
) {
    val isOn: Boolean get() = power.equals("ON", ignoreCase = true)

    fun toJson(): JSONObject = JSONObject()
        .put("id", endpointId)
        .put("name", name)
        .put("kind", kind)
        .put("power", power ?: JSONObject.NULL)
        .put("brightness", brightness ?: JSONObject.NULL)
        .put("supportsBrightness", supportsBrightness)
        .put("timeOfSample", timeOfSample ?: JSONObject.NULL)
        .put("pending", pending)
        .put("error", lastError ?: JSONObject.NULL)

    companion object {
        fun fromJson(json: JSONObject): WidgetDevice? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            return WidgetDevice(
                endpointId = id,
                name = json.optString("name").takeIf { it.isNotBlank() } ?: id,
                kind = json.optString("kind").takeIf { it.isNotBlank() && it != "null" } ?: "light",
                power = json.optString("power").takeIf { it.isNotBlank() && it != "null" },
                brightness = if (json.isNull("brightness")) null else json.optInt("brightness"),
                supportsBrightness = json.optBoolean("supportsBrightness", false),
                timeOfSample = json.optString("timeOfSample")
                    .takeIf { it.isNotBlank() && it != "null" },
                pending = json.optBoolean("pending", false),
                lastError = json.optString("error").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
}

data class WidgetData(
    val devices: List<WidgetDevice> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
    val lastError: String? = null,
) {
    val favoriteIds: Set<String> get() = devices.map { it.endpointId }.toSet()

    /** Favorites in their stored (user-chosen) display order. */
    val favoriteIdList: List<String> get() = devices.map { it.endpointId }

    fun toJson(): JSONObject {
        val array = JSONArray()
        devices.forEach { array.put(it.toJson()) }
        return JSONObject()
            .put("updatedAt", updatedAtEpochMs)
            .put("lastError", lastError ?: JSONObject.NULL)
            .put("devices", array)
    }

    companion object {
        fun fromJson(text: String?): WidgetData {
            if (text.isNullOrBlank()) return WidgetData()
            return runCatching {
                val root = JSONObject(text)
                val array = root.optJSONArray("devices") ?: JSONArray()
                val devices = ArrayList<WidgetDevice>(array.length())
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    WidgetDevice.fromJson(item)?.let(devices::add)
                }
                WidgetData(
                    devices = devices,
                    updatedAtEpochMs = root.optLong("updatedAt", 0L),
                    lastError = root.optString("lastError")
                        .takeIf { it.isNotBlank() && it != "null" },
                )
            }.getOrDefault(WidgetData())
        }
    }
}

data class WidgetViewState(
    val data: WidgetData,
    val signedIn: Boolean,
)
