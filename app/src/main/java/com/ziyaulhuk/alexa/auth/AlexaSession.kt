package com.ziyaulhuk.alexa.auth

import com.ziyaulhuk.alexa.AlexaMarketplace
import org.json.JSONObject

data class AlexaSession(
    val marketplace: AlexaMarketplace,
    val accessToken: String,
    val refreshToken: String,
    val accessExpiresAtEpochSeconds: Long,
    val deviceId: String,
    val deviceSerial: String,
    val frc: String,
    val mapMd: String,
    val cookies: Map<String, String>,
    val csrf: String?,
    val apiBase: String?,
    val userAgent: String,
    val savedAtEpochSeconds: Long = System.currentTimeMillis() / 1000L,
) {
    fun toJson(): String {
        val cookieJson = JSONObject()
        cookies.forEach { (name, value) -> cookieJson.put(name, value) }
        return JSONObject()
            .put("marketplace", marketplace.name)
            .put("accessToken", accessToken)
            .put("refreshToken", refreshToken)
            .put("accessExpiresAtEpochSeconds", accessExpiresAtEpochSeconds)
            .put("deviceId", deviceId)
            .put("deviceSerial", deviceSerial)
            .put("frc", frc)
            .put("mapMd", mapMd)
            .put("cookies", cookieJson)
            .put("csrf", csrf ?: JSONObject.NULL)
            .put("apiBase", apiBase ?: JSONObject.NULL)
            .put("userAgent", userAgent)
            .put("savedAtEpochSeconds", savedAtEpochSeconds)
            .toString()
    }

    companion object {
        fun fromJson(text: String): AlexaSession {
            val json = JSONObject(text)
            val cookiesJson = json.optJSONObject("cookies") ?: JSONObject()
            val cookies = LinkedHashMap<String, String>()
            cookiesJson.keys().forEach { key -> cookies[key] = cookiesJson.optString(key) }
            return AlexaSession(
                marketplace = AlexaMarketplace.fromName(json.optString("marketplace")),
                accessToken = json.getString("accessToken"),
                refreshToken = json.getString("refreshToken"),
                accessExpiresAtEpochSeconds = json.optLong("accessExpiresAtEpochSeconds", 0L),
                deviceId = json.optString("deviceId"),
                deviceSerial = json.optString("deviceSerial"),
                frc = json.optString("frc"),
                mapMd = json.optString("mapMd"),
                cookies = cookies,
                csrf = json.optString("csrf").takeIf { it.isNotBlank() && it != "null" },
                apiBase = json.optString("apiBase").takeIf { it.isNotBlank() && it != "null" },
                userAgent = json.optString("userAgent"),
                savedAtEpochSeconds = json.optLong("savedAtEpochSeconds"),
            )
        }
    }
}
