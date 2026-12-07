package com.ziyaulhuk.alexa.ui

import org.json.JSONArray
import org.json.JSONObject

internal fun prettyJson(raw: String): String {
    if (raw.isBlank()) return ""
    val trimmed = raw.trim()
    return runCatching {
        if (trimmed.startsWith("[")) JSONArray(trimmed).toString(2)
        else JSONObject(trimmed).toString(2)
    }.getOrDefault(raw)
}

internal fun shortTimestamp(value: String?): String {
    if (value.isNullOrBlank()) return "no timestamp"
    val tIndex = value.indexOf('T')
    if (tIndex >= 0 && value.length >= tIndex + 9) {
        return value.substring(tIndex + 1, tIndex + 9) + "Z"
    }
    return value
}

internal fun expiryLabel(epochSeconds: Long): String {
    val delta = epochSeconds - System.currentTimeMillis() / 1000L
    return when {
        delta <= 0 -> "expired"
        delta < 3600 -> "in ${delta / 60} min"
        delta < 86_400 -> "in ${delta / 3600} h"
        else -> "in ${delta / 86_400} d"
    }
}
