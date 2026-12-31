package app.anima.phone.ui

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.anima.phone.R
import app.anima.phone.backend.Capabilities
import app.anima.phone.backend.ErrorCode
import app.anima.phone.backend.FakeScenario
import app.anima.phone.backend.ModelStore
import app.anima.phone.backend.RefMode
import app.anima.phone.backend.Reference
import app.anima.phone.backend.SizeOption
import app.anima.phone.data.CandidateEstimate
import app.anima.phone.data.Draft
import app.anima.phone.data.HistoryEntry
import app.anima.phone.data.LoraItem
import app.anima.phone.data.PoseDepthMatch
import app.anima.phone.data.PoseKeypointAnnotation
import app.anima.phone.data.PoseKeypoints
import app.anima.phone.data.ResultInfo
import app.anima.phone.data.TagGuidanceStatus
import app.anima.phone.data.TagSlot
import app.anima.phone.data.WorkbenchDictionary
import app.anima.phone.gen.Connection
import app.anima.phone.gen.GenJob
import app.anima.phone.gen.GenQueue
import app.anima.phone.gen.GenState
import app.anima.phone.gen.ImportState
import app.anima.phone.wildcard.RefSlot
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    vm: MainViewModel,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    onLicenses: () -> Unit,
    onWorkbench: (WorkbenchTab, String?) -> Unit = { _, _ -> },
) {
    val capsState by vm.caps.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val generation by vm.generation.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val caps = (capsState as? CapsState.Ready)?.caps
    val running = generation as? GenState.Running
    val failed = generation is GenState.Failed || generation is GenState.Interrupted
    val models by vm.models.collectAsStateWithLifecycle()
    val importing = models as? ImportState.Running
    val askNotification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val pickModels = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) {
            vm.importModels(folder)
            askNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val unfinished by vm.unfinished.collectAsStateWithLifecycle()
    val askMetered by vm.askMetered.collectAsStateWithLifecycle()
    val download = { allowMetered: Boolean ->
        if (vm.download(allowMetered)) askNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val model = caps?.chosen(draft)
    val resumable = model?.leftOf(unfinished)
    val left = resumable ?: model?.missingBytes ?: 0
    val offer = DownloadOffer(
        if (resumable != null) "이어 받기 (남은 ${fileSize(left)})" else "모델 받기 (${fileSize(left)})", { download(false) }, onLicenses,
    )
    val problem = problemOf(vm, capsState, draft, generation, models, offer, resumable != null) { pickModels.launch(null) }
    askMetered?.let { MeteredDialog(it, left, onAccept = { download(true) }, onDecline = vm::declineMetered) }
    val latest = history.firstOrNull()
    val typing = WindowInsets.isImeVisible

    var lastPreview by remember { mutableStateOf<Bitmap?>(null) }
    val preview = running?.progress?.preview
    val done = generation is GenState.Done
    val queue by vm.queue.collectAsStateWithLifecycle()
    val adding by vm.adding.collectAsStateWithLifecycle()
    LaunchedEffect(preview, done) { if (!done) lastPreview = preview }

    var canvasShowsDepth by rememberSaveable { mutableStateOf(false) }
    var inspectedTagKey by remember { mutableStateOf<String?>(null) }
    var tagDrawerOpen by rememberSaveable { mutableStateOf(false) }
    var tagDrawerTab by rememberSaveable { mutableStateOf(TagDrawerTab.CATALOG) }
    var tagDrawerCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var railCollapsed by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var settingsTab by rememberSaveable { mutableStateOf(0) } // 0 = 생성, 1 = 시스템
    val searchQuery by vm.promptSearchQuery.collectAsStateWithLifecycle()
    val uiScope = rememberCoroutineScope()
    var pendingUnknownTags by remember { mutableStateOf<Pair<String, List<String>>?>(null) }

    val commitSearchQueryImmediate: () -> Unit = {
        val raw = vm.promptSearchQuery.value.trim()
        if (raw.isNotEmpty()) {
            vm.addPromptTags(raw)
            vm.setPromptSearchQuery("")
            vm.suggestions.close()
        }
    }

    val requestCommitTypedTags: (String) -> Unit = { rawInput ->
        val raw = rawInput.trim()
        if (raw.isNotEmpty()) {
            uiScope.launch {
                val unknown = vm.findUnknownTags(raw)
                if (unknown.isEmpty()) {
                    vm.addPromptTags(raw)
                    vm.setPromptSearchQuery("")
                    vm.suggestions.close()
                } else {
                    vm.playSound(UiSound.WARNING)
                    pendingUnknownTags = raw to unknown
                }
            }
        }
    }

    val commitSearchQuery: () -> Unit = {
        requestCommitTypedTags(vm.promptSearchQuery.value)
    }

    val openTagDrawer: (TagDrawerTab, String?) -> Unit = { tab, catId ->
        inspectedTagKey = null
        settingsOpen = false
        railCollapsed = false // 좌측 76% 서랍을 열면 우측 24% 태그 레일을 함께 띄워 실시간 동기화 확인
        tagDrawerTab = tab
        if (catId != null) tagDrawerCategory = catId
        tagDrawerOpen = true
    }
    val openSettingsSheet: (Int) -> Unit = { tabIdx ->
        tagDrawerOpen = false
        inspectedTagKey = null
        settingsTab = tabIdx
        settingsOpen = true
    }

    BackHandler(inspectedTagKey != null && !settingsOpen && !tagDrawerOpen) { inspectedTagKey = null }
    BackHandler(tagDrawerOpen && !settingsOpen) { tagDrawerOpen = false }
    BackHandler(settingsOpen) { settingsOpen = false }

    LaunchedEffect(Unit) { vm.ensureWorkbenchLoaded() }
    LaunchedEffect(running != null) {
        if (running != null) {
            canvasShowsDepth = false
            inspectedTagKey = null
        }
    }

    val dict by vm.workbenchDict.collectAsStateWithLifecycle()
    val tagKinds by vm.tagKinds.collectAsStateWithLifecycle()
    val covEstimates by vm.covarianceEstimates.collectAsStateWithLifecycle()
    val poseMatcher by vm.poseMatcher.collectAsStateWithLifecycle()
    val poseKeypoints by vm.poseKeypoints.collectAsStateWithLifecycle()
    val showKeypoints by vm.showKeypoints.collectAsStateWithLifecycle()
    val translateTags by vm.translateTags.collectAsStateWithLifecycle()
    val searchExpandThreshold by vm.searchExpandThreshold.collectAsStateWithLifecycle()
    val showAdvancedTags by vm.showAdvancedTags.collectAsStateWithLifecycle()
    val lastAddedTagNorm by vm.lastAddedTagNorm.collectAsStateWithLifecycle()
    var showLivePreview by rememberSaveable { mutableStateOf(false) }
    var selectedCanvasPage by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(running == null) { if (running == null) showLivePreview = false }
    LaunchedEffect(latest?.id) { selectedCanvasPage = 0 }
    val poseMatch = remember(poseMatcher, draft.prompt) { poseMatcher?.match(draft.prompt) }
    val poseAnnotation = remember(poseMatch, poseKeypoints) { poseMatch?.let { poseKeypoints[it.fullCode] } }
    val guidanceMap = remember(draft.prompt, dict, poseAnnotation, covEstimates) {
        PoseKeypoints.analyzePrompt(draft.prompt, dict, poseAnnotation, covEstimates)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar(
                "Anima Elite",
                leading = {
                    IconButton(
                        onClick = {
                            if (tagDrawerOpen) tagDrawerOpen = false
                            else openTagDrawer(TagDrawerTab.CATALOG, tagDrawerCategory)
                        },
                        modifier = Modifier.testTag("openTagDrawer"),
                    ) {
                        Icon(painterResource(R.drawable.ic_menu), "태그 도감 서랍", tint = MaterialTheme.colorScheme.primary)
                    }
                },
                tag = {
                    if (vm.isFake) {
                        FakeTag(vm)
                    } else if (caps != null) {
                        TopSpecPill(caps, draft) { openSettingsSheet(0) }
                    }
                },
                action = {
                    IconButton(onHistory, Modifier.testTag("openHistory")) {
                        Icon(painterResource(R.drawable.ic_history), "이전 결과", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton({ openSettingsSheet(0) }, Modifier.testTag("openSettings")) {
                        Icon(painterResource(R.drawable.ic_settings), "통합 설정", tint = MaterialTheme.colorScheme.primary)
                    }
                },
            )

            // 메인 분할 작업 공간: 좌측 76% 캔버스(좌측 태그 서랍 오버레이 포함) + 우측 24% 실시간 태그 레일
            // 키보드가 올라와도 별도 화면으로 전환하지 않고 우측 24% 태그 레일과 좌측 태그 카드 서랍을 그대로 유지한다.
            // 검색 입력 시 키 입력마다 무거운 검색 로직을 돌리지 않고 입력값만 즉시 반영한 뒤 비동기 디바운스 처리한다.
            LaunchedEffect(searchQuery, dict, showAdvancedTags, searchExpandThreshold) {
                val q = searchQuery
                if (q.isBlank()) {
                    vm.suggestions.close()
                    return@LaunchedEffect
                }
                val at = q.length
                val ref = RefSlot.at(q, at)
                if (ref != null) {
                    vm.suggestions.lookName(ref.query) { picked ->
                        val (replaced, _) = RefSlot.put(q, ref, picked)
                        vm.setPromptSearchQuery(replaced)
                    }
                    return@LaunchedEffect
                }
                val threshold = searchExpandThreshold
                if (threshold <= 0) {
                    vm.suggestions.close()
                    return@LaunchedEffect
                }
                // 짧은 입력 지연(120ms)으로 한글 자모 조합/연속 타이핑 중 불필요한 재탐색 방지
                kotlinx.coroutines.delay(120L)
                val wbFound = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    dict?.search(q, includeAdvanced = showAdvancedTags, categoryId = null, limit = threshold.coerceAtLeast(1)).orEmpty()
                }
                if (wbFound.size < threshold) {
                    val slot = TagSlot.at(q, at)
                    val exclude = wbFound.map { WorkbenchDictionary.canonicalNorm(it.tag) }.toSet()
                    vm.suggestions.look(slot, typed = true, allowExactMatch = true, excludeNorms = exclude) { picked ->
                        vm.addSearchedTag(picked)
                        vm.setPromptSearchQuery("")
                    }
                } else {
                    vm.suggestions.close()
                }
            }

            val handleTagSearchQuery: (String) -> Unit = { next ->
                val insideBrace = next.count { it == '{' } > next.count { it == '}' }
                if (!insideBrace && next.endsWith(",")) {
                    val before = next.dropLast(1).trim()
                    if (before.isNotEmpty()) {
                        vm.setPromptSearchQuery(before)
                        requestCommitTypedTags(before)
                    } else {
                        vm.setPromptSearchQuery("")
                        vm.suggestions.close()
                    }
                } else {
                    vm.setPromptSearchQuery(next)
                }
            }

            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).testTag("form")) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    // 좌측 76% (레일 접힘 시 100%): 캔버스 + 최근 5장 썸네일 스트립 + 좌측 태그 서랍(정확히 캔버스 영역 덮음)
                    Box(
                        Modifier
                            .weight(if (railCollapsed && !typing) 1f else 0.76f)
                            .fillMaxHeight(),
                    ) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when {
                                    importing != null -> {
                                        val label = caps?.choices?.find { it.id == importing.modelId }?.label.orEmpty()
                                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                CanvasFrame(1f) { ImportCanvas(importing, label, vm::cancelImport) }
                                                Text(
                                                    if (importing.downloading) "화면을 끄거나 다른 앱을 써도 계속 받습니다. 멈춰도 받은 만큼은 남습니다."
                                                    else "다른 앱을 써도 계속 넣습니다.",
                                                    Modifier.padding(top = 8.dp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            }
                                        }
                                    }
                                    problem != null && running == null -> {
                                        val picker: (@Composable () -> Unit)? =
                                            if (problem.forModel && caps != null && !caps.modelReady && caps.choices.size > 1) ({ ModelPicker(vm, caps, draft) }) else null
                                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.Center) {
                                            CanvasFrame(if (problem.download == null && picker == null) 1f else null, outlined = true) {
                                                ProblemCanvas(
                                                    problem.title, problem.advice, problem.detail, problem.download, problem.onPickModels, problem.onRecheck,
                                                    picker, problem.optional,
                                                )
                                            }
                                        }
                                    }
                                    models is ImportState.Done && running == null -> {
                                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                                            CanvasFrame(1f, outlined = true) { ImportedCanvas((models as ImportState.Done).downloaded, vm::dismissImport) }
                                        }
                                    }
                                    running != null && (history.isEmpty() || showLivePreview) -> {
                                        // 첫 생성이거나 '미리보기' 버튼을 켰을 때 실시간 진행·미리보기 캔버스를 보여 준다.
                                        Box(Modifier.fillMaxSize()) {
                                            val size = running.job.request.size
                                            Box(Modifier.fillMaxSize(), Alignment.Center) {
                                                CanvasFrame(size.width.toFloat() / size.height) { ProgressCanvas(running) }
                                            }
                                            RunningQueueOverlay(vm, running, queue)
                                        }
                                    }
                                    else -> {
                                        // 완성 이미지가 있으면 다음 장을 백그라운드에서 생성하는 중에도 완성 이미지를 계속 캔버스에 띄워 둔다.
                                        val colors = MaterialTheme.colorScheme
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .clip(MaterialTheme.shapes.medium)
                                                .background(colors.surfaceContainerLowest)
                                                .then(
                                                    if (canvasShowsDepth || history.isEmpty()) {
                                                        Modifier.border(1.dp, colors.outlineVariant, MaterialTheme.shapes.medium)
                                                    } else {
                                                        Modifier
                                                    },
                                                ),
                                        ) {
                                            UnifiedCanvasContent(
                                                vm = vm,
                                                draft = draft,
                                                history = history,
                                                selectedPage = selectedCanvasPage,
                                                onPageChanged = { selectedCanvasPage = it },
                                                lastPreview = lastPreview.takeIf { done },
                                                onPreviewConsumed = { lastPreview = null },
                                                showDepth = canvasShowsDepth,
                                                onToggleDepth = { canvasShowsDepth = it },
                                                inspectedTagKey = inspectedTagKey,
                                                onInspectTag = { inspectedTagKey = it },
                                                poseMatch = poseMatch,
                                                poseAnnotation = poseAnnotation,
                                                showKeypoints = showKeypoints,
                                                translateTags = translateTags,
                                                guidanceMap = guidanceMap,
                                                onToggleRailCollapsed = { railCollapsed = !railCollapsed },
                                                onOpenTagDrawerCategory = { catId -> openTagDrawer(TagDrawerTab.CATALOG, catId) },
                                                onOpenTagDrawerSwipe = {
                                                    vm.playSound(UiSound.SELECT)
                                                    openTagDrawer(TagDrawerTab.CATALOG, tagDrawerCategory)
                                                },
                                            )
                                            if (running != null) {
                                                RunningQueueOverlay(vm, running, queue, compact = true)
                                            }
                                        }
                                    }
                                }
                            }

                            // 캔버스 하단 여유 공간: 최근 생성한 이미지 20개 좌우 스크롤 썸네일 스트립
                            if (!typing && history.isNotEmpty() && importing == null && !(problem != null && running == null)) {
                                RecentThumbnailsStrip(
                                    vm = vm,
                                    recent = history.take(20),
                                    selectedIndex = selectedCanvasPage,
                                    onSelect = { idx ->
                                        canvasShowsDepth = false
                                        showLivePreview = false
                                        selectedCanvasPage = idx
                                    },
                                )
                            }
                        }

                        // 우측 레일이 접혀 있을 때 다시 여는 소형 플로팅 탭
                        if (railCollapsed && !tagDrawerOpen && !typing) {
                            val count = remember(draft.prompt) { WorkbenchDictionary.splitPromptTokens(draft.prompt).size }
                            Box(
                                Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 4.dp)
                                    .clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp))
                                    .background(GLASS_DEPTH_BG)
                                    .border(1.dp, GLASS_BORDER, RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp))
                                    .clickable { railCollapsed = false }
                                    .padding(horizontal = 6.dp, vertical = 10.dp)
                                    .testTag("expandTagRail"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("◀\n$count", color = Color.White, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), textAlign = TextAlign.Center)
                            }
                        }

                        // 좌측 76% 태그 서랍: 정확히 캔버스(76%) 영역만 덮어 우측 24% 태그 레일과 실시간 동기화!
                        LeftTagDrawerOverlay(
                            visible = tagDrawerOpen,
                            vm = vm,
                            initialTab = tagDrawerTab,
                            initialCategoryId = tagDrawerCategory,
                            typing = typing,
                            searchQuery = searchQuery,
                            onSearchQueryChange = handleTagSearchQuery,
                            onCommitSearchQuery = commitSearchQuery,
                            onClose = { tagDrawerOpen = false },
                            onOpenSystemSettings = { openSettingsSheet(1) },
                        )
                    }

                    // 우측 24% 세로 태그 레일: 좌측 서랍·키보드 검색 중에도 그대로 유지되어 실시간 동기화
                    if (!railCollapsed || typing) {
                        Spacer(Modifier.width(6.dp))
                        RightTagRail(
                            vm = vm,
                            prompt = draft.prompt,
                            enabledLoraCount = draft.loras.count { it.enabled },
                            dict = dict,
                            tagKinds = tagKinds,
                            translateTags = translateTags,
                            lastAddedTagNorm = lastAddedTagNorm,
                            guidanceMap = guidanceMap,
                            onInspectTag = { key ->
                                vm.playSound(UiSound.SELECT)
                                tagDrawerOpen = false
                                inspectedTagKey = key
                            },
                            onOpenSearch = {
                                vm.playSound(UiSound.SELECT)
                                openTagDrawer(TagDrawerTab.CATALOG, null)
                            },
                            onOpenLoraSettings = {
                                vm.playSound(UiSound.SELECT)
                                openSettingsSheet(0)
                            },
                            onOpenExpressionMixer = {
                                vm.playSound(UiSound.SELECT)
                                openTagDrawer(TagDrawerTab.EXPRESSION, null)
                            },
                            onCollapse = { railCollapsed = true },
                            modifier = Modifier.weight(0.24f).fillMaxHeight(),
                        )
                    }
                }
            }

            // 키보드가 올라왔을 때는 하단 액션 바를 숨겨 좌측 태그 카드·우측 레일에 공간을 집중한다.
            if (!typing) {
                GenerateBar(
                    vm = vm,
                    caps = caps,
                    draft = draft,
                    latest = latest,
                    pendingQuery = searchQuery,
                    onCommitQuery = commitSearchQueryImmediate,
                    running = running,
                    importing = importing,
                    failed = failed,
                    queue = queue,
                    showLivePreview = showLivePreview,
                    onToggleLivePreview = {
                        if (history.isNotEmpty()) {
                            tagDrawerOpen = false
                            showLivePreview = !showLivePreview
                        }
                    },
                )
            }
        }

        // 단일 통합 설정 하단 시트 (생성 설정 + 시스템 설정 일원화 — 우측 슬라이더 제거)
        AnimatedVisibility(
            visible = settingsOpen,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            UnifiedSettingsSheet(
                vm = vm,
                caps = caps,
                draft = draft,
                running = running,
                importing = importing,
                resumable = resumable != null,
                offer = offer,
                typing = typing,
                selectedTab = settingsTab,
                onSelectTab = { settingsTab = it },
                onLicenses = {
                    settingsOpen = false
                    onLicenses()
                },
                onClose = { settingsOpen = false },
            )
        }

        // 어떤 태그 사전에도 등록되지 않은 태그를 직접 입력 시도할 때 확인 다이얼로그
        pendingUnknownTags?.let { (rawToAdd, unknownList) ->
            AlertDialog(
                onDismissRequest = {
                    vm.playSound(UiSound.CANCEL)
                    pendingUnknownTags = null
                },
                modifier = Modifier.testTag("unknownTagConfirmDialog"),
                title = { Text("사전에 없는 태그 확인") },
                text = {
                    Text(
                        "다음 태그는 어떤 태그 사전에도 등록되어 있지 않습니다.\n\n" +
                            unknownList.joinToString("\n") { "• $it" } +
                            "\n\n그래도 프롬프트에 입력할까요?",
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingUnknownTags = null
                            vm.addPromptTags(rawToAdd)
                            vm.setPromptSearchQuery("")
                            vm.suggestions.close()
                        },
                        modifier = Modifier.testTag("confirmUnknownTag"),
                    ) { Text("입력") }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            vm.playSound(UiSound.CANCEL)
                            pendingUnknownTags = null
                        },
                        modifier = Modifier.testTag("cancelUnknownTag"),
                    ) { Text("취소") }
                },
            )
        }
    }
}

