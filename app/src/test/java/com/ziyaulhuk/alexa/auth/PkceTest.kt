package com.ziyaulhuk.alexa.auth

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM checks for the identifier formats Amazon expects. These are the
 * parts of the flow that fail silently (a malformed deviceId makes /auth/register
 * return an unhelpful error), so they are pinned by tests.
 */
class PkceTest {

    @Test
    fun deviceIdentityMatchesAmazonShape() {
        val identity = Pkce.makeIdentity()

        assertEquals(32, identity.deviceSerial.length)
        assertTrue(identity.deviceSerial.all { it in '0'..'9' || it in 'A'..'F' })

        // 64 chars = hex of the 32-char serial; 28 chars = the literal suffix,
        // which itself decodes to "#A2IVLV5VM2W81" (total 92, per alexapy).
        assertEquals(92, identity.deviceId.length)
        assertTrue(identity.deviceId.endsWith("23413249564c5635564d32573831"))

        val serialAsciiHex = identity.deviceSerial
            .toByteArray(Charsets.US_ASCII)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertTrue(identity.deviceId.startsWith(serialAsciiHex))

        assertTrue(identity.frc.isNotBlank())
        assertTrue(Base64.getDecoder().decode(identity.frc).isNotEmpty())

        val mapMdJson = JSONObject(String(Base64.getDecoder().decode(identity.mapMd)))
        assertEquals(
            "com.amazon.echo",
            mapMdJson.getJSONObject("app_identifier").getString("bundle_id"),
        )
    }

    @Test
    fun pkceChallengeIsS256OfVerifier() {
        val identity = Pkce.makeIdentity()
        assertTrue(identity.codeVerifier.length in 43..128)
        assertTrue(identity.codeChallenge.isNotBlank())
        assertTrue(!identity.codeVerifier.contains('='))
        assertTrue(!identity.codeChallenge.contains('='))

        val expected = Pkce.base64UrlNoPad(
            Pkce.sha256(identity.codeVerifier.toByteArray(Charsets.US_ASCII)),
        )
        assertEquals(expected, identity.codeChallenge)
    }

    @Test
    fun identitiesAreRandomPerLogin() {
        val first = Pkce.makeIdentity()
        val second = Pkce.makeIdentity()
        assertTrue(first.deviceId != second.deviceId)
        assertTrue(first.codeVerifier != second.codeVerifier)
    }
}
