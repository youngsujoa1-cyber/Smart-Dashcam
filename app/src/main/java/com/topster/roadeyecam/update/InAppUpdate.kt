package com.topster.roadeyecam.update

import android.app.Activity
import android.os.Build
import android.util.Log
import android.view.View
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.android.material.snackbar.Snackbar
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import com.topster.roadeyecam.BuildConfig
import com.topster.roadeyecam.R

/**
 * v1.3.2 — Google Play 인앱 업데이트 (유연한 업데이트, `app-update-ktx:2.1.0`).
 * (전 앱 공통 기준 — 2026-12-16: 인앱 업데이트 팝업을 기본으로 넣는다)
 *
 * 동작
 *  1) 화면이 뜰 때(그리고 돌아올 때) [check] 로 새 버전이 있는지 조용히 묻는다.
 *  2) 새 버전이 있고 유연한(FLEXIBLE) 업데이트가 허용되면 Play 가 주는 업데이트 창을 띄운다.
 *     사용자가 [지금 업데이트]를 누르면 **주행·녹화를 계속하는 동안** 내려받는다 — 녹화가 멈추지 않는다.
 *  3) 다 내려받으면 화면 아래 스낵바로 `다시 시작` 을 권한다 → 누르면 새 버전으로 다시 시작한다.
 *  4) 창을 닫아 버리면 그 실행에서는 다시 띄우지 않고, 다음 실행에서 다시 확인한다.
 *
 * Play 스토어가 없거나 Play 로 설치하지 않은 기기(에뮬레이터·직접 설치한 APK·디버그 빌드)에서는
 * PlayCore 가 바로 실패하므로 모든 호출을 try/catch 로 감싸고, 디버그·Robolectric 에서는 아예 건너뛴다.
 * 실패해도 녹화는 그대로 쓴다(크래시 없음).
 */
object InAppUpdate {

    private const val TAG = "RoadEyeCamUpdate"

    /** 지금 확인 중인가 — onResume 마다 겹쳐 묻지 않게 */
    private var checking = false

    /** 이번 실행에서 업데이트 창을 이미 띄웠는가 — 사용자가 닫았을 때 같은 실행에서 반복하지 않는다 */
    private var flowShown = false

    /** 다 내려받은 뒤 `다시 시작` 스낵바를 이미 띄웠는가 */
    private var restartShown = false

    /**
     * 새 버전이 있는지 확인한다 — 결과에 따라 업데이트 창을 띄우거나 `다시 시작` 을 권한다.
     * [launcher] 는 MainActivity 가 등록한 `StartIntentSenderForResult` 런처다.
     */
    fun check(activity: AppCompatActivity, launcher: ActivityResultLauncher<IntentSenderRequest>) {
        // 디버그 빌드와 단위 테스트(Robolectric)에서는 Play 스토어를 건드리지 않는다
        if (BuildConfig.DEBUG) return
        if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) return
        if (checking || activity.isFinishing) return
        checking = true
        runCatching {
            val manager = AppUpdateManagerFactory.create(activity)
            manager.appUpdateInfo.addOnCompleteListener { task ->
                checking = false
                if (!task.isSuccessful) {
                    // Play 스토어가 없거나(에뮬레이터·직접 설치) 네트워크가 없으면 여기로 온다 — 그냥 넘어간다
                    Log.w(TAG, "업데이트 정보를 받지 못했다", task.exception)
                    return@addOnCompleteListener
                }
                val info = task.result ?: return@addOnCompleteListener
                val availability = info.updateAvailability()
                val step = UpdateFlow.step(
                    updateAvailable = availability == UpdateAvailability.UPDATE_AVAILABLE,
                    flexibleAllowed = runCatching { info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) }
                        .getOrDefault(false),
                    inProgress = availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                )
                when (step) {
                    UpdateFlow.Step.START_FLEXIBLE -> {
                        if (flowShown || activity.isFinishing) return@addOnCompleteListener
                        flowShown = true
                        // app-update-ktx 2.1.0 은 AppUpdateInfo.intentSender() 대신 이 런처 판 API 로 창을 띄운다
                        val started = runCatching {
                            manager.startUpdateFlowForResult(
                                info,
                                launcher,
                                AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()
                            )
                        }.getOrElse { e ->
                            Log.w(TAG, "업데이트 창을 띄우지 못했다", e)
                            false
                        }
                        if (!started) flowShown = false
                    }
                    UpdateFlow.Step.PROMPT_RESTART -> promptRestart(activity)
                    UpdateFlow.Step.NONE -> Unit
                }
            }
        }.onFailure { e ->
            checking = false
            Log.w(TAG, "인앱 업데이트를 쓸 수 없다", e)
        }
    }

    /**
     * 업데이트 창의 결과.
     *  · RESULT_OK — 사용자가 [지금 업데이트]를 눌렀다. 내려받기가 끝나면 다시 시작을 권한다.
     *  · 그 밖 — 닫았다. 이번 실행에서는 다시 띄우지 않는다(다음 실행에서 다시 확인).
     */
    fun onFlowResult(activity: AppCompatActivity, resultCode: Int) {
        if (resultCode == Activity.RESULT_OK) promptRestart(activity)
    }

    /** 화면 아래 스낵바 — `다시 시작` 을 누르면 새 버전으로 다시 시작한다 */
    fun promptRestart(activity: AppCompatActivity) {
        if (activity.isFinishing || restartShown) return
        restartShown = true
        runCatching {
            val root = activity.findViewById<View>(android.R.id.content) ?: return@runCatching
            Snackbar.make(root, R.string.update_ready, Snackbar.LENGTH_INDEFINITE)
                .setAction(R.string.update_restart) { complete(activity) }
                .show()
        }.onFailure { e ->
            restartShown = false
            Log.w(TAG, "다시 시작 안내를 띄우지 못했다", e)
        }
    }

    /** 유연한 업데이트 완료 — Play 가 앱을 새 버전으로 다시 시작한다 */
    private fun complete(activity: AppCompatActivity) {
        runCatching {
            val manager = AppUpdateManagerFactory.create(activity)
            manager.completeUpdate().addOnFailureListener { e ->
                Log.w(TAG, "업데이트를 적용하지 못했다", e)
                runCatching { ActivityCompat.finishAffinity(activity) }
            }
        }.onFailure { e ->
            Log.w(TAG, "업데이트 적용 요청 실패", e)
            runCatching { ActivityCompat.finishAffinity(activity) }
        }
    }

    /** 테스트용 — 정적 상태를 처음으로 되돌린다 */
    internal fun resetForTest() {
        checking = false
        flowShown = false
        restartShown = false
    }
}

/**
 * 인앱 업데이트 판단 — Play Core 값으로 바꾸기만 하는 순수 함수라 JVM 단위 테스트로 고정한다.
 */
object UpdateFlow {

    enum class Step { NONE, START_FLEXIBLE, PROMPT_RESTART }

    /**
     *  · [inProgress] — 유연한 업데이트를 받는 중/다 받았다 → 다시 시작을 권한다.
     *  · [updateAvailable] + [flexibleAllowed] — 새 버전이 있고 유연한 업데이트가 허용된다 → 업데이트 창을 띄운다.
     *  · 그 밖(최신이거나 즉시(Immediate) 업데이트만 허용 등) → 아무것도 하지 않는다.
     */
    fun step(updateAvailable: Boolean, flexibleAllowed: Boolean, inProgress: Boolean): Step = when {
        inProgress -> Step.PROMPT_RESTART
        updateAvailable && flexibleAllowed -> Step.START_FLEXIBLE
        else -> Step.NONE
    }
}
