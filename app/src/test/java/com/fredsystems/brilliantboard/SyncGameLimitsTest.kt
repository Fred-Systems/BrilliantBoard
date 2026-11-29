package com.fredsystems.brilliantboard

import com.fredsystems.brilliantboard.data.repository.SyncGameLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncGameLimitsTest {
    @Test
    fun defaultIsFiveHundred() {
        assertEquals(500, com.fredsystems.brilliantboard.data.repository.AppSettings().syncGameLimit)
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
