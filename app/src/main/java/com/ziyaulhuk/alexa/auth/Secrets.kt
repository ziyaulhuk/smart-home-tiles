package com.ziyaulhuk.alexa.auth

/** Keep credentials and session identifiers out of diagnostics shown in the app. */
object Secrets {

    private val jsonSecrets = Regex(
        "(?i)\"(access_token|refresh_token|authorization_code|source_token|session-token|session-id)\"\\s*:\\s*\"[^\"]*\"",
    )
    private val formSecrets = Regex(
        "(?i)(source_token|authorization_code|code_verifier)=([^&\\s]+)",
    )

    fun redact(text: String): String =
        text.replace(jsonSecrets) { match ->
            "\"${match.groupValues[1]}\":\"<redacted>\""
        }.replace(formSecrets) { match ->
            "${match.groupValues[1]}=<redacted>"
        }

    /** Short, sanitized body excerpt for an error message. */
    fun excerpt(text: String, maxLength: Int = 400): String {
        val clean = redact(text).replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= maxLength) clean else clean.take(maxLength) + "…"
    }
}