@Composable
private fun RecentThumbnailsStrip(
    vm: MainViewModel,
    recent: List<HistoryEntry>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    LaunchedEffect(selectedIndex, recent.size) {
        if (selectedIndex in recent.indices) {
            listState.animateScrollToItem((selectedIndex - 1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceContainerLow)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), MaterialTheme.shapes.small)
            .testTag("recentThumbStrip"),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(recent, key = { _, entry -> entry.id }) { idx, entry ->
            val selected = idx == selectedIndex
            val bmp by rememberImage(vm.thumbFile(entry), target = 160)
            Box(
                Modifier
                    .width(44.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.surfaceContainer)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) colors.primary else colors.outlineVariant,
                        shape = RoundedCornerShape(5.dp),
                    )
                    .clickable { onSelect(idx) }
                    .testTag("recentThumb:$idx"),
                contentAlignment = Alignment.Center,
            ) {
                bmp?.let {
                    Image(it, "최근 그림 ${idx + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.RunningQueueOverlay(vm: MainViewModel, running: GenState.Running, queue: GenQueue, compact: Boolean = false) {
    val redAccent = Color(0xFFFF4D4F)
    val redBg = Color(0x38EF4444)
    val redBorder = Color(0xCCEF4444)
    val rawFrac = (running.progress?.fraction ?: 0f).coerceIn(0f, 1f)
    val pct = (rawFrac * 100f).roundToInt().coerceIn(0, 100)
    val activePrompt = (running.job.source?.prompt ?: running.job.request.prompt).replace('\n', ' ')
    val cancelEnabled = !running.cancelling || queue.waiting > 0

    // 상단 진행/대기열 배지 (2장 이상일 때 순서·건너뛰기 칩 표시; 1장일 때만 백그라운드 안내)
    if (!compact || queue.total > 1) {
        Row(
            Modifier
                .align(if (compact) Alignment.TopCenter else Alignment.TopStart)
                .then(if (compact) Modifier else Modifier.fillMaxWidth())
                .padding(6.dp),
            Arrangement.spacedBy(6.dp),
            Alignment.CenterVertically,
        ) {
            if (!compact && queue.total <= 1) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(GLASS_DEPTH_BG)
                        .border(1.dp, GLASS_BORDER, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        "백그라운드에서도 그림 생성이 계속됩니다.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, shadow = OVERLAY_SHADOW),
                        maxLines = 1,
                    )
                }
            }
            if (queue.total > 1) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(GLASS_ACTIVE)
                        .border(1.dp, GLASS_BORDER, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .testTag("queue"),
                ) {
                    Text(
                        "${queue.total}장 중 ${queue.started}번째",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, shadow = OVERLAY_SHADOW),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                if (queue.waiting > 0) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(GLASS_DEPTH_BG)
                            .border(1.dp, GLASS_BORDER, RoundedCornerShape(999.dp))
                            .clickable(enabled = !running.cancelling, onClick = vm::skip)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                            .testTag("skip"),
                    ) {
                        Text(
                            "이 장만 취소",
                            color = Color(0xFFFCA5A5),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, shadow = OVERLAY_SHADOW),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    // 1장만 생성 중이어도 2장 이상일 때처럼 캔버스 위에 진행/대기 오버레이 카드를 띄우고 빨간 × 버튼으로 취소한다.
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(6.dp)
            .clip(MaterialTheme.shapes.small)
            .background(GLASS_DEPTH_BG)
            .border(1.dp, GLASS_BORDER, MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .testTag("runningQueueOverlay"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        // 현재 생성 중인 항목 (빨간 × 버튼이 유일한 취소 조작)
        Row(
            Modifier.fillMaxWidth().testTag("activeGenOverlayRow"),
            Arrangement.spacedBy(6.dp),
            Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                strokeWidth = 1.8.dp,
                color = Color(0xFF93C5FD),
            )
            Text(
                activePrompt.ifBlank { "생성 중..." },
                Modifier.weight(1f),
                color = Color.White,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, shadow = OVERLAY_SHADOW),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (running.cancelling) "취소 중" else if (queue.total > 1) "${queue.started}/${queue.total} · ${pct}%" else "${pct}%",
                color = Color(0xFF93C5FD),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, shadow = OVERLAY_SHADOW),
                fontWeight = FontWeight.Bold,
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (cancelEnabled) redBg else Color.White.copy(alpha = 0.08f))
                    .border(1.dp, if (cancelEnabled) redBorder else GLASS_BORDER, CircleShape)
                    .clickable(
                        enabled = cancelEnabled,
                        role = Role.Button,
                        onClickLabel = if (queue.waiting > 0) "모두 취소" else "취소",
                        onClick = vm::cancel,
                    )
                    .semantics { contentDescription = if (queue.waiting > 0) "모두 취소" else "취소" }
                    .testTag("cancel"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    null,
                    Modifier.size(15.dp),
                    tint = if (cancelEnabled) redAccent else Color.White.copy(alpha = 0.45f),
                )
            }
        }
        // 대기열에 쌓인 추가 배치 항목들 (각각 빨간 ×로 개별 제거)
        for (batch in queue.batches.take(3)) {
            androidx.compose.runtime.key(batch.id) {
                val job = batch.jobs.first()
                val promptText = (job.source?.prompt ?: job.request.prompt).replace('\n', ' ')
                Row(
                    Modifier.fillMaxWidth().testTag("batch"),
                    Arrangement.spacedBy(6.dp),
                    Alignment.CenterVertically,
                ) {
                    Text(
                        promptText,
                        Modifier.weight(1f),
                        color = Color.White.copy(alpha = 0.88f),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, shadow = OVERLAY_SHADOW),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${batch.jobs.size}장",
                        color = Color(0xFFBAE6FD),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    )
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(redBg)
                            .border(1.dp, redBorder, CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "대기열에서 빼기",
                                onClick = { vm.removeBatch(batch.id) },
                            )
                            .semantics { contentDescription = "대기열에서 빼기" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(14.dp), tint = redAccent)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopSpecPill(caps: Capabilities, draft: Draft, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val sizeShort = draft.size?.let { "${maxOf(it.width, it.height)}" } ?: ""
    val summary = listOf(sizeShort, "${draft.steps}s", "CFG ${formatCfg(draft.cfg)}").filter { it.isNotBlank() }.joinToString("·")
    Box(
        Modifier
            .padding(start = 8.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceContainerHighest.copy(alpha = 0.7f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .testTag("topSpecPill"),
    ) {
        Text(summary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = colors.onSurfaceVariant, maxLines = 1)
    }
}

private val GLASS_BG = Color.Black.copy(alpha = 0.28f)
private val GLASS_DEPTH_BG = Color.Black.copy(alpha = 0.36f)
private val GLASS_BORDER = Color.White.copy(alpha = 0.20f)
private val GLASS_ACTIVE = Color(0x8A2F80ED)
private val OVERLAY_SHADOW = Shadow(color = Color.Black.copy(alpha = 0.55f), offset = Offset(0f, 1f), blurRadius = 3f)

/**
 * 캔버스 통합 영역:
 * - 생성 이미지 좌우 스와이프 비교 (HorizontalPager)
 * - 이미지 탭 시 오버레이 UI 자연스럽게 페이드 토글 (프롬프트·제작정보 상세 화면 이동 없음)
 * - 옅은 반투명 글래스 오버레이 + 아이콘 버튼(저장·공유·시드 고정)
 * - 태그/추천 클릭 시 캔버스 위에 통합 태그 카드 프리뷰 표시
 */
@Composable
private fun UnifiedCanvasContent(
    vm: MainViewModel,
    draft: Draft,
    history: List<HistoryEntry>,
    selectedPage: Int,
    onPageChanged: (Int) -> Unit,
    lastPreview: Bitmap?,
    onPreviewConsumed: () -> Unit,
    showDepth: Boolean,
    onToggleDepth: (Boolean) -> Unit,
    inspectedTagKey: String?,
    onInspectTag: (String?) -> Unit,
    poseMatch: PoseDepthMatch?,
    poseAnnotation: PoseKeypointAnnotation?,
    showKeypoints: Boolean,
    translateTags: Boolean,
    guidanceMap: Map<String, TagGuidanceStatus>,
    onToggleRailCollapsed: () -> Unit,
    onOpenTagDrawerCategory: (String?) -> Unit,
    onOpenTagDrawerSwipe: () -> Unit,
) {
    val context = LocalContext.current
    val match = poseMatch
    val depthImage by rememberPoseDepthImage(vm, if (showDepth) match else null)

    var showChrome by rememberSaveable { mutableStateOf(true) }
    val pagerState = rememberPagerState(initialPage = selectedPage.coerceIn(0, (history.size - 1).coerceAtLeast(0)), pageCount = { history.size.coerceAtLeast(1) })
    val latestId = history.firstOrNull()?.id
    LaunchedEffect(latestId) {
        if (latestId != null) {
            pagerState.scrollToPage(0)
            showChrome = true
        }
    }
    LaunchedEffect(selectedPage, history.size) {
        if (selectedPage in history.indices && pagerState.currentPage != selectedPage) {
            pagerState.animateScrollToPage(selectedPage)
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
    }
    val currentEntry = history.getOrNull(pagerState.currentPage)
    val missingWarnings = remember(guidanceMap) {
        guidanceMap.values.flatMap { it.missingBodyParts }.distinct()
    }

    // 가장 좌측(page 0) 그림 상태에서 좌측 가장자리에서 우측으로(더 좌측 화면으로) 밀면 태그 서랍을 연다.
    val leftEdgeNestedScroll = remember(pagerState, onOpenTagDrawerSwipe) {
        var overscrollAccum = 0f
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && pagerState.currentPage == 0 && available.x > 0f) {
                    overscrollAccum += available.x
                    if (overscrollAccum > 64f) {
                        overscrollAccum = 0f
                        onOpenTagDrawerSwipe()
                    }
                } else {
                    overscrollAccum = 0f
                }
                return Offset.Zero
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 1. 본문: 예상 Depth(키포인트 오버레이 포함) 또는 스와이프 가능한 생성 이미지 비교 캔버스
        if (showDepth) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0E131B))
                    .pointerInput(onOpenTagDrawerSwipe) {
                        var dragSum = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragSum = 0f },
                            onDragEnd = {
                                if (dragSum > 72f) onOpenTagDrawerSwipe()
                                dragSum = 0f
                            },
                            onDragCancel = { dragSum = 0f },
                        ) { _, dragAmount -> dragSum += dragAmount }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showChrome = !showChrome },
                Alignment.Center,
            ) {
                if (match != null) {
                    depthImage?.let { img ->
                        Image(
                            img, "예상 Depth",
                            Modifier.fillMaxSize().testTag("canvasDepthImage"),
                            contentScale = ContentScale.Fit,
                        )
                        if (showKeypoints && poseAnnotation != null) {
                            DepthKeypointOverlay(
                                imageWidth = img.width,
                                imageHeight = img.height,
                                annotation = poseAnnotation,
                                onTapKeypoint = { def -> onOpenTagDrawerCategory(def.categoryGroupId) },
                                onTapEmpty = { showChrome = !showChrome },
                                modifier = Modifier.fillMaxSize().testTag("depthKeypointOverlay"),
                            )
                        }
                    } ?: CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Column(
                        Modifier.padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "자세 태그(standing, sitting 등)를 넣으면\n예상 Depth와 키포인트가 표시됩니다",
                            color = Color(0xFFB8C7D9),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(GLASS_ACTIVE)
                                .border(1.dp, GLASS_BORDER, RoundedCornerShape(999.dp))
                                .clickable {
                                    vm.playSound(UiSound.SELECT)
                                    vm.cyclePoseDepth(1)
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text("기본 자세 적용 (standing)", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else if (history.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().nestedScroll(leftEdgeNestedScroll).testTag("canvasPager"),
                key = { idx -> history.getOrNull(idx)?.id ?: idx },
            ) { page ->
                val entry = history[page]
                ResultCanvas(
                    file = vm.imageFile(entry),
                    prompt = entry.info.prompt,
                    preview = if (page == 0) lastPreview else null,
                    onLoaded = if (page == 0) onPreviewConsumed else ({}),
                    tag = if (page == pagerState.currentPage) "result" else "result:$page",
                    onTap = {
                        showChrome = !showChrome
                        onToggleRailCollapsed()
                    },
                )
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(onOpenTagDrawerSwipe) {
                        var dragSum = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragSum = 0f },
                            onDragEnd = {
                                if (dragSum > 72f) onOpenTagDrawerSwipe()
                                dragSum = 0f
                            },
                            onDragCancel = { dragSum = 0f },
                        ) { _, dragAmount -> dragSum += dragAmount }
                    },
                Alignment.Center,
            ) { EmptyCanvas() }
        }

        // 2. 반투명 오버레이 UI (이미지 탭 시 자연스럽게 페이드 인/아웃)
        val overlayVisible = (showChrome || (!showDepth && history.isEmpty())) && inspectedTagKey == null

        // 좌측 상단: 원버튼 Depth 토글 (1회 탭 → Depth 활성화, 2회 탭 → 이미지 복귀)
        AnimatedVisibility(
            visible = overlayVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        ) {
            val activeBg = Color(0xEB2563EB)
            val activeBorder = Color(0xFF93C5FD)
            Row(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (showDepth) activeBg else GLASS_BG)
                    .border(if (showDepth) 1.8.dp else 1.dp, if (showDepth) activeBorder else GLASS_BORDER, RoundedCornerShape(999.dp))
                    .clickable(role = Role.Button) {
                        val next = !showDepth
                        vm.playSound(if (next) UiSound.SELECT else UiSound.CANCEL)
                        onToggleDepth(next)
                    }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
                    .semantics {
                        selected = showDepth
                        stateDescription = if (showDepth) "ON" else "OFF"
                    }
                    .testTag("canvasModeDepth"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (showDepth) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.45f)),
                )
                Text(
                    if (showDepth) "Depth ON" else "Depth",
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, shadow = OVERLAY_SHADOW),
                    color = if (showDepth) Color.White else Color.White.copy(alpha = 0.88f),
                    fontWeight = if (showDepth) FontWeight.ExtraBold else FontWeight.SemiBold,
                )
            }
        }

        // 우측 상단: Depth 모드면 키포인트 토글만 표시 (저장은 기록 화면에서만 수행)
        AnimatedVisibility(
            visible = overlayVisible && showDepth && match != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (showKeypoints) GLASS_ACTIVE else GLASS_BG)
                    .border(1.dp, GLASS_BORDER, RoundedCornerShape(999.dp))
                    .clickable {
                        vm.playSound(UiSound.SELECT)
                        vm.setShowKeypoints(!showKeypoints)
                    }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .testTag("toggleDepthKeypoints"),
            ) {
                Text(
                    if (showKeypoints) "키포인트 ON" else "키포인트 OFF",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, shadow = OVERLAY_SHADOW),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 우측 하단: 프롬프트 잘림 안내 배지만 필요 시 표시 (소요 시간·페이지 배지 제거)
        AnimatedVisibility(
            visible = overlayVisible && !showDepth && currentEntry?.info?.promptCut == true,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(GLASS_DEPTH_BG)
                    .border(1.dp, GLASS_BORDER, RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .testTag("cutNoticeBadge"),
            ) {
                Text(
                    "글이 너무 길어 뒤쪽은 그림에 반영되지 않았습니다.",
                    color = Color(0xFFFDE68A),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, shadow = OVERLAY_SHADOW),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 하단 중앙: Depth 모드일 때 키포인트 가시성 범례 + 보이지 않는 부위 경고 + 자세·앵글 순환 컨트롤
        AnimatedVisibility(
            visible = overlayVisible && showDepth && match != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
        ) {
            match?.let { m ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (missingWarnings.isNotEmpty()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(Color(0xCC78350F))
                                .border(1.dp, Color(0xFFFBBF24), MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("depthMissingPartWarning"),
                        ) {
                            Text(
                                "⚠ 가림: ${missingWarnings.joinToString(", ")}",
                                color = Color(0xFFFEF3C7),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, shadow = OVERLAY_SHADOW),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (showKeypoints && poseAnnotation != null) {
                        DepthKeypointLegendBar(
                            annotation = poseAnnotation,
                            onSelectCategory = onOpenTagDrawerCategory,
                        )
                    }
                    DepthCanvasOverlayControls(
                        match = m,
                        onPoseStep = vm::cyclePoseDepth,
                        onHorizStep = vm::cyclePoseHorizontalAngle,
                        onVertStep = vm::cyclePoseVerticalAngle,
                    )
                }
            }
        }

        // 3. 통합 태그 카드 프리뷰 오버레이 (태그 탭 시 캔버스 위에 즉시 표시 + 의존성 태그 + 키포인트 경고)
        AnimatedVisibility(
            visible = inspectedTagKey != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            inspectedTagKey?.let { key ->
                val norm = WorkbenchDictionary.canonicalNorm(key.removePrefix("@"))
                CanvasTagCardOverlay(
                    vm = vm,
                    rawTag = key,
                    prompt = draft.prompt,
                    translateTags = translateTags,
                    guidance = guidanceMap[norm],
                    onOpenInDrawer = { catId ->
                        onInspectTag(null)
                        onOpenTagDrawerCategory(catId)
                    },
                    onClose = { onInspectTag(null) },
                )
            }
        }
    }
}

/** 예상 Depth 이미지 위에 Workbench 9개 신체 키포인트를 정확히 투영해 그리고, 탭 시 해당 부위 도감으로 연결한다. */
@Composable
private fun DepthKeypointOverlay(
    imageWidth: Int,
    imageHeight: Int,
    annotation: PoseKeypointAnnotation,
    onTapKeypoint: (app.anima.phone.data.KeypointDef) -> Unit,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visiblePoints = remember(annotation) {
        PoseKeypoints.DEFS.mapNotNull { def ->
            val p = annotation.points[def.key] ?: return@mapNotNull null
            if (!annotation.hasPoint(def.key)) return@mapNotNull null
            def to p
        }
    }
    if (visiblePoints.isEmpty()) return

    val srcW = (annotation.canvasWidth.takeIf { it > 0 } ?: imageWidth).coerceAtLeast(1).toFloat()
    val srcH = (annotation.canvasHeight.takeIf { it > 0 } ?: imageHeight).coerceAtLeast(1).toFloat()

    Canvas(
        modifier.pointerInput(visiblePoints, srcW, srcH, imageWidth, imageHeight) {
            detectTapGestures { tap ->
                val cw = size.width.toFloat()
                val ch = size.height.toFloat()
                val scale = minOf(cw / imageWidth.coerceAtLeast(1), ch / imageHeight.coerceAtLeast(1))
                val drawW = imageWidth * scale
                val drawH = imageHeight * scale
                val ox = (cw - drawW) / 2f
                val oy = (ch - drawH) / 2f
                val hitR = maxOf(34f, minOf(drawW, drawH) * 0.075f)
                var bestDef: app.anima.phone.data.KeypointDef? = null
                var bestDist = Float.MAX_VALUE
                for ((def, pt) in visiblePoints) {
                    val px = ox + (pt.first / srcW) * drawW
                    val py = oy + (pt.second / srcH) * drawH
                    val dist = kotlin.math.hypot((px - tap.x).toDouble(), (py - tap.y).toDouble()).toFloat()
                    if (dist <= hitR && dist < bestDist) {
                        bestDist = dist
                        bestDef = def
                    }
                }
                if (bestDef != null) onTapKeypoint(bestDef) else onTapEmpty()
            }
        },
    ) {
        val cw = size.width
        val ch = size.height
        val scale = minOf(cw / imageWidth.coerceAtLeast(1), ch / imageHeight.coerceAtLeast(1))
        val drawW = imageWidth * scale
        val drawH = imageHeight * scale
        val ox = (cw - drawW) / 2f
        val oy = (ch - drawH) / 2f
        val radius = maxOf(10f, minOf(drawW, drawH) * 0.022f)
        val strokeW = maxOf(2f, radius * 0.16f)

        for ((def, pt) in visiblePoints) {
            val cx = ox + (pt.first / srcW) * drawW
            val cy = oy + (pt.second / srcH) * drawH
            val center = Offset(cx, cy)
            drawCircle(color = Color(def.colorHex).copy(alpha = 0.58f), radius = radius, center = center)
            drawCircle(color = Color.Black.copy(alpha = 0.88f), radius = radius, center = center, style = Stroke(width = strokeW))
        }
    }
}

/** 현재 자세에서 보이는 부위(탭하면 도감 이동)와 보이지 않는 부위(가림 예측)를 표시하는 범례 바. */
@Composable
private fun DepthKeypointLegendBar(
    annotation: PoseKeypointAnnotation,
    onSelectCategory: (String?) -> Unit,
) {
    val visible = remember(annotation) { annotation.visibleLegendDefs }
    val hidden = remember(annotation) { annotation.hiddenLegendDefs }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(GLASS_DEPTH_BG)
            .border(1.dp, GLASS_BORDER, MaterialTheme.shapes.small)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("depthKeypointLegend"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (def in visible) {
            Row(
                Modifier.clickable { onSelectCategory(def.categoryGroupId) },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(def.colorHex)))
                Text(def.legendLabel, color = Color.White, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, shadow = OVERLAY_SHADOW))
            }
        }
        if (hidden.isNotEmpty()) {
            Text(
                "안 보임: ${hidden.joinToString("·") { it.legendLabel }}",
                color = Color(0xFFFDE68A),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, shadow = OVERLAY_SHADOW),
            )
        }
    }
}

