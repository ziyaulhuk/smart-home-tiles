package com.ziyaulhuk.alexa.auth

import com.ziyaulhuk.alexa.AlexaMarketplace
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

object AlexaAuthConstants {
    const val APP_NAME = "Smart Home Tiles"

    /**
     * A current mobile-browser identity for Amazon's web sign-in page. Amazon
     * may reject embedded WebView user agents, so the WebView is given a normal
     * Chrome mobile UA. This value is not used for Alexa API calls.
     */
    const val LOGIN_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    /**
     * Current PitanguiBridge identity used by community Alexa clients. Amazon
     * started blocking older values on /nexus/v1/graphql in late 2026, so this
     * is deliberately kept in one place and can be overridden at runtime.
     */
    const val API_USER_AGENT =
        "AppleWebKit PitanguiBridge/2.2.785556.0-" +
            "[HARDWARE=iPhone19_7][SOFTWARE=27.2.1][DEVICE=iPhone]"
}

data class AuthTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val websiteCookies: Map<String, String> = emptyMap(),
)

data class CookieExchangeResult(
    val cookies: Map<String, String>,
    val raw: String,
)

data class ApiBaseResult(
    val websiteApiUrl: String?,
    val raw: String,
)

class AlexaHttpException(
    val status: Int,
    message: String,
    val bodyExcerpt: String = "",
) : IOException(message)

