package com.topster.roadeyecam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.PendingRecording
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.topster.roadeyecam.R
import com.topster.roadeyecam.media.Clip
import com.topster.roadeyecam.media.ClipStorage
import com.topster.roadeyecam.settings.AppSettings
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Implements the dashcam loop: record a segment, finalize it into the gallery, enforce
 * the storage budget, and immediately start the next segment until the user stops.
 * A segment is flagged as locked (saved with the LOCKED_ prefix) when the user presses
 * the lock button while it is being recorded.
 *
 * The loop is driven by the service, never by a screen: backgrounding the app or turning
 * the display off does not pause, stop or re-rotate the running segment.
 */
class RecordingController(
    private val context: Context,
    private val settings: AppSettings,
    private val clipStorage: ClipStorage,
    private val rotationProvider: () -> Int = { Surface.ROTATION_0 },
    /** Rotation the attached [VideoCapture] was really built with (-1 while unknown). */
    private val boundRotationProvider: () -> Int = { -1 }
) {

    interface Listener {
        fun onRecordingStarted(segmentIndex: Int)
        fun onRecordingStopped()
        fun onSegmentSaved(clip: Clip?)
        fun onSegmentLocked()
        fun onError(message: String)

        /**
         * The loop is paused (current segment finalized) and waits for [RecordingController.resume].
         * Fired for a lens switch and for a rotation rebind alike.
         */
        fun onPausedForSwitch()

        /**
         * The loop stopped between segments because the attached [VideoCapture] is still bound
         * with an older rotation than the wanted one (the segment timer fired before the rotation
         * debounce). The owner has to rebuild the camera session and then call
         * [RecordingController.resume]. The loop stays active and paused meanwhile.
         */
        fun onRotationRebindRequired()
    }

    var listener: Listener? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "segment-publisher")
    }

    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var currentFile: File? = null
    private var currentSegmentLocked = false
    private var segmentIndex = 0
    private var active = false
    private var paused = false

    /** A finalized segment is still being copied into the gallery (the capture is free meanwhile). */
    private var publishing = false

    /**
     * Rotation the running segment is really recorded in — the rotation the [VideoCapture] was
     * bound with — not the orientation the phone is requesting. Null while nothing is running.
     */
    var currentSegmentRotation: Int? = null
        private set

    /**
     * Bound rotation a rebuild was already requested for. Stops a rebind that fails to change
     * the bound rotation from asking for it again forever.
     */
    private var rebindRequestedFor: Int? = null

    val isRecording: Boolean
        get() = active

    /**
     * True while a segment still holds the [VideoCapture] — recording, or waiting for its Finalize
     * to be published. Unbinding the use cases during that window can end the file with an error,
     * so whoever wants to rebind the camera waits until this is false.
     */
    val isCaptureIdle: Boolean
        get() = recording == null && !publishing

    /** True while the current segment will be saved as a locked clip. */
    val isCurrentSegmentLocked: Boolean
        get() = currentSegmentLocked

    fun attach(capture: VideoCapture<Recorder>) {
        videoCapture = capture
        // A freshly bound session answers the rebuild request; a later rotation may ask again.
        rebindRequestedFor = null
    }

    fun start() {
        if (active) return
        val capture = videoCapture
        if (capture == null) {
            listener?.onError(context.getString(R.string.error_camera_not_ready))
            return
        }
        active = true
        paused = false
        segmentIndex = 0
        startSegment(capture)
    }

    /**
     * Stops recording the running segment (it is published normally) and holds the loop until
     * [resume] is called. Used when the camera has to be rebound, e.g. a front/rear switch or a
     * rotation change while recording: the session, its timer and the foreground service all
     * stay alive.
     */
    fun pauseForRebind() {
        if (!active || paused) return
        paused = true
        mainHandler.removeCallbacks(rotateRunnable)
        val current = recording
        if (current == null) {
            // Nothing is recording: either the loop sits between segments, or a finalized segment is
            // still being published — continueOrFinish() reports onPausedForSwitch() when it is done.
            if (!publishing) listener?.onPausedForSwitch()
        } else {
            // Finalize publishes the segment and then reports onPausedForSwitch().
            runCatching { current.stop() }
        }
    }

    /** Alias kept for the lens switch path; both reasons finalize the segment the same way. */
    fun pauseForCameraSwitch() = pauseForRebind()

    /** Continues the loop with the currently attached capture after a [pauseForRebind]. */
    fun resume() {
        if (!active || !paused) return
        paused = false
        val capture = videoCapture
        if (capture == null) {
            active = false
            currentSegmentRotation = null
            listener?.onRecordingStopped()
            return
        }
        startSegment(capture)
    }

    /**
     * Splits the running segment because the phone was turned while recording.
     *
     * The current segment is finalized and published in the orientation it was recorded in,
     * and the loop immediately starts the next one with the current [rotationProvider], exactly
     * like the segment timer does. The session itself is untouched: [paused] does not change,
     * the timer keeps running and the foreground service stays alive.
     *
     * Kept for a plain split that does not rebuild the camera session. The service no longer uses
     * it for a rotation: a [VideoCapture] that is only re-targeted keeps the encoder orientation
     * it was bound with on some devices, so the owner finalizes the segment and rebuilds the
     * session instead ([pauseForRebind]).
     */
    fun rotateForOrientation() {
        if (!active || paused) return
        if (recording == null) return
        if (currentSegmentRotation == rotationProvider()) return
        // Finalize publishes the segment; continueOrFinish() then starts the next one.
        runCatching { recording?.stop() }
    }

    fun stop() {
        if (!active) return
        active = false
        mainHandler.removeCallbacks(rotateRunnable)
        val current = recording
        if (current == null) {
            listener?.onRecordingStopped()
        } else {
            // Finalize triggers onSegmentSaved(...) and then onRecordingStopped().
            runCatching { current.stop() }
        }
    }

    /**
     * Marks the segment that is being recorded right now as locked.
     * @return false when nothing is being recorded (the caller can then lock the newest clip).
     */
    fun lockCurrentSegment(): Boolean {
        if (!active || recording == null) return false
        if (!currentSegmentLocked) {
            currentSegmentLocked = true
            listener?.onSegmentLocked()
        }
        return true
    }

    fun release() {
        active = false
        paused = false
        mainHandler.removeCallbacks(rotateRunnable)
        val current = recording
        recording = null
        currentSegmentRotation = null
        if (current != null) {
            // Let CameraX finalize so the last segment is still published.
            runCatching { current.stop() }
        }
    }

    // ------------------------------------------------------------- internals

    @SuppressLint("MissingPermission") // hasAudioPermission() checks RECORD_AUDIO right above
    private fun startSegment(capture: VideoCapture<Recorder>) {
        val wantedRotation = rotationProvider()
        val boundRotation = boundRotationProvider()

        // Only the rotation the capture is really bound with counts: a Recorder keeps the
        // orientation it was built with, so a segment started on a stale capture records the old
        // orientation even when targetRotation was already updated.
        currentSegmentRotation = RotationRules.captureRotation(boundRotation, wantedRotation)

        if (RotationRules.needsRebind(boundRotation, wantedRotation) && rebindRequestedFor != boundRotation) {
            // The segment timer expired while the rotation debounce was still waiting: the phone
            // was turned but the session has not been rebuilt yet. Do not start another segment on
            // the stale Recorder (and do not claim the new rotation) — ask the owner to rebuild
            // the session first; resume() starts the segment on the fresh capture afterwards.
            Log.i(
                TAG,
                "Capture is bound for rotation " + boundRotation + " but " + wantedRotation +
                    " is wanted: rebuilding the session before the next segment"
            )
            rebindRequestedFor = boundRotation
            paused = true
            listener?.onRotationRebindRequired()
            return
        }

        val file = clipStorage.newSegmentFile()
        currentFile = file
        currentSegmentLocked = false
        segmentIndex += 1

        // Keeps a re-targeted preview/session in step; the Recorder itself only changes its
        // encoder orientation when the session is rebuilt (CameraController.rebind).
        runCatching { capture.targetRotation = wantedRotation }

        val outputOptions = FileOutputOptions.Builder(file).build()
        var pending: PendingRecording = capture.output.prepareRecording(context, outputOptions)
        if (settings.recordAudio && hasAudioPermission()) {
            pending = pending.withAudioEnabled()
        }

        try {
            recording = pending.start(mainExecutor) { event -> handleVideoEvent(event) }
        } catch (t: Throwable) {
            Log.e(TAG, "Could not start recording", t)
            active = false
            paused = false
            recording = null
            currentSegmentRotation = null
            mainHandler.removeCallbacks(rotateRunnable)
            listener?.onError(
                context.getString(
                    R.string.error_start_recording_failed,
                    t.message ?: context.getString(R.string.error_unknown)
                )
            )
            // Release the UI/service from the recording state — nothing was started.
            listener?.onRecordingStopped()
            return
        }

        listener?.onRecordingStarted(segmentIndex)
        mainHandler.postDelayed(rotateRunnable, settings.segmentMillis)
    }

    private val rotateRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            // Stopping finalizes the current segment; the finalize handler starts the next one.
            runCatching { recording?.stop() }
        }
    }

    private fun handleVideoEvent(event: VideoRecordEvent) {
        if (event !is VideoRecordEvent.Finalize) return

        mainHandler.removeCallbacks(rotateRunnable)
        recording = null
        currentSegmentRotation = null
        val finishedFile = currentFile
        currentFile = null
        val wasLocked = currentSegmentLocked
        currentSegmentLocked = false

        var errorReported = false
        if (event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_NONE) {
            Log.w(TAG, "Segment finalized with error code " + event.error)
            if (event.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                listener?.onError(context.getString(R.string.error_save_failed_code, event.error))
                errorReported = true
            }
        }

        if (finishedFile == null || !finishedFile.exists() || finishedFile.length() <= 0L) {
            finishedFile?.delete()
            if (!errorReported) {
                listener?.onError(context.getString(R.string.toast_save_failed))
            }
            listener?.onSegmentSaved(null)
            continueOrFinish()
            return
        }

        val recordedAt = parseRecordedAt(finishedFile)
        publishing = true
        try {
            ioExecutor.execute {
                var clip: Clip? = null
                try {
                    // publishSegmentBlocking deletes the temp file only when the clip really landed
                    // in the gallery; on failure the original segment is kept for recovery.
                    clip = clipStorage.publishSegmentBlocking(finishedFile, wasLocked, recordedAt)
                    if (clip != null) {
                        runCatching { clipStorage.enforceLimitBlocking(settings.storageLimitBytes) }
                            .onFailure { Log.w(TAG, "Loop cleanup failed", it) }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Publishing the segment failed", t)
                    clip = null
                }
                mainHandler.post {
                    publishing = false
                    if (clip == null) {
                        // The temp file is preserved by ClipStorage: tell the user instead of
                        // silently losing footage.
                        listener?.onError(context.getString(R.string.toast_save_failed_kept))
                    }
                    listener?.onSegmentSaved(clip)
                    continueOrFinish()
                }
            }
        } catch (t: Throwable) {
            // Executor was shut down (service destroyed) — keep the temp file for recovery.
            Log.w(TAG, "Publisher unavailable", t)
            publishing = false
        }
    }

    private fun continueOrFinish() {
        if (!active) {
            currentSegmentRotation = null
            listener?.onRecordingStopped()
            return
        }
        if (paused) {
            // A lens switch / rotation rebind is in progress: wait for resume().
            listener?.onPausedForSwitch()
            return
        }
        val capture = videoCapture
        if (capture == null) {
            active = false
            currentSegmentRotation = null
            listener?.onRecordingStopped()
            return
        }
        startSegment(capture)
    }

    private fun parseRecordedAt(file: File): Long {
        // File name is seg_<epochMillis>.mp4
        val name = file.nameWithoutExtension
        val stamp = name.substringAfter("seg_", "")
        return stamp.toLongOrNull() ?: System.currentTimeMillis()
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "RecordingController"
    }
}