@Composable
private fun OverlayIconAction(
    iconRes: Int,
    description: String,
    tag: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) GLASS_ACTIVE else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = description,
            modifier = Modifier.size(18.dp),
            tint = Color.White,
        )
    }
}

/** 캔버스 위에 뜨는 통합 태그 카드 프리뷰(일러스트 + 카테고리 + 의존성 태그 + 키포인트 경고 + 추가/제거). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CanvasTagCardOverlay(
    vm: MainViewModel,
    rawTag: String,
    prompt: String,
    translateTags: Boolean,
    guidance: TagGuidanceStatus?,
    onOpenInDrawer: (String?) -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dict by vm.workbenchDict.collectAsStateWithLifecycle()
    val covReady by vm.covarianceReady.collectAsStateWithLifecycle()
    val disabledDepParents by vm.disabledDepParents.collectAsStateWithLifecycle()
    val meta = remember(dict, rawTag) { dict?.find(rawTag) }
    val cardTag = meta?.tag ?: rawTag
    val cardImage by rememberTagCardImage(vm, cardTag)
    val estimate = remember(cardTag, prompt, covReady) { vm.estimateDetail(cardTag) }
    val inPrompt = remember(prompt, meta, rawTag) {
        if (meta != null) WorkbenchDictionary.hasTag(prompt, meta)
        else WorkbenchDictionary.canonicalNorm(rawTag) in WorkbenchDictionary.parseNormalizedTags(prompt)
    }
    val presentNorms = remember(prompt) { WorkbenchDictionary.parseNormalizedTags(prompt).toSet() }
    val depsEnabled = meta == null || WorkbenchDictionary.canonicalNorm(meta.tag) !in disabledDepParents
    val catColor = parseCategoryColor(meta?.groupAccentRgb, colors.primary)
    val scoreColor = workbenchScoreColor(estimate, colors.onSurfaceVariant)

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.24f))
                .pointerInput(onClose) { detectTapGestures { onClose() } },
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(10.dp)
                .pointerInput(Unit) { detectTapGestures { } }
                .testTag("canvasTagCardOverlay"),
            shape = MaterialTheme.shapes.large,
            color = colors.surfaceContainer.copy(alpha = 0.96f),
            tonalElevation = 4.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, catColor.copy(alpha = 0.55f)),
        ) {
            Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.Top) {
                    Box(
                        Modifier
                            .size(86.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceContainerLowest)
                            .border(1.dp, catColor.copy(alpha = 0.35f), MaterialTheme.shapes.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        cardImage?.let {
                            Image(it, meta?.displayLabel ?: rawTag, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } ?: Text(
                            meta?.korLabel?.ifBlank { rawTag } ?: rawTag,
                            Modifier.padding(6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(catColor))
                                Text(
                                    meta?.groupTitle ?: "직접 입력",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = catColor,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onClose)
                                    .testTag("closeTagCardOverlay"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(R.drawable.ic_close), "닫기", Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                        Text(
                            if (translateTags) (meta?.displayLabel ?: rawTag) else cardTag,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            cardTag,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (estimate != null) {
                            Text(
                                "${workbenchStateLabel(estimate)} ${formatLift(estimate.combinedLift)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = scoreColor,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        val cardDesc = meta?.detail?.ifBlank { meta.desc } ?: meta?.desc
                        if (!cardDesc.isNullOrBlank()) {
                            val refColor = workbenchDescriptionRefColor()
                            val formatted = remember(cardDesc, refColor) { workbenchDescriptionAnnotatedString(cardDesc, refColor) }
                            Text(
                                formatted,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurface,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                // 키포인트 가림 / 저점수 경고 배너
                if (guidance != null && guidance.hasWarning) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(if (guidance.missingBodyParts.isNotEmpty()) Color(0x28F59E0B) else Color(0x24EF4444))
                            .border(
                                1.dp,
                                if (guidance.missingBodyParts.isNotEmpty()) Color(0xFFD97706) else colors.error,
                                MaterialTheme.shapes.small,
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("tagCardGuidanceWarning"),
                    ) {
                        Text(
                            "⚠ ${guidance.warningMessage}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = colors.onSurface,
                        )
                    }
                }
                // 워크벤치 의존성 태그 (기본 자동 활성 · 의존+ 버튼으로 비활성화(회색) 토글)
                if (meta != null && meta.dependencies.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(
                                "자동 의존 태그",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurfaceVariant,
                            )
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (depsEnabled) colors.primaryContainer else colors.surfaceContainerHighest)
                                    .border(1.dp, if (depsEnabled) colors.primary else colors.outlineVariant, RoundedCornerShape(999.dp))
                                    .clickable { vm.toggleTagDependencies(meta) }
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .testTag("toggleCardDeps"),
                            ) {
                                Text(
                                    if (depsEnabled) "의존+ ON" else "의존+ OFF",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                    color = if (depsEnabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.65f),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                        for (dep in meta.dependencies) {
                            val hasDep = depsEnabled || WorkbenchDictionary.canonicalNorm(dep) in presentNorms
                            val depBlue = Color(0xFF2563EB)
                            val chipActive = depsEnabled && hasDep
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (chipActive) depBlue.copy(alpha = 0.16f) else if (!depsEnabled) colors.surfaceContainerHighest else Color.Transparent)
                                    .border(1.dp, if (chipActive) depBlue else colors.outlineVariant, RoundedCornerShape(999.dp))
                                    .clickable { vm.toggleTagDependencies(meta) }
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                                    .testTag("cardDepChip:$dep"),
                            ) {
                                Text(
                                    if (chipActive) "✓ $dep" else dep,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = if (chipActive) depBlue else colors.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                            }
                        }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    if (meta != null) {
                        TextButton(onClick = { onOpenInDrawer(meta.groupId) }) {
                            Text("도감에서 보기")
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    TextButton(
                        onClick = {
                            if (meta != null) vm.toggleWorkbenchTag(meta) else vm.toggleRawPromptTag(rawTag)
                            onClose()
                        },
                        modifier = Modifier.testTag("toggleTagCardOverlay"),
                    ) {
                        Text(
                            if (inPrompt) "프롬프트에서 제거" else "프롬프트에 추가",
                            color = if (inPrompt) colors.error else colors.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/** Workbench의 example-meta-box를 옮긴 반투명 하단 오버레이 자세·앵글 순환 바. */
