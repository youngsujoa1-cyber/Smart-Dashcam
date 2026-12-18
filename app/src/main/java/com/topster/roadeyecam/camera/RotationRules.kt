package com.topster.roadeyecam.camera

/**
 * Pure rotation decisions for the segment loop. Kept free of Android types so the rules can be
 * unit tested on the JVM.
 *
 * A CameraX [androidx.camera.video.Recorder] keeps the encoder orientation it was built with:
 * changing `targetRotation` afterwards does not re-orient footage already being produced, and the
 * session has to be rebuilt (see [CameraController.rebind]). The rotation a segment therefore
 * really records in is the rotation the capture was *bound* with, never the one being requested.
 */
object RotationRules {

    /** Unknown bound rotation (nothing bound yet, or the owner does not report one). */
    const val UNKNOWN: Int = -1

    /**
     * The rotation a segment started on a capture really records in: the rotation the capture
     * was bound with when known, otherwise the wanted rotation.
     */
    fun captureRotation(boundRotation: Int, wantedRotation: Int): Int =
        if (boundRotation >= 0) boundRotation else wantedRotation

    /**
     * True when the capture was bound for an older orientation than the one wanted and the
     * camera session must be rebuilt before the next segment is started.
     */
    fun needsRebind(boundRotation: Int, wantedRotation: Int): Boolean =
        boundRotation >= 0 && boundRotation != wantedRotation

    /**
     * Whether the running segment / its session is still on an older orientation than the wanted
     * one, so the debounced rotation restart has to split the segment and rebuild the session.
     * Both the rotation stored for the segment and the rotation the capture is bound with are the
     * real (bound) rotation; a requested target that was never applied can no longer look equal.
     */
    fun isStale(segmentRotation: Int?, boundRotation: Int, wantedRotation: Int): Boolean {
        val segment = segmentRotation ?: return false
        if (segment != wantedRotation) return true
        return needsRebind(boundRotation, wantedRotation)
    }
}
