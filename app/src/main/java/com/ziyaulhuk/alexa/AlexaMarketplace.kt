package com.ziyaulhuk.alexa

/**
 * Amazon marketplaces supported by the PoC.
 *
 * [domain] is the retail/login domain. The Alexa web host is always
 * "alexa." + domain for the markets covered here. [regionalApiBase] is only a
 * fallback; the authoritative value is returned by GET /api/endpoints.
 */
enum class AlexaMarketplace(
    val displayName: String,
    val domain: String,
    val locale: String,
    val regionalApiBase: String,
) {
    US("United States", "amazon.com", "en_US", "https://na-api-alexa.amazon.com"),
    CA("Canada", "amazon.ca", "en_CA", "https://na-api-alexa.amazon.com"),
    MX("Mexico", "amazon.com.mx", "es_MX", "https://na-api-alexa.amazon.com"),
    BR("Brazil", "amazon.com.br", "pt_BR", "https://na-api-alexa.amazon.com"),
    UK("United Kingdom", "amazon.co.uk", "en_GB", "https://eu-api-alexa.amazon.com"),
    DE("Germany", "amazon.de", "de_DE", "https://eu-api-alexa.amazon.com"),
    FR("France", "amazon.fr", "fr_FR", "https://eu-api-alexa.amazon.com"),
    IT("Italy", "amazon.it", "it_IT", "https://eu-api-alexa.amazon.com"),
    ES("Spain", "amazon.es", "es_ES", "https://eu-api-alexa.amazon.com"),
    IN("India", "amazon.in", "en_IN", "https://fe-api-alexa.amazon.com"),
    JP("Japan", "amazon.co.jp", "ja_JP", "https://fe-api-alexa.amazon.com"),
    AU("Australia", "amazon.com.au", "en_AU", "https://fe-api-alexa.amazon.com"),
    NZ("New Zealand", "amazon.co.nz", "en_NZ", "https://fe-api-alexa.amazon.com"),
    ;

    val loginHost: String get() = "www.$domain"
    val apiHost: String get() = "api.$domain"
    val alexaHost: String get() = "alexa.$domain"

    /** Amazon's OpenID "handle" suffix, e.g. "" for .com and "_de" for amazon.de. */
    val loginHandle: String
        get() = if (domain == "amazon.com") "" else "_" + domain.substringAfterLast('.')

    val label: String get() = "$displayName (${domain})"

    companion object {
        fun fromName(name: String?): AlexaMarketplace =
            entries.firstOrNull { it.name == name } ?: US
    }
}
