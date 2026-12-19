package com.topster.roadeyecam.camera

/**
 * Pure rules behind the v1.3.1 battery / heat optimisations of the camera pipeline.
 *
 *  * The preview stream resolution follows its consumer: a tiny stream while the screen is
 *    detached (every frame is dropped by [CameraController]'s offscreen surface) and the normal
 *    stream while the screen is attached. Switching between the two modes means the bound
 *    Preview use case was built with the other resolution selector, so the session has to be
 *    rebuilt.
 *  * HD (720p) is an opt-in power-saving quality; everything else is the default FHD.
 */
internal object CaptureRules {

    /**
     * True when the preview consumer switched between the screen and the offscreen surface
     * ([boundForBackground] = how the bound Preview was built, [wantsBackground] = what is
     * attached now): the preview stream resolution has to change with it.
     */
    fun previewModeChanged(boundForBackground: Boolean, wantsBackground: Boolean): Boolean =
        boundForBackground != wantsBackground
}
