package com.topster.roadeyecam.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * User facing recording preferences, persisted in SharedPreferences.
 *
 * Values are read on every use (instead of being cached) so a change in the
 * settings dialog takes effect from the next recording segment on.
 */
class AppSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Recording segment length in minutes (1 / 3 / 5). */
    var segmentMinutes: Int
        get() = prefs.getInt(KEY_SEGMENT_MINUTES, DEFAULT_SEGMENT_MINUTES)
        set(value) = prefs.edit { putInt(KEY_SEGMENT_MINUTES, value) }

    /** Loop-recording budget for normal (unlocked) clips, in GB (1 / 2 / 5). */
    var storageLimitGb: Int
        get() = prefs.getInt(KEY_STORAGE_LIMIT_GB, DEFAULT_STORAGE_LIMIT_GB)
        set(value) = prefs.edit { putInt(KEY_STORAGE_LIMIT_GB, value) }

    var recordAudio: Boolean
        get() = prefs.getBoolean(KEY_RECORD_AUDIO, true)
        set(value) = prefs.edit { putBoolean(KEY_RECORD_AUDIO, value) }

    var showSpeed: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SPEED, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_SPEED, value) }

    /**
     * 녹화 화질: [QUALITY_FHD] (기본, 1080p) 또는 [QUALITY_HD] (720p 절전).
     * HD 는 장시간 운행·여름철·충전 중 발열과 저장 용량 부담을 줄이는 선택지이고, 번호판 판독에는
     * 기본 FHD 가 가장 유리하다.
     */
    var videoQuality: String
        get() = normalizeQuality(prefs.getString(KEY_VIDEO_QUALITY, QUALITY_FHD))
        set(value) = prefs.edit { putString(KEY_VIDEO_QUALITY, value) }

    /**
     * 녹화 중 화면 켜짐 유지. 기본 OFF — 화면은 시스템 타임아웃대로 꺼지고(배터리 절약) 녹화는
     * 백그라운드 서비스와 wake lock 으로 계속된다.
     */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_KEEP_SCREEN_ON, DEFAULT_KEEP_SCREEN_ON)
        set(value) = prefs.edit { putBoolean(KEY_KEEP_SCREEN_ON, value) }

    /**
     * 녹화 방향. false = 자동 (follow how the phone is really held), true = 가로 고정
     * (always record 16:9 landscape, whatever way the phone is held or the app was started).
     */
    var landscapeLocked: Boolean
        get() = prefs.getBoolean(KEY_LANDSCAPE_LOCKED, DEFAULT_LANDSCAPE_LOCKED)
        set(value) = prefs.edit { putBoolean(KEY_LANDSCAPE_LOCKED, value) }

    /** BCP-47 language tag chosen in the app ("" = follow the system language). */
    var languageTag: String
        get() = prefs.getString(KEY_LANGUAGE_TAG, "") ?: ""
        set(value) = prefs.edit { putString(KEY_LANGUAGE_TAG, value) }

    /**
     * False until the user has answered the first-launch language screen (or dismissed it),
     * so that screen is shown exactly once per install and never on later launches.
     */
    var hasSelectedLanguage: Boolean
        get() = prefs.getBoolean(KEY_HAS_SELECTED_LANGUAGE, false)
        set(value) = prefs.edit { putBoolean(KEY_HAS_SELECTED_LANGUAGE, value) }

    // ---- in-app review (Play Review flow) --------------------------------

    /** Number of times the main screen has been opened, used to ask for a rating only after real use. */
    var reviewLaunches: Int
        get() = prefs.getInt(KEY_REVIEW_LAUNCHES, 0)
        set(value) = prefs.edit { putInt(KEY_REVIEW_LAUNCHES, value) }

    /** How many times the rating prompt has been requested. */
    var reviewAskCount: Int
        get() = prefs.getInt(KEY_REVIEW_ASK_COUNT, 0)
        set(value) = prefs.edit { putInt(KEY_REVIEW_ASK_COUNT, value) }

    /** When the rating prompt was last requested (epoch millis, 0 = never). */
    var reviewLastAskedAt: Long
        get() = prefs.getLong(KEY_REVIEW_LAST_ASKED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_REVIEW_LAST_ASKED_AT, value) }

    // ---- derived ----------------------------------------------------------

    val segmentMillis: Long
        get() = segmentMinutes * 60_000L

    val storageLimitBytes: Long
        get() = storageLimitGb * 1024L * 1024L * 1024L

    companion object {
        private const val PREFS_NAME = "roadeyecam_settings"
        private const val KEY_SEGMENT_MINUTES = "segment_minutes"
        private const val KEY_STORAGE_LIMIT_GB = "storage_limit_gb"
        private const val KEY_RECORD_AUDIO = "record_audio"
        private const val KEY_SHOW_SPEED = "show_speed"
        private const val KEY_LANDSCAPE_LOCKED = "landscape_locked"
        private const val KEY_VIDEO_QUALITY = "video_quality"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_LANGUAGE_TAG = "language_tag"
        private const val KEY_HAS_SELECTED_LANGUAGE = "has_selected_language"
        private const val KEY_REVIEW_LAUNCHES = "review_launches"
        private const val KEY_REVIEW_ASK_COUNT = "review_ask_count"
        private const val KEY_REVIEW_LAST_ASKED_AT = "review_last_asked_at"

        const val DEFAULT_SEGMENT_MINUTES = 3
        const val DEFAULT_STORAGE_LIMIT_GB = 2

        /** 녹화 방향 default: 자동. */
        const val DEFAULT_LANDSCAPE_LOCKED = false

        /** 녹화 화질 값. [QUALITY_FHD] 가 기본, [QUALITY_HD] 는 720p 절전 화질. */
        const val QUALITY_FHD = "FHD"
        const val QUALITY_HD = "HD"

        /** 녹화 중 화면 켜짐 유지 default: OFF (화면이 꺼져도 녹화는 계속된다). */
        const val DEFAULT_KEEP_SCREEN_ON = false

        /** 저장된 화질 값을 알려진 값으로 정규화 — 모르는 값은 기본 FHD. */
        fun normalizeQuality(value: String?): String =
            if (value == QUALITY_HD) QUALITY_HD else QUALITY_FHD
    }
}
