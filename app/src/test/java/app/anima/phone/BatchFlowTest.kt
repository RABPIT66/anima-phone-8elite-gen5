package app.anima.phone

import android.content.Intent
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.anima.phone.FakeWakaaka.Companion.GIRL
import app.anima.phone.backend.FakeScenario
import app.anima.phone.gen.GenState
import app.anima.phone.gen.GenerationService
import java.io.File
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** 여러 장 만들기와 대기열을 화면에서 쓰기 */
class BatchFlowTest : AppTest() {
    private val server = FakeWakaaka.sample().also { TestApplication.wakaaka = it.url } // 앱은 @Before보다 먼저 뜬다

    @After fun close() {
        server.close()
        TestApplication.wakaaka = TestApplication.NOWHERE
    }

    private val queue get() = app.controller.queue.value
    private val now get() = (app.controller.state.value as GenState.Running).job
    private val waiting get() = queue.batches.flatMap { it.jobs }
    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }
    private fun write(text: String) {
        clearPromptChips()
        inputPrompt(text, replace = true, closeAfter = true)
    }
    private fun finish() {
        waitFor("완성") { app.controller.state.value is GenState.Done }
        waitFor("결과 그림") { showsTag("result") }
    }

    @Test fun `연속 클릭으로 장마다 와일드카드를 새로 뽑아 이어서 만든다`() {
        write("\${w:$GIRL}, {smile|frown|wink|blush}, {standing|sitting|running|lying}")
        assertFalse("'1장' 버튼은 제거됐다", showsTag("count"))
        screenshot(activity, "80_count_one")
        tap("generate")
        waitFor("시작") { app.controller.state.value is GenState.Running }
        compose.onNodeWithTag("generate").assertTextContains("추가 생성", substring = true)
        assertTrue("미리보기 버튼이 표시된다", showsTag("previewToggle"))
        // 연속 클릭으로 3장을 더 대기열에 추가 (총 4장)
        repeat(3) {
            waitFor("추가 생성 버튼") { showsTag("generate") }
            tap("generate")
        }
        waitFor("대기열 반영") { waiting.size == 3 }
        assertTrue("와일드카드 묶음을 받아 펼친다", server.asked("/bundle") >= 1)
        val all = listOf(now) + waiting
        assertEquals(4, all.size)
        assertEquals("시드가 모두 다르다", 4, all.map { it.request.seed }.toSet().size)
        assertTrue("뽑힌 글이 다르다", all.map { it.request.prompt }.toSet().size > 1)
        assertTrue(all.none { '$' in it.request.prompt || '{' in it.request.prompt })
        assertTrue(shows("4장 중 1번째"))
        waitFor("둘째 장") { queue.started == 2 }
        settle(3000)
        screenshot(activity, "83_batch_running")
        finish()
        assertEquals(all.map { it.request.prompt }.reversed(), app.history.entries.value.map { it.info.prompt })
        assertEquals(1, app.history.entries.value.map { it.info.source!!.prompt }.toSet().size)
    }

    @Test fun `시드를 고정하면 하단에 표시되고 대기열을 취소하거나 건너뛸 수 있다`() {
        generateToEnd()
        tap("seedFooter")
        val seed = app.drafts.load().seedText.toLong()
        assertTrue("하단 시드 표기에 고정 표시", shows("시드: $seed (고정)"))
        tap("generate")
        tap("generate")
        tap("generate")
        assertEquals(3, (listOf(now) + waiting).size)
        compose.onNodeWithTag("cancel").assertContentDescriptionEquals("모두 취소")
        tap("skip")
        waitFor("다음 장") { queue.started == 2 && !(app.controller.state.value as GenState.Running).cancelling }
        tap("cancel")
        waitFor("멈춤") { app.controller.state.value is GenState.Idle }
        assertEquals(1, app.history.entries.value.size)
    }

    @Test fun `그리는 동안 화면 전환 없이 다른 그림을 더하고 뺀다`() {
        startGenerating("first")
        compose.onNodeWithTag("cancel").assertContentDescriptionEquals("취소")
        assertTrue("1장만 생성해도 진행 오버레이가 표시된다", showsTag("runningQueueOverlay") && showsTag("activeGenOverlayRow"))
        assertFalse("한 장이면 대기열을 보이지 않는다", showsTag("queue") || showsTag("skip"))
        // 생성 중에도 화면이 전환되지 않고 추가 생성·미리보기 버튼이 그대로 남아 있다
        write("second")
        compose.onNodeWithTag("generate").assertTextContains("추가 생성", substring = true)
        screenshot(activity, "84_adding")
        tap("generate")
        tap("generate")
        assertTrue(shows("대기열에 1장을 넣었습니다"))
        assertEquals("first", now.request.prompt)
        assertEquals(listOf("second", "second"), waiting.map { it.request.prompt })

        // 좌측 태그 서랍을 열었다가 뒤로 가면 서랍만 닫히고 앱 종료 경고는 뜨지 않는다
        tap("openTagDrawer")
        waitFor("좌측 태그 서랍") { showsTag("leftTagDrawer") }
        activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertFalse("뒤로 가면 서랍만 닫힌다", showsTag("leftTagDrawer") || shows("나가려면 한 번 더"))
        write("third")
        tap("generate")
        assertEquals(3, compose.onAllNodesWithTag("batch").fetchSemanticsNodes().size)
        compose.mainClock.advanceTimeBy(5000)
        settle()
        screenshot(activity, "85_queue")
        // 앞의 second 두 배치를 제거하면 third만 남는다
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("대기열에서 빼기"))[0].performClick()
        settle()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("대기열에서 빼기"))[0].performClick()
        settle()
        assertEquals(listOf("third"), waiting.map { it.request.prompt })
        finish()
        assertEquals(listOf("third", "first"), app.history.entries.value.map { it.info.prompt })
    }

    @Test fun `와일드카드를 받는 사이에 앞 그림이 끝나도 이어서 만든다`() {
        startGenerating("first")
        write("\${w:$GIRL}")
        val hold = CountDownLatch(1)
        server.hold = hold
        tap("generate")
        waitFor("첫 그림") { app.controller.state.value is GenState.Done }
        settle()
        assertTrue(showsTag("cancelFilling"))
        hold.countDown()
        waitFor("이어서 시작") { app.controller.state.value is GenState.Running }
        assertTrue(now.request.prompt.startsWith("1girl"))
    }

    @Test fun `기다리는 그림의 참조는 지우지 않고 그리는 중에는 고르지 못한다`() {
        write("with reference")
        pickReference(0)
        closeTagDrawer()
        val file = File(app.drafts.load().references.single().image.path!!)
        tap("generate")
        tap("generate")
        openReferencesTab()
        while (shadowOf(activity).nextStartedActivity != null) Unit
        compose.onNodeWithTag("reference0").performScrollTo().performClick()
        settle()
        assertNull("그리는 중에 창을 띄우면 앱이 종료될 수 있다", shadowOf(activity).nextStartedActivityForResult)
        assertTrue(shows("그리는 중에는 파일을 고를 수 없습니다"))
        compose.mainClock.advanceTimeBy(5000) // 알림 글이 지우기 단추를 덮고 있다
        settle()
        assertFalse(shows("그리는 중에는 파일을 고를 수 없습니다"))
        assertTrue("아직 그리는 중", app.controller.active)
        compose.onNodeWithContentDescription("참조 그림 1 지우기").performScrollTo().performClick()
        settle()
        assertTrue(app.drafts.load().references.isEmpty())
        assertTrue(file.exists())
        closeTagDrawer()
        finish()
        assertEquals("둘 다 참조를 읽었다", 2, app.history.entries.value.size)
    }

    @Test fun `거듭 실패하면 남겨 두고 이어서 만들거나 비운다`() {
        choose(FakeScenario.LOW_MEMORY)
        write("a cat")
        repeat(4) { tap("generate") }
        waitFor("멈춤") { app.controller.state.value is GenState.Failed }
        settle()
        assertTrue(shows("기다리던 그림 2장"))
        screenshot(activity, "86_stopped")
        choose(FakeScenario.NORMAL)
        assertTrue("상황을 바꿔도 남아 있다", shows("기다리던 그림 2장"))
        tapText("이어서 만들기")
        finish()
        assertEquals(2, app.history.entries.value.size)
        assertFalse(showsTag("stopped"))

        choose(FakeScenario.LOW_MEMORY)
        repeat(3) { tap("generate") }
        waitFor("멈춤") { app.controller.state.value is GenState.Failed }
        settle()
        tap("clearQueue")
        assertFalse(showsTag("stopped"))
        compose.onNodeWithTag("generate").assertIsEnabled()
    }

    @Test fun `화면이 없어도 서비스가 끝까지 붙잡고 한 번만 알린다`() {
        write("a cat")
        repeat(3) { tap("generate") }
        val service = Robolectric.buildService(GenerationService::class.java, Intent()).create().startCommand(0, 1)
        settle(2000)
        val manager = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        fun title(id: Int) = manager.getNotification(id)?.extras?.getString(android.app.Notification.EXTRA_TITLE)
        assertEquals("그림 만드는 중 (1/3)", title(GenerationService.PROGRESS_ID))
        assertEquals("모두 취소", manager.getNotification(GenerationService.PROGRESS_ID).actions.single().title)
        val controller = app.controller
        val application = app
        compose.activityRule.scenario.close()
        repeat(3000) {
            if (controller.active) {
                assertFalse("그리는 동안에는 멈추지 않는다", shadowOf(service.get()).isStoppedBySelf)
                assertNull(title(GenerationService.RESULT_ID))
                advance(100)
                Thread.sleep(3)
            }
        }
        assertEquals(3, application.history.entries.value.size)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertEquals("그림 3장이 완성됐습니다", title(GenerationService.RESULT_ID))
        service.destroy()
    }
}
