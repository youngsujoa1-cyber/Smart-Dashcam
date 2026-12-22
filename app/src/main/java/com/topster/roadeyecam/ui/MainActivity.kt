package com.topster.roadeyecam.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Preview
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.google.android.gms.ads.AdView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topster.roadeyecam.BlackboxApp
import com.topster.roadeyecam.R
import com.topster.roadeyecam.ads.AdManager
import com.topster.roadeyecam.databinding.ActivityMainBinding
import com.topster.roadeyecam.databinding.DialogLanguageBinding
import com.topster.roadeyecam.databinding.DialogSettingsBinding
import com.topster.roadeyecam.media.Clip
import com.topster.roadeyecam.media.ClipStorage
import com.topster.roadeyecam.review.InAppReview
import com.topster.roadeyecam.review.ReviewPrompt
import com.topster.roadeyecam.service.RecordingService
import com.topster.roadeyecam.settings.AppSettings
import com.topster.roadeyecam.update.InAppUpdate
import com.topster.roadeyecam.util.AppLanguage
import com.topster.roadeyecam.util.Formatters

/**
 * Dashcam main screen: live preview + HUD, record/stop, lens switch, manual lock,
 * gallery entry point and settings. Ads: bottom banner + interstitial on gallery/settings entry
 * (no ad when a recording stops — the user asked for that to be removed).
 *
 * The camera and the recording itself live in [RecordingService]; this screen only
 * drives it and shows its state, so leaving the app never interrupts a recording.
 *
 * System bars: the screen draws edge-to-edge (Android 15 enforces this for targetSdk 35,
 * which is why the 3-button navigation bar used to sit permanently on top of the bottom
 * banner) and the navigation bar is put into immersive sticky mode, so the `||| ○ <`
 * buttons only slide in while the user swipes up from the bottom edge.
 */
