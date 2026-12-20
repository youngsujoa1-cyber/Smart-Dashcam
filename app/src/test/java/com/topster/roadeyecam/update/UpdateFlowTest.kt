package com.topster.roadeyecam.update

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v1.3.2 — 인앱 업데이트 판단표.
 *
 * Play Core 가 준 값(새 버전 있음 / 유연한 업데이트 허용 / 받는 중)을 그대로 넣어
 * 세 가지 결론으로만 나뉘는지 고정한다. 잘못 나뉘면 사용자가 업데이트 창을 못 보거나,
 * 이미 받은 업데이트를 다시 받게 된다.
 */
class UpdateFlowTest {

    @Test
    fun newVersionWithFlexible_startsFlexibleFlow() {
        assertEquals(
            UpdateFlow.Step.START_FLEXIBLE,
            UpdateFlow.step(updateAvailable = true, flexibleAllowed = true, inProgress = false)
        )
    }

    @Test
    fun alreadyDownloading_promptsRestart() {
        assertEquals(
            UpdateFlow.Step.PROMPT_RESTART,
            UpdateFlow.step(updateAvailable = false, flexibleAllowed = false, inProgress = true)
        )
    }

    @Test
    fun inProgressWins_overNewVersion() {
        // 받는 중인데 다시 창을 띄우면 같은 다운로드를 두 번 시작하게 된다 — 다시 시작 안내가 먼저다
        assertEquals(
            UpdateFlow.Step.PROMPT_RESTART,
            UpdateFlow.step(updateAvailable = true, flexibleAllowed = true, inProgress = true)
        )
    }

    @Test
    fun upToDate_doesNothing() {
        assertEquals(
            UpdateFlow.Step.NONE,
            UpdateFlow.step(updateAvailable = false, flexibleAllowed = false, inProgress = false)
        )
    }

    @Test
    fun immediateOnlyUpdate_doesNothing() {
        // 즉시(Immediate) 업데이트만 허용된 경우 — 이 앱은 녹화를 멈추지 않는 유연한 방식만 쓴다
        assertEquals(
            UpdateFlow.Step.NONE,
            UpdateFlow.step(updateAvailable = true, flexibleAllowed = false, inProgress = false)
        )
    }

    @Test
    fun flexibleAllowedWithoutNewVersion_doesNothing() {
        assertEquals(
            UpdateFlow.Step.NONE,
            UpdateFlow.step(updateAvailable = false, flexibleAllowed = true, inProgress = false)
        )
    }
}
