package com.ziyaulhuk.alexa.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun `newer version compares greater`() {
        assertTrue(UpdateChecker.compareVersions("1.1.0", "1.0.0") > 0)
        assertTrue(UpdateChecker.compareVersions("2.0.0", "1.9.9") > 0)
        assertTrue(UpdateChecker.compareVersions("1.0.1", "1.0.0") > 0)
    }

    @Test
    fun `same version compares equal`() {
        assertEquals(0, UpdateChecker.compareVersions("1.0.0", "1.0.0"))
        assertEquals(0, UpdateChecker.compareVersions("1.0", "1.0.0"))
    }

    @Test
    fun `older version compares less`() {
        assertTrue(UpdateChecker.compareVersions("1.0.0", "1.1.0") < 0)
        assertTrue(UpdateChecker.compareVersions("0.9.9", "1.0.0") < 0)
    }

    @Test
    fun `comparison is numeric not lexicographic`() {
        // "1.10.0" sorts BEFORE "1.9.9" as text, but is a newer version.
        assertTrue(UpdateChecker.compareVersions("1.10.0", "1.9.9") > 0)
        assertTrue(UpdateChecker.compareVersions("1.9.9", "1.10.0") < 0)
    }
}
