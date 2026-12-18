package com.topster.roadeyecam.review

import android.app.Activity
import android.util.Log
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Google Play in-app review (star rating dialog).
 *
 * Uses [ReviewManagerFactory] from `com.google.android.play:review-ktx`. The flow only shows
 * a real dialog when the Play Store app is present and the user has not reviewed yet (Google
 * decides), and otherwise does nothing — so it never blocks recording or the HUD.
 *
 * Everything is wrapped in try/catch so devices without PlayCore (emulator, sideloaded APK)
 * never crash.
 */
object InAppReview {

    private const val TAG = "RoadEyeCamReview"

    /** Test seam: lets unit tests replace the real Play flow. */
    var launcher: ((Activity) -> Unit)? = null

    /** Asks for the rating dialog — silently ignored on failure. */
    fun request(activity: Activity) {
        val custom = launcher
        if (custom != null) {
            runCatching { custom(activity) }
            return
        }
        runCatching {
            val manager = ReviewManagerFactory.create(activity)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    runCatching {
                        manager.launchReviewFlow(activity, task.result)
                            .addOnFailureListener { e -> Log.w(TAG, "Could not show review dialog", e) }
                    }.onFailure { e -> Log.w(TAG, "Review dialog error", e) }
                } else {
                    Log.w(TAG, "In-app review unavailable", task.exception)
                }
            }
        }.onFailure { e ->
            // No Play Store / emulator — the app keeps working normally
            Log.w(TAG, "In-app review request failed", e)
        }
    }
}

/**
 * Pure rule for deciding when the rating prompt may be requested (unit-tested without a device).
 *
 * Ask only after the user has really used the app, and never often:
 *  · first-run language choice has been completed (not right after the first launch or permissions)
 *  · the app has been opened at least [MIN_LAUNCHES] times
 *  · not again within [COOLDOWN_DAYS] days of the last request
 *  · at most [MAX_ASKS] times in total
 */
object ReviewPrompt {

    /** How many times the app must have been opened before asking. */
    const val MIN_LAUNCHES = 3

    /** Maximum number of requests for one user. */
    const val MAX_ASKS = 3

    /** Days to wait after one request before asking again. */
    const val COOLDOWN_DAYS = 30

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** True when the rating prompt should be requested now. */
    fun shouldAsk(
        launches: Int,
        asks: Int,
        lastAskedAt: Long,
        now: Long,
        onboarded: Boolean
    ): Boolean {
        if (!onboarded) return false
        if (launches < MIN_LAUNCHES) return false
        if (asks >= MAX_ASKS) return false
        if (lastAskedAt > 0L && now - lastAskedAt < COOLDOWN_DAYS * DAY_MS) return false
        return true
    }
}
