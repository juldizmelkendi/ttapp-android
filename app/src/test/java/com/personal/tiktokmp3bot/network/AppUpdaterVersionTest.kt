package com.personal.tiktokmp3bot.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterVersionTest {

    @Test
    fun detectsNewerVersionsAcrossPrefixesAndLengths() {
        assertTrue(AppUpdater.isNewerVersion("v1.9.2", "1.9.1"))
        assertTrue(AppUpdater.isNewerVersion("V2.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("1.10.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("1.9.1.1", "1.9.1"))

        assertFalse(AppUpdater.isNewerVersion("1.9.2", "v1.9.2"))
        assertFalse(AppUpdater.isNewerVersion("1.9.1", "1.9.2"))
        assertFalse(AppUpdater.isNewerVersion("1.9", "1.9.0"))
    }
}