@Composable
private fun DepthCanvasOverlayControls(
    match: PoseDepthMatch,
    onPoseStep: (Int) -> Unit,
    onHorizStep: (Int) -> Unit,
    onVertStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(GLASS_DEPTH_BG)
            .border(1.dp, GLASS_BORDER, MaterialTheme.shapes.small)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("depthOverlayControls"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        DepthCycleRow("자세", match.poseTags.joinToString(" + "), onPrev = { onPoseStep(-1) }, onNext = { onPoseStep(1) })
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                DepthCycleRow("좌우", match.horizontalLabel, onPrev = { onHorizStep(-1) }, onNext = { onHorizStep(1) })
            }
            Box(Modifier.weight(1f)) {
                DepthCycleRow("상하", match.verticalLabel, onPrev = { onVertStep(-1) }, onNext = { onVertStep(1) })
            }
        }
        if (match.compatibility.level != "ok") {
            Text(
                match.compatibility.note.ifBlank { "이 자세와 앵글 조합은 구도가 어색할 수 있습니다." },
                style = MaterialTheme.typography.bodySmall.copy(shadow = OVERLAY_SHADOW),
                color = if (match.compatibility.level == "incompatible") Color(0xFFFCA5A5) else Color(0xFFFDE68A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DepthCycleRow(label: String, value: String, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(shadow = OVERLAY_SHADOW), color = Color.White.copy(alpha = 0.78f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("◁", Modifier.clickable(onClick = onPrev).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, style = MaterialTheme.typography.bodySmall.copy(shadow = OVERLAY_SHADOW))
            Text(value, color = Color.White, style = MaterialTheme.typography.bodySmall.copy(shadow = OVERLAY_SHADOW), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("▷", Modifier.clickable(onClick = onNext).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, style = MaterialTheme.typography.bodySmall.copy(shadow = OVERLAY_SHADOW))
        }
    }
}

/**
 * 우측 24% 세로 태그 레일:
 * - 좌측 76% 태그 서랍이 열려 있어도 가려지지 않고 실시간으로 태그가 추가·제거되는 모습을 함께 본다.
 * - 캐릭터 태그는 항상 최상단에 고정 강조되며, 보이지 않는 신체 부위(키포인트 경고)나 누락된 의존 태그를 즉시 표시한다.
 */
@Composable
private fun RightTagRail(
    vm: MainViewModel,
    prompt: String,
    enabledLoraCount: Int,
    dict: WorkbenchDictionary?,
    tagKinds: Map<String, app.anima.phone.data.Tag.Kind>,
    translateTags: Boolean,
    lastAddedTagNorm: String?,
    guidanceMap: Map<String, TagGuidanceStatus>,
    onInspectTag: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenLoraSettings: () -> Unit,
    onOpenExpressionMixer: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val grouped = remember(dict, prompt, tagKinds) {
        val d = dict
        if (d != null) {
            d.groupPromptTokens(prompt, tagKinds).map { g ->
                Triple(g.title, g.accentRgb to (g.groupId == WorkbenchDictionary.CHARACTER_GROUP_ID), g.tokens)
            }
        } else {
            val rawToks = WorkbenchDictionary.splitPromptTokens(prompt)
            if (rawToks.isEmpty()) emptyList()
            else {
                val chars = ArrayList<app.anima.phone.data.CategorizedPromptToken>()
                val others = ArrayList<app.anima.phone.data.CategorizedPromptToken>()
                for (raw in rawToks) {
                    val norm = WorkbenchDictionary.canonicalNorm(raw.removePrefix("@"))
                    val tok = app.anima.phone.data.CategorizedPromptToken(raw, null)
                    if (tagKinds[norm] == app.anima.phone.data.Tag.Kind.CHARACTER) chars.add(tok) else others.add(tok)
                }
                buildList<Triple<String, Pair<String?, Boolean>, List<app.anima.phone.data.CategorizedPromptToken>>> {
                    if (chars.isNotEmpty()) add(Triple("캐릭터", WorkbenchDictionary.CHARACTER_ACCENT_RGB to true, chars))
                    if (others.isNotEmpty()) add(Triple("태그", (null as String?) to false, others))
                }
            }
        }
    }
    val totalCount = remember(grouped) { grouped.sumOf { it.third.size } }

    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceContainerLow)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.medium)
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .testTag("promptTagList"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            Arrangement.Start,
            Alignment.CenterVertically,
        ) {
            Text(
                "태그 $totalCount",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                color = colors.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        // 캐릭터 최상단 위에 적용 중인 LoRA 수(LoRA+N)를 항상 표기 (트리거 워드는 본 태그에 미노출)
        if (enabledLoraCount > 0) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF7C3AED).copy(alpha = 0.18f))
                    .border(1.dp, Color(0xFF7C3AED).copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenLoraSettings)
                    .padding(horizontal = 5.dp, vertical = 2.5.dp)
                    .testTag("railLoraBadge"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "LoRA+$enabledLoraCount",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                    color = Color(0xFF7C3AED),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        if (totalCount == 0) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onOpenSearch)
                    .padding(4.dp),
                Alignment.Center,
            ) {
                Text(
                    "좌측 ☰\n탭하여\n태그 검색",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val disabledDepParents by vm.disabledDepParents.collectAsStateWithLifecycle()
                val autoUncensored by vm.autoUncensored.collectAsStateWithLifecycle()
                val showAutoUncensored = remember(autoUncensored, prompt, dict) {
                    autoUncensored && WorkbenchDictionary.shouldAutoAddUncensored(prompt, dict)
                }
                // 워크벤치 방식: 다른 카테고리 간 빈공간을 50% 축소(3dp)해 1줄 칩 정보량을 극대화한다.
                grouped.forEachIndexed { gIdx, (_, metaPair, tokens) ->
                    if (gIdx > 0) Spacer(Modifier.height(3.dp))
                    val (accentRgb, isChar) = metaPair
                    for (tok in tokens) {
                        val norm = WorkbenchDictionary.canonicalNorm(tok.raw.removePrefix("@"))
                        val guidance = guidanceMap[norm]
                        val entry = tok.entry
                        val depCount = entry?.dependencies?.size ?: 0
                        val depsEnabled = entry == null || WorkbenchDictionary.canonicalNorm(entry.tag) !in disabledDepParents
                        val isUnknown = entry == null && !isChar && norm !in tagKinds
                        RightRailTagItem(
                            accentRgb = accentRgb,
                            raw = tok.raw,
                            korLabel = entry?.korLabel,
                            translateTags = translateTags,
                            isCharacter = isChar,
                            isUnknown = isUnknown,
                            isLastAdded = lastAddedTagNorm != null && norm == lastAddedTagNorm,
                            guidance = guidance,
                            depCount = depCount,
                            depsEnabled = depsEnabled,
                            onInspect = {
                                vm.playSound(UiSound.SELECT)
                                onInspectTag(tok.raw)
                            },
                            onToggleDeps = { if (entry != null) vm.toggleTagDependencies(entry) },
                            onRemove = { vm.toggleRawPromptTag(tok.raw) },
                        )
                    }
                }
                if (showAutoUncensored) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.secondaryContainer.copy(alpha = 0.45f))
                            .border(1.dp, colors.secondary.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("autoUncensoredChip"),
                    ) {
                        Text(
                            if (translateTags) "자동·무검열" else "auto·uncensored",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.sp, lineHeight = 9.sp),
                            color = colors.secondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                RightRailAutoExpressionCard(
                    vm = vm,
                    translateTags = translateTags,
                    onOpenExpressionMixer = onOpenExpressionMixer,
                )
            }
        }
        if (totalCount == 0) {
            RightRailAutoExpressionCard(
                vm = vm,
                translateTags = translateTags,
                onOpenExpressionMixer = onOpenExpressionMixer,
            )
        }
        // 태그 하단 액션 바: ◇ 카드 뽑기 + 비우기(동일 크기, 비우기 빨간색)
        var confirmingClear by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.primaryContainer.copy(alpha = 0.45f))
                    .border(1.dp, colors.primary.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .clickable { vm.drawRandomTopRecommendation() }
                    .testTag("drawRecommendCard"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "◇",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 13.sp),
                    color = colors.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            val canClear = totalCount > 0
            Box(
                Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (canClear) colors.errorContainer.copy(alpha = 0.35f) else colors.errorContainer.copy(alpha = 0.12f))
                    .border(
                        1.dp,
                        if (canClear) colors.error.copy(alpha = 0.72f) else colors.error.copy(alpha = 0.25f),
                        RoundedCornerShape(6.dp),
                    )
                    .clickable(enabled = canClear) {
                        vm.playSound(UiSound.WARNING)
                        confirmingClear = true
                    }
                    .testTag("clearPromptTags"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "초기화",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                    color = if (canClear) colors.error else colors.error.copy(alpha = 0.4f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        if (confirmingClear) {
            AlertDialog(
                onDismissRequest = { confirmingClear = false },
                title = { Text("태그를 초기화할까요?") },
                text = { Text("현재 입력된 태그 ${totalCount}개가 모두 초기화됩니다.") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmingClear = false
                            vm.clearPromptWithSound()
                        },
                        modifier = Modifier.testTag("confirmClearPromptTags"),
                    ) {
                        Text("초기화", color = colors.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingClear = false }) { Text("취소") }
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RightRailTagItem(
    accentRgb: String?,
    raw: String,
    korLabel: String?,
    translateTags: Boolean,
    isCharacter: Boolean,
    isUnknown: Boolean,
    isLastAdded: Boolean,
    guidance: TagGuidanceStatus?,
    depCount: Int,
    depsEnabled: Boolean,
    onInspect: () -> Unit,
    onToggleDeps: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val charColor = characterAccentColor()
    val orangeUnknown = Color(0xFFF97316)
    val depBlue = Color(0xFF2563EB)
    val catColor = if (isCharacter) charColor else remember(accentRgb) { parseCategoryColor(accentRgb, colors.primary) }
    val hasMissingPart = guidance?.missingBodyParts?.isNotEmpty() == true
    val hasLowScore = guidance?.lowScore == true
    // 의존성이 있어도 본 태그 색상은 원래 카테고리를 유지하고, 오른쪽 +N 배지만 파란색/회색으로 표시한다.
    val borderColor = when {
        hasMissingPart -> Color(0xFFD97706)
        hasLowScore -> colors.error
        isUnknown -> orangeUnknown
        isCharacter -> charColor.copy(alpha = 0.90f)
        else -> catColor.copy(alpha = 0.45f)
    }
    val bgColor = when {
        hasMissingPart -> Color(0x1FF59E0B)
        hasLowScore -> colors.errorContainer.copy(alpha = 0.28f)
        isUnknown -> orangeUnknown.copy(alpha = 0.12f)
        isCharacter -> charColor.copy(alpha = 0.22f)
        else -> catColor.copy(alpha = 0.12f)
    }
    val rawClean = raw.replace("\\(", "(").replace("\\)", ")")
    val display = if (translateTags) korLabel?.takeIf(String::isNotBlank) ?: rawClean else rawClean

    // 가장 마지막에 추가한 태그는 초록색 외곽 테두리를 한 번 더 둘러 즉시 식별한다.
    Box(
        Modifier
            .fillMaxWidth()
            .then(
                if (isLastAdded) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.8.dp, Color(0xFF22C55E), RoundedCornerShape(8.dp))
                        .padding(1.dp)
                        .testTag("lastAddedTag:$raw")
                } else Modifier,
            ),
    ) {
        // X 버튼 제거 · 꾹 누르기로 삭제 · 세로 박스 크기 30% 확대
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(bgColor)
                .border(if (isCharacter || isUnknown || hasMissingPart || hasLowScore) 1.2.dp else 0.8.dp, borderColor, RoundedCornerShape(6.dp))
                .testTag("promptChip:$raw")
                .combinedClickable(
                    onClickLabel = "태그 상세 보기",
                    onLongClickLabel = "태그 제거",
                    onClick = onInspect,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRemove()
                    },
                )
                .padding(horizontal = 5.dp, vertical = 4.5.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 13.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(if (isUnknown) orangeUnknown else catColor),
            )
            if (hasMissingPart || hasLowScore) {
                Text(
                    "⚠",
                    color = if (hasMissingPart) Color(0xFFD97706) else colors.error,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    modifier = Modifier.testTag("railWarn:$raw"),
                )
            }
            Text(
                display,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp, lineHeight = 12.sp),
                color = if (isCharacter) charColor else colors.onSurface,
                fontWeight = if (isCharacter) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (depCount > 0) {
                Text(
                    "+$depCount",
                    Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (depsEnabled) depBlue.copy(alpha = 0.20f) else colors.surfaceContainerHighest)
                        .border(0.5.dp, if (depsEnabled) depBlue.copy(alpha = 0.65f) else colors.outlineVariant, RoundedCornerShape(3.dp))
                        .clickable(onClick = onToggleDeps)
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                        .testTag("railDep:$raw")
                        .semantics { stateDescription = if (depsEnabled) "on" else "off" },
                    color = if (depsEnabled) depBlue else colors.onSurfaceVariant.copy(alpha = 0.55f),
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PromptSearchBox(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    suggestions: TagSuggestions,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .heightIn(min = 44.dp)
            .onFocusChanged {
                if (focused && !it.isFocused) suggestions.close()
                focused = it.isFocused
            }
            .testTag("prompt")
            .semantics { contentDescription = "프롬프트 태그 검색" },
        placeholder = { Text("태그 검색 · 직접 입력", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = {
            Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onSubmit, Modifier.size(34.dp).testTag("commitPromptQuery")) {
                    Icon(painterResource(R.drawable.ic_add), "태그 추가", Modifier.size(18.dp), tint = colors.primary)
                }
            }
        } else null,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }, onSearch = { onSubmit() }),
        shape = MaterialTheme.shapes.small,
        colors = fieldColors(),
    )
}

/**
 * 생성 설정과 시스템 설정을 하나로 일원화한 하단 시트 오버레이.
 * 상단 `[생성 | 시스템]` 탭으로 전환하며, 우측 슬라이더 없이 한 손으로 조작한다.
 */
@Composable
private fun UnifiedSettingsSheet(
    vm: MainViewModel,
    caps: Capabilities?,
    draft: Draft,
    running: GenState.Running?,
    importing: ImportState.Running?,
    resumable: Boolean,
    offer: DownloadOffer,
    typing: Boolean,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onLicenses: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        // 배경 스크림: pointerInput을 사용해 하위 시트의 semantics 트리를 병합하지 않는다.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .pointerInput(onClose) { detectTapGestures { onClose() } },
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { stateDescription = "open" }
                .testTag("settingsDrawer"),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = colors.background,
            tonalElevation = 4.dp,
        ) {
            Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
                // 헤더 + 닫기
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Text("설정", style = MaterialTheme.typography.titleLarge)
                    IconButton(onClose, Modifier.testTag("closeDrawer")) {
                        Icon(painterResource(R.drawable.ic_close), "설정 닫기")
                    }
                }
                // [생성 | 시스템] 2탭 세그먼트
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for ((idx, label) in listOf(0 to "생성 설정", 1 to "시스템 · 앱")) {
                        val on = selectedTab == idx
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(MaterialTheme.shapes.small)
                                .background(if (on) colors.primaryContainer else Color.Transparent)
                                .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                                .clickable { onSelectTab(idx) }
                                .padding(vertical = 8.dp)
                                .testTag(if (idx == 0) "settingsTab:gen" else "settingsTab:sys"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (on) colors.primary else colors.onSurfaceVariant,
                                fontWeight = if (on) FontWeight.Bold else null,
                            )
                        }
                    }
                }
                RowDivider()

                if (selectedTab == 0) {
                    if (caps == null) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Alignment.Center) {
                            Text("생성 기능을 확인하는 중입니다.", color = colors.onSurfaceVariant)
                        }
                    } else {
                        Column(
                            Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp)
                                .testTag("drawerContent"),
                        ) {
                            if (caps.choices.size > 1) {
                                CategorySectionDivider("모델", colors.primary, topPadding = 10.dp)
                                ModelDropdownSection(vm, caps, draft, importing, offer)
                            }

                            CategorySectionDivider("해상도 · 비율", colors.primary, topPadding = 10.dp)
                            if (caps.sizeGroups.isNotEmpty()) SizeSection(vm, caps, draft)
                            else if (caps.sizes.size > 1) ChoiceRow("크기", caps.sizes, draft.size, ::sizeText, vm::setSize)

                            CategorySectionDivider("샘플링 · 품질", colors.primary, topPadding = 12.dp)
                            StepsAndCfgSection(vm, draft)
                            if (caps.plans.size > 1) ChoiceRow("속도", caps.plans, caps.plans.find { it.id == draft.planId }, { it.label }) { vm.setPlan(it.id) }

                            if (caps.loraRankLimit > 0) {
                                CategorySectionDivider("LoRA · 트리거", colors.primary, topPadding = 12.dp)
                                LoraSection(vm, caps, draft)
                            }

                            CategorySectionDivider("부정 프롬프트", colors.primary, topPadding = 12.dp)
                            NegativePromptDrawerSection(vm, draft, typing)

                            if (caps.loraRankLimit == 0) {
                                Text(
                                    "이 기기에서는 LoRA 기능을 쓸 수 없습니다.", Modifier.padding(top = 12.dp),
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(24.dp))
                        }
                        if (typing && vm.suggestions.open) {
                            TagList(vm.suggestions) { onSelectTab(1) }
                        }
                    }
                } else {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .testTag("systemSettingsContent"),
                    ) {
                        SystemSettingsContent(vm, onLicenses = onLicenses)
                    }
                }
            }
        }
    }
}

