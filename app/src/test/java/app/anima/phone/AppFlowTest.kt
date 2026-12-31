package app.anima.phone

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.anima.phone.backend.AnimaBackend
import app.anima.phone.backend.Capabilities
import app.anima.phone.backend.FakeBackend
import app.anima.phone.backend.FakeScenario
import app.anima.phone.backend.GenEvent
import app.anima.phone.backend.GenRequest
import app.anima.phone.backend.LoraInfo
import app.anima.phone.backend.Plan
import app.anima.phone.backend.RefMode
import app.anima.phone.data.WorkbenchDictionary
import app.anima.phone.gen.GenState
import app.anima.phone.gen.GenerationService
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 앱을 통째로 띄워 사람이 누르듯 써 보는 데 필요한 도구 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class)
abstract class AppTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    protected lateinit var gallery: FakeGallery
    protected val activity get() = compose.activity
    protected val app get() = activity.application as TestApplication
    protected val fake get() = app.backend as FakeBackend
    protected val refImage = fileUri(File("src/debug/assets/fake/pc_boy.png"))

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeGallery::class.java, MediaStore.AUTHORITY)
        settle()
    }

    protected fun settle(millis: Long = 300) {
        advance(millis)
        compose.waitForIdle()
    }

    /** 가짜 시계는 순식간에 가므로, 그림 저장 같은 실제 일을 기다리려면 한도는 실제 시간으로 재야 한다. */
    protected fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 30_000_000_000
        while (!condition()) {
            assertTrue("기다렸지만 안 됨: $what (상태 ${app.controller.state.value})", System.nanoTime() < deadline)
            settle(100)
        }
    }

    /** 옆으로 넘겨 보기는 이웃한 장을 화면에 놓지 않은 채 미리 만들어 둔다. 그것은 보이는 것이 아니다. */
    protected val placed = SemanticsMatcher("화면에 놓임") { it.layoutInfo.isPlaced }
    protected fun shows(text: String) =
        compose.onAllNodes(hasText(text, substring = true) and placed).fetchSemanticsNodes().isNotEmpty()
    protected fun showsTag(tag: String) = compose.onAllNodes(hasTestTag(tag) and placed).fetchSemanticsNodes().isNotEmpty()
    protected fun tapText(text: String) {
        if (text == "이전 결과" && showsTag("openHistory")) {
            compose.onNodeWithTag("openHistory").performClick()
            settle()
            return
        }
        compose.onNode(hasText(text) and placed).performClick().also { settle() }
    }

    protected fun openTagDrawer() {
        closeDrawer()
        if (!showsTag("leftTagDrawer")) {
            compose.onNodeWithTag("openTagDrawer").performClick()
            waitFor("좌측 태그 서랍") { showsTag("leftTagDrawer") }
        }
        if (!showsTag("prompt") && showsTag("drawerTab:CATALOG")) {
            compose.onNodeWithTag("drawerTab:CATALOG").performClick()
        }
        waitFor("태그 검색창") { showsTag("prompt") }
    }

    protected fun closeTagDrawer() {
        if (showsTag("leftTagDrawer") && showsTag("closeTagDrawer")) {
            compose.onNodeWithTag("closeTagDrawer").performClick()
            waitFor("좌측 태그 서랍 닫힘") { !showsTag("leftTagDrawer") }
        }
    }

    protected fun inputPrompt(text: String, replace: Boolean = false, closeAfter: Boolean = true) {
        openTagDrawer()
        if (replace) compose.onNodeWithTag("prompt").performTextReplacement(text)
        else compose.onNodeWithTag("prompt").performTextInput(text)
        settle()
        if (closeAfter) closeTagDrawer()
    }

    protected fun isDrawerOpen(): Boolean {
        val node = compose.onAllNodes(hasTestTag("settingsDrawer")).fetchSemanticsNodes().singleOrNull() ?: return false
        return node.config.getOrElse(SemanticsProperties.StateDescription) { "closed" } == "open"
    }

    protected fun openDrawer() {
        if (!isDrawerOpen()) {
            compose.onNodeWithTag("openSettings").performClick()
            waitFor("통합 설정 열림") { isDrawerOpen() }
        }
    }

    protected fun closeDrawer() {
        if (isDrawerOpen()) {
            compose.onNodeWithTag("closeDrawer").performClick()
            waitFor("사이드바 닫힘") { !isDrawerOpen() }
        }
    }

    protected fun choose(scenario: FakeScenario) {
        closeDrawer()
        compose.onNodeWithText("시험용", substring = true).performClick()
        settle()
        compose.onNodeWithText(scenario.label).performScrollTo().performClick()
        settle()
    }

    protected fun openNegativeInDrawer() {
        openDrawer()
        if (!showsTag("negative")) {
            compose.onNodeWithTag("toggleNegativeDrawer").performScrollTo().performClick()
            settle()
        }
    }

    protected fun openLatestDetailViaHistory() {
        closeDrawer()
        tapText("이전 결과")
        waitFor("섬네일") { showsTag("thumb") }
        compose.onAllNodesWithTag("thumb").onFirst().performClick()
        settle()
        waitFor("한 장 보기") { showsTag("detail") }
    }

    protected fun clearPromptChips() {
        val current = app.drafts.load().prompt
        if (current.isNotBlank()) {
            val tokens = WorkbenchDictionary.splitPromptTokens(current)
            if (tokens.size == 1 && showsTag("promptChip:${tokens.first()}")) {
                compose.onNodeWithTag("promptChip:${tokens.first()}").performTouchInput { longClick() }
                settle()
            } else if (showsTag("clearPromptTags")) {
                compose.onNodeWithTag("clearPromptTags").performClick()
                settle()
                if (showsTag("confirmClearPromptTags")) {
                    compose.onNodeWithTag("confirmClearPromptTags").performClick()
                    settle()
                }
            }
        }
    }

    protected fun startGenerating(prompt: String = "1girl, silver hair, school uniform, cherry blossoms, smile") {
        closeDrawer()
        clearPromptChips()
        inputPrompt(prompt, replace = true, closeAfter = true)
        compose.onNodeWithTag("generate").assertIsEnabled().performClick()
        settle()
    }

    protected fun generateToEnd() {
        startGenerating()
        waitFor("생성 완료") { app.controller.state.value is GenState.Done }
        waitFor("결과 그림") { showsTag("result") }
    }

    /** 화면 키보드가 [height]dp만큼 올라온 것으로 한다. */
    protected fun keyboard(visible: Boolean, height: Int = 300) {
        val type = android.view.WindowInsets.Type.ime()
        val bottom = if (visible) (height * activity.resources.displayMetrics.density).toInt() else 0
        val insets = android.view.WindowInsets.Builder().setInsets(type, android.graphics.Insets.of(0, 0, 0, bottom)).setVisible(type, visible).build()
        activity.runOnUiThread { activity.window.decorView.dispatchApplyWindowInsets(insets) }
        settle()
    }

    /** 시스템 선택기가 [result]를 돌려준 것으로 한다. */
    protected fun answerPicker(action: String, result: Uri) {
        val started = shadowOf(activity).nextStartedActivityForResult
        assertEquals(action, started.intent.action)
        shadowOf(activity).receiveResult(started.intent, android.app.Activity.RESULT_OK, Intent().setData(result))
        settle()
    }

    protected fun openReferencesTab() {
        openTagDrawer()
        compose.onNodeWithTag("drawerTab:REFERENCES").performClick()
        waitFor("참조 탭") { showsTag("drawerReferences") }
    }

    /** 빈칸 [tapped]를 눌러 넣고, [slot]번째 자리에 그림이 뜰 때까지 기다린다. */
    protected fun pickReference(slot: Int, name: String = "pc_boy", tapped: Int = slot) {
        openReferencesTab()
        compose.onNodeWithTag("pick$tapped").performScrollTo().performClick()
        settle()
        answerPicker(MediaStore.ACTION_PICK_IMAGES, fileUri(File("src/debug/assets/fake/$name.png")))
        waitFor("섬네일 $slot") {
            compose.onAllNodes(hasContentDescription("고른 참조 그림 ${slot + 1}")).fetchSemanticsNodes().isNotEmpty() // 그림을 다 읽어야 생긴다
        }
    }

    protected fun setMode(slot: Int, label: String) {
        openReferencesTab()
        compose.onNodeWithTag("mode$slot").performScrollTo().performClick()
        settle()
        compose.onNode(hasText(label) and hasClickAction() and hasAnyAncestor(isPopup())).performClick()
        settle()
    }

    protected fun addLora(file: File) {
        openDrawer()
        compose.onNodeWithText("LoRA 파일 추가").performScrollTo().performClick()
        settle()
        answerPicker(Intent.ACTION_OPEN_DOCUMENT, fileUri(file))
    }
}

