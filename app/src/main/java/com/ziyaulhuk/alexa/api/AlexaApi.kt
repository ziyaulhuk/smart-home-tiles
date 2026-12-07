package com.ziyaulhuk.alexa.api

import android.content.Context
import com.ziyaulhuk.alexa.auth.AlexaAuthConstants
import com.ziyaulhuk.alexa.auth.AlexaHttpException
import com.ziyaulhuk.alexa.auth.AlexaSession
import com.ziyaulhuk.alexa.auth.AuthClient
import com.ziyaulhuk.alexa.auth.Secrets
import com.ziyaulhuk.alexa.auth.SecureSessionStore
import com.ziyaulhuk.alexa.auth.mergeCookies
import com.ziyaulhuk.alexa.auth.toCookieHeader
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class ApiOutcome<T>(
    val value: T?,
    val raw: String = "",
    val error: String? = null,
    val httpStatus: Int? = null,
) {
    val ok: Boolean get() = error == null
}

private data class HttpResult(
    val status: Int,
    val body: String,
    val headers: Headers,
)

/**
 * Thin, replaceable transport around the undocumented Alexa website API.
 * Nothing here is optimistic: commands return an acknowledgement, and state is
 * always read back separately.
 */
class AlexaApi(
    context: Context,
    private val authClient: AuthClient = AuthClient(),
) {

    private val store = SecureSessionStore(context.applicationContext)
    private val settings = context.applicationContext
        .getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
    private val client: OkHttpClient = AuthClient.defaultClient()
        .newBuilder()
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var session: AlexaSession? = store.load()

    fun currentSession(): AlexaSession? = session

    fun reloadSession(): AlexaSession? {
        session = store.load()
        return session
    }

    fun clearSession() {
        session = null
        store.clear()
    }

    /**
     * Stores [session] under this build's Keystore key and activates it.
     * Used by backup restore: the session arrives decrypted from a password
     * file (which may have been made by a different signing key, e.g. debug
     * vs release) and is re-encrypted for the current install.
     */
    fun restoreSession(session: AlexaSession): Boolean {
        if (!store.save(session)) return false
        return reloadSession() != null
    }

    fun currentUserAgent(): String =
        settings.getString(KEY_USER_AGENT, null)?.takeIf { it.isNotBlank() }
            ?: AlexaAuthConstants.API_USER_AGENT

    fun setUserAgentOverride(value: String?) {
        settings.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_USER_AGENT) else putString(KEY_USER_AGENT, value.trim())
        }.apply()
    }

    suspend fun discover(): ApiOutcome<Discovery> = withContext(Dispatchers.IO) {
        val initial = session ?: return@withContext ApiOutcome(null, error = "Not signed in.")
        try {
            var result = graphQl(initial, JSONObject().put("query", GraphQl.SMARTHOME_QUERY))
            var raw = result.first.body
            var root = parseJson(raw)
            var items = root?.optJSONObject("data")
                ?.optJSONObject("endpoints")
                ?.optJSONArray("items")

            var usedLegacy = false
            if (items == null) {
                result = graphQl(result.second, JSONObject().put("query", GraphQl.SMARTHOME_QUERY_LEGACY))
                raw = result.first.body
                root = parseJson(raw)
                items = root?.optJSONObject("data")
                    ?.optJSONObject("endpoints")
                    ?.optJSONArray("items")
                usedLegacy = items != null
            }

            if (items == null) {
                return@withContext ApiOutcome(
                    value = null,
                    raw = Secrets.redact(raw),
                    error = httpError(result.first, raw, "Device discovery failed."),
                    httpStatus = result.first.status,
                )
            }

            val endpoints = ArrayList<Endpoint>(items.length())
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                Endpoint.fromJson(item)?.let(endpoints::add)
            }

            val apiBase = result.second.apiBase ?: runCatching {
                discoverApiBase(result.second)
            }.getOrNull()
            if (apiBase != null) {
                persist(result.second.copy(apiBase = apiBase))
            }

            ApiOutcome(
                value = Discovery(
                    endpoints = endpoints,
                    usedLegacyQuery = usedLegacy,
                    graphqlErrors = root?.optJSONArray("errors")?.toString(),
                ),
                raw = Secrets.redact(raw),
                httpStatus = result.first.status,
            )
        } catch (t: Throwable) {
            ApiOutcome(null, "", friendlyError(t), (t as? AlexaHttpException)?.status)
        }
    }

    suspend fun readStates(endpointIds: List<String>): ApiOutcome<StateRead> =
        withContext(Dispatchers.IO) {
            if (endpointIds.isEmpty()) {
                return@withContext ApiOutcome(StateRead(emptyMap(), null), "{}")
            }
            val initial = session ?: return@withContext ApiOutcome(null, error = "Not signed in.")
            try {
                val variables = JSONObject().put("endpointIds", JSONArray(endpointIds))
                val payload = JSONObject()
                    .put("operationName", "getEndpointFeatures")
                    .put("query", GraphQl.GET_ENDPOINT_FEATURES)
                    .put("variables", variables)

                val (response, _) = graphQl(initial, payload)
                val raw = response.body
                if (response.status !in 200..299) {
                    return@withContext ApiOutcome(
                        null,
                        Secrets.redact(raw),
                        httpError(response, raw, "State read failed."),
                        response.status,
                    )
                }
                val root = parseJson(raw)
                    ?: return@withContext ApiOutcome(
                        null,
                        Secrets.redact(raw),
                        "State response was not JSON.",
                        response.status,
                    )

                val rows = root.optJSONObject("data")
                    ?.optJSONObject("listEndpoints")
                    ?.optJSONArray("endpoints")
                    ?: return@withContext ApiOutcome(
                        null,
                        Secrets.redact(raw),
                        graphQlError(root, "State response did not contain listEndpoints."),
                        response.status,
                    )

                val states = LinkedHashMap<String, CapabilitySnapshot>()
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    CapabilitySnapshot.fromJson(row)?.let { states[it.endpointId] = it }
                }

                ApiOutcome(
                    value = StateRead(states, root.optJSONArray("errors")?.toString()),
                    raw = Secrets.redact(raw),
                    httpStatus = response.status,
                )
            } catch (t: Throwable) {
                ApiOutcome(null, "", friendlyError(t), (t as? AlexaHttpException)?.status)
            }
        }

    suspend fun setFeatures(commands: List<FeatureCommand>): ApiOutcome<CommandAck> =
        withContext(Dispatchers.IO) {
            if (commands.isEmpty()) {
                return@withContext ApiOutcome(null, error = "No command requests.")
            }
            val initial = session ?: return@withContext ApiOutcome(null, error = "Not signed in.")
            try {
                val requests = JSONArray()
                commands.forEach { requests.put(it.toJson()) }
                val payload = JSONObject()
                    .put("operationName", "setEndpointFeatures")
                    .put("query", GraphQl.SET_ENDPOINT_FEATURES)
                    .put(
                        "variables",
                        JSONObject().put(
                            "setEndpointFeaturesInput",
                            JSONObject().put("featureControlRequests", requests),
                        ),
                    )

                val (response, _) = graphQl(initial, payload)
                val raw = response.body
                if (response.status !in 200..299) {
                    return@withContext ApiOutcome(
                        null,
                        Secrets.redact(raw),
                        httpError(response, raw, "Command failed."),
                        response.status,
                    )
                }
                val root = parseJson(raw)
                    ?: return@withContext ApiOutcome(
                        null,
                        Secrets.redact(raw),
                        "Command response was not JSON.",
                        response.status,
                    )
                val ack = GraphQl.evaluateCommandAck(root, commands)
                ApiOutcome(
                    value = CommandAck(
                        accepted = ack.accepted,
                        responses = ack.responses?.toString(),
                        errors = ack.errors,
                        reason = ack.reason,
                    ),
                    raw = Secrets.redact(raw),
                    httpStatus = response.status,
                )
            } catch (t: Throwable) {
                ApiOutcome(null, "", friendlyError(t), (t as? AlexaHttpException)?.status)
            }
        }

    /** Diagnostic only: the legacy Phoenix read path. */
    suspend fun readPhoenix(entityIds: List<String>): ApiOutcome<String> =
        withContext(Dispatchers.IO) {
            if (entityIds.isEmpty()) return@withContext ApiOutcome(null, error = "No entity IDs.")
            val initial = session ?: return@withContext ApiOutcome(null, error = "Not signed in.")
            try {
                val requests = JSONArray()
                entityIds.forEach {
                    requests.put(
                        JSONObject()
                            .put("entityId", it)
                            .put("entityType", "ENTITY"),
                    )
                }
                val payload = JSONObject().put("stateRequests", requests)
                val (response, _) = alexaRequest(
                    initial,
                    "POST",
                    "/api/phoenix/state",
                    payload.toString(),
                )
                val raw = response.body
                if (response.status !in 200..299) {
                    return@withContext ApiOutcome(
                        null,
                        Secrets.redact(raw),
                        httpError(response, raw, "Phoenix state read failed."),
                        response.status,
                    )
                }
                ApiOutcome(Secrets.redact(raw), Secrets.redact(raw), httpStatus = response.status)
            } catch (t: Throwable) {
                ApiOutcome(null, "", friendlyError(t), (t as? AlexaHttpException)?.status)
            }
        }

    /** Diagnostic only: the legacy Phoenix command path (reported 403 in late 2026). */
    suspend fun commandPhoenix(
        entityId: String,
        turnOn: Boolean,
        brightness: Int? = null,
    ): ApiOutcome<String> = withContext(Dispatchers.IO) {
        val initial = session ?: return@withContext ApiOutcome(null, error = "Not signed in.")
        try {
            val parameters = JSONObject()
            when {
                brightness != null -> parameters
                    .put("action", "setBrightness")
                    .put("brightness", brightness)

                turnOn -> parameters.put("action", "turnOn")
                else -> parameters.put("action", "turnOff")
            }
            val payload = JSONObject().put(
                "controlRequests",
                JSONArray().put(
                    JSONObject()
                        .put("entityId", entityId)
                        .put("entityType", "APPLIANCE")
                        .put("parameters", parameters),
                ),
            )
            val (response, _) = alexaRequest(
                initial,
                "PUT",
                "/api/phoenix/state",
                payload.toString(),
            )
            val raw = response.body
            if (response.status !in 200..299) {
                return@withContext ApiOutcome(
                    null,
                    Secrets.redact(raw),
                    httpError(response, raw, "Legacy Phoenix command failed."),
                    response.status,
                )
            }
            ApiOutcome(Secrets.redact(raw), Secrets.redact(raw), httpStatus = response.status)
        } catch (t: Throwable) {
            ApiOutcome(null, "", friendlyError(t), (t as? AlexaHttpException)?.status)
        }
    }

    private suspend fun graphQl(
        initial: AlexaSession,
        payload: JSONObject,
    ): Pair<HttpResult, AlexaSession> =
        alexaRequest(initial, "POST", "/nexus/v1/graphql", payload.toString())

    /**
     * Every Alexa website request passes through here: refresh the access token
     * when needed, ensure a CSRF token, and retry once after renewing cookies if
     * Amazon answers 401.
     */
    private suspend fun alexaRequest(
        initial: AlexaSession,
        method: String,
        path: String,
        body: String?,
    ): Pair<HttpResult, AlexaSession> {
        var active = ensureAccessToken(initial)
        active = ensureCsrf(active)
        val url = "https://${active.marketplace.alexaHost}$path"
        var response = send(active, method, url, body, includeCsrf = true)
        if (response.status == 401) {
            active = renewCookies(active)
            active = ensureCsrf(active, force = true)
            response = send(active, method, url, body, includeCsrf = true)
        }
        return response to active
    }

    private suspend fun ensureAccessToken(initial: AlexaSession): AlexaSession {
        val now = System.currentTimeMillis() / 1000L
        if (initial.accessExpiresAtEpochSeconds > now + 120) return initial
        return try {
            val tokens = authClient.refreshAccessToken(initial.marketplace, initial.refreshToken)
            val updated = initial.copy(
                accessToken = tokens.accessToken,
                accessExpiresAtEpochSeconds = now + tokens.expiresInSeconds,
            )
            persist(updated)
            updated
        } catch (_: Throwable) {
            // Let the request try with the current token; a 401 triggers the
            // cookie/refresh path and produces a clearer error.
            initial
        }
    }

    private suspend fun ensureCsrf(initial: AlexaSession, force: Boolean = false): AlexaSession {
        var active = initial
        val cookieCsrf = active.cookies["csrf"]
        if (!force && !active.csrf.isNullOrBlank() &&
            (cookieCsrf == null || cookieCsrf == active.csrf)
        ) {
            return active
        }

        for (path in CSRF_PATHS) {
            val url = "https://${active.marketplace.alexaHost}$path"
            var response = runCatching {
                send(active, "GET", url, null, includeCsrf = false)
            }.getOrNull() ?: continue

            if (response.status == 401) {
                active = renewCookies(active)
                response = runCatching {
                    send(active, "GET", url, null, includeCsrf = false)
                }.getOrNull() ?: continue
            }

            val token = extractCsrf(response.headers)
            if (!token.isNullOrBlank()) {
                active = active.copy(
                    csrf = token,
                    cookies = active.cookies + ("csrf" to token),
                )
                persist(active)
                return active
            }
        }

        if (!cookieCsrf.isNullOrBlank()) {
            active = active.copy(csrf = cookieCsrf)
            persist(active)
            return active
        }

        throw AlexaHttpException(
            0,
            "Could not obtain an Alexa CSRF token. The session may have expired; sign in again.",
        )
    }

    private suspend fun renewCookies(initial: AlexaSession): AlexaSession {
        val exchange = authClient.exchangeCookies(initial.marketplace, initial.refreshToken)
        if (exchange.cookies.isEmpty()) {
            throw AlexaHttpException(
                0,
                "Amazon returned no cookies while renewing the session. Sign in again.",
            )
        }
        val updated = initial.copy(
            cookies = initial.cookies.mergeCookies(exchange.cookies),
            csrf = null,
        )
        persist(updated)
        return updated
    }

    private fun send(
        active: AlexaSession,
        method: String,
        url: String,
        body: String?,
        includeCsrf: Boolean,
    ): HttpResult {
        val cookies = LinkedHashMap(active.cookies)
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Accept-Language", "en-US")
            .header("User-Agent", currentUserAgent())

        if (url.startsWith("https://${active.marketplace.alexaHost}")) {
            builder.header("Origin", "https://${active.marketplace.alexaHost}")
            builder.header("Referer", "https://${active.marketplace.alexaHost}/spa/index.html")
        }

        val csrf = active.csrf
        if (includeCsrf && !csrf.isNullOrBlank()) {
            builder.header("csrf", csrf)
            cookies["csrf"] = csrf
        }
        if (cookies.isNotEmpty()) {
            builder.header("Cookie", cookies.toCookieHeader())
        }

        val requestBody = body?.toRequestBody(JSON_MEDIA_TYPE)
        builder.method(method, requestBody)

        client.newCall(builder.build()).execute().use { response ->
            return HttpResult(
                status = response.code,
                body = response.body?.string().orEmpty(),
                headers = response.headers,
            )
        }
    }

    private suspend fun discoverApiBase(active: AlexaSession): String? {
        val response = send(
            active,
            "GET",
            "https://${active.marketplace.alexaHost}/api/endpoints",
            null,
            includeCsrf = true,
        )
        if (response.status !in 200..299) return null
        return parseJson(response.body)
            ?.optString("websiteApiUrl")
            ?.takeIf { it.startsWith("https://") }
    }

    private fun persist(updated: AlexaSession) {
        session = updated
        store.save(updated)
    }

    private fun extractCsrf(headers: Headers): String? {
        for (name in headers.names()) {
            if (!name.equals("Set-Cookie", ignoreCase = true)) continue
            for (value in headers.values(name)) {
                val first = value.substringBefore(';')
                val separator = first.indexOf('=')
                if (separator <= 0) continue
                if (first.substring(0, separator).trim() == "csrf") {
                    return first.substring(separator + 1).trim().removeSurrounding("\"")
                }
            }
        }
        return null
    }

    private fun parseJson(text: String): JSONObject? =
        runCatching { JSONObject(text) }.getOrNull()

    private fun graphQlError(root: JSONObject, fallback: String): String {
        val errors = root.optJSONArray("errors")
        return if (errors != null && errors.length() > 0) {
            "$fallback GraphQL errors: ${errors.toString()}"
        } else {
            fallback
        }
    }

    private fun httpError(response: HttpResult, raw: String, prefix: String): String {
        val hint = when (response.status) {
            401 -> "Amazon rejected the session (401). Sign in again."
            403 -> "Amazon refused the request (403). The user agent may be blocked, or this endpoint is deprecated."
            429 -> "Amazon is throttling requests (429). Wait and retry."
            in 500..599 -> "Amazon server error (${response.status})."
            else -> "HTTP ${response.status}."
        }
        val excerpt = Secrets.excerpt(raw)
        return "$prefix $hint" + if (excerpt.isNotBlank()) " Response: $excerpt" else ""
    }

    private fun friendlyError(t: Throwable): String = when (t) {
        is AlexaHttpException -> {
            val body = if (t.bodyExcerpt.isBlank()) "" else " ${t.bodyExcerpt}"
            if (t.status == 0) "${t.message}$body" else "HTTP ${t.status}: ${t.message}$body"
        }

        else -> t.message ?: t.javaClass.simpleName
    }

    private companion object {
        const val SETTINGS = "alexa_home_poc_settings"
        const val KEY_USER_AGENT = "api_user_agent"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val CSRF_PATHS = listOf(
            "/api/language",
            "/spa/index.html",
            "/api/devices-v2/device?cached=false",
            "/templates/oobe/d-device-pick.handlebars",
            "/api/strings",
        )
    }
}
