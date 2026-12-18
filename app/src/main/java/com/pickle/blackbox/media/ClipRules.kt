package com.pickle.blackbox.media

/**
 * Pure rules for the files RoadEyeCam owns inside `Movies/PickleBlackbox` and for the loop
 * recording budget. Kept free of Android types so they can be unit tested on the JVM.
 *
 * The folder is shared with whatever the user (or another app) puts there, so every query and
 * delete is limited to the names this app creates: `BB_<timestamp>.mp4` and its locked variant
 * `LOCKED_BB_<timestamp>.mp4`. Locked clips are never deleted by the loop and do not count
 * towards its budget — only the unlocked clips have to fit in it.
 */
object ClipRules {

    const val APP_PREFIX: String = "BB_"
    const val LOCKED_PREFIX: String = "LOCKED_"
    const val EXTENSION: String = ".mp4"

    /** True for file names this app created: `BB_*.mp4` or `LOCKED_BB_*.mp4`. */
    fun isAppClipName(name: String): Boolean {
        if (!name.endsWith(EXTENSION)) return false
        return name.startsWith(APP_PREFIX) || name.startsWith(LOCKED_PREFIX + APP_PREFIX)
    }

    fun isLockedName(name: String): Boolean = name.startsWith(LOCKED_PREFIX)

    /** Total size of the unlocked clips this app owns (the loop budget is measured on this). */
    fun <T> unlockedTotalBytes(
        clips: List<T>,
        name: (T) -> String,
        size: (T) -> Long,
        locked: (T) -> Boolean
    ): Long = clips
        .filter { isAppClipName(name(it)) && !locked(it) }
        .sumOf { size(it) }

    /**
     * The clips loop cleanup should delete, oldest first, so that the total of the unlocked
     * clips this app owns fits [limitBytes]. Locked clips and files this app did not create are
     * never returned and never counted in the budget.
     */
    fun <T> planLoopCleanup(
        clips: List<T>,
        limitBytes: Long,
        name: (T) -> String,
        size: (T) -> Long,
        dateAdded: (T) -> Long,
        locked: (T) -> Boolean
    ): List<T> {
        if (limitBytes <= 0L) return emptyList()
        val unlocked = clips.filter { isAppClipName(name(it)) && !locked(it) }
        var total = unlocked.sumOf { size(it) }
        if (total <= limitBytes) return emptyList()
        val oldestFirst = unlocked.sortedWith(
            compareBy<T> { dateAdded(it) }.thenBy { name(it) }
        )
        val plan = ArrayList<T>()
        for (clip in oldestFirst) {
            if (total <= limitBytes) break
            plan.add(clip)
            total -= size(clip)
        }
        return plan
    }
}