/** 기본 접힘 상태로 사이드바 안에 숨겨 둔 부정 프롬프트 편집 영역. */
@Composable
private fun NegativePromptDrawerSection(vm: MainViewModel, draft: Draft, typing: Boolean) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    val statusText = when {
        draft.negativePrompt.isBlank() -> "비어 있음"
        draft.negativePrompt.trim() == Draft.DEFAULT_NEGATIVE_PROMPT -> "기본값 적용됨"
        else -> "${WorkbenchDictionary.splitPromptTokens(draft.negativePrompt).size}개 태그"
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp)
                .testTag("toggleNegativeDrawer"),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SettingTitle("부정 프롬프트")
                Text(statusText, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Text(if (expanded) "접기 ▴" else "편집 ▾", style = MaterialTheme.typography.bodySmall, color = colors.primary, fontWeight = FontWeight.SemiBold)
        }
        if (expanded) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                Arrangement.spacedBy(12.dp, Alignment.End),
                Alignment.CenterVertically,
            ) {
                if (draft.negativePrompt.trim() != Draft.DEFAULT_NEGATIVE_PROMPT) {
                    TextAction("기본값", vm::resetDefaultNegativePrompt, Modifier.testTag("resetDefaultNeg"))
                }
                if (draft.negativePrompt.isNotEmpty()) {
                    TextAction("전체 삭제", { vm.setNegativePrompt("") }, Modifier.testTag("clearNeg"))
                }
            }
            PromptField(
                draft.negativePrompt, { vm.draft.value.negativePrompt }, vm::setNegativePrompt, vm.suggestions, "negative", "부정 프롬프트", typing,
                hint = "그림에서 빼고 싶은 것 (비워도 됩니다)",
            )
            Spacer(Modifier.height(10.dp))
        }
        RowDivider()
    }
}

