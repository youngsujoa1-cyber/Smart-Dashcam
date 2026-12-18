package com.pickle.blackbox.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipRulesTest {

    private data class FakeClip(
        val name: String,
        val sizeBytes: Long,
        val dateAddedSeconds: Long,
        val locked: Boolean
    )

    private fun plan(clips: List<FakeClip>, limitBytes: Long): List<String> =
        ClipRules.planLoopCleanup(
            clips,
            limitBytes,
            name = { it.name },
            size = { it.sizeBytes },
            dateAdded = { it.dateAddedSeconds },
            locked = { it.locked }
        ).map { it.name }

    private fun unlockedTotal(clips: List<FakeClip>): Long =
        ClipRules.unlockedTotalBytes(
            clips,
            name = { it.name },
            size = { it.sizeBytes },
            locked = { it.locked }
        )

    @Test
    fun appClipNames_includeNormalAndLockedOnly() {
        assertTrue(ClipRules.isAppClipName("BB_20261124_051500.mp4"))
        assertTrue(ClipRules.isAppClipName("LOCKED_BB_20261124_051500.mp4"))
        assertTrue(ClipRules.isAppClipName("BB_clip.mp4"))

        // Files the user or another app put into Movies/PickleBlackbox are not ours.
        assertFalse(ClipRules.isAppClipName("VID_20261124.mp4"))
        assertFalse(ClipRules.isAppClipName("holiday.mp4"))
        assertFalse(ClipRules.isAppClipName("LOCKED_VID_1.mp4"))
        assertFalse(ClipRules.isAppClipName("BB_notes.txt"))
        assertFalse(ClipRules.isAppClipName("my_BB_clip.mp4"))
        assertFalse(ClipRules.isAppClipName(""))
    }

    @Test
    fun lockedPrefix_isDetected() {
        assertTrue(ClipRules.isLockedName("LOCKED_BB_1.mp4"))
        assertFalse(ClipRules.isLockedName("BB_1.mp4"))
    }

    @Test
    fun lockedClips_doNotCountTowardsTheLoopBudget() {
        // A library full of locked clips well above the budget: nothing is deleted and the
        // next normal segment is not immediately thrown away.
        val clips = listOf(
            FakeClip("LOCKED_BB_1.mp4", 900, 1, true),
            FakeClip("LOCKED_BB_2.mp4", 900, 2, true),
            FakeClip("BB_3.mp4", 50, 3, false)
        )
        assertEquals(50L, unlockedTotal(clips))
        assertTrue(plan(clips, 100).isEmpty())
    }

    @Test
    fun cleanup_deletesOldestUnlockedFirst_untilBudgetFits() {
        val clips = listOf(
            FakeClip("BB_old.mp4", 60, 1, false),
            FakeClip("BB_mid.mp4", 60, 2, false),
            FakeClip("BB_new.mp4", 60, 3, false),
            FakeClip("LOCKED_BB_keep.mp4", 1000, 0, true)
        )
        // Unlocked total = 180 > 100: dropping the oldest leaves 120 > 100 → drop the next too.
        assertEquals(listOf("BB_old.mp4", "BB_mid.mp4"), plan(clips, 100))
        // Room for two clips: drop just the oldest.
        assertEquals(listOf("BB_old.mp4"), plan(clips, 120))
        assertTrue(plan(clips, 180).isEmpty())
    }

    @Test
    fun cleanup_neverSelectsLockedOrForeignFiles() {
        val clips = listOf(
            FakeClip("VID_foreign.mp4", 5000, 0, false),
            FakeClip("BB_small.mp4", 30, 5, false),
            FakeClip("LOCKED_BB_big.mp4", 5000, 1, true)
        )
        // Only the 30-byte unlocked app clip counts in the budget.
        assertEquals(30L, unlockedTotal(clips))
        assertTrue(plan(clips, 20).containsAll(listOf("BB_small.mp4")))
        assertEquals(listOf("BB_small.mp4"), plan(clips, 20))
        assertTrue(plan(clips, 30).isEmpty())
    }

    @Test
    fun cleanup_deletesTheOnlyUnlockedClipWhenAloneAboveBudget() {
        val clips = listOf(FakeClip("BB_newest.mp4", 500, 10, false))
        assertEquals(listOf("BB_newest.mp4"), plan(clips, 100))
    }

    @Test
    fun nonPositiveBudgetNeverDeletes() {
        val clips = listOf(FakeClip("BB_1.mp4", 500, 1, false))
        assertTrue(plan(clips, 0).isEmpty())
    }
}
