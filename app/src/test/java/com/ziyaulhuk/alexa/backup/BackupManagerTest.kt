package com.ziyaulhuk.alexa.backup

import com.ziyaulhuk.alexa.AlexaMarketplace
import com.ziyaulhuk.alexa.auth.AlexaSession
import com.ziyaulhuk.alexa.widget.WidgetData
import com.ziyaulhuk.alexa.widget.WidgetDevice
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManagerTest {

    private fun session(account: String = "amzn1.account.abc123") = AlexaSession(
        marketplace = AlexaMarketplace.US,
        accessToken = "access-token-secret",
        refreshToken = "refresh-token-$account",
        accessExpiresAtEpochSeconds = 9_999_999_999L,
        deviceId = "device-1",
        deviceSerial = "serial-1",
        frc = "frc-value",
        mapMd = "mapmd-value",
        cookies = mapOf("lc-main" to account, "session-id" to "C123@device-1"),
        csrf = "csrf-token",
        apiBase = "https://api.example.com",
        userAgent = "test-agent",
    )

    private val widgetData = WidgetData(
        devices = listOf(
            WidgetDevice(
                endpointId = "ep-1",
                name = "Patio Light",
                power = "ON",
                brightness = 80,
                supportsBrightness = true,
            ),
            WidgetDevice(endpointId = "ep-2", name = "Garage Plug"),
        ),
        updatedAtEpochMs = 123L,
    )

    @Test
    fun `round trip with correct password restores session favorites and user agent`() {
        val file = BackupManager.export(session(), widgetData, "custom-agent", "hunter22")
        val result = BackupManager.restore(file, "hunter22", session())
        assertTrue("expected Ok, got $result", result is BackupManager.RestoreResult.Ok)
        val ok = result as BackupManager.RestoreResult.Ok
        assertEquals("access-token-secret", ok.session.accessToken)
        assertEquals("refresh-token-amzn1.account.abc123", ok.session.refreshToken)
        assertEquals("csrf-token", ok.session.csrf)
        assertEquals("custom-agent", ok.userAgentOverride)
        assertEquals(listOf("ep-1", "ep-2"), ok.widgetData.favoriteIdList)
        assertEquals("Patio Light", ok.widgetData.devices[0].name)
        assertEquals("ON", ok.widgetData.devices[0].power)
        assertEquals(80, ok.widgetData.devices[0].brightness)
    }

    @Test
    fun `null user agent override round trips as null`() {
        val file = BackupManager.export(session(), widgetData, null, "hunter22")
        val result = BackupManager.restore(file, "hunter22", session())
        val ok = result as BackupManager.RestoreResult.Ok
        assertEquals(null, ok.userAgentOverride)
    }

    @Test
    fun `wrong password fails without throwing`() {
        val file = BackupManager.export(session(), widgetData, null, "hunter22")
        val result = BackupManager.restore(file, "wrong-password", session())
        assertTrue("expected Failed, got $result", result is BackupManager.RestoreResult.Failed)
    }

    @Test
    fun `backup from a different account is rejected`() {
        val file = BackupManager.export(session("amzn1.account.OTHER"), widgetData, null, "hunter22")
        val result = BackupManager.restore(file, "hunter22", session("amzn1.account.abc123"))
        assertTrue("expected AccountMismatch, got $result",
            result is BackupManager.RestoreResult.AccountMismatch)
    }

    @Test
    fun `account mismatch reports both account ids`() {
        val file = BackupManager.export(session("amzn1.account.OTHER"), widgetData, null, "hunter22")
        val result = BackupManager.restore(file, "hunter22", session("amzn1.account.abc123"))
        val mismatch = result as BackupManager.RestoreResult.AccountMismatch
        assertEquals("amzn1.account.OTHER", mismatch.backupAccount)
        assertEquals("amzn1.account.abc123", mismatch.currentAccount)
    }

    @Test
    fun `account binding falls back to refresh token when lc-main cookie is absent`() {
        val noCookie = { account: String ->
            session(account).copy(cookies = emptyMap())
        }
        val file = BackupManager.export(noCookie("amzn1.account.OTHER"), widgetData, null, "pw123")
        val result = BackupManager.restore(file, "pw123", noCookie("amzn1.account.abc123"))
        assertTrue("expected AccountMismatch, got $result",
            result is BackupManager.RestoreResult.AccountMismatch)
    }

    @Test
    fun `non backup file is rejected`() {
        val result = BackupManager.restore("{\"hello\":\"world\"}", "pw", session())
        assertTrue("expected Failed, got $result", result is BackupManager.RestoreResult.Failed)
    }

    @Test
    fun `unparseable file is rejected`() {
        val result = BackupManager.restore("not json at all", "pw", session())
        assertTrue("expected Failed, got $result", result is BackupManager.RestoreResult.Failed)
    }

    @Test
    fun `tampered ciphertext is rejected`() {
        val file = BackupManager.export(session(), widgetData, null, "hunter22")
        val root = JSONObject(file)
        val encrypted = root.getJSONObject("encrypted")
        val ct = encrypted.getString("ciphertext")
        val flipped = if (ct[0] == 'A') 'B' else 'A'
        encrypted.put("ciphertext", flipped + ct.substring(1))
        val result = BackupManager.restore(root.toString(), "hunter22", session())
        assertTrue("expected Failed, got $result", result is BackupManager.RestoreResult.Failed)
    }

    @Test
    fun `blank password is rejected on export`() {
        try {
            BackupManager.export(session(), widgetData, null, "   ")
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `blank password is rejected on restore`() {
        val file = BackupManager.export(session(), widgetData, null, "hunter22")
        val result = BackupManager.restore(file, "  ", session())
        assertTrue("expected Failed, got $result", result is BackupManager.RestoreResult.Failed)
    }

    @Test
    fun `backup file contains no plaintext secrets`() {
        val file = BackupManager.export(session(), widgetData, null, "hunter22")
        assertTrue(!file.contains("access-token-secret"))
        assertTrue(!file.contains("refresh-token-"))
        assertTrue(!file.contains("csrf-token"))
        assertTrue(!file.contains("Patio Light"))
        assertTrue(!file.contains("hunter22"))
    }

    @Test
    fun `backup file records the exporting account`() {
        val file = BackupManager.export(session("amzn1.account.abc123"), widgetData, null, "pw")
        val root = JSONObject(file)
        assertEquals("US", root.getJSONObject("account").getString("marketplace"))
        assertEquals("amzn1.account.abc123", root.getJSONObject("account").getString("accountId"))
    }
}