/** 생성, 취소, 오류, 서비스 */
class AppFlowTest : AppTest() {
    @Test fun `생성부터 진행, 결과, 저장, 이전 결과, 즐겨찾기, 삭제까지`() {
        screenshot(activity, "01_empty")
        compose.onNodeWithTag("generate").assertIsNotEnabled()
        assertTrue(shows("프롬프트를 입력하세요"))

        startGenerating()
        val fractions = mutableListOf<Float>()
        val labels = linkedSetOf<String>()
        while (true) {
            // 있는지 보고 다시 찾으면 그 사이에 그림 저장(실제 IO)이 끝나 사라질 수 있다.
            val node = compose.onAllNodesWithTag("progress").fetchSemanticsNodes().singleOrNull() ?: break
            fractions += (node.config[SemanticsProperties.ProgressBarRangeInfo] as ProgressBarRangeInfo).current
            for (l in listOf("모델 올리기", "3/8", "8/8")) if (shows(l)) labels += l
            if (shows("모델 올리기") && "준비" !in labels && shows("초 지남, 전체 약 ")) { screenshot(activity, "15_loading"); labels += "준비" }
            if ("8/8" in labels && "shot" !in labels) { screenshot(activity, "02_progress"); labels += "shot" }
            settle(200)
        }
        assertTrue("진행 문구: $labels", labels.containsAll(listOf("준비", "모델 올리기", "3/8", "8/8")))
        assertEquals("진행률이 줄지 않는다", fractions.sorted(), fractions)
        assertTrue(fractions.last() > 0.8f)
        waitFor("결과 그림") { showsTag("result") }
        screenshot(activity, "03_result")

        val entry = app.history.entries.value.single()
        assertTrue(app.history.imageFile(entry.id).length() > 100_000)
        assertTrue("생성 소요 시간 범위: ${entry.info.timings.values.sum()}", entry.info.timings.values.sum() in 30_000..45_000)

        compose.onNodeWithTag("overlaySave").performClick()
        settle()
        waitFor("저장 알림") { shows("Anima 앨범에 저장했습니다") }
        val saved = gallery.items.values.single()
        assertEquals("Pictures/Anima", saved.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(0, saved.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        assertArrayEquals(app.history.imageFile(entry.id).readBytes(), saved.file.readBytes())
        assertEquals(1024, BitmapFactory.decodeFile(saved.file.path).width)
        assertFalse("공유 버튼은 완전히 제거됐다", showsTag("overlayShare"))
        assertFalse("소요 시간/페이지 배지는 제거됐다", showsTag("canvasInfoBadge"))

        tapText("이전 결과")
        waitFor("섬네일") { showsTag("thumb") }
        settle(500)
        screenshot(activity, "04_history")
        compose.onNodeWithTag("favHistory:${entry.id}").performClick()
        settle()
        assertTrue("이전 결과 즐겨찾기 토글 반영", app.history.entries.value.single().favorite)
        compose.onNodeWithTag("thumb").performClick()
        waitFor("한 장 보기") { showsTag("detail") }
        screenshot(activity, "05_detail")
        assertTrue(shows(entry.info.seed.toString()))
        assertFalse("상세 화면에도 공유 버튼이 없다", shows("공유"))

        compose.onNodeWithText("삭제").performClick()
        settle()
        assertTrue(shows("이 그림을 삭제할까요?"))
        compose.onAllNodes(hasText("삭제"))[1].performClick()
        waitFor("삭제") { app.history.entries.value.isEmpty() }
        assertFalse(app.history.imageFile(entry.id).exists())
        waitFor("빈 목록 안내") { shows("만든 그림이 여기에 모입니다") }
    }

    @Test fun `취소하면 멈추고 다시 생성할 수 있다`() {
        startGenerating()
        settle(5000)
        assertTrue(showsTag("progress"))
        compose.onNodeWithTag("cancel").performClick()
        waitFor("취소 알림") { shows("생성을 취소했습니다") }
        assertFalse(showsTag("progress"))
        settle(30_000)
        assertTrue("취소한 생성은 결과를 남기지 않는다", app.history.entries.value.isEmpty())
        generateToEnd()
        assertEquals(1, app.history.entries.value.size)
    }

    @Test fun `메모리 부족과 내부 오류는 알린 뒤 다시 할 수 있다`() {
        for ((scenario, title) in listOf(
            FakeScenario.LOW_MEMORY to "메모리가 부족합니다",
            FakeScenario.INTERNAL to "그림을 만들다 오류가 났습니다",
        )) {
            choose(scenario)
            startGenerating()
            waitFor(title) { shows(title) }
            screenshot(activity, "06_${scenario.name.lowercase()}")
            compose.onNodeWithTag("generate").assertIsEnabled().assertTextContains("다시 생성", substring = true)
        }
        choose(FakeScenario.NORMAL)
        generateToEnd()
    }

    @Test fun `모델 파일이 없으면 무엇이 없는지 보이고 막는다`() {
        choose(FakeScenario.MODEL_MISSING)
        waitFor("안내") { shows("p0_512.onnx, p0_1024.onnx 외 ") }
        assertTrue("필요한 용량", shows("4.2GB") || shows("4.3GB"))
        screenshot(activity, "07_model_missing")
        inputPrompt("a")
        compose.onNodeWithTag("generate").assertIsNotEnabled()
        fake.scenario = FakeScenario.NORMAL // 파일을 넣은 셈
        compose.onNodeWithText("다시 확인").performScrollTo().performClick()
        waitFor("풀림") { !showsTag("problem") }
        compose.onNodeWithTag("generate").assertIsEnabled()
    }

    @Test fun `지원하지 않는 기기는 처음부터 막는다`() {
        choose(FakeScenario.UNSUPPORTED_DEVICE)
        waitFor("안내") { showsTag("problem") }
        screenshot(activity, "08_unsupported")
        compose.onNodeWithTag("generate").assertIsNotEnabled()
        assertTrue(shows("스냅드래곤 8 Elite Gen 5"))
    }

    @Test fun `미리보기가 나오고 끝나면 같은 자리에 결과가 들어온다`() {
        startGenerating()
        assertTrue("미리보기 전에는 단계 목록", !showsTag("preview") && shows("마무리"))
        waitFor("첫 스텝") { shows("1/8") }
        assertFalse(showsTag("preview"))
        waitFor("둘째 스텝") { shows("2/8") }
        assertTrue(showsTag("preview"))
        assertFalse("단계 목록 대신 지금 단계만", shows("모델 올리기"))
        assertTrue(shows("그리는 중 2/8") && shows("초 지남, 전체 약 "))
        screenshot(activity, "27_preview_early")
        val spot = compose.onNodeWithTag("preview").fetchSemanticsNode().boundsInRoot
        waitFor("마지막 스텝") { shows("8/8") }
        screenshot(activity, "28_preview_late")
        waitFor("마무리") { shows("마무리") }
        waitFor("결과 그림") {
            assertTrue("그림 자리가 비지 않는다", showsTag("preview") || showsTag("result"))
            showsTag("result")
        }
        assertTrue("결과 캔버스가 화면에 온전히 놓인다", compose.onNodeWithTag("result").fetchSemanticsNode().boundsInRoot.height > 0f)
        assertFalse(showsTag("preview"))
    }

    @Test fun `취소하거나 실패하면 미리보기가 사라진다`() {
        // 첫 생성(완성 이미지 없음)에서는 미리보기가 나왔다가 취소/실패 시 사라진다
        startGenerating()
        waitFor("미리보기") { showsTag("preview") }
        compose.onNodeWithTag("cancel").performClick()
        waitFor("취소") { app.controller.state.value is GenState.Idle }
        settle()
        assertFalse(showsTag("preview"))

        choose(FakeScenario.INTERNAL)
        startGenerating()
        waitFor("미리보기") { showsTag("preview") }
        waitFor("오류") { shows("그림을 만들다 오류가 났습니다") }
        assertFalse(showsTag("preview"))

        // 완성 이미지가 이미 있으면 다음 생성 중·취소 후에도 완성 이미지를 캔버스에 유지한다
        choose(FakeScenario.NORMAL)
        generateToEnd()
        startGenerating()
        assertTrue("다음 생성 중에도 완성 이미지 유지", showsTag("result"))
        compose.onNodeWithTag("cancel").performClick()
        waitFor("취소") { app.controller.state.value is GenState.Idle }
        waitFor("앞서 만든 결과") { showsTag("result") }
    }

    @Test fun `그리는 동안에만 화면을 켜 두고 중단될 수 있다고 알린다`() {
        fun keepsOn(v: android.view.View = activity.window.decorView): Boolean =
            v.keepScreenOn || v is android.view.ViewGroup && (0 until v.childCount).any { keepsOn(v.getChildAt(it)) }
        assertFalse(keepsOn())
        startGenerating()
        assertTrue(keepsOn())
        assertTrue(shows("백그라운드에서도 그림 생성이 계속됩니다"))
        tapText("이전 결과")
        assertTrue("다른 화면을 볼 때도", keepsOn())
        activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        compose.onNodeWithTag("cancel").performClick()
        waitFor("취소") { app.controller.state.value !is GenState.Running }
        settle()
        assertFalse(keepsOn())
        generateToEnd()
        assertFalse(keepsOn())
    }

    @Test fun `메인 화면 뒤로 가기는 종료 확인 창을 띄워 실수 종료를 막는다`() {
        val dispatcher = activity.onBackPressedDispatcher
        fun back() { activity.runOnUiThread { dispatcher.onBackPressed() }; settle() }

        // 유휴 상태에서도 뒤로 가기 시 종료 확인 창이 뜬다
        back()
        waitFor("종료 확인 창") { showsTag("exitConfirmDialog") }
        compose.onNodeWithTag("cancelExitApp").performClick()
        settle()
        assertFalse(showsTag("exitConfirmDialog"))
        assertFalse(activity.isFinishing)

        // 생성 중 이전 결과 화면에서는 뒤로 가기가 메인으로 돌아오고, 메인에서 뒤로 가면 백그라운드 이동 확인 창이 뜬다
        startGenerating()
        tapText("이전 결과")
        back()
        assertTrue("이전 결과에서는 바로 돌아온다", showsTag("progress") && !showsTag("exitConfirmDialog"))

        back()
        waitFor("백그라운드 이동 확인 창") { showsTag("exitConfirmDialog") }
        assertTrue(shows("백그라운드에서 그림 생성이 계속 진행되며"))
        screenshot(activity, "26_back_warning")
        compose.onNodeWithTag("confirmExitApp").performClick()
        settle()
        assertTrue("확인하면 백그라운드로 이동하며 생성은 계속된다", activity.isFinishing || shadowOf(activity).isTaskMovedToBack())
        assertTrue(app.controller.active)
    }

    @Test fun `알림 권한에 대답한 뒤에 시작하고, 거절하거나 창을 닫아도 그린다`() {
        val permission = android.Manifest.permission.POST_NOTIFICATIONS
        shadowOf(app).denyPermissions(permission)
        val denied = android.content.pm.PackageManager.PERMISSION_DENIED
        val granted = android.content.pm.PackageManager.PERMISSION_GRANTED
        for ((names, answers) in listOf(
            arrayOf(permission) to intArrayOf(denied),
            emptyArray<String>() to intArrayOf(), // 대답 없이 창이 닫힘
            arrayOf(permission) to intArrayOf(granted),
        )) {
            startGenerating()
            settle(3000)
            assertEquals("창이 떠 있는 동안에는 시작하지 않는다", GenState.Idle, app.controller.state.value)
            assertTrue(app.history.entries.value.isEmpty())
            val asked = shadowOf(activity).lastRequestedPermission
            assertEquals(listOf(permission), asked.requestedPermissions.toList())
            // 기기에서는 시스템이 대답을 넘기며 이 표시를 푼다. 안 풀면 다음 요청이 창 없이 거절된다.
            org.robolectric.util.ReflectionHelpers.setField(android.app.Activity::class.java, activity, "mHasCurrentPermissionsRequest", false)
            activity.runOnUiThread { activity.onRequestPermissionsResult(asked.requestCode, names, answers) }
            settle()
            assertTrue("대답하면 시작한다", app.controller.state.value is GenState.Running)
            app.controller.cancel()
            waitFor("취소") { app.controller.state.value is GenState.Idle }
        }
    }

    @Test fun `이전 결과에서 이미지 분류를 추가하고 필터링할 수 있다`() {
        generateToEnd()
        val entry = app.history.entries.value.single()
        tapText("이전 결과")
        waitFor("섬네일") { showsTag("thumb") }
        compose.onNodeWithTag("thumb").performClick()
        waitFor("한 장 보기") { showsTag("detail") }
        compose.onNodeWithTag("detailCategory").performClick()
        settle()
        compose.onNodeWithTag("assignNewCategoryInput").performTextInput("베스트")
        compose.onNodeWithTag("confirmAssignNewCategory").performClick()
        waitFor("분류 반영") { app.history.entries.value.single().category == "베스트" }
        assertTrue(shows("베스트"))
    }

    @Test fun `화면을 닫아도 서비스와 함께 이어지고 끝나면 알린다`() {
        startGenerating()
        assertEquals(GenerationService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
        val service = Robolectric.buildService(GenerationService::class.java, Intent()).create().startCommand(0, 1)
        settle(2000)
        val notifications = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        assertNotNull("진행 알림", shadowOf(service.get()).lastForegroundNotification)
        assertNotNull(notifications.getNotification(GenerationService.PROGRESS_ID))

        val controller = app.controller
        val application = app
        compose.activityRule.scenario.close()
        repeat(700) { if (controller.active) { advance(100); Thread.sleep(5) } }
        assertTrue("화면 없이 완성", controller.state.value is GenState.Done)
        assertEquals(1, application.history.entries.value.size)
        assertTrue("서비스가 스스로 멈춘다", shadowOf(service.get()).isStoppedBySelf)
        assertNotNull("완료 알림", notifications.getNotification(GenerationService.RESULT_ID))
        service.destroy()
    }

    @Test fun `알림의 취소 단추로 멈춘다`() {
        startGenerating()
        val service = Robolectric.buildService(GenerationService::class.java, Intent()).create().startCommand(0, 1)
        settle(3000)
        service.get().onStartCommand(Intent(GenerationService.ACTION_CANCEL), 0, 2)
        waitFor("취소") { app.controller.state.value !is GenState.Running }
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertTrue(app.history.entries.value.isEmpty())
        service.destroy()
    }

    @Test @Config(qualifiers = "+night") fun `어두운 화면`() {
        generateToEnd()
        screenshot(activity, "10_dark_result")
        compose.onNodeWithTag("generate").performClick()
        settle(20_000)
        screenshot(activity, "11_dark_progress")
    }
}

/** 참조 그림, LoRA, 시드 같은 입력 */
class AppInputTest : AppTest() {
    private val sent get() = (app.controller.state.value as GenState.Running).job.request
    private fun modes() = app.drafts.load().references.map { it.mode }
    private fun setTwo() {
        openReferencesTab()
        compose.onNodeWithTag("two").performClick()
        settle()
    }

    @Test fun `참조 그림을 고르고 바꾸고 지운다`() {
        pickReference(0)
        closeTagDrawer()
        inputPrompt("a")
        compose.onNodeWithTag("generate").assertTextContains("초)", substring = true) // 참조를 읽는 시간까지
        generateToEnd()
        val entry = app.history.entries.value.single()
        assertEquals(listOf("캐릭터"), entry.info.refModes)
        assertEquals(8_700L, entry.info.timings.entries.single { it.key.name == "REFERENCE" }.value)

        openReferencesTab()
        compose.onNodeWithTag("clear0").performScrollTo().performClick()
        settle()
        assertFalse(showsTag("reference0"))
        waitFor("복사본 삭제") { File(app.filesDir, "refs").list().isNullOrEmpty() }

        compose.onNodeWithTag("pick0").performScrollTo().performClick()
        settle()
        answerPicker(MediaStore.ACTION_PICK_IMAGES, fileUri(safetensors("not-image", 4)))
        waitFor("그림 아님 안내") { shows("그림으로 읽을 수 없습니다") }
        assertTrue(shows("0 / 3"))
    }

    @Test fun `세 칸이 처음부터 보이고 그림마다 따라 할 것을 고른다`() {
        openReferencesTab()
        compose.onNodeWithTag("pick0").performScrollTo()
        assertTrue(shows("0 / 3") && shows("참조 그림"))
        assertFalse("처음부터 3칸을 비워두지 않고 1칸씩 열린다", showsTag("pick1"))
        settle()
        screenshot(activity, "14_refs_empty")

        // 하나 추가할 때마다 다음 칸이 1칸씩 열린다
        pickReference(0, "pc_boy")
        assertTrue(shows("1 / 3") && showsTag("pick1"))
        pickReference(1, "pc_witch")
        assertTrue(shows("2 / 3") && showsTag("pick2"))
        pickReference(2, "pc_knight")
        assertTrue(shows("3 / 3"))
        assertFalse("최대 3장 도달 시 추가 칸 숨김", showsTag("pick3"))
        assertEquals("첫 모드가 기본", List(3) { "char" }, modes())
        setMode(1, "캐릭터+스타일")
        setMode(2, "스타일")
        closeTagDrawer()
        inputPrompt("a")
        openReferencesTab()
        settle(500)
        screenshot(activity, "14_refs_mixed")

        val images = app.drafts.load().references.map { it.image }
        startGenerating()
        assertEquals(images.zip(listOf("char", "char_style", "style")), sent.references.map { it.image to it.mode })
        assertFalse(sent.twoCharacters)
        waitFor("완성") { app.controller.state.value is GenState.Done }
        val entry = app.history.entries.value.single()
        assertEquals(listOf("캐릭터", "캐릭터+스타일", "스타일") to false, entry.info.refModes to entry.info.twoCharacters)
        waitFor("결과") { showsTag("result") }
        openLatestDetailViaHistory()
        assertTrue(shows("캐릭터, 캐릭터+스타일, 스타일"))
    }

    @Test fun `두 캐릭터는 캐릭터 그림이 있을 때만 묻고 넘치면 막는다`() {
        inputPrompt("a")
        openReferencesTab()
        assertFalse(showsTag("two"))
        pickReference(0, "pc_boy")
        assertTrue(showsTag("two"))
        setTwo()
        compose.onNodeWithTag("generate").assertIsEnabled()
        setTwo()
        pickReference(1, "pc_witch")
        compose.onNodeWithTag("generate").assertIsEnabled()
        setTwo()

        pickReference(2, "pc_knight")
        assertEquals("두 캐릭터가 다 찼으면 셋째는 스타일로 들어온다", listOf("char", "char", "style"), modes())
        compose.onNodeWithTag("generate").assertIsEnabled()
        setMode(2, "캐릭터")
        compose.onNodeWithTag("generate").assertIsNotEnabled()
        assertTrue(shows("남는 그림은 스타일만 따라 하게 바꾸세요"))
        settle(500)
        screenshot(activity, "14_refs_blocked")
        setTwo()
        compose.onNodeWithTag("generate").assertIsEnabled() // 끄면 한 사람의 세 모습
        setTwo()
        setMode(2, "스타일")
        startGenerating()
        assertEquals(listOf("char", "char", "style") to true, sent.references.map { it.mode } to sent.twoCharacters)
        assertTrue("생성 중에도 캔버스 진행 상태가 표시된다", showsTag("progress"))
        waitFor("완성") { app.controller.state.value is GenState.Done }
        assertTrue(app.history.entries.value.first().info.twoCharacters)

        // 캐릭터 그림이 없으면 켜 두었어도 묻지도 보내지도 않는다
        setMode(0, "스타일")
        setMode(1, "스타일")
        assertFalse(showsTag("two"))
        startGenerating()
        assertFalse(sent.twoCharacters)
        waitFor("완성") { app.controller.state.value is GenState.Done }
        assertFalse(app.history.entries.value.first().info.twoCharacters)
    }

    @Test fun `가운데 그림을 지우면 뒤 그림이 모드를 들고 당겨진다`() {
        pickReference(0, "pc_boy")
        pickReference(1, "pc_witch")
        pickReference(2, "pc_knight")
        setMode(1, "캐릭터+스타일")
        setMode(2, "스타일")
        val (first, _, third) = app.drafts.load().references
        compose.onNodeWithTag("clear1").performScrollTo().performClick()
        settle()
        assertEquals(listOf(first, third), app.drafts.load().references)
        assertTrue(showsTag("reference1") && !showsTag("reference2") && showsTag("pick2"))
        compose.onNodeWithTag("mode1").assertTextContains("스타일")
        waitFor("지운 복사본 삭제") { File(app.filesDir, "refs").list()!!.size == 2 }

        // 그림을 바꿔도 따라 할 것은 그대로
        compose.onNodeWithTag("reference1").performScrollTo().performClick()
        settle()
        answerPicker(MediaStore.ACTION_PICK_IMAGES, refImage)
        waitFor("바뀜") { app.drafts.load().references[1].image != third.image }
        assertEquals(listOf("char", "style"), modes())
    }

    @Test fun `두 캐릭터를 켜면 LoRA 상한이 준다`() {
        addLora(safetensors("face", 40))
        waitFor("LoRA") { shows("랭크 합 40 / 상한 64") }
        closeDrawer()
        assertTrue("우측 태그 레일 최상단에 LoRA+1 표기", showsTag("railLoraBadge"))
        inputPrompt("a")
        pickReference(0)
        setTwo()
        closeTagDrawer()
        openDrawer()
        assertTrue(shows("랭크 합 40 / 상한 32"))
        closeDrawer()
        assertTrue(shows("LoRA나 두 캐릭터를 끄세요"))
        compose.onNodeWithTag("generate").assertIsNotEnabled()
        setMode(0, "스타일")
        closeTagDrawer()
        openDrawer()
        assertTrue("캐릭터 그림이 없으면 줄지 않는다", shows("랭크 합 40 / 상한 64"))
        closeDrawer()
        compose.onNodeWithTag("generate").assertIsEnabled()
        setMode(0, "캐릭터")
        closeTagDrawer()
        openDrawer()
        compose.onNodeWithContentDescription("face 켜기").performScrollTo().performClick()
        settle()
        compose.onNodeWithContentDescription("face 켜기").assertIsNotEnabled()
        closeDrawer()
        compose.onNodeWithTag("generate").assertIsEnabled()
    }

    @Test fun `참조 그림 오류`() {
        choose(FakeScenario.BAD_IMAGE)
        pickReference(0)
        startGenerating()
        waitFor("안내") { shows("참조 그림을 읽지 못했습니다") }
    }

    @Test fun `LoRA 강도는 끄는 동안 화면만 바뀌고 손을 떼면 저장된다`() {
        addLora(safetensors("face", 40))
        waitFor("LoRA") { shows("랭크 합 40 / 상한 64") }
        val slider = compose.onNodeWithContentDescription("face 강도").performScrollTo()
        fun shown() = slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        fun saved() = app.drafts.load().loras.single().strength
        assertEquals("1.0", shown())
        slider.performTouchInput { down(center); repeat(5) { moveBy(Offset(width * 0.05f, 0f)) } }
        settle()
        val moving = shown().toFloat()
        assertTrue("오른쪽으로 끌면 커진다: $moving", moving > 1.2f && moving < 1.8f)
        assertEquals("0.05씩 움직인다", 0f, (moving * 20) % 1, 0.001f)
        assertEquals("손을 떼기 전에는 저장하지 않는다", 1f, saved())
        slider.performTouchInput { up() }
        waitFor("저장") { saved() == moving }
        slider.performTouchInput { down(center); moveBy(Offset(width * 2f, 0f)); up() }
        waitFor("끝까지") { shown() == "2.0" && saved() == 2f }
        slider.performTouchInput { down(center); moveBy(Offset(-width * 2f, 0f)); up() }
        waitFor("처음까지") { shown() == "0.0" && saved() == 0f }
    }

    @Test fun `LoRA는 랭크 상한 안에서만 켜진다`() {
        addLora(safetensors("face", 40))
        waitFor("첫 LoRA") { shows("랭크 합 40 / 상한 64") }
        addLora(safetensors("style", 32))
        waitFor("상한 안내") { shows("이 LoRA를 켜면 랭크 상한을 넘습니다") }
        assertTrue(shows("랭크 합 40 / 상한 64"))
        compose.onNodeWithContentDescription("style 켜기").assertIsNotEnabled()
        addLora(safetensors("huge", 128))
        waitFor("못 쓰는 이유") { shows("랭크가 상한 64보다 큽니다") }
        compose.onNodeWithContentDescription("huge 켜기").assertIsNotEnabled()
        compose.onNodeWithText("LoRA 파일 추가").performScrollTo()
        settle(3000)
        screenshot(activity, "09_lora")

        compose.onNodeWithContentDescription("face 켜기").performScrollTo().performClick()
        settle()
        compose.onNodeWithContentDescription("style 켜기").performScrollTo().performClick()
        waitFor("바꿔 켜기") { shows("랭크 합 32 / 상한 64") }
        generateToEnd()
        assertEquals("style", app.history.entries.value.single().info.loras.single().name)

        choose(FakeScenario.LORA_UNSUPPORTED)
        startGenerating()
        waitFor("LoRA 오류") { shows("켠 LoRA를 쓸 수 없습니다") }
    }

    @Test fun `시드를 고정하고 입력이 다시 켜도 남는다`() {
        generateToEnd()
        val seed = app.history.entries.value.single().info.seed
        compose.onNodeWithTag("seedFooter").performClick()
        settle()
        assertTrue("하단 시드 탭으로 고정(빨간색)", shows("시드: $seed (고정)"))
        assertFalse("우측 상단 핀 버튼은 제거됐다", showsTag("overlayFixSeed"))
        openDrawer()
        assertFalse("고를 속도가 하나뿐이면 묻지 않는다", shows("속도"))
        closeDrawer()
        val again = app.drafts.load()
        assertEquals(listOf(true, seed.toString(), "sp8"), listOf(again.seedFixed, again.seedText, again.planId))
        generateToEnd()
        assertEquals(2, app.history.entries.value.size)
        assertEquals(seed, app.history.entries.value.first().info.seed)

        // 다시 탭하면 시드 고정 해제(회색)
        compose.onNodeWithTag("seedFooter").performClick()
        settle()
        assertFalse(app.drafts.load().seedFixed)
        assertTrue(shows("시드: $seed") && !shows("(고정)") && !shows("랜덤"))
    }

    @Test fun `글이 잘렸으면 결과와 기록에 알린다`() {
        generateToEnd()
        assertFalse(shows("글이 너무 길어"))
        startGenerating((1..400).joinToString(", ") { "longtag$it" })
        waitFor("완성") { app.controller.state.value is GenState.Done }
        waitFor("알림") { shows("글이 너무 길어 뒤쪽은 그림에 반영되지 않았습니다") }
        assertEquals(listOf(true, false), app.history.entries.value.map { it.info.promptCut })
        screenshot(activity, "19_cut")
    }

    @Test fun `이전 결과의 설정으로 다시 만든다`() {
        generateToEnd()
        val first = app.history.entries.value.single().info
        clearPromptChips()
        inputPrompt("다른 것", replace = true)
        tapText("이전 결과")
        waitFor("섬네일") { showsTag("thumb") }
        compose.onNodeWithTag("thumb").performClick()
        settle()
        tapText("이 설정으로 만들기")
        val draft = app.drafts.load()
        assertEquals(first.prompt, draft.prompt)
        assertEquals(true to first.seed.toString(), draft.seedFixed to draft.seedText)
        assertTrue("태그 칩 리스트에 프롬프트가 복원된다", showsTag("promptTagList"))
    }

    @Test fun `부정 프롬프트를 넘기고, 남기고, 다시 쓴다`() {
        fun request() = (app.controller.state.value as GenState.Running).job.request
        // 비어 있거나 공백뿐이면 안 쓰는 것이고, 생성을 막지 않는다 (부정 프롬프트는 사이드바 접이식에 숨김)
        openNegativeInDrawer()
        compose.onNodeWithTag("negative").performScrollTo().performTextReplacement("  ")
        closeDrawer()
        startGenerating("a cat")
        assertEquals("", request().negativePrompt)
        assertFalse(shows("부정 프롬프트"))
        waitFor("완성") { app.controller.state.value is GenState.Done }

        val negative = "lowres, (bad hands:1.5), text \\(logo\\)"
        openNegativeInDrawer()
        compose.onNodeWithTag("negative").performScrollTo().performTextReplacement(" $negative\n")
        assertEquals(" $negative\n", app.drafts.load().negativePrompt)
        settle(500)
        screenshot(activity, "16_negative")
        closeDrawer()
        startGenerating("a dog")
        assertEquals("a dog" to negative, request().prompt to request().negativePrompt)
        assertTrue("완성 이미지가 있으면 캔버스에 유지된다", showsTag("result"))
        compose.onNodeWithTag("generateSpinner", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("generateProgressGauge", useUnmergedTree = true).assertExists()
        settle(500)
        screenshot(activity, "17_negative_running")
        waitFor("완성") { app.controller.state.value is GenState.Done }
        assertEquals(listOf(negative, ""), app.history.entries.value.map { it.info.negativePrompt })

        fun reuse(index: Int) {
            closeDrawer()
            tapText("이전 결과")
            waitFor("섬네일") { showsTag("thumb") }
            compose.onAllNodesWithTag("thumb")[index].performClick()
            waitFor("한 장 보기") { showsTag("detail") }
            assertEquals("상세", index == 0, shows("부정 프롬프트"))
            screenshot(activity, "18_negative_detail$index")
            tapText("이 설정으로 만들기")
        }
        openNegativeInDrawer()
        compose.onNodeWithTag("negative").performScrollTo().performTextReplacement("다른 것")
        reuse(0)
        openNegativeInDrawer()
        compose.onNodeWithTag("negative").performScrollTo().assertTextContains(negative)
        reuse(1)
        assertEquals("안 쓴 결과를 다시 쓰면 비운다", "a cat" to "", app.drafts.load().let { it.prompt to it.negativePrompt })
    }

    @Test fun `키보드가 올라와도 별도 화면 전환 없이 좌측 검색·카드와 우측 태그 레일을 유지한다`() {
        generateToEnd()
        openTagDrawer()
        compose.onNodeWithTag("prompt").performClick()
        keyboard(true)
        settle(200)
        assertFalse("키보드가 올라오면 하단 액션 바를 숨긴다", showsTag("generate"))
        assertFalse("방금 결과 접힘 바를 띄우지 않는다", showsTag("collapsed"))
        assertTrue("좌측 상단 검색창·태그 카드와 우측 24% 레일이 그대로 유지된다", showsTag("prompt") && showsTag("drawerTagGrid") && showsTag("promptTagList"))
        screenshot(activity, "13_typing")
        keyboard(false)
        settle(200)
        assertTrue("키보드가 내려가면 하단 액션 바가 복원된다", showsTag("generate"))
        closeTagDrawer()
        waitFor("완성 이미지 유지") { showsTag("result") }
    }
}

/** 화면이 숫자를 박아 두지 않고 Capabilities를 따르는지 본다. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class)
class CapabilitiesTest {
    private object Wide : AnimaBackend {
        var last: GenRequest? = null
        override suspend fun capabilities() = Capabilities(
            sizes = listOf(Size(768, 768), Size(832, 1216)),
            plans = List(5) { Plan("p$it", "모드$it", it + 1, 10 * it + 3) },
            deviceSupported = true, refModes = listOf(RefMode("only", "하나뿐인 방식", true, 77)), loraRankLimit = 77, modelReady = true, missingFiles = emptyList(),
            maxReferences = 2,
        )

        override fun generate(req: GenRequest): Flow<GenEvent> = emptyFlow<GenEvent>().also { last = req }
        override suspend fun inspectLora(file: Uri) = LoraInfo("x", 1, true, null)
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val rules: org.junit.rules.RuleChain = org.junit.rules.RuleChain
        .outerRule(object : org.junit.rules.ExternalResource() {
            override fun before() { TestApplication.nextBackend = { Wide } }
            override fun after() { TestApplication.nextBackend = null }
        }).around(compose)

    @Test fun `크기, 모드, 참조 방식, 상한이 백엔드가 준 대로 나온다`() {
        advance(300); compose.waitForIdle()
        compose.onNodeWithText("시험용").assertDoesNotExist()
        compose.onNodeWithTag("openSettings").performClick()
        advance(500); compose.waitForIdle()
        compose.onNodeWithText("랭크 합 0 / 상한 77").assertExists()
        compose.onNodeWithText("모드4").performScrollTo().performClick()
        compose.onNodeWithText("832 × 1216").performScrollTo().performClick()
        advance(300); compose.waitForIdle()
        compose.onNode(hasText("832 × 1216")).assertIsSelected()
        screenshot(compose.activity, "12_wide_caps")
        compose.onNodeWithTag("closeDrawer").performClick()
        advance(500); compose.waitForIdle()
        compose.onNodeWithTag("openTagDrawer").performClick()
        advance(300); compose.waitForIdle()
        compose.onNodeWithTag("drawerTab:REFERENCES").performClick()
        advance(300); compose.waitForIdle()
        compose.onNodeWithText("0 / 2").assertExists()
        compose.onNodeWithTag("pick0").assertExists()
        compose.onNodeWithTag("pick1").assertDoesNotExist()
        compose.onNodeWithTag("drawerTab:CATALOG").performClick()
        advance(300); compose.waitForIdle()
        compose.onNodeWithTag("prompt").performTextInput("a")
        advance(300); compose.waitForIdle()
        compose.onNodeWithTag("closeTagDrawer").performClick()
        advance(300); compose.waitForIdle()
        compose.onNodeWithTag("generate").performClick()
        advance(300); compose.waitForIdle()
        assertEquals("p4", (compose.activity.application as TestApplication).drafts.load().planId)
        assertEquals(Size(832, 1216) to "p4", Wide.last!!.size to Wide.last!!.planId)
        compose.onNode(hasTestTag("problem")).assertExists() // 결과 없이 끝난 백엔드도 오류로 알린다
    }
}
