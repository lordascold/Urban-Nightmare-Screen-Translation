package com.kimght.limbusscreentranslator.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun comparesVersions() {
        assertTrue(AppUpdater.isNewer("2.15.0", "2.14.0"))
        assertTrue(AppUpdater.isNewer("2.14.1", "2.14"))
        assertTrue(AppUpdater.isNewer("3.0.0", "2.99.9"))
        assertFalse(AppUpdater.isNewer("2.14.0", "2.14.0"))
        assertFalse(AppUpdater.isNewer("2.13.1", "2.14.0"))
        assertTrue(AppUpdater.isNewer("3.0.0", "3.0.0-test1"))
        assertTrue(AppUpdater.isNewer("3.0.0-test2", "3.0.0-test1"))
        assertFalse(AppUpdater.isNewer("3.0.0-test1", "3.0.0"))
        assertFalse(AppUpdater.isNewer("2.19.0", "3.0.0-test1"))
        assertTrue(AppUpdater.isNewer("3.0.0-test1", "2.19.0"))
    }
}
