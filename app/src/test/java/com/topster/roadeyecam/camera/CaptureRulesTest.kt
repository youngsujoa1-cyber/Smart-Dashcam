package com.topster.roadeyecam.camera

import com.topster.roadeyecam.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureRulesTest {

    @Test
    fun previewModeChanged_whenScreenGoesAwayOrComesBack() {
        // Bound while the screen was on (full resolution preview) and the screen just went away:
        // the session has to be rebuilt with the low resolution offscreen preview.
        assertTrue(CaptureRules.previewModeChanged(boundForBackground = false, wantsBackground = true))
        // Bound in background (low resolution) and the screen came back.
        assertTrue(CaptureRules.previewModeChanged(boundForBackground = true, wantsBackground = false))
    }

    @Test
    fun previewModeChanged_falseWhenOnlyTheSurfaceIsReplaced() {
        // Same mode: attaching the UI surface to a preview already built for the screen (or the
        // offscreen surface to a background preview) needs no rebuild.
        assertFalse(CaptureRules.previewModeChanged(boundForBackground = false, wantsBackground = false))
        assertFalse(CaptureRules.previewModeChanged(boundForBackground = true, wantsBackground = true))
    }

    @Test
    fun normalizeQuality_defaultsToFhdAndAcceptsHd() {
        assertEquals(AppSettings.QUALITY_HD, AppSettings.normalizeQuality("HD"))
        assertEquals(AppSettings.QUALITY_FHD, AppSettings.normalizeQuality("FHD"))
        assertEquals(AppSettings.QUALITY_FHD, AppSettings.normalizeQuality(null))
        assertEquals(AppSettings.QUALITY_FHD, AppSettings.normalizeQuality("720p"))
        assertEquals(AppSettings.QUALITY_FHD, AppSettings.normalizeQuality(""))
    }
}
