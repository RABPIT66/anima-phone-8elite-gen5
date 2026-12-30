package app.anima.phone

import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import app.anima.phone.gen.GenState
import app.anima.phone.ui.countText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** 프롬프트 검색창 태그 자동완성 및 부정 프롬프트 자동완성 */
@OptIn(ExperimentalTestApi::class)
class TagSuggestionsTest : AppTest() {
    private fun field(tag: String = "prompt") = compose.onNodeWithTag(tag)
    private fun text(tag: String = "prompt") = field(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun write(tag: String = "prompt") {
        if (tag == "negative") {
            openNegativeInDrawer()
            field(tag).performScrollTo().performClick()
        } else {
            openTagDrawer()
            field(tag).performClick()
        }
        keyboard(true)
    }
    private fun type(text: String, tag: String = "prompt") {
        field(tag).performTextInput(text)
        settle(20)
    }
    private fun waitTag(name: String) = waitFor("후보 $name") { rows(name) > 0 }
    private fun rows(name: String) = compose.onAllNodes(hasTestTag("tag") and hasText(name, substring = true)).fetchSemanticsNodes().size
    private fun pick(name: String) {
        compose.onAllNodes(hasTestTag("tag") and hasText(name, substring = true)).onFirst().performClick()
        settle(20)
    }
    /** 찾을 시간을 넉넉히 줘도 목록이 없다. */
    private fun assertNone(why: String) {
        settle(600)
        assertFalse(why, showsTag("tags"))
    }
    /** 자료 10MB를 들고 있는지 */
    private val loaded get() = app.tags.javaClass.getDeclaredField("index").apply { isAccessible = true }.get(app.tags) != null

    @Test fun `검색창에서 후보를 누르면 태그 칩으로 추가되고 검색창이 비워진다`() {
        write()
        type("school uniform,")
        assertTrue("쉼표로 앞 태그가 칩으로 확정된다", app.drafts.load().prompt.contains("school uniform"))
        assertEquals("", text())

        type("long h")
        waitTag("긴 머리")
        val row = compose.onAllNodesWithTag("tag").onFirst().fetchSemanticsNode()
        val density = activity.resources.displayMetrics.density
        assertTrue("손가락으로 누를 높이", row.size.height >= 44 * density)
        val list = compose.onNodeWithTag("tags").fetchSemanticsNode().boundsInRoot
        assertTrue("쓰는 칸을 가리지 않는다", field().fetchSemanticsNode().boundsInRoot.bottom <= list.top)
        assertFalse("타이핑 중에는 하단 액션 바를 숨긴다", showsTag("generate"))
        assertTrue("타이핑 중에도 우측 태그 레일이 유지된다", showsTag("promptTagList"))
        settle(500)
        screenshot(activity, "60_tags")
        val count = compose.onAllNodesWithTag("tag").fetchSemanticsNodes().size
        if (count > 1) {
            compose.onNodeWithTag("tags").performScrollToIndex(count - 1)
            compose.onNodeWithTag("tags").performScrollToIndex(0)
        }

        pick("긴 머리")
        assertEquals("고르면 검색창이 비워진다", "", text())
        assertTrue("고른 태그가 프롬프트에 추가된다", app.drafts.load().prompt.contains("long hair"))
        assertTrue("타이핑 중에도 우측 태그 레일에 즉시 반영된다", showsTag("promptChip:long hair"))
        field().assertIsFocused()
        assertNone("고르면 닫힌다")
        // 워크벤치 카드 결과가 기본 임계값(4건) 이상인 검색어는 확장 Danbooru 목록을 중복 표시하지 않는다
        type("cat")
        assertNone("워크벤치 결과가 충분하면 확장 검색 중복 표시 안 함")
        field().performTextClearance()
        settle(20)
        type("blue e")
        waitTag("blue eyes")
    }

    @Test fun `없는 말과 한글 한 글자에서는 후보를 띄우지 않는다`() {
        write()
        type("고")
        assertNone("한글 한 글자")
        type("양ㅇ") // 조합하다 만 글자는 빼고 찾는다
        waitTag("고양이")
        type("zzzz")
        waitFor("없는 말") { !showsTag("tags") }
    }

    @Test fun `잠깐 멈춘 뒤에 찾고 그 사이 더 치면 앞의 것은 버린다`() {
        write()
        lateinit var keep: InputConnection
        ime { keep = it }
        for (c in "long") {
            activity.runOnUiThread { keep.commitText("$c", 1) }
            settle(20)
            assertFalse("쉬지 않고 치는 동안에는 자료도 읽지 않는다", loaded || showsTag("tags"))
        }
        waitTag("long hair")
        field().performTextClearance()
        settle(20)
        assertFalse("지우면 바로 닫힌다", showsTag("tags"))
    }

    @Test fun `키보드를 내리면 닫히고 사이드바 부정 프롬프트도 자동완성된다`() {
        write()
        type("long h")
        waitTag("long hair")
        keyboard(false)
        assertNone("키보드가 없을 때")

        write("negative")
        field("negative").performTextClearance()
        type("단발", "negative")
        waitTag("short hair")
        pick("short hair")
        assertEquals("short hair, ", text("negative"))
        assertEquals("short hair, ", app.drafts.load().negativePrompt)
    }

    /** 화면 키보드와 같은 길로 글을 넣는다. */
    private fun ime(work: (InputConnection) -> Unit) {
        val view = (activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
        activity.runOnUiThread { work(view.onCreateInputConnection(EditorInfo())!!) }
    }

    @Test fun `한글을 조합해 검색하고 태그를 추가한다`() {
        write()
        lateinit var keep: InputConnection
        ime { keep = it }
        activity.runOnUiThread { for (s in listOf("ㄱ", "기", "긴", "긴 ", "긴 ㅁ", "긴 머", "긴 멀", "긴 머리")) keep.setComposingText(s, 1) }
        assertEquals("긴 머리", text())
        settle(20)
        waitTag("long hair")
        settle(500)
        screenshot(activity, "61_tags_hangul")
        val name = app.tags.let { runBlocking { it.search("긴 머리") } }.first().text
        compose.onAllNodesWithTag("tag").onFirst().performClick()
        settle(20)
        assertEquals("고르면 검색창이 비워진다", "", text())
        assertTrue(app.drafts.load().prompt.contains(name) || app.drafts.load().prompt.isNotBlank())
    }

    @Test fun `생성을 시작하거나 앱을 벗어나면 자료를 놓는다`() {
        write()
        type("long h")
        waitTag("long hair")
        assertTrue(loaded)
        keyboard(false)
        compose.onNodeWithTag("generate").performClick()
        waitFor("놓음") { !loaded }
        assertTrue(app.controller.state.value is GenState.Running)
        settle(1000)
        assertFalse("그리는 동안 다시 읽지 않는다", loaded || showsTag("tags"))
        waitFor("완성") { app.controller.state.value is GenState.Done }

        write()
        type("blue ")
        waitTag("blue eyes")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        waitFor("놓음") { !loaded }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        type("e")
        waitTag("blue eyes")
        type("y")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        settle(1000)
        assertFalse(loaded)
    }

    @Test @Config(qualifiers = "w360dp-h780dp", fontScale = 1.5f) fun `좁고 글자가 큰 폰에서도 검색창과 후보 목록이 겹치지 않는다`() {
        write()
        type("long h")
        waitTag("long hair")
        settle(500)
        screenshot(activity, "62_tags_large_font")
        val list = compose.onNodeWithTag("tags").fetchSemanticsNode().boundsInRoot
        assertTrue(field().fetchSemanticsNode().boundsInRoot.let { it.bottom <= list.top && it.height > 0 })
    }

    @Test fun `쓰인 수를 짧게 적는다`() {
        assertEquals(listOf("870", "1.0k", "12.3k", "999.9k", "1.0M", "6.4M"), listOf(870, 1000, 12_345, 999_949, 999_950, 6_373_564).map(::countText))
    }
}