class AuthClient(
    private val client: OkHttpClient = defaultClient(),
) {

    fun buildLoginUrl(marketplace: AlexaMarketplace, identity: DeviceIdentity): String {
        val handle = marketplace.loginHandle
        val params = linkedMapOf(
            "openid.return_to" to "https://${marketplace.loginHost}/ap/maplanding",
            "openid.assoc_handle" to "amzn_dp_project_dee_ios$handle",
            "openid.identity" to "http://specs.openid.net/auth/2.0/identifier_select",
            "pageId" to "amzn_dp_project_dee_ios$handle",
            "accountStatusPolicy" to "P1",
            "openid.claimed_id" to "http://specs.openid.net/auth/2.0/identifier_select",
            "openid.mode" to "checkid_setup",
            "openid.ns.oa2" to "http://www.${marketplace.domain}/ap/ext/oauth/2",
            "openid.oa2.client_id" to "device:${identity.deviceId}",
            "openid.ns.pape" to "http://specs.openid.net/extensions/pape/1.0",
            "openid.oa2.response_type" to "code",
            "openid.ns" to "http://specs.openid.net/auth/2.0",
            "openid.pape.max_auth_age" to "0",
            "openid.oa2.scope" to "device_auth_access",
            "openid.oa2.code_challenge_method" to "S256",
            "openid.oa2.code_challenge" to identity.codeChallenge,
            "language" to marketplace.locale,
        )
        return "https://${marketplace.loginHost}/ap/signin?" +
            params.entries.joinToString("&") { (key, value) ->
                "${encode(key)}=${encode(value)}"
            }
    }

    suspend fun register(
        marketplace: AlexaMarketplace,
        identity: DeviceIdentity,
        authorizationCode: String,
        webViewCookies: Map<String, String>,
    ): AuthTokens = withContext(Dispatchers.IO) {
        val registrationData = JSONObject()
            .put("domain", "Device")
            .put("app_version", Pkce.APP_VERSION)
            .put("device_type", "A2IVLV5VM2W81")
            .put("device_name", "%FIRST_NAME%'s%DUPE_STRATEGY_1ST%${AlexaAuthConstants.APP_NAME}")
            .put("os_version", "16.6")
            .put("device_serial", identity.deviceSerial)
            .put("device_model", "iPhone")
            .put("app_name", AlexaAuthConstants.APP_NAME)
            .put("software_version", "1")

        val authData = JSONObject()
            .put("client_id", identity.deviceId)
            .put("authorization_code", authorizationCode)
            .put("code_verifier", identity.codeVerifier)
            .put("code_algorithm", "SHA-256")
            .put("client_domain", "DeviceLegacy")

        val body = JSONObject()
            .put("requested_extensions", JSONArray().put("device_info").put("customer_info"))
            .put(
                "cookies",
                JSONObject()
                    .put("website_cookies", JSONArray())
                    .put("domain", ".${marketplace.domain}"),
            )
            .put("registration_data", registrationData)
            .put("auth_data", authData)
            .put("user_context_map", JSONObject().put("frc", identity.frc))
            .put(
                "requested_token_type",
                JSONArray().put("bearer").put("mac_dms").put("website_cookies"),
            )

        val cookies = webViewCookies
            .mergeCookies(mapOf("frc" to identity.frc, "map-md" to identity.mapMd))
            .toCookieHeader()

        val request = Request.Builder()
            .url("https://${marketplace.apiHost}/auth/register")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", AlexaAuthConstants.API_USER_AGENT)
            .header("Cookie", cookies)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw AlexaHttpException(
                    response.code,
                    "Amazon device registration failed (HTTP ${response.code}).",
                    Secrets.excerpt(text),
                )
            }
            val root = runCatching { JSONObject(text) }.getOrElse {
                throw AlexaHttpException(response.code, "Registration response was not JSON.")
            }
            val success = root.optJSONObject("response")?.optJSONObject("success")
                ?: throw AlexaHttpException(
                    response.code,
                    "Amazon did not return a successful registration payload.",
                    Secrets.excerpt(text),
                )
            val tokens = success.optJSONObject("tokens")
                ?: throw AlexaHttpException(response.code, "Registration response has no tokens.")
            val bearer = tokens.optJSONObject("bearer")
                ?: throw AlexaHttpException(response.code, "Registration response has no bearer token.")
            val accessToken = bearer.optString("access_token")
            val refreshToken = bearer.optString("refresh_token")
            if (accessToken.isBlank() || refreshToken.isBlank()) {
                throw AlexaHttpException(
                    response.code,
                    "Registration did not return both access and refresh tokens.",
                    Secrets.excerpt(text),
                )
            }
            AuthTokens(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresInSeconds = bearer.optLong("expires_in", 3600L),
                websiteCookies = parseCookieCollection(tokens.opt("website_cookies")),
            )
        }
    }

    suspend fun exchangeCookies(
        marketplace: AlexaMarketplace,
        refreshToken: String,
    ): CookieExchangeResult {
        // Non-US accounts sometimes only get cookies from the .com host;
        // alexapy registers against both, so mirror that for the exchange.
        val candidates = buildList {
            add(marketplace.loginHost to marketplace.domain)
            if (marketplace.domain != "amazon.com") {
                add("www.amazon.com" to "amazon.com")
            }
        }

        var lastFailure: AlexaHttpException? = null
        for ((host, domain) in candidates) {
            val result = runCatching { exchangeCookiesAt(host, domain, refreshToken) }
                .getOrElse { t ->
                    lastFailure = t as? AlexaHttpException
                        ?: AlexaHttpException(0, t.message ?: t.javaClass.simpleName)
                    null
                }
            if (result != null && result.cookies.isNotEmpty()) return result
        }
        lastFailure?.let { throw it }
        return CookieExchangeResult(emptyMap(), "")
    }

    private suspend fun exchangeCookiesAt(
        loginHost: String,
        domain: String,
        refreshToken: String,
    ): CookieExchangeResult = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("app_name", AlexaAuthConstants.APP_NAME)
            .add("app_version", Pkce.APP_VERSION)
            .add("di.sdk.version", "6.12.4")
            .add("domain", ".$domain")
            .add("source_token", refreshToken)
            .add("package_name", "com.amazon.echo")
            .add("di.hw.version", "iPhone")
            .add("platform", "iOS")
            .add("requested_token_type", "auth_cookies")
            .add("source_token_type", "refresh_token")
            .add("di.os.name", "iOS")
            .add("di.os.version", "16.6")
            .add("current_version", "6.12.4")
            .add("previous_version", "6.12.4")
            .build()

        val request = Request.Builder()
            .url("https://$loginHost/ap/exchangetoken/cookies")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("User-Agent", AlexaAuthConstants.API_USER_AGENT)
            .post(form)
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw AlexaHttpException(
                    response.code,
                    "Amazon cookie exchange failed (HTTP ${response.code}).",
                    Secrets.excerpt(text),
                )
            }
            val root = runCatching { JSONObject(text) }.getOrElse {
                throw AlexaHttpException(response.code, "Cookie exchange response was not JSON.")
            }
            val tokens = root.optJSONObject("response")?.optJSONObject("tokens")
                ?: throw AlexaHttpException(
                    response.code,
                    "Cookie exchange returned no tokens. The refresh token may have expired.",
                    Secrets.excerpt(text),
                )
            CookieExchangeResult(
                cookies = parseCookieCollection(tokens.opt("cookies")),
                raw = Secrets.redact(text),
            )
        }
    }

    suspend fun refreshAccessToken(
        marketplace: AlexaMarketplace,
        refreshToken: String,
    ): AuthTokens = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("app_name", AlexaAuthConstants.APP_NAME)
            .add("app_version", Pkce.APP_VERSION)
            .add("di.sdk.version", "6.12.4")
            .add("source_token", refreshToken)
            .add("package_name", "com.amazon.echo")
            .add("di.hw.version", "iPhone")
            .add("platform", "iOS")
            .add("requested_token_type", "access_token")
            .add("source_token_type", "refresh_token")
            .add("di.os.name", "iOS")
            .add("di.os.version", "16.6")
            .add("current_version", "6.12.4")
            .add("previous_version", "6.12.4")
            .build()

        val request = Request.Builder()
            .url("https://${marketplace.apiHost}/auth/token")
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("User-Agent", AlexaAuthConstants.API_USER_AGENT)
            .post(form)
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw AlexaHttpException(
                    response.code,
                    "Amazon token refresh failed (HTTP ${response.code}).",
                    Secrets.excerpt(text),
                )
            }
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw AlexaHttpException(response.code, "Token refresh response was not JSON.")
            }
            val access = json.optString("access_token")
            if (access.isBlank()) {
                throw AlexaHttpException(
                    response.code,
                    "Token refresh returned no access token.",
                    Secrets.excerpt(text),
                )
            }
            AuthTokens(access, refreshToken, json.optLong("expires_in", 3600L))
        }
    }

    /**
     * Optional discovery of the regional API base. Failure is not fatal: the
     * PoC uses https://alexa.<domain> for GraphQL regardless, matching current
     * community clients.
     */
    suspend fun fetchApiBase(
        marketplace: AlexaMarketplace,
        cookies: Map<String, String>,
    ): ApiBaseResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://${marketplace.alexaHost}/api/endpoints")
            .header("Accept", "application/json")
            .header("User-Agent", AlexaAuthConstants.API_USER_AGENT)
            .header("Cookie", cookies.toCookieHeader())
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val url = if (response.isSuccessful) {
                runCatching { JSONObject(text).optString("websiteApiUrl") }
                    .getOrNull()
                    ?.takeIf { it.startsWith("https://") }
            } else {
                null
            }
            ApiBaseResult(url, Secrets.redact(text))
        }
    }

    private fun parseCookieCollection(node: Any?): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        when (node) {
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val item = node.optJSONObject(i) ?: continue
                    val name = item.optString("Name")
                    if (name.isNotBlank()) result[name] = item.optString("Value")
                }
            }

            is JSONObject -> {
                for (domain in node.keys()) {
                    val value = node.opt(domain)
                    when (value) {
                        is JSONArray -> {
                            for (i in 0 until value.length()) {
                                val item = value.optJSONObject(i) ?: continue
                                val name = item.optString("Name")
                                if (name.isNotBlank()) result[name] = item.optString("Value")
                            }
                        }

                        is JSONObject -> {
                            val name = value.optString("Name")
                            if (name.isNotBlank()) result[name] = value.optString("Value")
                        }
                    }
                }
            }
        }
        return result
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
