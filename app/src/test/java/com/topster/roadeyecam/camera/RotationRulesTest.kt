package com.topster.roadeyecam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RotationRulesTest {

    @Test
    fun segmentRotation_isTheBoundRotation_notTheRequestedOne() {
        // Portrait session (ROTATION_0) while the phone is now sideways (ROTATION_90):
        // the segment timer expired before the rotation debounce, so any segment started on
        // this capture still records portrait.
        assertEquals(0, RotationRules.captureRotation(boundRotation = 0, wantedRotation = 90))
        assertTrue(RotationRules.needsRebind(boundRotation = 0, wantedRotation = 90))
    }

    @Test
    fun matchingBoundRotation_needsNoRebind() {
        assertEquals(90, RotationRules.captureRotation(90, 90))
        assertFalse(RotationRules.needsRebind(90, 90))
    }

    @Test
    fun unknownBoundRotation_fallsBackToWanted() {
        assertEquals(270, RotationRules.captureRotation(RotationRules.UNKNOWN, 270))
        assertFalse(RotationRules.needsRebind(RotationRules.UNKNOWN, 270))
    }

    @Test
    fun staleCheck_detectsThePortraitAfterLandscapeBug() {
        // The old bug: the segment recorded portrait (bound 0) but its stored rotation was
        // overwritten with the requested 90, so the debounced restart saw 90 == 90 and skipped
        // the rebind. With the bound rotation stored (0), the restart must split and rebind.
        assertTrue(RotationRules.isStale(segmentRotation = 0, boundRotation = 0, wantedRotation = 90))
        // Once the session was rebuilt the rotation is applied: nothing left to do.
        assertFalse(RotationRules.isStale(segmentRotation = 90, boundRotation = 90, wantedRotation = 90))
        // No running segment → nothing to split.
        assertFalse(RotationRules.isStale(segmentRotation = null, boundRotation = 0, wantedRotation = 90))
    }

    @Test
    fun staleCheck_alsoUsesTheBoundRotationWhenTheStoredOneLooksEqual() {
        assertTrue(RotationRules.isStale(segmentRotation = 90, boundRotation = 0, wantedRotation = 90))
    }
}
