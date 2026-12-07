package com.ziyaulhuk.alexa.api

import com.ziyaulhuk.alexa.R

/**
 * Map Amazon's appliance types to a device category for icons and grouping.
 * Shared by the app UI and the home-screen widget. Order matters: the most
 * specific match wins (a dimmable light is a "light", not a "switch").
 */
fun endpointKind(endpoint: Endpoint): String {
    val types = (endpoint.applianceTypes + listOfNotNull(endpoint.deviceType))
        .joinToString(" ") { it.uppercase() }
    return when {
        types.contains("LIGHT") || types.contains("DIMMER") -> "light"
        types.contains("FAN") -> "fan"
        types.contains("PLUG") -> "plug"
        types.contains("SWITCH") -> "switch"
        types.contains("SMARTLOCK") || types.contains("LOCK") -> "lock"
        types.contains("DOORBELL") -> "doorbell"
        types.contains("CAMERA") -> "camera"
        types.contains("THERMOSTAT") -> "thermostat"
        types.contains("TV") -> "tv"
        types.contains("ALEXA") || types.contains("SPEAKER") -> "speaker"
        types.contains("SCENE") -> "scene"
        else -> "other"
    }
}

/** Vector icon for a device category. */
fun iconResFor(kind: String): Int = when (kind) {
    "light" -> R.drawable.ic_widget_light
    "fan" -> R.drawable.ic_widget_fan
    "switch" -> R.drawable.ic_widget_switch
    "plug" -> R.drawable.ic_widget_plug
    "lock" -> R.drawable.ic_widget_lock
    "doorbell" -> R.drawable.ic_widget_doorbell
    "camera" -> R.drawable.ic_widget_camera
    "thermostat" -> R.drawable.ic_widget_thermostat
    "speaker" -> R.drawable.ic_widget_speaker
    "tv" -> R.drawable.ic_widget_tv
    "scene" -> R.drawable.ic_widget_scene
    else -> R.drawable.ic_widget_other
}

/** Display label for a device category, used for list grouping. */
fun kindLabel(kind: String): String = when (kind) {
    "light" -> "Lights"
    "fan" -> "Fans"
    "plug" -> "Plugs"
    "switch" -> "Switches"
    "lock" -> "Locks"
    "doorbell" -> "Doorbells"
    "camera" -> "Cameras"
    "thermostat" -> "Thermostats"
    "speaker" -> "Speakers"
    "tv" -> "TVs"
    "scene" -> "Scenes"
    else -> "Other"
}

/** Stable display order for device groups. */
val KIND_ORDER: List<String> = listOf(
    "light", "fan", "plug", "switch", "lock", "doorbell",
    "camera", "thermostat", "speaker", "tv", "scene", "other",
)
