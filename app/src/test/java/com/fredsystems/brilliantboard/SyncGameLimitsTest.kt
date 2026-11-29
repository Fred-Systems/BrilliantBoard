package com.fredsystems.brilliantboard

import com.fredsystems.brilliantboard.data.repository.SyncGameLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncGameLimitsTest {
    @Test
    fun defaultIsFiveHundred() {
        val settings = com.fredsystems.brilliantboard.data.repository.AppSettings()
        assertEquals(500, settings.syncGameLimit)
        assertEquals(50, settings.syncAllLimit)
        assertTrue(settings.engineEnabled)
        assertEquals(1f, settings.uiDensity, 0.001f)
    }

    @Test
    fun parsesPresetsAndCustomValues() {
        assertEquals(SyncGameLimits.ALL, SyncGameLimits.parse("all"))
        assertEquals(1000, SyncGameLimits.parse("1000"))
        assertEquals(12, SyncGameLimits.parse("12")?.let { SyncGameLimits.effective(it) })
        assertNull(SyncGameLimits.parse("abc"))
    }

    @Test
    fun allMeansUnbounded() {
        assertEquals(Int.MAX_VALUE, SyncGameLimits.effective(SyncGameLimits.ALL))
        assertEquals(300, SyncGameLimits.effective(300))
    }
}