private class Problem(
    val title: String,
    val advice: String,
    val detail: String? = null,
    val download: DownloadOffer? = null,
    val onPickModels: (() -> Unit)? = null,
    val onRecheck: (() -> Unit)? = null,
    val forModel: Boolean = false,
    val optional: Boolean = false,
)

private fun problemOf(
    vm: MainViewModel, caps: CapsState, draft: Draft, generation: GenState, models: ImportState,
    offer: DownloadOffer, resumable: Boolean, pickModels: () -> Unit,
): Problem? {
    val failed = generation as? GenState.Failed
    val ready = (caps as? CapsState.Ready)?.caps
    val model = ready?.chosen(draft)
    fun of(code: ErrorCode, detail: String?) = Problem(code.title, code.advice, detail)
    return when {
        ready?.deviceSupported == false -> of(ErrorCode.UNSUPPORTED_DEVICE, failed?.message)
        ready != null && model?.ready == false -> {
            val first = model.id == ready.choices.first().id
            val recheck = { vm.dismissError(); vm.dismissImport(); vm.refreshCapabilities() }
            val download = offer.takeIf { ready.modelPage != null }
            val resuming = resumable && download != null
            if (models is ImportState.Failed && models.modelId == model.id) {
                val advice = models.message + if (resuming && models.downloading) " 받은 만큼은 남아 있습니다." else ""
                Problem(models.title, advice, null, download, pickModels, recheck, forModel = true)
            } else Problem(
                when {
                    ready.modelReady -> "${model.label} 모델이 아직 없습니다"
                    first && ready.missingBytes < ready.modelBytes -> "모델 파일이 일부 없습니다"
                    else -> ErrorCode.MODEL_MISSING.title
                },
                when {
                    resuming -> "받은 만큼은 남아 있어 나머지만 받으면 됩니다."
                    download != null -> "인터넷에서 받거나, 따로 받아 둔 폴더에서 넣으세요. 저장 공간을 ${fileSize(model.missingBytes)}쯤 씁니다."
                    model.missingBytes > 0 ->
                        "모델이 든 폴더를 고르면 앱 안으로 복사합니다. 저장 공간을 ${fileSize(model.missingBytes)}쯤 쓰고 1분 안팎 걸립니다."
                    else -> "모델이 든 폴더를 고르면 앱 안으로 복사합니다. 1분 안팎 걸립니다."
                } + if (ready.modelReady) " 다른 모델을 고르면 바로 그릴 수 있습니다." else "",
                listOfNotNull(
                    "빠진 파일: ${fileSummary(ready.missingFiles)}".takeIf { first },
                    (model.sourcePage ?: ready.modelPage)?.let { "받는 곳: ${it.substringAfter("://")}" },
                )
                    .joinToString("\n"),
                download, pickModels, recheck, forModel = true, optional = ready.modelReady,
            )
        }
        failed != null -> of(failed.code, failed.message)
        generation is GenState.Interrupted -> Problem(
            "그림을 다 만들지 못했습니다",
            "그리는 중에 앱이 종료됐습니다. 화면을 끄거나 다른 앱으로 가면 이럴 수 있습니다. 프롬프트와 설정은 그대로 있습니다." +
                if (vm.lost > 0) " 기다리던 ${vm.lost}장은 사라졌습니다." else "",
        )
        caps is CapsState.Error ->
            Problem("생성 기능을 확인하지 못했습니다", "잠시 뒤 다시 확인하세요.", caps.message, onRecheck = vm::refreshCapabilities)
        else -> null
    }
}

@Composable
private fun MeteredDialog(connection: Connection, bytes: Long, onAccept: () -> Unit, onDecline: () -> Unit) {
    val by = if (connection == Connection.MOBILE) "모바일 데이터로" else "사용량이 정해진 와이파이로"
    AlertDialog(
        onDismissRequest = onDecline,
        confirmButton = { TextButton(onAccept) { Text("받기") } },
        dismissButton = { TextButton(onDecline) { Text("취소") } },
        title = { Text("$by ${fileSize(bytes)}를 받습니다") },
        text = { Text("요금제에 따라 데이터 요금이 나올 수 있습니다. 취소하고 다른 와이파이에 연결한 뒤 받아도 됩니다.") },
    )
}

@Composable
fun ResultActions(vm: MainViewModel, entry: HistoryEntry, more: @Composable RowScope.() -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .heightIn(min = 42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.primaryContainer)
                .border(1.dp, colors.primary.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) { vm.saveToGallery(entry) }
                .padding(horizontal = 16.dp, vertical = 9.dp)
                .testTag("detailSave"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_download), null, Modifier.size(19.dp), tint = colors.primary)
            Text("저장", style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), color = colors.primary, fontWeight = FontWeight.Bold)
        }
        more()
    }
    RowDivider()
}

@Composable
fun CutNotice(info: ResultInfo) {
    Text(
        "글이 너무 길어 뒤쪽은 그림에 반영되지 않았습니다." + if (info.negativePrompt.isEmpty()) "" else " 부정 프롬프트의 뒤쪽부터 빠집니다.",
        Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun QueueSection(vm: MainViewModel, running: GenState.Running, queue: GenQueue) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (queue.total > 1) {
        val jobs = queue.batches.flatMap { it.jobs }
        val now = running.job.seconds * (1 - (running.progress?.fraction ?: 0f))
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            SettingTitle("${queue.total}장 중 ${queue.started}번째", Modifier.testTag("queue"))
            if (running.job.seconds > 0) RowValue("약 ${roughTime((now + jobs.sumOf { it.seconds }).roundToInt())} 남음")
        }
    }
    for (batch in queue.batches) {
        val job = batch.jobs.first()
        val prompt = job.source?.prompt ?: job.request.prompt
        Row(Modifier.fillMaxWidth().testTag("batch"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(prompt.replace('\n', ' '), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = muted)
            Text("${batch.jobs.size}장", color = muted)
            IconButton({ vm.removeBatch(batch.id) }) { Icon(painterResource(R.drawable.ic_close), "대기열에서 빼기", tint = muted) }
        }
    }
    TextAction("다른 그림 추가", { vm.setAdding(true) }, Modifier.testTag("addMore"))
    RowDivider()
}

@Composable
private fun RunningSummary(job: GenJob) {
    WrittenText("프롬프트", job.request.prompt)
    if (job.request.negativePrompt.isNotEmpty()) WrittenText("부정 프롬프트", job.request.negativePrompt)
    Spacer(Modifier.height(6.dp))
    SettingRow("크기") { RowValue(sizeText(job.request.size)) }
    if (job.modelLabel.isNotEmpty()) SettingRow("모델") { RowValue(job.modelLabel) }
    SettingRow("스텝 · CFG") { RowValue("${job.request.steps}스텝 · CFG ${formatCfg(job.request.cfg)}") }
    if (job.refModes.isNotEmpty()) {
        SettingRow("참조 그림") { RowValue(referenceLabel(job.refModes.map { it.label }, job.request.twoCharacters)) }
    }
    job.loras.forEach { SettingRow("LoRA") { RowValue("${it.name}, 강도 ${strengthText(it.strength)}") } }
    SettingRow("시드") { RowValue(job.request.seed.toString()) }
}

@Composable
private fun WrittenText(title: String, text: String) {
    val colors = MaterialTheme.colorScheme
    SettingTitle(title, Modifier.padding(top = 12.dp, bottom = 6.dp))
    Text(
        text,
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(colors.surfaceContainerLowest)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small).padding(12.dp, 11.dp),
        color = colors.onSurfaceVariant,
    )
}

@Composable
fun fieldColors() = MaterialTheme.colorScheme.surfaceContainerLowest.let {
    OutlinedTextFieldDefaults.colors(focusedContainerColor = it, unfocusedContainerColor = it)
}

@Composable
private fun <T> ChoiceRow(title: String, items: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit) {
    if (items.size <= SEGMENTS_PER_ROW) {
        SettingRow(title) { Segments(items, selected, label, Modifier.weight(1f), onSelect) }
        return
    }
    SettingTitle(title, Modifier.padding(top = 12.dp, bottom = 8.dp))
    Segments(items, selected, label, Modifier.fillMaxWidth(), onSelect)
    Spacer(Modifier.height(12.dp))
    RowDivider()
}

private fun sizeText(size: Size) = "${size.width} × ${size.height}"
private fun formatCfg(cfg: Float) = "%.1f".format(Locale.ROOT, cfg)

/** 512급 · 768급 · 1024급 버튼식 해상도 선택 + 5종 비율 타일. */
@Composable
private fun SizeSection(vm: MainViewModel, caps: Capabilities, draft: Draft) {
    val colors = MaterialTheme.colorScheme
    val groups = caps.sizeGroups
    val group = caps.groupOf(draft.size) ?: groups.last()
    val currentIndex = groups.indexOf(group).coerceAtLeast(0)

    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        SettingTitle("크기")
        RowValue(draft.size?.let(::sizeText).orEmpty(), Modifier.testTag("size"))
    }
    if (groups.size > 1) {
        val seconds = remember(draft, caps) {
            groups.associateWith { vm.estimateSeconds(draft.copy(size = caps.moveTo(it, draft.size)), caps).takeIf { s -> s > 0 } ?: it.approxSeconds }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
            groups.forEachIndexed { idx, g ->
                val on = idx == currentIndex
                Column(
                    Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.small)
                        .background(if (on) colors.primaryContainer else Color.Transparent)
                        .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                        .clickable {
                            vm.playSound(UiSound.SELECT)
                            vm.setSize(caps.moveTo(g, draft.size))
                        }
                        .padding(vertical = 7.dp)
                        .testTag("sizeStop:${g.id}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        g.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (on) colors.primary else colors.onSurface,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    )
                    Text("약 ${seconds[g]}초", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = colors.onSurfaceVariant)
                }
            }
        }
    }
    for (row in group.options.chunked(RATIOS_PER_ROW)) {
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(6.dp)) {
            for (option in row) RatioTile(option, option.size == draft.size) {
                vm.playSound(UiSound.SELECT)
                vm.setSize(option.size)
            }
            repeat(RATIOS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Spacer(Modifier.height(6.dp))
}

/** 드롭다운 방식 모델 선택기 (삭제/추가는 시스템 설정의 모델 관리로 이동). */
@Composable
private fun ModelDropdownSection(
    vm: MainViewModel,
    caps: Capabilities,
    draft: Draft,
    importing: ImportState.Running?,
    offer: DownloadOffer,
) {
    val colors = MaterialTheme.colorScheme
    val selected = caps.chosen(draft)
    var open by remember { mutableStateOf(false) }
    val selectedLabel = selected.label + when {
        selected.id == importing?.modelId -> " (받는 중)"
        selected.ready || !caps.modelReady -> ""
        else -> " (미설치)"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.surfaceContainerLowest)
                    .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
                    .clickable(role = Role.DropdownList) {
                        vm.playSound(UiSound.SELECT)
                        open = true
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("models"),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text(selectedLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Icon(painterResource(R.drawable.ic_expand), "모델 선택", Modifier.size(18.dp), tint = colors.primary)
            }
            DropdownMenu(open, { open = false }, Modifier.fillMaxWidth(0.8f)) {
                caps.choices.forEach { choice ->
                    val label = choice.label + when {
                        choice.id == importing?.modelId -> " (받는 중)"
                        choice.ready || !caps.modelReady -> ""
                        else -> " (없음)"
                    }
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            open = false
                            vm.playSound(UiSound.SELECT)
                            vm.setModel(choice.id)
                        },
                        leadingIcon = { RadioButton(choice == selected, onClick = null) },
                    )
                }
            }
        }
        if (importing == null && !selected.ready && caps.modelPage != null) {
            TextAction(offer.text, offer.onStart, Modifier.testTag("downloadChosen"))
        }
    }
}

