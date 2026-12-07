package com.ziyaulhuk.alexa.auth

/** Parse a Cookie request header. Values may contain '=' (base64), so split once. */
fun parseCookieHeader(header: String?): Map<String, String> {
    if (header.isNullOrBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    header.split(';').forEach { part ->
        val trimmed = part.trim()
        if (trimmed.isEmpty()) return@forEach
        val separator = trimmed.indexOf('=')
        if (separator <= 0) return@forEach
        val name = trimmed.substring(0, separator).trim()
        if (name.isEmpty()) return@forEach
        val value = trimmed.substring(separator + 1).trim().removeSurrounding("\"")
        result[name] = value
    }
    return result
}

fun Map<String, String>.toCookieHeader(): String =
    entries.joinToString("; ") { (name, value) -> "$name=$value" }

fun Map<String, String>.mergeCookies(other: Map<String, String>): Map<String, String> =
    LinkedHashMap<String, String>(this).apply { putAll(other) }
