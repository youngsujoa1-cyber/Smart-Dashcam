package com.topster.roadeyecam.ads

import com.topster.roadeyecam.BuildConfig

/**
 * AdMob placement configuration.
 *
 * The real ad unit IDs are injected per build type from app/build.gradle.kts:
 *  - debug   : Google's official test IDs (always fill, never earn)
 *  - release : RoadEyeCam's real Banner / Interstitial unit IDs
 *
 * Keeping them in BuildConfig (instead of constants in this file) means the release DEX
 * carries no test ad unit IDs at all.
 */
object AdConfig {

    val BANNER_UNIT_ID: String = BuildConfig.ADMOB_BANNER_UNIT_ID

    val INTERSTITIAL_UNIT_ID: String = BuildConfig.ADMOB_INTERSTITIAL_UNIT_ID

    /** Interstitials are shown at most once per this interval. */
    const val INTERSTITIAL_COOLDOWN_MS: Long = 3L * 60L * 1000L

    /** Set to false temporarily if you need an ad-free build while testing cameras. */
    const val ADS_ENABLED: Boolean = true
}
