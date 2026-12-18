package com.topster.roadeyecam.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptTest {

    private val day = 24L * 60L * 60L * 1000L
    private val now = 1_800_000_000_000L

    @Test
    fun doesNotAskBeforeFirstRunLanguageChoice() {
        assertFalse(ReviewPrompt.shouldAsk(launches = 10, asks = 0, lastAskedAt = 0L, now = now, onboarded = false))
    }

    @Test
    fun doesNotAskOnFirstLaunches() {
        assertFalse(ReviewPrompt.shouldAsk(launches = 0, asks = 0, lastAskedAt = 0L, now = now, onboarded = true))
        assertFalse(ReviewPrompt.shouldAsk(launches = 2, asks = 0, lastAskedAt = 0L, now = now, onboarded = true))
        assertTrue(ReviewPrompt.shouldAsk(launches = 3, asks = 0, lastAskedAt = 0L, now = now, onboarded = true))
    }

    @Test
    fun respectsCooldown() {
        assertFalse(ReviewPrompt.shouldAsk(launches = 5, asks = 1, lastAskedAt = now - 29 * day, now = now, onboarded = true))
        assertTrue(ReviewPrompt.shouldAsk(launches = 5, asks = 1, lastAskedAt = now - 30 * day, now = now, onboarded = true))
    }

    @Test
    fun stopsAfterMaxAsks() {
        assertFalse(ReviewPrompt.shouldAsk(launches = 50, asks = 3, lastAskedAt = now - 60 * day, now = now, onboarded = true))
        assertTrue(ReviewPrompt.shouldAsk(launches = 50, asks = 2, lastAskedAt = now - 60 * day, now = now, onboarded = true))
    }
}