class MainActivity : AppCompatActivity(), RecordingService.UiListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var app: BlackboxApp
    private lateinit var settings: AppSettings
    private lateinit var clipStorage: ClipStorage
    private lateinit var adManager: AdManager

    private val handler = Handler(Looper.getMainLooper())
    private var service: RecordingService? = null
    private var bound = false
    private var lastSpeedKmh = -1f
    private var isRecordingUi = false

    /** This screen's bottom banner; paused while the banner is hidden. */
    private var bannerAdView: AdView? = null
    private var bannerHidden = false

    /** Open first-launch language dialog, if any (kept so a choice can close it). */
    private var languageDialog: AlertDialog? = null

    /** Rating prompt requested in this screen instance (so it is asked at most once per launch). */
    private var reviewAsked = false

    /** Layout offsets below are kept away from the system bars by this much. */
    private val hudBaseTopMarginDp = 12
    private val bannerMinBottomGapDp = 8

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val cameraGranted = grants[Manifest.permission.CAMERA] == true ||
                hasPermission(Manifest.permission.CAMERA)
            binding.permissionPanel.isVisible = !cameraGranted
            if (cameraGranted) connectToService()
        }

    /** v1.3.2 — 인앱 업데이트 창의 결과(유연한 업데이트) — 다 내려받으면 다시 시작을 권한다 */
    private val updateLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            runCatching { InAppUpdate.onFlowResult(this, result.resultCode) }
        }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? RecordingService.LocalBinder ?: return
            val recordingService = localBinder.service
            service = recordingService
            recordingService.setPreviewTarget(binding.previewView.surfaceProvider)
            recordingService.attachUi(this@MainActivity)
            applyRotationToService()
            syncWithService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Must run before the content view is attached: the preview fills the screen
        // behind the status bar, and the navigation bar starts hidden.
        applyImmersiveNavigation()
        app = applicationContext as BlackboxApp
        settings = app.settings
        clipStorage = app.clipStorage
        adManager = app.adManager
        // Re-applies the stored language (a no-op when the app already started with it).
        AppLanguage.apply(settings.languageTag)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets()

        wireUi()
        bannerAdView = adManager.createBanner(binding.adContainer)
        adManager.preloadInterstitial()

        binding.tvSegment.text = getString(R.string.hud_segment_format, settings.segmentMinutes)
        binding.tvDateTime.text = Formatters.nowDateTime()
        if (settings.hasSelectedLanguage) {
            ensurePermissions()
        } else {
            // First launch: choose the language first, then ask for permissions.
            showLanguagePicker()
        }
        updateStorageInfo()
        updateAdBanner()
        scheduleReviewPrompt()
    }

    private fun wireUi() {
        binding.btnRecord.setOnClickListener {
            // Light haptic tick only for this user-initiated start/stop tap — automatic segment
            // rotation and rotation/lens rebinds never vibrate.
            hapticTick(binding.btnRecord)
            if (isRecordingUi) stopRecording() else startRecording()
        }

        binding.btnSwitchCamera.setOnClickListener {
            // Allowed while recording too: the service finalizes the current segment,
            // rebinds the other lens and continues recording without ending the session.
            val recordingService = service
            if (recordingService == null) {
                connectToService()
                return@setOnClickListener
            }
            recordingService.switchCamera()
        }

        binding.btnLock.setOnClickListener { lockCurrentOrLatest() }

        binding.btnGallery.setOnClickListener {
            adManager.showInterstitial(this) { openGallery() }
        }

        binding.btnSettings.setOnClickListener {
            adManager.showInterstitial(this) { showSettingsDialog() }
        }

        binding.btnPermissionRetry.setOnClickListener { ensurePermissions() }
    }

    // ------------------------------------------------------------ system bars

    /**
     * Edge-to-edge plus immersive sticky navigation bar: the bottom `||| ○ <` bar is hidden
     * and only shows itself (transiently, over the content) when the user swipes up from the
     * bottom edge. The status bar stays visible so the HUD has a normal clock/battery row.
     */
    private fun applyImmersiveNavigation() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideNavigationBar()
    }

    private fun hideNavigationBar() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    /**
     * Keeps the HUD below the status bar / display cutout and the banner above the bottom
     * edge. The banner also gets a small gap while the navigation bar is hidden so it is not
     * clipped by the screen's rounded corners; while the bar is swiped in, the gap grows to
     * its height so the transient bar covers the empty strip, not the ad.
     *
     * The gap is a margin, not padding: padding would shrink the child area by a few dp and
     * the banner (sized from the full screen width) would be clipped on the right edge.
     */
    private fun applySystemBarInsets() {
        val density = resources.displayMetrics.density
        val hudBaseTopMargin = (hudBaseTopMarginDp * density).toInt()
        val bannerMinBottomGap = (bannerMinBottomGapDp * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            binding.hudPanel.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = hudBaseTopMargin + bars.top
            }
            // Solid cover behind the transparent status bar: the preview must not run behind the
            // battery icon (it made the icon flicker while charging).
            binding.statusBarCover.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                height = bars.top
            }
            binding.adContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = maxOf(bars.bottom, bannerMinBottomGap)
            }
            // Nothing consumed: dialogs and the preview keep the full window insets.
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    /**
     * A dialog, a rotation or a system gesture can bring the navigation bar back; hide it
     * again as soon as this screen owns the focus.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideNavigationBar()
    }

    // ------------------------------------------------------------ permissions

    private fun ensurePermissions() {
        val missing = requiredPermissions().filterNot { hasPermission(it) }
        if (missing.isEmpty()) {
            binding.permissionPanel.isVisible = false
            connectToService()
            return
        }
        // Ask on first launch and on retry; the system decides whether to show a dialog.
        permissionLauncher.launch(missing.toTypedArray())
    }

    private fun requiredPermissions(): List<String> = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    // ----------------------------------------------------------------- service

    private fun connectToService() {
        if (!hasPermission(Manifest.permission.CAMERA)) {
            binding.permissionPanel.isVisible = true
            return
        }
        if (!bound) {
            bound = bindService(
                Intent(this, RecordingService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        }
    }

    private fun syncWithService() {
        val recordingService = service ?: return
        isRecordingUi = recordingService.isRecording
        applyRecordingUi(isRecordingUi)
        binding.tvLens.text = getString(
            if (recordingService.isFrontCamera) R.string.hud_lens_front else R.string.hud_lens_back
        )
    }

    private fun startRecording() {
        if (!hasPermission(Manifest.permission.CAMERA)) {
            ensurePermissions()
            return
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            toast(getString(R.string.toast_no_mic_permission))
        }
        binding.tvLockBadge.isVisible = false
        connectToService()
        ContextCompat.startForegroundService(
            this,
            Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START)
        )
    }

    private fun stopRecording() {
        val recordingService = service
        if (recordingService != null && recordingService.isRecording) {
            recordingService.stopRecording()
        } else {
            startService(
                Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_STOP)
            )
        }
    }

    /**
     * Light haptic feedback for the record button tap. Uses the platform's own view haptic so
     * the user's system haptics setting is respected (and no VIBRATE permission is needed).
     */
    @Suppress("DEPRECATION")
    private fun hapticTick(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    // --------------------------------------------------- recording callbacks

    override fun onCameraReady(preview: Preview, isFrontCamera: Boolean) {
        binding.tvLens.text =
            getString(if (isFrontCamera) R.string.hud_lens_front else R.string.hud_lens_back)
    }

    override fun onLensChanged(isFrontCamera: Boolean) {
        binding.tvLens.text =
            getString(if (isFrontCamera) R.string.hud_lens_front else R.string.hud_lens_back)
    }

    override fun onRecordingStarted() {
        isRecordingUi = true
        applyRecordingUi(true)
    }

    override fun onRecordingStopped() {
        isRecordingUi = false
        applyRecordingUi(false)
        binding.tvTimer.text = getString(R.string.hud_timer_placeholder)
        binding.tvLockBadge.isVisible = false
        updateStorageInfo()
    }

    override fun onSegmentSaved(clip: Clip?) {
        if (clip != null && clip.isLocked) {
            // Normal segments are saved silently so the HUD does not get noisy;
            // locked segments deserve an explicit confirmation. A failed save is already
            // reported through onError (with the temp file note).
            toast(getString(R.string.toast_saved_locked, clip.displayName.removePrefix(ClipStorage.LOCKED_PREFIX)))
        }
        updateStorageInfo()
    }

    override fun onSegmentLocked() {
        binding.tvLockBadge.isVisible = true
        binding.tvLockBadge.setText(R.string.hud_locked_badge)
    }

    override fun onError(message: String) {
        toast(message)
    }

    private fun applyRecordingUi(recording: Boolean) {
        // Screen-on while recording is opt-in (default OFF): the screen turns off on the system
        // timeout and the recording keeps running in the background service.
        binding.previewView.keepScreenOn = recording && settings.keepScreenOn
        binding.btnRecord.setImageResource(
            if (recording) R.drawable.ic_stop else R.drawable.ic_record
        )
        binding.btnRecord.contentDescription = getString(
            if (recording) R.string.action_stop_recording else R.string.action_start_recording
        )
        binding.recDot.setBackgroundResource(
            if (recording) R.drawable.bg_rec_dot_active else R.drawable.bg_rec_dot_idle
        )
        binding.tvRecordState.setText(if (recording) R.string.hud_recording else R.string.hud_idle)
        binding.tvRecordState.setTextColor(
            ContextCompat.getColor(this, if (recording) R.color.bb_primary else R.color.bb_text_dim)
        )
        binding.tvSegment.text = getString(R.string.hud_segment_format, settings.segmentMinutes)
        updateAdBanner()
    }

    // ------------------------------------------------- first-launch language

    /**
     * Shown once per install: the user picks the app language right away instead of
     * having to find Settings first. Every row is a full-width, 56dp tall button so it is
     * easy to tap.
     */
    private fun showLanguagePicker() {
        val dialogBinding = DialogLanguageBinding.inflate(layoutInflater)
        val density = resources.displayMetrics.density

        AppLanguage.firstRunOptions(this).forEach { (tag, label) ->
            val option = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = label
                isAllCaps = false
                textSize = 16f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minHeight = (56 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * density).toInt() }
                setOnClickListener { selectLanguage(tag) }
            }
            dialogBinding.languageList.addView(option)
        }

        languageDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language_select_title)
            .setView(dialogBinding.root)
            .setOnCancelListener {
                // Back press: keep the device language, do not ask again, continue to permissions.
                settings.languageTag = AppLanguage.SYSTEM
                settings.hasSelectedLanguage = true
                ensurePermissions()
            }
            .create()
            .also { it.show() }
    }

    private fun selectLanguage(tag: String) {
        settings.languageTag = tag
        settings.hasSelectedLanguage = true
        languageDialog?.dismiss()
        languageDialog = null
        // Applies to every screen / dialog / toast / the recording notification. When the
        // locale actually changes this recreates the activity stack with the new language.
        AppLanguage.apply(tag)
        service?.refreshNotification()
        // Choosing "system" keeps the current locale, so this screen survives and has to
        // continue to the permission step itself; any real language change recreates the
        // activity, whose onCreate asks for permissions.
        if (tag == AppLanguage.SYSTEM) ensurePermissions()
    }

    // ---------------------------------------------------------------- actions

    private fun lockCurrentOrLatest() {
        if (service?.lockCurrentSegment() == true) {
            binding.tvLockBadge.isVisible = true
            binding.tvLockBadge.setText(R.string.hud_locked_badge)
            toast(getString(R.string.toast_lock_scheduled))
            return
        }
        clipStorage.lockLatestClip { clip ->
            if (isFinishing || isDestroyed) return@lockLatestClip
            if (clip == null) {
                toast(getString(R.string.toast_nothing_to_lock))
            } else {
                toast(getString(R.string.toast_lock_latest, clip.displayName.removePrefix(ClipStorage.LOCKED_PREFIX)))
            }
            updateStorageInfo()
        }
    }

    private fun openGallery() {
        startActivity(Intent(this, GalleryActivity::class.java))
    }

    // --------------------------------------------------------------- settings

    private fun showSettingsDialog() {
        val dialogBinding = DialogSettingsBinding.inflate(layoutInflater)

        when (settings.segmentMinutes) {
            1 -> dialogBinding.rgSegment.check(dialogBinding.rbSegment1.id)
            5 -> dialogBinding.rgSegment.check(dialogBinding.rbSegment5.id)
            else -> dialogBinding.rgSegment.check(dialogBinding.rbSegment3.id)
        }
        when (settings.storageLimitGb) {
            1 -> dialogBinding.rgStorage.check(dialogBinding.rbStorage1.id)
            5 -> dialogBinding.rgStorage.check(dialogBinding.rbStorage5.id)
            else -> dialogBinding.rgStorage.check(dialogBinding.rbStorage2.id)
        }
        dialogBinding.swAudio.isChecked = settings.recordAudio
        dialogBinding.swSpeed.isChecked = settings.showSpeed
        dialogBinding.swKeepScreenOn.isChecked = settings.keepScreenOn
        if (settings.videoQuality == AppSettings.QUALITY_HD) {
            dialogBinding.rgQuality.check(dialogBinding.rbQualityHd.id)
        } else {
            dialogBinding.rgQuality.check(dialogBinding.rbQualityFhd.id)
        }
        if (settings.landscapeLocked) {
            dialogBinding.rgOrientation.check(dialogBinding.rbOrientationLandscape.id)
        } else {
            dialogBinding.rgOrientation.check(dialogBinding.rbOrientationAuto.id)
        }

        val languageOptions = AppLanguage.options(this)
        val languageTags = languageOptions.map { it.first }
        dialogBinding.spLanguage.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            languageOptions.map { it.second }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        dialogBinding.spLanguage.setSelection(
            languageTags.indexOf(settings.languageTag).coerceAtLeast(0)
        )

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val minutes = when (dialogBinding.rgSegment.checkedRadioButtonId) {
                    R.id.rbSegment1 -> 1
                    R.id.rbSegment5 -> 5
                    else -> 3
                }
                val limitGb = when (dialogBinding.rgStorage.checkedRadioButtonId) {
                    R.id.rbStorage1 -> 1
                    R.id.rbStorage5 -> 5
                    else -> 2
                }
                settings.segmentMinutes = minutes
                settings.storageLimitGb = limitGb
                settings.recordAudio = dialogBinding.swAudio.isChecked
                settings.showSpeed = dialogBinding.swSpeed.isChecked
                settings.landscapeLocked =
                    dialogBinding.rgOrientation.checkedRadioButtonId == R.id.rbOrientationLandscape
                val quality = if (dialogBinding.rgQuality.checkedRadioButtonId == R.id.rbQualityHd) {
                    AppSettings.QUALITY_HD
                } else {
                    AppSettings.QUALITY_FHD
                }
                val qualityChanged = quality != settings.videoQuality
                settings.videoQuality = quality
                settings.keepScreenOn = dialogBinding.swKeepScreenOn.isChecked
                // A 녹화 방향 change takes effect right away, like a real rotation of the phone.
                service?.refreshOrientation()
                // 속도 표시 OFF must stop the GPS tracker that was already running.
                service?.refreshSpeedTracking()
                // 화질 is baked into the Recorder at bind time: rebuild the session for it.
                if (qualityChanged) service?.refreshQuality()
                // The keep-screen-on switch applies to the running recording at once too.
                binding.previewView.keepScreenOn = isRecordingUi && settings.keepScreenOn

                binding.tvSegment.text = getString(R.string.hud_segment_format, minutes)
                updateStorageInfo()

                val selectedTag = languageTags.getOrElse(dialogBinding.spLanguage.selectedItemPosition) { "" }
                val languageChanged = selectedTag != settings.languageTag
                settings.languageTag = selectedTag
                if (languageChanged) {
                    // Recreates the activity chain with the new locale.
                    AppLanguage.apply(selectedTag)
                    service?.refreshNotification()
                } else {
                    toast(getString(R.string.toast_settings_saved))
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialogBinding.btnShareApp.setOnClickListener {
            dialog.dismiss()
            shareApp()
        }
        dialog.show()
    }

    // --------------------------------------------------------- share / review

    /** Opens the Android share sheet with the Play Store link for RoadEyeCam. */
    private fun shareApp() {
        val storeUrl = "https://play.google.com/store/apps/details?id=" + STORE_PACKAGE
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name))
            putExtra(Intent.EXTRA_TEXT, getString(R.string.share_app_text, storeUrl))
        }
        runCatching { startActivity(Intent.createChooser(send, getString(R.string.settings_share_app))) }
    }

    /**
     * Counts this launch and, a few seconds after the main screen settles, quietly asks for a
     * Google Play in-app review when [ReviewPrompt] conditions are met (3+ launches, first-run
     * language choice done, 30-day cooldown, max 3 times). Silently skipped elsewhere.
     */
    private fun scheduleReviewPrompt() {
        if (!settings.hasSelectedLanguage) return
        settings.reviewLaunches = settings.reviewLaunches + 1
        handler.postDelayed({ runCatching { maybeAskForReview() } }, 4_000L)
    }

    private fun maybeAskForReview() {
        if (reviewAsked || isFinishing || isDestroyed) return
        // Do not cover the first-run language dialog or a permission prompt with the rating popup.
        if (!settings.hasSelectedLanguage || !hasWindowFocus()) return
        val now = System.currentTimeMillis()
        if (!ReviewPrompt.shouldAsk(
                launches = settings.reviewLaunches,
                asks = settings.reviewAskCount,
                lastAskedAt = settings.reviewLastAskedAt,
                now = now,
                onboarded = settings.hasSelectedLanguage
            )
        ) {
            return
        }
        reviewAsked = true
        settings.reviewAskCount = settings.reviewAskCount + 1
        settings.reviewLastAskedAt = now
        InAppReview.request(this)
    }

    // -------------------------------------------------------------------- HUD

    private val ticker = object : Runnable {
        override fun run() {
            binding.tvDateTime.text = Formatters.nowDateTime()

            val recordingService = service
            if (isRecordingUi && recordingService != null) {
                binding.tvTimer.text = Formatters.clock(recordingService.sessionElapsedMs)
                binding.tvSegment.text =
                    getString(R.string.hud_segment_format, settings.segmentMinutes) +
                    " · " + Formatters.duration(recordingService.segmentRemainingMs)
            }

            lastSpeedKmh = recordingService?.speedKmh ?: -1f
            binding.tvSpeed.isVisible = settings.showSpeed
            if (settings.showSpeed) {
                binding.tvSpeed.text = if (lastSpeedKmh < 0f) {
                    getString(R.string.hud_speed_unknown)
                } else {
                    getString(R.string.hud_speed_format, lastSpeedKmh.toInt())
                }
            }

            // The HUD shows a clock and a session timer in whole seconds — one update per second
            // is enough and halves the UI wakeups during long recordings.
            handler.postDelayed(this, 1_000L)
        }
    }

    private fun updateStorageInfo() {
        clipStorage.computeUsage { usage ->
            if (isFinishing || isDestroyed) return@computeUsage
            binding.tvStorage.text = getString(
                R.string.hud_storage_format,
                Formatters.size(usage.usedBytes),
                settings.storageLimitGb.toString() + "GB"
            )
        }
    }

    // --------------------------------------------------------------- lifecycle

    override fun onResume() {
        super.onResume()
        // v1.3.3 — 화면으로 돌아오면 배너 갱신을 다시 시작한다 (가로 녹화 중 숨긴 상태는 유지).
        if (!bannerHidden) bannerAdView?.resume()
        // v1.3.2 — 새 버전이 있으면 Play 인앱 업데이트 창을 조용히 띄운다 (첫 화면이 그려진 뒤로 미룬다)
        window.decorView.post { runCatching { InAppUpdate.check(this, updateLauncher) } }
    }

    override fun onPause() {
        // v1.3.3 — 앱이 화면에서 내려가는 동안(내비·다른 앱 전환) 배너가 계속 광고를 요청하지 않게 멈춘다.
        bannerAdView?.pause()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        handler.post(ticker)
        updateStorageInfo()
        connectToService()
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(ticker)
        // The service keeps the camera and the recording; the screen only detaches. The preview
        // gets the service's offscreen surface first, because a preview use case left without a
        // consumer surface stalls the camera session (and freezes the recorded video) on some
        // devices as soon as this window's surface is destroyed.
        service?.setPreviewTarget(null)
        service?.detachUi(this)
        if (bound) {
            unbindService(serviceConnection)
            bound = false
        }
        service = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        // v1.3.3 — AdView 는 화면이 사라질 때 destroy() 해야 내부 WebView/스레드가 남지 않는다.
        bannerAdView?.destroy()
        bannerAdView = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation re-creates the window insets; re-assert the hidden navigation bar and
        // let the inset listener place the HUD / banner for the new orientation.
        hideNavigationBar()
        ViewCompat.requestApplyInsets(binding.root)
        // The screen was rotated: keep the preview and the next recorded segment in step.
        applyRotationToService()
        // Rotating in or out of landscape while recording shows/hides the banner right away.
        updateAdBanner()
    }

    // -------------------------------------------------------------------- ads

    private val isLandscape: Boolean
        get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /**
     * In landscape the banner would sit over the camera preview and the controls, so it is
     * hidden while recording. It comes back when recording stops or the screen turns upright.
     */
    private fun updateAdBanner() {
        val hide = isRecordingUi && isLandscape
        if (hide == bannerHidden) return
        bannerHidden = hide
        binding.adContainer.isVisible = !hide
        if (hide) bannerAdView?.pause() else bannerAdView?.resume()
    }

    private fun applyRotationToService() {
        // Only a fallback for the service: the accelerometer orientation wins when it knows
        // how the phone is really held (auto-rotate off, portrait-locked apps in front).
        // When the screen is already detached, keep the last known value instead of sending 0.
        val rotation = binding.root.display?.rotation ?: return
        service?.setDisplayRotation(rotation)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        /** Published package on Google Play (never the .debug variant). */
        const val STORE_PACKAGE = "com.topster.roadeyecam"
    }
}
