package com.ziyaulhuk.alexa.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import org.json.JSONObject

/**
 * Values that identify this installation to Amazon. They are generated once at
 * login time and are persisted with the encrypted session because the refresh
 * token is tied to this pseudo-device registration.
 */
data class DeviceIdentity(
    val deviceId: String,
    val deviceSerial: String,
    val frc: String,
    val mapMd: String,
    val codeVerifier: String,
    val codeChallenge: String,
)

object Pkce {

    const val APP_VERSION = "2.2.556530.0"
    private const val DEVICE_ID_SUFFIX = "23413249564c5635564d32573831"
    private val random = SecureRandom()

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }

    fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun base64UrlNoPad(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun base64NoPad(bytes: ByteArray): String =
        Base64.getEncoder().withoutPadding().encodeToString(bytes)

    /**
     * Amazon expects a 94-character device id:
     * hex(ASCII(uppercaseHex(16 random bytes))) + fixed 30-char suffix.
     */
    fun makeIdentity(): DeviceIdentity {
        val deviceSerial = hex(randomBytes(16)).uppercase(Locale.US)
        val deviceId = hex(deviceSerial.toByteArray(Charsets.US_ASCII)) + DEVICE_ID_SUFFIX

        val frc = base64NoPad(randomBytes(313))
        val mapMdJson = JSONObject()
            .put("device_user_dictionary", org.json.JSONArray())
            .put(
                "device_registration_data",
                JSONObject().put("software_version", "1"),
            )
            .put(
                "app_identifier",
                JSONObject()
                    .put("app_version", APP_VERSION)
                    .put("bundle_id", "com.amazon.echo"),
            )
        val mapMd = base64NoPad(mapMdJson.toString().toByteArray(Charsets.UTF_8))

        val codeVerifier = base64UrlNoPad(randomBytes(32))
        val codeChallenge = base64UrlNoPad(sha256(codeVerifier.toByteArray(Charsets.US_ASCII)))

        return DeviceIdentity(
            deviceId = deviceId,
            deviceSerial = deviceSerial,
            frc = frc,
            mapMd = mapMd,
            codeVerifier = codeVerifier,
            codeChallenge = codeChallenge,
        )
    }
}
