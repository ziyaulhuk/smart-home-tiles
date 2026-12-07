package com.ziyaulhuk.alexa.widget

import com.ziyaulhuk.alexa.api.Endpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetDataTest {

    @Test
    fun roundTripKeepsConfirmedStateAndNulls() {
        val original = WidgetData(
            devices = listOf(
                WidgetDevice(
                    endpointId = "amzn1.alexa.endpoint.one",
                    name = "Hallway",
                    kind = "fan",
                    power = "ON",
                    brightness = 42,
                    supportsBrightness = true,
                    timeOfSample = "2026-12-05T21:00:00Z",
                ),
                WidgetDevice(
                    endpointId = "amzn1.alexa.endpoint.two",
                    name = "Never read",
                ),
            ),
            updatedAtEpochMs = 1_796_525_000_000L,
        )

        val restored = WidgetData.fromJson(original.toJson().toString())

        assertEquals(1_796_525_000_000L, restored.updatedAtEpochMs)
        assertEquals(2, restored.devices.size)
        assertEquals("ON", restored.devices[0].power)
        assertEquals("fan", restored.devices[0].kind)
        assertEquals("light", restored.devices[1].kind)
        assertEquals(42, restored.devices[0].brightness)
        assertTrue(restored.devices[0].supportsBrightness)
        assertEquals("2026-12-05T21:00:00Z", restored.devices[0].timeOfSample)
        assertNull(restored.devices[1].power)
        assertNull(restored.devices[1].brightness)
        assertFalse(restored.devices[1].supportsBrightness)
    }

    @Test
    fun malformedJsonBecomesEmptyInsteadOfCrashingWidget() {
        val restored = WidgetData.fromJson("{not json")
        assertTrue(restored.devices.isEmpty())
        assertEquals(0L, restored.updatedAtEpochMs)
    }

    @Test
    fun widgetToggleRefusesCamerasDoorbellsAndLocks() {
        assertFalse(endpoint("CAMERA").supportsWidgetToggle)
        assertFalse(endpoint("DOORBELL").supportsWidgetToggle)
        assertFalse(endpoint("SMARTLOCK").supportsWidgetToggle)
        assertTrue(endpoint("SWITCH").supportsWidgetToggle)
        assertTrue(endpoint("LIGHT").supportsWidgetToggle)
        assertTrue(endpoint("PLUG").supportsWidgetToggle)
    }

    private fun endpoint(type: String): Endpoint = Endpoint(
        id = "amzn1.alexa.endpoint.test",
        friendlyName = "Test",
        entityId = null,
        applianceId = null,
        applianceTypes = listOf(type),
        capabilities = emptyList(),
        manufacturerName = null,
        modelName = null,
        deviceType = null,
        dsn = null,
        raw = "{}",
    )
}
