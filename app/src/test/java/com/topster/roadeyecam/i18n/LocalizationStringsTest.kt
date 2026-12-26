package com.topster.roadeyecam.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * v1.3.3 — 14개 언어 리소스 일관성 검사.
 *
 * 갤러리 토스트가 한국어로만 하드코딩돼 있던 것을 14개 언어 리소스로 옮긴 뒤,
 * 앞으로 새 문자열을 추가할 때 한 언어라도 빠지거나(%1$d 같은 서식 인자 개수가
 * 달라져 앱이 죽을 수 있음) 하는 일을 빌드 단계에서 잡는다.
 *
 * 기본 `values/strings.xml` 의 모든 키(브랜드명 `app_name` 제외 — 번역하지 않는다)가
 * 각 `values-<언어>/strings.xml` 에 같은 이름·같은 서식 인자로 있는지 확인한다.
 */
class LocalizationStringsTest {

    private val resDir: File = listOf(
        File("src/main/res"),
        File("app/src/main/res")
    ).firstOrNull { it.isDirectory }
        ?: error("strings.xml 리소스 폴더를 찾지 못했다")

    private fun stringsOf(dir: File): Map<String, String> {
        val xml = File(dir, "strings.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as org.w3c.dom.Element
            map[el.getAttribute("name")] = el.textContent ?: ""
        }
        return map
    }

    /** `%1$d` · `%2$s` 같은 위치 서식 인자만 뽑는다. */
    private fun formatArgs(text: String): List<String> =
        Regex("""%(\d+)\${'$'}[a-zA-Z]""").findAll(text).map { it.value }.sorted().toList()

    private val localeDirs: List<File>
        get() = resDir.listFiles { f ->
            f.isDirectory && f.name.startsWith("values-")
        }?.sortedBy { it.name } ?: emptyList()

    @Test
    fun allFourteenLocalesPresent() {
        // 한국어(기본 values) + 13개 번역 = 14개 언어
        assertEquals(13, localeDirs.size)
    }

    @Test
    fun everyLocaleHasTheSameStringKeys() {
        val base = stringsOf(File(resDir, "values"))
        val expected = base.keys - "app_name"
        localeDirs.forEach { dir ->
            val translated = stringsOf(dir).keys - "app_name"
            assertEquals("${dir.name} 문자열 키", expected, translated)
        }
    }

    @Test
    fun formatArgumentsMatchBaseLocale() {
        val base = stringsOf(File(resDir, "values"))
        localeDirs.forEach { dir ->
            val translated = stringsOf(dir)
            base.forEach { (key, baseText) ->
                val translation = translated[key] ?: return@forEach
                assertEquals(
                    "${dir.name}/${key} 서식 인자",
                    formatArgs(baseText),
                    formatArgs(translation)
                )
            }
        }
    }

    @Test
    fun galleryToastStringsExistInEveryLocale() {
        val keys = listOf(
            "gallery_play_error",
            "toast_lock_state_failed",
            "toast_lock_done",
            "toast_unlock_done",
            "toast_delete_failed"
        )
        val base = stringsOf(File(resDir, "values"))
        keys.forEach { key ->
            assertTrue("기본 strings.xml 에 $key 없음", base.containsKey(key))
        }
        localeDirs.forEach { dir ->
            val translated = stringsOf(dir)
            keys.forEach { key ->
                assertTrue(
                    "${dir.name}/strings.xml 에 $key 없음",
                    !translated[key].isNullOrBlank()
                )
            }
        }
    }

    @Test
    fun errorMessageStringsExistInEveryLocale() {
        // v1.3.4 — 서비스·카메라·녹화 오류 토스트를 14개 언어 리소스로 옮긴 키
        val keys = listOf(
            "error_unknown",
            "error_foreground_start_failed",
            "error_camera_not_ready",
            "error_start_recording_failed",
            "error_save_failed_code",
            "error_camera_start_failed",
            "error_preview_failed"
        )
        val base = stringsOf(File(resDir, "values"))
        keys.forEach { key ->
            assertTrue("기본 strings.xml 에 $key 없음", !base[key].isNullOrBlank())
        }
        localeDirs.forEach { dir ->
            val translated = stringsOf(dir)
            keys.forEach { key ->
                assertTrue(
                    "${dir.name}/strings.xml 에 $key 없음",
                    !translated[key].isNullOrBlank()
                )
            }
        }
    }
}