/** 스텝 수(기본 8, 4~24) · 비선형 CFG 슬라이더. */
@Composable
private fun StepsAndCfgSection(vm: MainViewModel, draft: Draft) {
    val colors = MaterialTheme.colorScheme

    var dragSteps by remember { mutableFloatStateOf(draft.steps.toFloat()) }
    LaunchedEffect(draft.steps) { dragSteps = draft.steps.toFloat() }
    val shownSteps = dragSteps.roundToInt().coerceIn(4, 24)

    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        SettingTitle("스텝")
        Text("${shownSteps}스텝", Modifier.testTag("stepsValue"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(6.dp)) {
        for ((presetSteps, label) in listOf(6 to "빠름 6", 8 to "기본 8", 12 to "고품질 12")) {
            val on = shownSteps == presetSteps
            Box(
                Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.small)
                    .background(if (on) colors.primaryContainer else Color.Transparent)
                    .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                    .clickable {
                        vm.playSound(UiSound.SELECT)
                        dragSteps = presetSteps.toFloat()
                        vm.setSteps(presetSteps)
                    }
                    .padding(vertical = 6.dp)
                    .testTag("stepPreset:$presetSteps"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (on) colors.primary else colors.onSurface,
                    fontWeight = if (on) FontWeight.Bold else null,
                )
            }
        }
    }
    Slider(
        value = dragSteps,
        onValueChange = { raw -> dragSteps = raw },
        onValueChangeFinished = {
            val v = dragSteps.roundToInt().coerceIn(4, 24)
            dragSteps = v.toFloat()
            vm.setSteps(v)
        },
        valueRange = 4f..24f,
        steps = 19,
        modifier = Modifier.fillMaxWidth().testTag("stepsSlider")
            .semantics { contentDescription = "스텝 수"; stateDescription = "${shownSteps}스텝" },
        colors = SliderDefaults.colors(inactiveTrackColor = colors.surfaceContainerHighest),
    )

    val cfgStops = Draft.CFG_STOPS
    val currentCfgIdx = remember(draft.cfg) { Draft.cfgStopIndex(draft.cfg) }
    var dragCfgIdx by remember { mutableFloatStateOf(currentCfgIdx.toFloat()) }
    LaunchedEffect(currentCfgIdx) { dragCfgIdx = currentCfgIdx.toFloat() }
    val shownCfgIdx = dragCfgIdx.roundToInt().coerceIn(0, cfgStops.lastIndex)
    val shownCfg = cfgStops[shownCfgIdx]

    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        SettingTitle("CFG")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (shownCfg != 1.6f) {
                Text(
                    "권장(1.6)",
                    Modifier.clickable {
                        vm.playSound(UiSound.SELECT)
                        dragCfgIdx = Draft.cfgStopIndex(1.6f).toFloat()
                        vm.setCfg(1.6f)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                )
            }
            Text(formatCfg(shownCfg), Modifier.testTag("cfgValue"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    Slider(
        value = dragCfgIdx,
        onValueChange = { raw -> dragCfgIdx = raw },
        onValueChangeFinished = {
            val idx = dragCfgIdx.roundToInt().coerceIn(0, cfgStops.lastIndex)
            dragCfgIdx = idx.toFloat()
            vm.setCfg(cfgStops[idx])
        },
        valueRange = 0f..(cfgStops.lastIndex).toFloat(),
        steps = cfgStops.size - 2,
        modifier = Modifier.fillMaxWidth().testTag("cfgSlider")
            .semantics { contentDescription = "CFG 강도"; stateDescription = formatCfg(shownCfg) },
        colors = SliderDefaults.colors(inactiveTrackColor = colors.surfaceContainerHighest),
    )
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.SpaceBetween) {
        for (tick in listOf("1.0", "1.5", "2.0", "4.5", "7.0")) {
            Text(tick, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun RowScope.RatioTile(option: SizeOption, on: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val ink = if (on) colors.primary else colors.onSurface
    Column(
        Modifier.weight(1f).clip(shape).background(if (on) colors.primaryContainer else Color.Transparent)
            .border(1.dp, if (on) colors.primary else colors.outline, shape)
            .selectable(on, role = Role.RadioButton, onClick = onSelect).testTag("ratio:${option.ratio}").padding(vertical = 9.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            val long = maxOf(option.size.width, option.size.height)
            Box(Modifier.size(24.dp * option.size.width / long, 24.dp * option.size.height / long).border(1.5.dp, ink, MaterialTheme.shapes.extraSmall))
        }
        Text(option.ratio, color = ink, fontWeight = if (on) FontWeight.Bold else null, maxLines = 1)
    }
}

private const val RATIOS_PER_ROW = 5

@Composable
private fun ModelPicker(vm: MainViewModel, caps: Capabilities, draft: Draft, importingId: String? = null) =
    Segments(
        caps.choices, caps.chosen(draft),
        {
            it.label + when {
                it.id == importingId -> " (받는 중)"
                it.ready || !caps.modelReady -> ""
                else -> " (없음)"
            }
        },
        Modifier.fillMaxWidth().testTag("models"),
    ) { vm.setModel(it.id) }

@Composable
private fun ModelSection(
    vm: MainViewModel, caps: Capabilities, draft: Draft, importing: ImportState.Running?, resumable: Boolean, offer: DownloadOffer,
) {
    val model = caps.chosen(draft)
    val customImport by vm.customModelImport.collectAsStateWithLifecycle()
    val pickWaiFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) vm.importCustomModel(ModelStore.WAI_ANIMA, folder)
    }
    var deleting by remember { mutableStateOf(false) }
    val danger = MaterialTheme.colorScheme.error
    SettingTitle("모델", Modifier.padding(top = 14.dp, bottom = 8.dp))
    ModelPicker(vm, caps, draft, importing?.modelId)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
        if (importing != null) {
            Hint(if (importing.downloading) "다 받은 뒤에 다른 모델을 받거나 지울 수 있습니다." else "다 넣은 뒤에 다른 모델을 받거나 지울 수 있습니다.")
            return@Row
        }
        if (!model.ready && caps.modelPage != null) TextAction(offer.text, offer.onStart, Modifier.testTag("downloadChosen"))
        if (model.ready) TextAction("지우기 (${fileSize(model.ownBytes)})", { deleting = true }, Modifier.testTag("deleteModel"), danger)
        else if (resumable) TextAction("받던 것 지우기", { deleting = true }, Modifier.testTag("deleteModel"), danger)
    }
    when (val tr = customImport) {
        is KagamiTransferState.Running -> {
            val frac = if (tr.totalBytes > 0) (tr.doneBytes.toFloat() / tr.totalBytes).coerceIn(0f, 1f) else 0f
            Hint("WAI-ANIMA 커스텀 모델 복사 중: ${fileSize(tr.doneBytes)} / ${fileSize(tr.totalBytes)}")
            LinearProgressIndicator({ frac }, Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        is KagamiTransferState.Failed -> Hint(tr.message, MaterialTheme.colorScheme.tertiary)
        KagamiTransferState.Idle -> {
            if (caps.choices.none { it.id == ModelStore.WAI_ANIMA }) {
                TextAction("WAI-ANIMA(NPU 폴더) 추가", { if (vm.mayPick()) pickWaiFolder.launch(null) }, Modifier.testTag("importWaiAnima"))
            }
        }
    }
    RowDivider()
    if (!deleting) return
    AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(if (model.ready) "${model.label} 모델을 지울까요?" else "받던 ${model.label} 모델을 지울까요?") },
        text = {
            Text(
                (if (model.ready) "저장 공간 ${fileSize(model.ownBytes)}가 비워집니다." else "받은 만큼 지워집니다.") +
                    " 다시 쓰려면 처음부터 받아야 합니다. 만든 그림과, 다른 모델과 함께 쓰는 파일은 남습니다.",
            )
        },
        confirmButton = { TextButton({ deleting = false; vm.deleteModel(model) }) { Text("지우기", color = danger) } },
        dismissButton = { TextButton({ deleting = false }) { Text("그대로 두기") } },
    )
}

@Composable
private fun SeedSection(vm: MainViewModel, draft: Draft) {
    ChoiceRow("시드", listOf(false, true), draft.seedFixed, { if (it) "고정" else "무작위" }, vm::setSeedFixed)
    if (draft.seedFixed) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            draft.seedText, vm::setSeedText, Modifier.fillMaxWidth().testTag("seed").semantics { contentDescription = "시드 번호" },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = MaterialTheme.shapes.small, colors = fieldColors(),
        )
        if (draft.count > 1) Hint("장마다 시드를 1씩 늘려 서로 다른 그림을 만듭니다.")
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ReferenceSection(vm: MainViewModel, caps: Capabilities, draft: Draft) {
    val modes = MainViewModel.modesOf(draft, caps)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        SettingTitle("참조 그림")
        RowValue("${modes.size} / ${caps.maxReferences}")
    }
    for (row in (0 until caps.maxReferences).chunked(SEGMENTS_PER_ROW)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
            for (slot in row) ReferenceTile(vm, caps, slot, draft.references.getOrNull(slot), if (modes.isEmpty()) 64.dp else 104.dp)
            repeat(SEGMENTS_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    if (caps.twoCharacters != null && modes.any { it.character }) TwoCharactersRow(vm, caps, draft, modes.count { it.character })
    Spacer(Modifier.height(10.dp))
    RowDivider()
}

@Composable
private fun RowScope.ReferenceTile(vm: MainViewModel, caps: Capabilities, slot: Int, reference: Reference?, height: Dp) {
    val colors = MaterialTheme.colorScheme
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.setReference(slot, it) }
    }
    val pick = { if (vm.mayPick()) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val name = "참조 그림 ${slot + 1}"
    val frame = Modifier.fillMaxWidth().height(height).clip(MaterialTheme.shapes.small).background(colors.surfaceContainerLowest)
    Column(Modifier.weight(1f)) {
        if (reference == null) {
            Box(
                frame.border(1.dp, colors.outline, MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "그림 고르기", role = Role.Button, onClick = pick).testTag("pick$slot"),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_add), "$name 넣기", tint = colors.primary) }
            return@Column
        }
        Box {
            val image by rememberImage(reference.image.path?.let(::File), target = 384)
            Box(frame.clickable(onClickLabel = "다른 그림 고르기", onClick = pick).testTag("reference$slot")) {
                image?.let { Image(it, "고른 $name", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            IconButton({ vm.clearReference(slot) }, Modifier.align(Alignment.TopEnd).testTag("clear$slot")) {
                Icon(
                    painterResource(R.drawable.ic_close), "$name 지우기",
                    Modifier.size(26.dp).background(colors.surface.copy(alpha = 0.88f), CircleShape).padding(5.dp), tint = colors.onSurface,
                )
            }
        }
        ModePicker(caps.refModes, caps.refModes.find { it.id == reference.mode }, name, Modifier.testTag("mode$slot")) { vm.setRefMode(slot, it.id) }
    }
}

@Composable
private fun ModePicker(modes: List<RefMode>, selected: RefMode?, name: String, modifier: Modifier, onSelect: (RefMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    Box {
        Row(
            modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                .clickable(enabled = modes.size > 1, onClickLabel = "$name 따라 할 것 고르기", role = Role.DropdownList) { open = true }
                .heightIn(min = 48.dp),
            Arrangement.Center, Alignment.CenterVertically,
        ) {
            Text(
                selected?.label.orEmpty(), Modifier.weight(1f, fill = false),
                color = accent, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
            if (modes.size > 1) Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp), tint = accent)
        }
        DropdownMenu(open, { open = false }) {
            modes.forEach {
                DropdownMenuItem(
                    { Text(it.label) }, { open = false; onSelect(it) },
                    leadingIcon = { RadioButton(it == selected, onClick = null) },
                )
            }
        }
    }
}

@Composable
private fun TwoCharactersRow(vm: MainViewModel, caps: Capabilities, draft: Draft, characters: Int) {
    val problem = MainViewModel.tooManyCharacters(draft, caps)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SettingTitle("두 캐릭터")
            Hint(
                problem ?: when {
                    draft.twoCharacters && characters > 1 -> "캐릭터 그림들을 서로 다른 사람으로 읽습니다."
                    draft.twoCharacters -> "이 그림의 캐릭터와, 프롬프트에 적은 다른 한 사람을 함께 그립니다."
                    characters > 1 -> "꺼져 있어 캐릭터 그림 ${characters}장을 한 사람의 다른 모습으로 읽습니다. 서로 다른 사람이면 켜세요. 끈 채로 그리면 섞입니다."
                    else -> "서로 다른 두 사람을 그릴 때 켜세요."
                },
                if (problem != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(draft.twoCharacters, vm::setTwoCharacters, Modifier.testTag("two").semantics { contentDescription = "두 캐릭터 켜기" })
    }
}

@Composable
private fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
private fun LoraSection(vm: MainViewModel, caps: Capabilities, draft: Draft) {
    val limit = MainViewModel.rankLimit(draft, caps)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::addLora) }
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        SettingTitle("LoRA")
        RowValue("랭크 합 ${draft.enabledRank} / 상한 $limit")
    }
    draft.loras.forEach { LoraRow(vm, it, fits = draft.enabledRank + it.rank <= limit) }
    TextAction("LoRA 파일 추가", { if (vm.mayPick()) picker.launch(arrayOf("*/*")) })
    RowDivider()
}

@Composable
private fun LoraRow(vm: MainViewModel, item: LoraItem, fits: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.testTag("lora:${item.name}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                color = if (item.enabled) colors.onSurface else colors.onSurfaceVariant,
            )
            if (item.rank > 0) {
                Text(
                    "랭크 ${item.rank}", Modifier.padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
            Switch(
                item.enabled, { vm.setLoraEnabled(item.file, it) },
                Modifier.semantics { contentDescription = "${item.name} 켜기" },
                enabled = item.enabled || (item.supported && fits),
            )
            IconButton({ vm.removeLora(item.file) }) {
                Icon(painterResource(R.drawable.ic_close), "${item.name} 목록에서 빼기", tint = colors.onSurfaceVariant)
            }
        }
        val warning = when {
            !item.supported -> item.reason ?: "이 모델에서 쓸 수 없는 LoRA입니다."
            !item.enabled && !fits -> "이 LoRA를 켜면 랭크 상한을 넘습니다."
            else -> null
        }
        if (warning != null) Text(warning, style = MaterialTheme.typography.bodySmall, color = colors.tertiary)
        if (item.enabled) {
            StrengthSlider(item) { vm.setLoraStrength(item.file, it) }
            OutlinedTextField(
                value = item.triggerWords,
                onValueChange = { vm.setLoraTriggerWords(item.file, it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .testTag("loraTrigger:${item.name}"),
                placeholder = { Text("트리거 워드 (선택, 쉼표 구분 · 생성 시 최상단 자동 주입)", style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                shape = MaterialTheme.shapes.small,
                colors = fieldColors(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StrengthSlider(item: LoraItem, onSet: (Float) -> Unit) {
    var dragStrength by remember { mutableFloatStateOf(item.strength) }
    LaunchedEffect(item.strength) { dragStrength = item.strength }
    val snappedStrength = (dragStrength * 20).roundToInt() / 20f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("강도")
        Slider(
            value = dragStrength,
            onValueChange = { dragStrength = it },
            onValueChangeFinished = {
                val v = (dragStrength * 20).roundToInt() / 20f
                dragStrength = v
                onSet(v)
            },
            valueRange = 0f..2f,
            modifier = Modifier.weight(1f).padding(horizontal = 14.dp)
                .semantics { contentDescription = "${item.name} 강도"; stateDescription = strengthText(snappedStrength) },
            colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Text(strengthText(snappedStrength))
    }
}

@Composable
private fun GenerateBar(
    vm: MainViewModel,
    caps: Capabilities?,
    draft: Draft,
    latest: HistoryEntry?,
    pendingQuery: String,
    onCommitQuery: () -> Unit,
    running: GenState.Running?,
    importing: ImportState.Running?,
    failed: Boolean,
    queue: GenQueue,
    showLivePreview: Boolean,
    onToggleLivePreview: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val askThenGenerate = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.generate() }
    val filling by vm.filling.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val effectiveDraft = remember(draft, pendingQuery) {
        val q = pendingQuery.trim()
        if (q.isEmpty()) draft
        else draft.copy(prompt = listOf(draft.prompt.trim(), q).filter { it.isNotEmpty() }.joinToString(", "))
    }
    BottomBar {
        if (filling?.error == null && filling != null) {
            BarNote("와일드카드를 받는 중입니다.")
            OutlinedButton(
                vm::cancelFilling, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("cancelFilling"), shape = MaterialTheme.shapes.medium,
                border = buttonBorder(),
            ) { Text("취소", color = colors.onSurface) }
            return@BottomBar
        }
        val reason = when {
            importing != null -> "모델을 다 ${if (importing.downloading) "받으면" else "넣으면"} 생성할 수 있습니다."
            caps == null -> "생성 기능을 확인하는 중입니다."
            else -> MainViewModel.blockedReason(effectiveDraft, caps)
        }
        val error = filling?.error
        if (reason != null && running == null) BarNote(reason) else if (error != null) BarNote(error, colors.error)
        if (running == null && importing == null && queue.waiting > 0) {
            Row(Modifier.fillMaxWidth().testTag("stopped"), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                Text("기다리던 그림 ${queue.waiting}장", Modifier.weight(1f))
                TextAction("비우기", vm::clearQueue, Modifier.testTag("clearQueue"))
                TextAction("이어서 만들기", vm::resumeQueue)
            }
        }
        val seconds = remember(effectiveDraft, caps) { if (caps != null && reason == null) vm.estimateSeconds(effectiveDraft, caps) else 0 }
        val idleLabel = if (failed) "다시 생성" else "생성"
        val canUndo by vm.canUndo.collectAsStateWithLifecycle()
        val canRedo by vm.canRedo.collectAsStateWithLifecycle()

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            // 생성 버튼 왼쪽에 항상 동일한 위치로 되돌리기(Undo) / 다시 실행(Redo) 아이콘 버튼을 유지한다.
            Box(
                Modifier
                    .size(width = 38.dp, height = 44.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(if (canUndo) colors.surfaceContainerHigh else colors.surfaceContainer)
                    .border(1.dp, if (canUndo) colors.outline else colors.outlineVariant.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
                    .clickable(enabled = canUndo, role = Role.Button, onClickLabel = "되돌리기", onClick = vm::undoPrompt)
                    .semantics { contentDescription = "되돌리기" }
                    .testTag("undoPrompt"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_undo),
                    contentDescription = "되돌리기",
                    modifier = Modifier.size(20.dp),
                    tint = if (canUndo) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.35f),
                )
            }
            Box(
                Modifier
                    .size(width = 38.dp, height = 44.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(if (canRedo) colors.surfaceContainerHigh else colors.surfaceContainer)
                    .border(1.dp, if (canRedo) colors.outline else colors.outlineVariant.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
                    .clickable(enabled = canRedo, role = Role.Button, onClickLabel = "다시 실행", onClick = vm::redoPrompt)
                    .semantics { contentDescription = "다시 실행" }
                    .testTag("redoPrompt"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_redo),
                    contentDescription = "다시 실행",
                    modifier = Modifier.size(20.dp),
                    tint = if (canRedo) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.35f),
                )
            }

            if (running != null) {
                // 취소는 상단/캔버스 오버레이의 빨간 × 버튼만 사용 — 하단은 Undo/Redo + 추가 생성 + 미리보기 유지
                PrimaryButton(
                    text = "추가 생성",
                    onClick = {
                        focus.clearFocus()
                        onCommitQuery()
                        vm.generate()
                    },
                    modifier = Modifier.weight(0.42f).heightIn(min = 44.dp).testTag("generate"),
                    enabled = reason == null,
                )

                // 미리보기 (파란색 게이지 + 회전 원형 아이콘)
                val rawFrac = (running.progress?.fraction ?: 0f).coerceIn(0f, 1f)
                val animFrac by animateFloatAsState(rawFrac, tween(300), label = "genBtnProgress")
                val pct = (rawFrac * 100f).roundToInt().coerceIn(0, 100)
                val previewLabel = if (showLivePreview) "미리보기 중 · ${pct}%" else "미리보기 · ${pct}%"
                Box(
                    Modifier
                        .weight(0.58f)
                        .heightIn(min = 44.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.primary.copy(alpha = 0.34f))
                        .clickable(role = Role.Button) {
                            vm.playSound(UiSound.SELECT)
                            onToggleLivePreview()
                        }
                        .testTag("previewToggle")
                        .semantics { stateDescription = "${pct}%" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.matchParentSize().testTag("generateProgressGauge"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(animFrac.coerceAtLeast(0.05f))
                                .background(colors.primary),
                        )
                    }
                    Row(
                        Modifier.padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp).testTag("generateSpinner"),
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                        )
                        Text(
                            previewLabel,
                            color = colors.onPrimary,
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.5.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                PrimaryButton(
                    if (reason == null && seconds > 0) "$idleLabel (약 ${roughTime(seconds)})" else idleLabel,
                    {
                        focus.clearFocus()
                        onCommitQuery()
                        askThenGenerate.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                    Modifier.weight(1f).heightIn(min = 44.dp).testTag("generate"), enabled = reason == null,
                )
            }
        }

        // 생성 버튼 하단 시드 영역: 탭하면 시드 고정(빨간색) ↔ 해제(회색) 토글, 길게 누르면 시드 직접 입력 팝업
        val haptic = LocalHapticFeedback.current
        var editingSeed by remember { mutableStateOf(false) }
        val seedText = if (draft.seedFixed) {
            "시드: ${draft.seedText.ifEmpty { "-" }} (고정)"
        } else if (latest != null) {
            "시드: ${latest.info.seed}"
        } else {
            "시드: -"
        }
        @OptIn(ExperimentalFoundationApi::class)
        Text(
            seedText,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .combinedClickable(
                    onClickLabel = if (draft.seedFixed) "시드 고정 해제" else "시드 고정",
                    onLongClickLabel = "시드 직접 입력",
                    role = Role.Button,
                    onClick = { vm.toggleSeedFooter(latest?.info?.seed) },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.playSound(UiSound.SELECT)
                        editingSeed = true
                    },
                )
                .padding(top = 5.dp, bottom = 2.dp)
                .testTag("seedFooter"),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = if (draft.seedFixed) colors.error else colors.onSurfaceVariant,
            fontWeight = if (draft.seedFixed) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (editingSeed) {
            var inputSeed by remember {
                mutableStateOf(draft.seedText.ifEmpty { latest?.info?.seed?.toString().orEmpty() })
            }
            AlertDialog(
                onDismissRequest = { editingSeed = false },
                modifier = Modifier.testTag("seedInputDialog"),
                title = { Text("시드 직접 입력") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = inputSeed,
                            onValueChange = { inputSeed = it.filter(Char::isDigit).take(18) },
                            modifier = Modifier.fillMaxWidth().testTag("seedInputField"),
                            placeholder = { Text("숫자 시드 입력 (비우면 고정 해제)", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            shape = MaterialTheme.shapes.small,
                            colors = fieldColors(),
                        )
                        if (draft.seedFixed) {
                            Text(
                                "고정 해제 (회색 랜덤)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable {
                                        editingSeed = false
                                        vm.setSeedFixed(false)
                                        vm.playSound(UiSound.CANCEL)
                                    }
                                    .padding(vertical = 2.dp)
                                    .testTag("unfixSeedInDialog"),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            editingSeed = false
                            val digits = inputSeed.filter(Char::isDigit).take(18)
                            if (digits.isEmpty()) {
                                vm.setSeedFixed(false)
                                vm.playSound(UiSound.CANCEL)
                            } else {
                                vm.setSeedText(digits)
                                vm.setSeedFixed(true)
                                vm.playSound(UiSound.ACTION)
                            }
                        },
                        modifier = Modifier.testTag("confirmSeedInput"),
                    ) { Text("고정") }
                },
                dismissButton = {
                    TextButton(onClick = { editingSeed = false }) { Text("취소") }
                },
            )
        }
    }
}

@Composable
private fun SideButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    OutlinedButton(
        onClick, modifier.heightIn(min = 52.dp), enabled, shape = MaterialTheme.shapes.medium, border = buttonBorder(enabled),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        Text(text, color = MaterialTheme.colorScheme.onSurface)
    }

@Composable
private fun CountPicker(count: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SideButton("${count}장", { open = true }, Modifier.testTag("count").semantics { contentDescription = "한 번에 만들 장수 ${count}장" })
        DropdownMenu(open, { open = false }) {
            COUNTS.forEach {
                DropdownMenuItem({ Text("${it}장") }, { open = false; onSelect(it) }, leadingIcon = { RadioButton(it == count, onClick = null) })
            }
        }
    }
}

private val COUNTS = listOf(1, 2, 3, 4, 6, 8, 10, 20)

@Composable
private fun BarNote(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(
    text, Modifier.fillMaxWidth().padding(bottom = 8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = color,
)

@Composable
private fun FakeTag(vm: MainViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    val scenario by vm.scenario.collectAsStateWithLifecycle()
    val warning = MaterialTheme.colorScheme.tertiary
    Box(
        Modifier.padding(start = 8.dp).minimumInteractiveComponentSize()
            .clickable(onClickLabel = "시험할 상황 고르기") { open = true },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (scenario == FakeScenario.NORMAL) "시험용" else "시험용: ${scenario.label}",
            Modifier.border(1.dp, warning, MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 1.dp),
            color = warning, style = MaterialTheme.typography.bodySmall, maxLines = 1,
        )
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton({ open = false }) { Text("닫기") } },
        title = { Text("시험용 가짜 백엔드") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text("NPU를 쓰지 않고 미리 넣어 둔 그림을 돌려줍니다. 시험할 상황을 고르세요.", Modifier.padding(bottom = 8.dp))
                FakeScenario.entries.forEach {
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .selectable(it == scenario, role = Role.RadioButton) { vm.setScenario(it); open = false }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(it == scenario, onClick = null, Modifier.padding(horizontal = 8.dp))
                        Text(it.label)
                    }
                }
            }
        },
    )
}
