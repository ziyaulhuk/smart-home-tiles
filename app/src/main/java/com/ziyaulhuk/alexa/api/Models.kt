package com.ziyaulhuk.alexa.api

import org.json.JSONArray
import org.json.JSONObject

data class Endpoint(
    val id: String?,
    val friendlyName: String,
    val entityId: String?,
    val applianceId: String?,
    val applianceTypes: List<String>,
    val capabilities: List<String>,
    val manufacturerName: String?,
    val modelName: String?,
    val deviceType: String?,
    val dsn: String?,
    val raw: String,
) {
    val key: String get() = id ?: entityId ?: applianceId ?: friendlyName

    val capabilitySummary: String
        get() = (applianceTypes + capabilities)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")

    val supportsPowerByMetadata: Boolean
        get() = capabilities.any { it.contains("POWER", ignoreCase = true) } ||
            applianceTypes.any {
                it.contains("LIGHT", ignoreCase = true) ||
                    it.contains("SWITCH", ignoreCase = true) ||
                    it.contains("PLUG", ignoreCase = true) ||
                    it.contains("DIMMER", ignoreCase = true)
            }

    val supportsBrightnessByMetadata: Boolean
        get() = capabilities.any {
            it.contains("BRIGHTNESS", ignoreCase = true) ||
                it.contains("DIMMER", ignoreCase = true)
        }

    /**
     * Cameras, doorbells and locks report a power value but are not safe to
     * expose as a one-tap toggle on the home screen.
     */
    val supportsWidgetToggle: Boolean
        get() = supportsPowerByMetadata && applianceTypes.none {
            it.contains("CAMERA", ignoreCase = true) ||
                it.contains("DOORBELL", ignoreCase = true) ||
                it.contains("SMARTLOCK", ignoreCase = true) ||
                it.contains("LOCK", ignoreCase = true)
        }

    companion object {
        fun fromJson(item: JSONObject): Endpoint? {
            val legacy = item.optJSONObject("legacyAppliance")
            val id = item.optString("id").takeIf { it.isNotBlank() }
            val legacyName = legacy?.optString("friendlyName")?.takeIf { it.isNotBlank() }
            val topName = item.optString("friendlyName").takeIf { it.isNotBlank() }
            val name = topName ?: legacyName ?: id ?: return null

            val model = item.optJSONObject("model")
                ?.optJSONObject("value")
                ?.optString("text")
                ?.takeIf { it.isNotBlank() }
            val dms = item.optJSONObject("dmsIdentifier")

            return Endpoint(
                id = id,
                friendlyName = name,
                entityId = legacy?.optString("entityId")?.takeIf { it.isNotBlank() },
                applianceId = legacy?.optString("applianceId")?.takeIf { it.isNotBlank() },
                applianceTypes = stringList(legacy?.optJSONArray("applianceTypes")),
                capabilities = stringList(legacy?.optJSONArray("capabilities")),
                manufacturerName = legacy?.optString("manufacturerName")?.takeIf { it.isNotBlank() },
                modelName = model ?: legacy?.optString("modelName")?.takeIf { it.isNotBlank() },
                deviceType = dms?.optString("deviceType")?.takeIf { it.isNotBlank() },
                dsn = dms?.optString("dsn")?.takeIf { it.isNotBlank() },
                raw = item.toString(),
            )
        }

        private fun stringList(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            val result = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                val value = array.opt(i)
                if (value is String && value.isNotBlank()) result.add(value)
            }
            return result
        }
    }
}

data class CapabilitySnapshot(
    val endpointId: String,
    val power: String?,
    val brightness: Int?,
    val colorTemperatureInKelvin: Int?,
    val color: String?,
    val powerTimeOfSample: String?,
    val powerTimeOfLastChange: String?,
    val brightnessTimeOfSample: String?,
    val raw: String,
) {
    val brightnessOrNull: Int? get() = brightness

    companion object {
        fun fromJson(row: JSONObject): CapabilitySnapshot? {
            val endpointId = row.optString("endpointId").takeIf { it.isNotBlank() } ?: return null
            var power: String? = null
            var brightness: Int? = null
            var colorTemperature: Int? = null
            var color: String? = null
            var powerSample: String? = null
            var powerChange: String? = null
            var brightnessSample: String? = null

            val features = row.optJSONArray("features") ?: JSONArray()
            for (i in 0 until features.length()) {
                val feature = features.optJSONObject(i) ?: continue
                val properties = feature.optJSONArray("properties") ?: continue
                for (j in 0 until properties.length()) {
                    val property = properties.optJSONObject(j) ?: continue
                    when (property.optString("__typename")) {
                        "Power" -> {
                            power = property.optString("powerStateValue").takeIf { it.isNotBlank() }
                            powerSample = property.optString("timeOfSample").takeIf { it.isNotBlank() }
                            powerChange = property.optString("timeOfLastChange").takeIf { it.isNotBlank() }
                        }

                        "Brightness" -> {
                            brightness = property.optIntOrNull("brightnessStateValue")
                            brightnessSample = property.optString("timeOfSample").takeIf { it.isNotBlank() }
                        }

                        "ColorTemperature" -> {
                            colorTemperature =
                                property.optIntOrNull("colorTemperatureInKelvinStateValue")
                        }

                        "Color" -> {
                            color = property.optJSONObject("colorStateValue")?.toString()
                        }

                        "ToggleState" -> {
                            val value = property.opt("toggleStateValue")
                            val asString = when {
                                value is Boolean -> if (value) "ON" else "OFF"
                                value is String -> value
                                else -> null
                            }
                            if (power == null && asString != null) {
                                power = asString
                                powerSample = property.optString("timeOfSample").takeIf { it.isNotBlank() }
                                powerChange = property.optString("timeOfLastChange").takeIf { it.isNotBlank() }
                            }
                        }
                    }
                }
            }

            return CapabilitySnapshot(
                endpointId = endpointId,
                power = power,
                brightness = brightness,
                colorTemperatureInKelvin = colorTemperature,
                color = color,
                powerTimeOfSample = powerSample,
                powerTimeOfLastChange = powerChange,
                brightnessTimeOfSample = brightnessSample,
                raw = row.toString(),
            )
        }

        private fun JSONObject.optIntOrNull(name: String): Int? {
            if (!has(name) || isNull(name)) return null
            return optInt(name)
        }
    }
}

data class FeatureCommand(
    val endpointId: String,
    val featureName: String,
    val operation: String,
    val payload: JSONObject? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("endpointId", endpointId)
        .put("featureName", featureName)
        .put("featureOperationName", operation)
        .apply { payload?.let { put("payload", it) } }
}

data class Discovery(
    val endpoints: List<Endpoint>,
    val usedLegacyQuery: Boolean,
    val graphqlErrors: String?,
)

data class StateRead(
    val states: Map<String, CapabilitySnapshot>,
    val graphqlErrors: String?,
)

data class CommandAck(
    val accepted: Boolean,
    val responses: String?,
    val errors: String?,
    val reason: String?,
)
