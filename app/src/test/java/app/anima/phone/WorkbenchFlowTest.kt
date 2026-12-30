package app.anima.phone

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import app.anima.phone.data.WorkbenchDictionary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 좌측 76% 태그 서랍 · 우측 24% 실시간 레일 · 의존성 태그 · Depth 키포인트 경고 · 통합 설정 · 선택형 Kagami-24k */
@OptIn(ExperimentalTestApi::class)
class WorkbenchFlowTest : AppTest() {
    @Test fun `좌측 76퍼센트 태그 서랍에서 태그를 고르면 우측 24퍼센트 태그 레일에 실시간 반영된다`() {
        assertFalse("Kagami-24k는 선택 항목이라 기본 꺼짐", app.settings.kagamiEnabled)

        compose.onNodeWithTag("openTagDrawer").performClick()
        waitFor("좌측 태그 서랍") { showsTag("leftTagDrawer") }
        // 우측 24% 태그 레일이 좌측 서랍 옆에 그대로 살아 있다
        assertTrue("우측 태그 레일이 동시에 표시됨", showsTag("promptTagList"))
        // 기본 꺼짐 상태에서는 Kagami 탭이 없다
        assertFalse(showsTag("drawerTab:KAGAMI"))

        // 태그 탭: 기본 화면이 통합된 '◇ 추천' 카드 목록이고, 카테고리 칩으로 전환 및 복귀 가능
        waitFor("태그 카드 목록") { showsTag("drawerTagGrid") }
        assertFalse("단독 추천 탭은 제거됐다", showsTag("drawerTab:RECOMMEND"))
        assertTrue("◇ 추천 카테고리가 전체 자리에 통합됐다", showsTag("categoryChip:RECOMMEND"))
        assertFalse("의미 없는 ▶ 접기 버튼은 제거됐다", showsTag("collapseTagRail"))
        val cardMatcher = SemanticsMatcher("태그 카드") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("drawerCard:") == true }
        waitFor("추천 태그 카드 항목") { compose.onAllNodes(cardMatcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(cardMatcher).onFirst().performClick()
        settle(100)
        assertTrue("선택한 태그가 프롬프트에 반영됨", app.drafts.load().prompt.isNotBlank())
        assertTrue("좌측 서랍이 열린 상태에서 우측 레일이 유지됨", showsTag("leftTagDrawer") && showsTag("promptTagList"))

        // 카테고리(자세) 탭으로 전환했다가 ◇ 추천으로 복귀 확인
        compose.onNodeWithTag("categoryChip:basic").performClick()
        settle(100)
        waitFor("자세 카테고리 카드") { compose.onAllNodes(cardMatcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(cardMatcher).onFirst().performClick()
        settle(100)
        compose.onNodeWithTag("categoryChip:RECOMMEND").performClick()
        settle(100)

        // 캐릭터 탭으로 전환해 즐겨찾기 별(☆→★) 토글 시 상단 즐겨찾기 섹션에 즉시 표시되는지 확인
        compose.onNodeWithTag("drawerTab:CHARACTER").performClick()
        waitFor("캐릭터 목록") { showsTag("drawerCharacterList") }
        waitFor("미쿠 즐겨찾기 별") { showsTag("favChar:hatsune miku") }
        compose.onNodeWithTag("favChar:hatsune miku").performClick()
        settle(100)
        assertTrue("즐겨찾기 캐릭터에 저장됨", "hatsune miku" in app.settings.favoriteCharacters)
        waitFor("즐겨찾기 섹션 상단 표시") { shows("★ 즐겨찾기") }

        // 닫고 우측 레일 하단 ◇ 카드 뽑기 버튼 동작(중복 없이 추가) 확인
        compose.onNodeWithTag("closeTagDrawer").performClick()
        settle(100)
        assertFalse(showsTag("leftTagDrawer"))
        val beforeCount = WorkbenchDictionary.splitPromptTokens(app.drafts.load().prompt).size
        compose.onNodeWithTag("drawRecommendCard").performClick()
        waitFor("◇ 카드 뽑기로 추천 태그 1개 추가") {
            WorkbenchDictionary.splitPromptTokens(app.drafts.load().prompt).size == beforeCount + 1
        }
        compose.onNodeWithTag("drawRecommendCard").performClick()
        waitFor("◇ 두 번째 뽑기도 중복 없이 다른 태그 추가") {
            WorkbenchDictionary.splitPromptTokens(app.drafts.load().prompt).size == beforeCount + 2
        }
    }

    @Test fun `경량 기본 네거티브, 의존성 태그 자동 주입, Depth 키포인트 경고, 완성 이미지 유지 및 오버레이 토글이 동작한다`() {
        assertTrue(app.drafts.load().negativePrompt.contains("worst quality"))
        assertTrue(app.drafts.load().negativePrompt.contains("bad hands"))
        assertFalse("화풍 획일화 유발 태그는 기본 네거티브에서 제외", app.drafts.load().negativePrompt.contains("score_1"))
        // 메인 화면에는 하단 검색창·부정 프롬프트·하단 설정 요약 카드가 노출되지 않는다
        assertFalse(showsTag("prompt"))
        assertFalse(showsTag("negative"))
        assertFalse(showsTag("openSettingsSummary"))
        assertTrue("이전 결과 히스토리 아이콘이 표시된다", showsTag("openHistory"))
        assertTrue("좌측 상단에 현재 선택 모델명이 표시된다", shows("터보 0.2"))

        // 캔버스에서 Depth 토글 + 자세 적용 + 키포인트 오버레이/범례 확인
        waitFor("캔버스 토글") { showsTag("canvasModeDepth") }
        compose.onNodeWithTag("canvasModeDepth").performClick()
        settle(100)
        tapText("기본 자세 적용 (standing)")
        waitFor("Depth 오버레이") { showsTag("depthOverlayControls") }
        waitFor("Depth 키포인트 범례") { showsTag("depthKeypointLegend") }
        waitFor("우측 태그 레일 칩") { showsTag("promptTagList") }

        // 뒤돌아선 자세(from behind) + 앞면 가슴 태그(large breasts) 조합 시 안 보이는 부위 경고 배너·레일 경고 확인
        openTagDrawer()
        compose.onNodeWithTag("prompt").performTextReplacement("from behind, large breasts")
        settle(50)
        compose.onNodeWithTag("commitPromptQuery").performClick()
        closeTagDrawer()
        waitFor("안 보이는 부위 경고") { showsTag("depthMissingPartWarning") }
        compose.onNodeWithTag("promptChip:large breasts").assertTextContains("⚠", substring = true)

        // 의존성 태그가 등록된 태그(dogeza -> kneeling)를 넣으면 우측 레일에는 본 태그(+1 파란 배지)만 1줄로 뜨고,
        // 의존 태그는 리스트에 중복 표기되지 않으며 생성 프롬프트에 자동 주입된다.
        openTagDrawer()
        compose.onNodeWithTag("prompt").performTextReplacement("dogeza")
        settle(50)
        compose.onNodeWithTag("commitPromptQuery").performClick()
        closeTagDrawer()
        waitFor("dogeza와 +1 의존 배지 표시") { showsTag("promptChip:dogeza") && showsTag("railDep:dogeza") }
        assertFalse("의존 태그는 우측 리스트에 따로 표기하지 않는다", showsTag("promptChip:kneeling"))
        assertTrue("마지막 추가 태그 dogeza에 초록색 외곽 테두리 강조", showsTag("lastAddedTag:dogeza"))

        // 우측 레일의 +1 버튼을 누르면 비활성화(off/회색)되고, 다시 누르면 활성화(on/파랑)된다
        compose.onNodeWithTag("railDep:dogeza").performScrollTo().performClick()
        settle(80)
        compose.onNodeWithTag("railDep:dogeza").performScrollTo().performClick()
        settle(80)

        compose.onNodeWithTag("promptChip:dogeza").performScrollTo().performTouchInput {
            click(Offset(width * 0.25f, height * 0.35f))
        }
        waitFor("캔버스 태그 카드 오버레이") { showsTag("canvasTagCardOverlay") }
        waitFor("의존성 태그 칩") { showsTag("cardDepChip:kneeling") }
        compose.onNodeWithTag("closeTagCardOverlay").performClick()
        settle(100)
        assertFalse(showsTag("canvasTagCardOverlay"))

        // 원버튼 Depth 토글: 한 번 더 누르면 이미지 모드로 복귀한다
        compose.onNodeWithTag("canvasModeDepth").performClick()
        settle(50)
        assertFalse(showsTag("depthOverlayControls"))

        // 꾹 누르기로 태그 제거 + Undo/Redo(되돌리기/다시 실행) 검증
        val promptBeforeLongPress = app.drafts.load().prompt
        assertTrue(promptBeforeLongPress.contains("dogeza"))
        compose.onNodeWithTag("promptChip:dogeza").performScrollTo().performTouchInput { longClick() }
        settle(80)
        assertFalse("꾹 누르기로 dogeza 태그 제거", app.drafts.load().prompt.contains("dogeza"))
        compose.onNodeWithTag("undoPrompt").performClick()
        settle(80)
        assertTrue("되돌리기로 dogeza 복원", app.drafts.load().prompt.contains("dogeza"))
        compose.onNodeWithTag("redoPrompt").performClick()
        settle(80)
        assertFalse("다시 실행으로 dogeza 재제거", app.drafts.load().prompt.contains("dogeza"))
        compose.onNodeWithTag("undoPrompt").performClick()
        settle(80)
        assertTrue("다시 되돌려서 dogeza 유지", app.drafts.load().prompt.contains("dogeza"))

        // 우측 태그 레일의 비우기(지우기) 버튼은 확인 다이얼로그를 거친다
        compose.onNodeWithTag("clearPromptTags").performClick()
        waitFor("비우기 확인 창") { showsTag("confirmClearPromptTags") }
        tapText("취소")
        assertTrue("취소하면 태그가 유지된다", app.drafts.load().prompt.contains("dogeza"))
        compose.onNodeWithTag("clearPromptTags").performClick()
        waitFor("비우기 확인 창") { showsTag("confirmClearPromptTags") }
        compose.onNodeWithTag("confirmClearPromptTags").performClick()
        settle(50)
        assertTrue("확인하면 태그가 모두 비워진다", app.drafts.load().prompt.isBlank())

        // 이미지 생성 후 캔버스 하단에 최근 20개 스크롤 썸네일 스트립 + 하단 시드 탭 고정/해제 토글 확인
        generateToEnd()
        waitFor("최근 썸네일 스트립") { showsTag("recentThumbStrip") && showsTag("recentThumb:0") }
        assertTrue("하단 시드 표기", showsTag("seedFooter"))
        waitFor("아이콘 오버레이 바") { showsTag("resultOverlayBar") }
        assertTrue(showsTag("overlaySave") && !showsTag("overlayShare"))
        assertFalse("소요 시간·페이지 배지는 제거됐다", showsTag("canvasInfoBadge"))
        assertFalse("우측 상단 핀 버튼은 제거됐다", showsTag("overlayFixSeed"))
        // 하단 시드 1회 탭 → 시드 고정(빨강), 2회 탭 → 시드 고정 해제(랜덤) 토글
        compose.onNodeWithTag("seedFooter").performClick()
        settle()
        assertTrue("하단 시드 한 번 누르면 시드 고정", app.drafts.load().seedFixed)
        assertTrue("고정 시드가 하단에 표시된다", shows("(고정)"))
        compose.onNodeWithTag("seedFooter").performClick()
        settle()
        assertFalse("하단 시드 다시 누르면 시드 고정 해제", app.drafts.load().seedFixed)

        // 2번째 생성을 시작하면 상단 오버레이의 빨간 ×(취소) + 하단 Undo/Redo + 추가 생성/미리보기 구성
        compose.onNodeWithTag("generate").performClick()
        settle(100)
        assertTrue("백그라운드 생성 중에도 기존 완성 이미지 유지", showsTag("result"))
        assertTrue("1장 생성도 진행 오버레이 + 빨간 X 취소 버튼 표시", showsTag("runningQueueOverlay") && showsTag("cancel"))
        assertTrue("하단 Undo/Redo·추가 생성·미리보기 유지", showsTag("undoPrompt") && showsTag("redoPrompt") && showsTag("generate") && showsTag("previewToggle"))
        compose.onNodeWithTag("generateSpinner", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("generateProgressGauge", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("previewToggle").performClick()
        settle(100)
        assertTrue("미리보기 버튼 탭 시 실시간 진행 캔버스로 전환", showsTag("progress"))
        compose.onNodeWithTag("previewToggle").performClick()
        waitFor("미리보기 버튼 다시 탭하면 완성 이미지로 복귀") { showsTag("result") }
        compose.onNodeWithTag("cancel").performClick()
        waitFor("취소 완료") { app.controller.state.value !is app.anima.phone.gen.GenState.Running }

        compose.onNodeWithTag("result").performClick()
        settle(300)
        assertFalse("이미지 탭으로 상세창을 열지 않는다", showsTag("detail"))
        assertFalse("이미지 탭으로 오버레이가 숨겨진다", showsTag("resultOverlayBar"))
        compose.onNodeWithTag("result").performClick()
        settle(300)
        assertTrue("다시 탭하면 오버레이가 나타난다", showsTag("resultOverlayBar"))
    }

    @Test fun `단일 통합 설정 시트에서 768급 3단 슬라이더·스텝·비선형 CFG·NegPiP와 시스템 설정을 모두 조절할 수 있다`() {
        openDrawer()
        compose.onNodeWithTag("sizeStop:768").performScrollTo().performClick()
        settle(50)
        assertEquals(android.util.Size(768, 768), app.drafts.load().size)
        assertTrue(showsTag("stepsSlider"))
        assertTrue(showsTag("toggleOnePass"))
        assertFalse("고정밀 1-Pass는 기본 꺼짐", app.settings.onePassHighRes)
        compose.onNodeWithTag("toggleOnePass").performScrollTo().performClick()
        settle(50)
        assertTrue("고정밀 1-Pass 토글 ON", app.settings.onePassHighRes)
        assertTrue(showsTag("cfgSlider"))

        // 같은 시트 안에서 '시스템 · 앱' 탭으로 전환해 NegPiP·무오프로드·키포인트·번역·사운드·확장검색기준·Kagami 설정 조절
        compose.onNodeWithTag("settingsTab:sys").performClick()
        waitFor("NegPiP 스위치") { showsTag("toggleNegPip") }
        assertFalse("NegPiP는 기본 꺼짐", app.settings.useNegPip)
        compose.onNodeWithTag("toggleNegPip").performScrollTo().performClick()
        settle(50)
        assertTrue("NegPiP 옵션 토글 동작", app.settings.useNegPip)
        waitFor("버튼 사운드 스위치") { showsTag("toggleSound") }
        waitFor("무오프로드 상주 스위치") { showsTag("toggleNoOffload") }
        waitFor("키포인트 스위치") { showsTag("toggleKeypoints") }
        waitFor("태그 번역 스위치") { showsTag("toggleTranslateTags") }
        assertTrue("태그 번역 기본 ON", app.settings.translateTags)
        compose.onNodeWithTag("toggleTranslateTags").performScrollTo().performClick()
        settle(50)
        assertFalse("태그 번역 토글 OFF", app.settings.translateTags)
        waitFor("자동 uncensored 스위치") { showsTag("toggleAutoUncensored") }
        assertTrue("자동 uncensored 기본 ON", app.settings.autoUncensored)
        compose.onNodeWithTag("toggleAutoUncensored").performScrollTo().performClick()
        settle(50)
        assertFalse("자동 uncensored 토글 OFF", app.settings.autoUncensored)
        assertEquals("확장 태그 검색 기본 4개 미만", 4, app.settings.searchExpandThreshold)
        compose.onNodeWithTag("searchThreshold:6").performScrollTo().performClick()
        settle(50)
        assertEquals(6, app.settings.searchExpandThreshold)
        waitFor("Kagami 스위치") { showsTag("toggleKagami") }
        compose.onNodeWithTag("toggleKagami").performScrollTo().performClick()
        settle(50)
        assertTrue(app.settings.kagamiEnabled)
        waitFor("Kagami 상태 안내") { showsTag("kagamiStatus") }
        closeDrawer()

        // Kagami 활성화 시 좌측 태그 서랍 안에 'WD' 탭이 나타난다
        compose.onNodeWithTag("openTagDrawer").performClick()
        waitFor("WD 탭") { showsTag("drawerTab:KAGAMI") }
        compose.onNodeWithTag("drawerTab:KAGAMI").assertTextContains("WD")
        compose.onNodeWithTag("drawerTab:KAGAMI").performClick()
        waitFor("Kagami 미설치 안내") { showsTag("kagamiNotInstalled") }
    }
}
