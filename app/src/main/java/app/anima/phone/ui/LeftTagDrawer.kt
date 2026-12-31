package app.anima.phone.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.anima.phone.R
import app.anima.phone.backend.Capabilities
import app.anima.phone.backend.RefMode
import app.anima.phone.backend.Reference
import app.anima.phone.data.CandidateEstimate
import app.anima.phone.data.Draft
import app.anima.phone.data.KagamiApplyMode
import app.anima.phone.data.KagamiTagger
import app.anima.phone.data.RecommendationSort
import app.anima.phone.data.SamplePrompt
import app.anima.phone.data.Tag
import app.anima.phone.data.WorkbenchDictionary
import app.anima.phone.data.WorkbenchTag
import kotlin.math.roundToInt
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class TagDrawerTab(val label: String) {
    CATALOG("태그"),
    EXPRESSION("표정"),
    CHARACTER("캐릭터"),
    REFERENCES("참조"),
    KAGAMI("WD"),
    SAMPLES("샘플"),
}

@Composable
fun LeftTagDrawerOverlay(
    visible: Boolean,
    vm: MainViewModel,
    initialTab: TagDrawerTab,
    initialCategoryId: String?,
    typing: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCommitSearchQuery: () -> Unit,
    onClose: () -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(200)) { -it },
        exit = androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(180)) { -it },
        modifier = Modifier.fillMaxSize(),
    ) {
        LeftTagDrawer(
            vm = vm,
            initialTab = initialTab,
            initialCategoryId = initialCategoryId,
            typing = typing,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            onCommitSearchQuery = onCommitSearchQuery,
            onClose = onClose,
            onOpenSystemSettings = onOpenSystemSettings,
        )
    }
}

/**
 * 메인 캔버스(좌측 76%) 영역을 정확히 덮는 좌측 태그 슬라이더(서랍).
 * 우측 24% 태그 레일이 그대로 노출된 상태에서 태그 검색·3열 태그 카드·공분산 추천·의존성 태그를 고르면
 * 우측 태그 레일에 실시간으로 반영된다. 키보드가 올라와도 화면 전환 없이 자연스럽게 이어진다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LeftTagDrawer(
    vm: MainViewModel,
    initialTab: TagDrawerTab,
    initialCategoryId: String?,
    typing: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCommitSearchQuery: () -> Unit,
    onClose: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val dict by vm.workbenchDict.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val showAdvanced by vm.showAdvancedTags.collectAsStateWithLifecycle()
    val showCovariance by vm.showCovariance.collectAsStateWithLifecycle()
    val estimates by vm.covarianceEstimates.collectAsStateWithLifecycle()
    val topRecs by vm.topRecommendations.collectAsStateWithLifecycle()
    val kagamiEnabled by vm.kagamiEnabled.collectAsStateWithLifecycle()
    val translateTags by vm.translateTags.collectAsStateWithLifecycle()
    val searchExpandThreshold by vm.searchExpandThreshold.collectAsStateWithLifecycle()
    val disabledDepParents by vm.disabledDepParents.collectAsStateWithLifecycle()
    val favoriteCharacters by vm.favoriteCharacters.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var selectedCategory by rememberSaveable { mutableStateOf(initialCategoryId) }
    var detailTag by remember { mutableStateOf<WorkbenchTag?>(null) }

    LaunchedEffect(initialTab, initialCategoryId) {
        tab = initialTab
        if (initialCategoryId != null) selectedCategory = initialCategoryId
    }
    LaunchedEffect(Unit) { vm.ensureWorkbenchLoaded() }
    LaunchedEffect(kagamiEnabled) {
        if (!kagamiEnabled && tab == TagDrawerTab.KAGAMI) tab = TagDrawerTab.CATALOG
    }

    val capsState by vm.caps.collectAsStateWithLifecycle()
    val caps = (capsState as? CapsState.Ready)?.caps
    val hasRefSupport = caps?.refModes?.isNotEmpty() == true
    val tabs = remember(kagamiEnabled, hasRefSupport) {
        buildList {
            add(TagDrawerTab.CATALOG)
            add(TagDrawerTab.EXPRESSION)
            add(TagDrawerTab.CHARACTER)
            if (hasRefSupport) add(TagDrawerTab.REFERENCES)
            if (kagamiEnabled) add(TagDrawerTab.KAGAMI)
            add(TagDrawerTab.SAMPLES)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .clip(MaterialTheme.shapes.medium)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.medium)
            .pointerInput(onClose) {
                var dragSum = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragSum = 0f },
                    onDragEnd = {
                        if (dragSum < -72f) {
                            vm.playSound(UiSound.CANCEL)
                            onClose()
                        }
                        dragSum = 0f
                    },
                    onDragCancel = { dragSum = 0f },
                ) { _, dragAmount -> dragSum += dragAmount }
            }
            .testTag("leftTagDrawer"),
        color = colors.surfaceContainerLow,
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            // 키보드가 올라온 상태에서는 좌측 상단에 검색창이 바로 오도록 헤더 탭 바를 컴팩트하게 유지/생략
            if (!typing || tab != TagDrawerTab.CATALOG) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceContainer)
                        .padding(start = 6.dp, end = 4.dp, top = 4.dp),
                    Arrangement.SpaceBetween,
                    Alignment.Bottom,
                ) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        for (t in tabs) {
                            val on = tab == t
                            val tabShape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
                            val badge = if (t == TagDrawerTab.REFERENCES && draft.references.isNotEmpty()) " ${draft.references.size}" else ""
                            Column(
                                Modifier
                                    .width(IntrinsicSize.Max)
                                    .clip(tabShape)
                                    .background(if (on) colors.surfaceContainerLow else Color.Transparent)
                                    .clickable {
                                        vm.playSound(UiSound.SELECT)
                                        tab = t
                                    }
                                    .testTag("drawerTab:${t.name}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    t.label + badge,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                    color = if (on) colors.primary else colors.onSurfaceVariant,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(2.5.dp)
                                        .background(if (on) colors.primary else Color.Transparent),
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            vm.playSound(UiSound.CANCEL)
                            onClose()
                        },
                        modifier = Modifier.padding(bottom = 2.dp).size(32.dp).testTag("closeTagDrawer"),
                    ) {
                        Icon(painterResource(R.drawable.ic_close), "태그 서랍 닫기", Modifier.size(16.dp))
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
            }

            when (tab) {
                TagDrawerTab.CATALOG -> {
                    DrawerCatalogContent(
                        vm = vm,
                        dict = dict,
                        prompt = draft.prompt,
                        includeAdvanced = showAdvanced,
                        showCovariance = showCovariance,
                        translateTags = translateTags,
                        searchExpandThreshold = searchExpandThreshold,
                        disabledDepParents = disabledDepParents,
                        favoriteCharacters = favoriteCharacters,
                        selectedCategory = selectedCategory,
                        onSelectCategory = { selectedCategory = it },
                        typing = typing,
                        query = searchQuery,
                        onQueryChange = onSearchQueryChange,
                        onCommitQuery = onCommitSearchQuery,
                        onOpenSystemSettings = onOpenSystemSettings,
                        estimates = if (showCovariance) estimates else emptyMap(),
                        topRecs = topRecs,
                        onDetail = { detailTag = it },
                    )
                }
                TagDrawerTab.EXPRESSION -> {
                    ExpressionMixerPanel(
                        vm = vm,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
                TagDrawerTab.CHARACTER -> {
                    DrawerCharacterContent(
                        vm = vm,
                        prompt = draft.prompt,
                        translateTags = translateTags,
                        favoriteCharacters = favoriteCharacters,
                    )
                }
                TagDrawerTab.REFERENCES -> {
                    DrawerReferencesContent(vm = vm, caps = caps, draft = draft)
                }
                TagDrawerTab.KAGAMI -> {
                    DrawerKagamiContent(vm = vm, onOpenSystemSettings = onOpenSystemSettings)
                }
                TagDrawerTab.SAMPLES -> {
                    DrawerSamplesContent(vm = vm, dict = dict, translateTags = translateTags)
                }
            }
        }
    }

    detailTag?.let { item ->
        DrawerTagDetailDialog(
            vm = vm,
            item = item,
            prompt = draft.prompt,
            translateTags = translateTags,
            depsEnabled = WorkbenchDictionary.canonicalNorm(item.tag) !in disabledDepParents,
            estimate = estimates[WorkbenchDictionary.canonicalNorm(item.tag)],
            onDismiss = { detailTag = null },
        )
    }
}

@Composable
private fun DrawerCatalogContent(
    vm: MainViewModel,
    dict: WorkbenchDictionary?,
    prompt: String,
    includeAdvanced: Boolean,
    showCovariance: Boolean,
    translateTags: Boolean,
    searchExpandThreshold: Int,
    disabledDepParents: Set<String>,
    favoriteCharacters: Set<String>,
    selectedCategory: String?,
    onSelectCategory: (String?) -> Unit,
    typing: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onCommitQuery: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    estimates: Map<String, CandidateEstimate>,
    topRecs: List<CandidateEstimate>,
    onDetail: (WorkbenchTag) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val activeCategory = selectedCategory?.takeUnless { it == WorkbenchDictionary.CHARACTER_GROUP_ID }
    // 입력 중 한 글자마다 전체 재필터링하지 않도록 짧은 디바운스를 적용한다(비우기는 즉시 반영).
    var debouncedQuery by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (query.isBlank()) {
            debouncedQuery = ""
        } else {
            delay(110L)
            debouncedQuery = query
        }
    }
    val isSearching = debouncedQuery.isNotBlank()
    val showingRecommend = activeCategory == null && !isSearching
    // 검색어가 있으면 현재 선택된 카테고리에 상관없이 전체 카테고리에서 검색한다.
    val filtered by produceState<List<WorkbenchTag>>(
        initialValue = emptyList(),
        dict,
        debouncedQuery,
        includeAdvanced,
        activeCategory,
        showingRecommend,
    ) {
        if (showingRecommend) {
            value = emptyList()
            return@produceState
        }
        val d = dict
        if (d == null) {
            value = emptyList()
            return@produceState
        }
        value = if (!isSearching && activeCategory != null) {
            d.group(activeCategory)?.allTags?.filter { includeAdvanced || !it.advanced }.orEmpty()
        } else {
            withContext(Dispatchers.Default) {
                d.search(debouncedQuery, includeAdvanced = includeAdvanced, categoryId = null, limit = 180)
            }
        }
    }
    // 카테고리·소분류별로 묶어 `Base 자세 ────────` 형태의 구분 헤더와 여백을 둔다.
    val sections = remember(filtered, activeCategory, isSearching) {
        val out = LinkedHashMap<String, Pair<String, MutableList<WorkbenchTag>>>()
        for (item in filtered) {
            val sectionTitle = if (!isSearching && activeCategory != null) {
                item.subgroupName.ifBlank { item.groupTitle }
            } else {
                if (item.subgroupName.isNotBlank() && item.subgroupName != item.groupTitle) {
                    "${item.groupTitle} · ${item.subgroupName}"
                } else {
                    item.groupTitle
                }
            }
            val key = "${item.groupId}|$sectionTitle"
            out.getOrPut(key) { item.groupAccentRgb to ArrayList() }.second.add(item)
        }
        out.entries.map { (k, v) -> Triple(k.substringAfter('|'), v.first, v.second as List<WorkbenchTag>) }
    }
    val hasWildcardRef = remember(query) { app.anima.phone.wildcard.RefSlot.at(query, query.length) != null }
    val showExpandedSuggestions = typing && vm.suggestions.open && (
        hasWildcardRef || (query.isNotBlank() && searchExpandThreshold > 0 && filtered.size < searchExpandThreshold)
    )

    Column(Modifier.fillMaxSize()) {
        // 좌측 상단 단일 태그 검색창: 돋보기 누르면 입력, 오른쪽 빨간 X 누르면 초기화
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .heightIn(min = 42.dp)
                .onFocusChanged {
                    if (focused && !it.isFocused) vm.suggestions.close()
                    focused = it.isFocused
                }
                .testTag("prompt")
                .semantics { contentDescription = "프롬프트 태그 검색" },
            placeholder = { Text("태그 검색 · 직접 입력", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                IconButton(
                    onClick = { if (query.isNotBlank()) onCommitQuery() },
                    modifier = Modifier.size(32.dp).testTag("commitPromptQuery"),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_search),
                        contentDescription = "태그 입력",
                        modifier = Modifier.size(16.dp),
                        tint = if (query.isNotBlank()) colors.primary else colors.onSurfaceVariant,
                    )
                }
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(
                        onClick = {
                            vm.playSound(UiSound.CANCEL)
                            onQueryChange("")
                            vm.suggestions.close()
                        },
                        modifier = Modifier.size(32.dp).testTag("clearSearchQuery"),
                    ) {
                        Icon(painterResource(R.drawable.ic_close), "검색어 지우기", Modifier.size(16.dp), tint = colors.error)
                    }
                }
            } else null,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCommitQuery() }, onSearch = { onCommitQuery() }),
            shape = MaterialTheme.shapes.small,
            colors = fieldColors(),
        )

        // 좌우 스크롤 없는 2줄 고정 카테고리 그리드 (전체 + 12개 워크벤치 대분류)
        if (dict != null) {
            DrawerTwoRowCategoryGrid(
                dict = dict,
                selectedCategory = activeCategory,
                onSelect = { next ->
                    vm.playSound(UiSound.SELECT)
                    onSelectCategory(next)
                },
            )
        }

        if (dict == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        } else if (showingRecommend) {
            // '전체' 대신 통합된 '◇ 추천' 뷰: 현재 프롬프트 기준 실시간 공분산·리프트 추천 카드
            if (!showCovariance) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
                    Text("시스템 설정에서 '공분산 추천 표시'가 꺼져 있습니다.\n위에서 카테고리를 골라 태그를 탐색하세요.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            } else if (topRecs.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            } else {
                LazyColumn(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp)
                        .testTag("drawerTagGrid"),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    item(key = "hdr:recommend") {
                        CategorySectionDivider(
                            title = "◇ 추천 태그",
                            color = colors.primary,
                            topPadding = 4.dp,
                        )
                    }
                    items(topRecs.chunked(3), key = { row -> "rec:" + row.joinToString("|") { it.tag } }) { triple ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (est in triple) {
                                val meta = dict.find(est.tag)
                                if (meta != null) {
                                    val active = WorkbenchDictionary.hasTag(prompt, meta)
                                    val depsEnabled = WorkbenchDictionary.canonicalNorm(meta.tag) !in disabledDepParents
                                    DrawerTagCard(
                                        vm = vm,
                                        item = meta,
                                        active = active,
                                        translateTags = translateTags,
                                        depsEnabled = depsEnabled,
                                        estimate = est,
                                        onToggle = { vm.toggleWorkbenchTag(meta) },
                                        onToggleDeps = { vm.toggleTagDependencies(meta) },
                                        onDetail = { onDetail(meta) },
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    val scoreColor = workbenchScoreColor(est, colors.onSurfaceVariant)
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(MaterialTheme.shapes.small)
                                            .background(colors.surfaceContainerLowest)
                                            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
                                            .clickable { vm.toggleRawPromptTag(est.tag) }
                                            .padding(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(est.tag, style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        OutlinedScoreText(formatLift(est.combinedLift), scoreColor, fontSize = 9.5.sp)
                                    }
                                }
                            }
                            repeat(3 - triple.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        } else {
            // 카테고리/소분류별 구분선(`Base 자세 ────────`) + 3열 컴팩트 태그 카드 그리드
            if (sections.isNotEmpty() || !showExpandedSuggestions) {
                LazyColumn(
                    Modifier
                        .then(if (showExpandedSuggestions) Modifier.heightIn(max = 172.dp) else Modifier.weight(1f))
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp)
                        .testTag("drawerTagGrid"),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    sections.forEachIndexed { sIdx, (sectionTitle, accentRgb, sectionItems) ->
                        item(key = "hdr:$sIdx:$sectionTitle") {
                            CategorySectionDivider(
                                title = sectionTitle,
                                color = parseCategoryColor(accentRgb, colors.primary),
                                topPadding = if (sIdx == 0) 4.dp else 10.dp,
                            )
                        }
                        items(
                            sectionItems.chunked(3),
                            key = { row -> "row:$sIdx:" + row.joinToString("|") { it.id.ifEmpty { it.tag } } },
                        ) { triple ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (item in triple) {
                                    val active = WorkbenchDictionary.hasTag(prompt, item)
                                    val depsEnabled = WorkbenchDictionary.canonicalNorm(item.tag) !in disabledDepParents
                                    val est = estimates[WorkbenchDictionary.canonicalNorm(item.tag)]
                                    DrawerTagCard(
                                        vm = vm,
                                        item = item,
                                        active = active,
                                        translateTags = translateTags,
                                        depsEnabled = depsEnabled,
                                        estimate = est,
                                        onToggle = {
                                            vm.toggleWorkbenchTag(item)
                                            if (query.isNotBlank()) {
                                                onQueryChange("")
                                                vm.suggestions.close()
                                            }
                                        },
                                        onToggleDeps = { vm.toggleTagDependencies(item) },
                                        onDetail = { onDetail(item) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(3 - triple.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(6.dp)) }
                }
            }
            // 카드에 없는 추가 확장 태그(Danbooru 730+ / 와일드카드)는 검색창 위가 아닌 태그 리스트 맨 아래에 작게 통합 표기한다.
            if (showExpandedSuggestions) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp),
                ) {
                    CategorySectionDivider(
                        title = if (hasWildcardRef) "와일드카드" else "추가 태그 · Danbooru",
                        color = colors.onSurfaceVariant,
                        topPadding = if (sections.isEmpty()) 2.dp else 6.dp,
                        fontSize = 9.5.sp,
                    )
                    TagList(
                        suggestions = vm.suggestions,
                        translateTags = translateTags,
                        compact = true,
                        favoriteCharacters = favoriteCharacters,
                        onToggleFavoriteCharacter = vm::toggleFavoriteCharacter,
                        modifier = Modifier.fillMaxWidth(),
                    ) { onOpenSystemSettings() }
                }
            }
        }
    }
}

/** `Base 자세 ────────────────` 형태의 카테고리/소분류 구분 헤더. */
@Composable
fun CategorySectionDivider(
    title: String,
    color: Color,
    topPadding: androidx.compose.ui.unit.Dp = 8.dp,
    fontSize: TextUnit = 10.sp,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = topPadding, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = fontSize, lineHeight = fontSize * 1.15f),
            color = color,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = color.copy(alpha = 0.38f),
        )
    }
}

/** 어두운 배경에서도 숫자가 또렷이 보이도록 흰색 테두리(Stroke)를 입힌 점수 표기. */
@Composable
fun OutlinedScoreText(
    text: String,
    color: Color,
    fontSize: TextUnit = 9.5.sp,
    modifier: Modifier = Modifier,
) {
    val baseStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = fontSize,
        fontWeight = FontWeight.ExtraBold,
        lineHeight = fontSize * 1.1f,
    )
    Box(modifier) {
        Text(
            text = text,
            color = Color.White,
            style = baseStyle.copy(drawStyle = Stroke(width = 4.5f, join = StrokeJoin.Round)),
            maxLines = 1,
        )
        Text(
            text = text,
            color = color,
            style = baseStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun DrawerTagCard(
    vm: MainViewModel,
    item: WorkbenchTag,
    active: Boolean,
    translateTags: Boolean,
    depsEnabled: Boolean,
    estimate: CandidateEstimate?,
    onToggle: () -> Unit,
    onToggleDeps: () -> Unit,
    onDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val catColor = parseCategoryColor(item.groupAccentRgb, colors.primary)
    val scoreColor = workbenchScoreColor(estimate, colors.onSurfaceVariant)
    val thumb by rememberTagCardImage(vm, item.tag)

    Column(
        modifier
            .clip(MaterialTheme.shapes.small)
            .background(if (active) catColor.copy(alpha = 0.16f) else colors.surfaceContainerLowest)
            .border(if (active) 1.5.dp else 1.dp, if (active) catColor else colors.outlineVariant, MaterialTheme.shapes.small)
            .clickable(onClick = onToggle)
            .testTag("drawerCard:${item.tag}"),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.05f)
                .background(colors.surfaceContainer),
            Alignment.Center,
        ) {
            if (thumb != null) {
                Image(thumb!!, item.displayLabel, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    item.tag,
                    Modifier.padding(3.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (estimate != null) {
                OutlinedScoreText(
                    text = formatLift(estimate.combinedLift),
                    color = scoreColor,
                    fontSize = 9.5.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
                )
            }
            if (active) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(2.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(catColor)
                        .padding(horizontal = 3.dp, vertical = 0.5.dp),
                ) {
                    Text("✓", style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.sp), color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            // 의존성 +N 배지를 이미지 좌측 하단에 배치해 카드 텍스트 영역이 늘어나지 않도록 높이를 통일한다.
            if (item.dependencies.isNotEmpty()) {
                val depBlue = Color(0xE62563EB)
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(2.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (depsEnabled) depBlue else Color(0xBF475569))
                        .clickable(onClick = onToggleDeps)
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                        .testTag("drawerDeps:${item.tag}")
                        .semantics { contentDescription = if (depsEnabled) "의존 태그 활성" else "의존 태그 비활성" },
                ) {
                    Text(
                        "+${item.dependencies.size}",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.sp, lineHeight = 9.sp),
                        color = if (depsEnabled) Color.White else Color.White.copy(alpha = 0.65f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(
                    if (translateTags) item.displayLabel else item.tag,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp, lineHeight = 11.sp),
                    fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "ⓘ",
                    Modifier.clickable(onClick = onDetail).padding(start = 2.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = colors.primary,
                )
            }
            if (translateTags) {
                Text(
                    item.tag,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp, lineHeight = 10.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawerKagamiContent(vm: MainViewModel, onOpenSystemSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val installed by vm.kagamiInstalled.collectAsStateWithLifecycle()
    val analysis by vm.kagamiAnalysis.collectAsStateWithLifecycle()
    val threshold by vm.kagamiThreshold.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val translateTags by vm.translateTags.collectAsStateWithLifecycle()
    val presentNorms = remember(draft.prompt) { WorkbenchDictionary.parseNormalizedTags(draft.prompt).toSet() }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.analyzeImageWithKagami(uri)
    }
    val openPicker = {
        vm.playSound(UiSound.SELECT)
        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val addedGreen = Color(0xFF16A34A)
    val removedRed = Color(0xFFDC2626)

    if (!installed) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("WD (Kagami-24k) 이미지 태그 분석", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Kagami-24k 모델이 아직 설치되지 않았습니다. 시스템 설정에서 다운로드하거나 폴더를 가져오세요.",
                Modifier.testTag("kagamiNotInstalled"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            OutlinedButton(onClick = onOpenSystemSettings, modifier = Modifier.fillMaxWidth()) {
                Text("시스템 설정 열기")
            }
        }
        return
    }

    val activeUri = when (val st = analysis) {
        is KagamiAnalysisState.Running -> st.imageUri
        is KagamiAnalysisState.Ready -> st.imageUri
        else -> null
    }
    val pickedThumb by rememberUriImage(activeUri, target = 256)

    val ready = analysis as? KagamiAnalysisState.Ready
    val baselinePrompt = remember(ready?.imageUri) { draft.prompt }
    var enabledBuckets by remember(ready?.imageUri) { mutableStateOf(KagamiTagger.DEFAULT_5_BUCKETS) }
    var stateFilter by remember(ready?.imageUri) { mutableStateOf("all") }
    var dragThreshold by remember(threshold) { mutableFloatStateOf(threshold.coerceIn(0.01f, 0.95f)) }

    val groups = remember(ready?.tags, threshold) {
        if (ready == null) emptyList() else KagamiTagger.groupByBucket(ready.tags, threshold)
    }
    val allGroupIds = remember(groups) { groups.map { it.id }.toSet() }
    val totalAnalyzed = remember(groups) { groups.sumOf { it.tags.size } }
    val selectedTags = remember(ready?.tags, threshold, enabledBuckets) {
        if (ready == null) emptyList() else KagamiTagger.filterByBuckets(ready.tags, threshold, enabledBuckets)
    }
    val analyzedNorms = remember(groups) {
        groups.flatMap { it.tags }.mapTo(HashSet()) { WorkbenchDictionary.canonicalNorm(it.tag) }
    }
    val currentOnlyTags = remember(draft.prompt, analyzedNorms) {
        WorkbenchDictionary.splitPromptTokens(draft.prompt).filter { tok ->
            WorkbenchDictionary.canonicalNorm(tok.removePrefix("@")) !in analyzedNorms
        }
    }

    Column(Modifier.fillMaxSize().testTag("drawerKagami")) {
        // 상단 고정 영역: 선택한 이미지 썸네일 + 이미지 선택/최근 분석 + 롤백/결정 + threshold + 전체선택/기본5분류
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerLow)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.surfaceContainer)
                        .border(1.dp, if (activeUri != null) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant, MaterialTheme.shapes.small)
                        .clickable(onClick = openPicker)
                        .testTag("wdPickedImageThumb"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (pickedThumb != null) {
                        Image(pickedThumb!!, "분석 이미지", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Text(
                            if (analysis is KagamiAnalysisState.Running) "…" else "이미지",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        OutlinedButton(
                            onClick = openPicker,
                            modifier = Modifier.weight(1f).height(30.dp).testTag("drawerPickKagamiImage"),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text("이미지 고르기", maxLines = 1, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp))
                        }
                        if (history.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { vm.analyzeLatestHistoryWithKagami() },
                                modifier = Modifier.weight(1f).height(30.dp).testTag("drawerAnalyzeLatest"),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text("최근 생성", maxLines = 1, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp))
                            }
                        }
                    }
                    if (ready != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            OutlinedButton(
                                onClick = {
                                    vm.playSound(UiSound.CANCEL)
                                    vm.setPrompt(baselinePrompt)
                                },
                                enabled = draft.prompt != baselinePrompt,
                                modifier = Modifier.weight(0.85f).height(30.dp).testTag("wdRollback"),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text("롤백", maxLines = 1, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp))
                            }
                            Box(
                                Modifier
                                    .weight(1.15f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selectedTags.isNotEmpty()) colors.primary else colors.surfaceContainerHighest)
                                    .clickable(enabled = selectedTags.isNotEmpty()) {
                                        vm.playSound(UiSound.ACTION)
                                        vm.applyKagamiTags(selectedTags, KagamiApplyMode.REPLACE_ALL)
                                    }
                                    .testTag("kagamiReplaceSelected"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "결정 (${selectedTags.size})",
                                    maxLines = 1,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = if (selectedTags.isNotEmpty()) colors.onPrimary else colors.onSurfaceVariant,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            if (ready != null) {
                // 표시 threshold 슬라이더 (상단 고정)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(
                            "threshold ${"%.2f".format(Locale.ROOT, dragThreshold)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp),
                            color = colors.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${selectedTags.size} / ${totalAnalyzed}개 · ${ready.elapsedMs}ms",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Slider(
                        value = dragThreshold,
                        onValueChange = { dragThreshold = (it * 100f).roundToInt() / 100f },
                        onValueChangeFinished = { vm.setKagamiThreshold(dragThreshold.coerceIn(0.01f, 0.95f)) },
                        valueRange = 0.01f..0.95f,
                        modifier = Modifier.fillMaxWidth().height(24.dp).testTag("wdThresholdSlider"),
                    )
                }

                // 전체 선택 + 기본 5분류 (상단 고정 바, 좌우 스크롤 없음)
                val allChecked = allGroupIds.isNotEmpty() && allGroupIds.all { it in enabledBuckets }
                Row(
                    Modifier.fillMaxWidth(),
                    Arrangement.spacedBy(4.dp),
                    Alignment.CenterVertically,
                ) {
                    DrawerCategoryChip(
                        label = if (allChecked) "☑ 전체" else "☐ 전체",
                        selected = allChecked,
                        color = colors.primary,
                    ) {
                        vm.playSound(if (allChecked) UiSound.CANCEL else UiSound.SELECT)
                        enabledBuckets = if (allChecked) emptySet() else allGroupIds
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (enabledBuckets == KagamiTagger.DEFAULT_5_BUCKETS) colors.primaryContainer else Color.Transparent)
                            .border(1.dp, if (enabledBuckets == KagamiTagger.DEFAULT_5_BUCKETS) colors.primary else colors.outlineVariant, RoundedCornerShape(999.dp))
                            .clickable {
                                vm.playSound(UiSound.SELECT)
                                enabledBuckets = KagamiTagger.DEFAULT_5_BUCKETS
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                            .testTag("wdDefault5Categories"),
                    ) {
                        Text(
                            "기본 5분류",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                            color = if (enabledBuckets == KagamiTagger.DEFAULT_5_BUCKETS) colors.primary else colors.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                // 상태 필터 (전체 / +분석 / -현재 / 공통 / *외부 — 좌우 스크롤 없이 1줄 고정 배치)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for ((key, lbl) in listOf("all" to "모두", "added" to "+분석", "removed" to "-현재", "common" to "공통", "external" to "*외부")) {
                        val on = stateFilter == key
                        val chipColor = when (key) {
                            "added" -> addedGreen
                            "removed" -> removedRed
                            else -> colors.primary
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (on) chipColor.copy(alpha = 0.18f) else Color.Transparent)
                                .border(1.dp, if (on) chipColor else colors.outlineVariant, RoundedCornerShape(6.dp))
                                .clickable {
                                    vm.playSound(UiSound.SELECT)
                                    stateFilter = key
                                }
                                .padding(vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                lbl,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                                color = if (on) chipColor else colors.onSurfaceVariant,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = colors.outlineVariant)

        // 하단 스크롤 영역: 카테고리 체크 칩 + 분석 태그 목록만 스크롤
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (val st = analysis) {
                KagamiAnalysisState.Idle -> Text(
                    "분석할 이미지를 고르면 워크벤치 15개 카테고리(기본 5분류)로 자동 분류해 원하는 분류만 반영할 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                is KagamiAnalysisState.Running -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("태그 분석 중...", style = MaterialTheme.typography.bodySmall)
                }
                is KagamiAnalysisState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = colors.error)
                is KagamiAnalysisState.Ready -> {
                    // 워크벤치 15개 카테고리 체크 칩
                    if (groups.isNotEmpty()) {
                        FlowRow(
                            Modifier.fillMaxWidth().testTag("kagamiBucketChips"),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (g in groups) {
                                val checked = g.id in enabledBuckets
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (checked) colors.primaryContainer else colors.surfaceContainerLowest)
                                        .border(1.dp, if (checked) colors.primary else colors.outlineVariant, RoundedCornerShape(7.dp))
                                        .clickable {
                                            vm.playSound(if (checked) UiSound.CANCEL else UiSound.SELECT)
                                            enabledBuckets = if (checked) enabledBuckets - g.id else enabledBuckets + g.id
                                        }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                        .testTag("kagamiBucket:${g.id}"),
                                ) {
                                    Text(
                                        "${if (checked) "☑ " else "☐ "}${g.label} ${g.tags.size}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                                        color = if (checked) colors.primary else colors.onSurfaceVariant,
                                        fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    if (stateFilter == "removed") {
                        if (currentOnlyTags.isEmpty()) {
                            Text("현재 프롬프트에만 있는 태그가 없습니다.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        } else {
                            Text("현재 태그에만 있음 (${currentOnlyTags.size}) · 탭하면 제거", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = removedRed, fontWeight = FontWeight.Bold)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (tok in currentOnlyTags) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(removedRed.copy(alpha = 0.14f))
                                            .border(1.dp, removedRed.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                                            .clickable { vm.toggleRawPromptTag(tok) }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                    ) {
                                        Text("-$tok", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = removedRed, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    } else {
                        for (g in groups) {
                            val visibleInGroup = g.tags.filter { t ->
                                val norm = WorkbenchDictionary.canonicalNorm(t.tag)
                                val inPrompt = norm in presentNorms
                                when (stateFilter) {
                                    "added" -> !inPrompt
                                    "common" -> inPrompt
                                    "external" -> !t.inDictionary
                                    else -> true
                                }
                            }
                            if (visibleInGroup.isEmpty()) continue
                            val checked = g.id in enabledBuckets
                            Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                    Text(
                                        "${if (checked) "☑" else "☐"} ${g.label} (${visibleInGroup.size})",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = if (checked) colors.primary else colors.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable {
                                            vm.playSound(if (checked) UiSound.CANCEL else UiSound.SELECT)
                                            enabledBuckets = if (checked) enabledBuckets - g.id else enabledBuckets + g.id
                                        },
                                    )
                                    Text(
                                        "+ 이 분류만",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                        color = colors.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                vm.playSound(UiSound.SELECT)
                                                vm.applyKagamiTags(g.tags, KagamiApplyMode.ADD_ALL)
                                            }
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                            .testTag("kagamiInjectBucket:${g.id}"),
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (t in visibleInGroup) {
                                        val inPrompt = WorkbenchDictionary.canonicalNorm(t.tag) in presentNorms
                                        val extPrefix = if (!t.inDictionary) "*" else ""
                                        val baseLabel = if (translateTags && t.korLabel.isNotBlank()) t.korLabel else t.tag
                                        val chipColor = if (inPrompt) colors.primary else addedGreen
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (inPrompt) colors.primaryContainer else if (checked) addedGreen.copy(alpha = 0.13f) else colors.surfaceContainer)
                                                .border(
                                                    1.dp,
                                                    if (inPrompt) colors.primary else if (checked) addedGreen.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.5f),
                                                    RoundedCornerShape(6.dp),
                                                )
                                                .clickable { vm.toggleRawPromptTag(t.tag) }
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        ) {
                                            Text(
                                                "$extPrefix$baseLabel ${(t.score * 100).toInt()}%",
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                                color = if (checked || inPrompt) chipColor else colors.onSurfaceVariant,
                                                fontWeight = if (inPrompt) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

/** 좌측 서랍 전용 샘플 탭: 워크벤치 기본제공 와일드카드 142종을 샘플 프롬프트로 탐색·적용·추가한다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawerSamplesContent(
    vm: MainViewModel,
    dict: WorkbenchDictionary?,
    translateTags: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val samples by vm.samplePrompts.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var sampleQuery by rememberSaveable { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(SamplePrompt.CAT_ALL) }
    var addDialogOpen by remember { mutableStateOf(false) }
    var deletingSample by remember { mutableStateOf<SamplePrompt?>(null) }

    LaunchedEffect(Unit) { vm.ensureSamplesLoaded() }
    LaunchedEffect(sampleQuery) {
        if (sampleQuery.isBlank()) {
            debouncedQuery = ""
        } else {
            delay(110L)
            debouncedQuery = sampleQuery
        }
    }

    val counts = remember(samples) {
        buildMap {
            put(SamplePrompt.CAT_ALL, samples.size)
            for (s in samples) put(s.categoryKey, (get(s.categoryKey) ?: 0) + 1)
        }
    }

    val filtered = remember(samples, selectedCategory, debouncedQuery, dict) {
        val q = debouncedQuery.trim().lowercase()
        samples.filter { s ->
            val catOk = q.isNotEmpty() || selectedCategory == SamplePrompt.CAT_ALL || s.categoryKey == selectedCategory
            if (!catOk) return@filter false
            if (q.isEmpty()) return@filter true
            s.name.lowercase().contains(q) ||
                s.hashtags.any { it.lowercase().contains(q) } ||
                s.tags.any { t ->
                    t.lowercase().contains(q) || (dict?.find(t)?.korLabel?.lowercase()?.contains(q) == true)
                }
        }
    }

    LaunchedEffect(selectedCategory, debouncedQuery) {
        listState.scrollToItem(0)
    }

    Column(Modifier.fillMaxSize().testTag("drawerSamples")) {
        // 상단 고정 영역: 검색 + 현재 프롬프트 추가(+) + 1줄 카테고리 필터(전체/SFW/Sensual/NSFW/Extreme)
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerLow)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = sampleQuery,
                    onValueChange = { sampleQuery = it },
                    modifier = Modifier.weight(1f).heightIn(min = 38.dp).testTag("sampleSearch"),
                    placeholder = { Text("샘플 이름 · 태그 검색", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(15.dp), tint = colors.onSurfaceVariant) },
                    trailingIcon = if (sampleQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = {
                                    vm.playSound(UiSound.CANCEL)
                                    sampleQuery = ""
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_close), "검색어 지우기", Modifier.size(14.dp), tint = colors.error)
                            }
                        }
                    } else null,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    shape = MaterialTheme.shapes.small,
                    colors = fieldColors(),
                )
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.primaryContainer)
                        .border(1.dp, colors.primary.copy(alpha = 0.6f), MaterialTheme.shapes.small)
                        .clickable {
                            val hasTokens = WorkbenchDictionary.splitPromptTokens(draft.prompt).isNotEmpty()
                            if (!hasTokens) {
                                vm.playSound(UiSound.WARNING)
                            } else {
                                vm.playSound(UiSound.SELECT)
                                addDialogOpen = true
                            }
                        }
                        .testTag("sampleAddCurrentBtn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_add), "현재 프롬프트를 샘플로 추가", Modifier.size(18.dp), tint = colors.primary)
                }
            }

            // 좌우 스크롤 없는 1줄 고정 카테고리 바 (전체 / SFW / Sensual / NSFW / Extreme)
            val catTabs = listOf(
                SamplePrompt.CAT_ALL to "전체",
                SamplePrompt.CAT_SFW to "SFW",
                SamplePrompt.CAT_SENSUAL to "Sensual",
                SamplePrompt.CAT_NSFW to "NSFW",
                SamplePrompt.CAT_EXTREME to "Extreme",
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for ((key, lbl) in catTabs) {
                    val on = selectedCategory == key && debouncedQuery.isBlank()
                    val cnt = counts[key] ?: 0
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (on) colors.primaryContainer else Color.Transparent)
                            .border(1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(6.dp))
                            .clickable {
                                vm.playSound(UiSound.SELECT)
                                selectedCategory = key
                            }
                            .padding(vertical = 4.dp)
                            .testTag("sampleCat:$key"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$lbl $cnt",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp),
                            color = if (on) colors.primary else colors.onSurfaceVariant,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = colors.outlineVariant)

        if (samples.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
                Text("저장된 샘플이 없습니다. 우측 상단 + 버튼으로 현재 프롬프트를 추가하세요.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        } else if (filtered.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
                Text("일치하는 샘플 프롬프트가 없습니다.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).testTag("sampleList"),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item { Spacer(Modifier.height(2.dp)) }
                items(filtered, key = { it.id }) { sample ->
                    val badgeColor = when (sample.categoryKey) {
                        SamplePrompt.CAT_SENSUAL -> Color(0xFFDB2777)
                        SamplePrompt.CAT_NSFW -> Color(0xFFEA580C)
                        SamplePrompt.CAT_EXTREME -> Color(0xFFDC2626)
                        else -> colors.primary
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceContainerLowest)
                            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
                            .padding(8.dp)
                            .testTag("sampleItem:${sample.id}"),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            Arrangement.SpaceBetween,
                            Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(badgeColor.copy(alpha = 0.14f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        sample.categoryLabel,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp),
                                        color = badgeColor,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Text(
                                    sample.name,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
                                        .clickable { vm.applySamplePrompt(sample, replace = false) }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                        .testTag("sampleAdd:${sample.id}"),
                                ) {
                                    Text("+ 추가", style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp), color = colors.onSurface, fontWeight = FontWeight.Medium)
                                }
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(colors.primaryContainer)
                                        .border(1.dp, colors.primary.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                        .clickable { vm.applySamplePrompt(sample, replace = true) }
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                        .testTag("sampleApply:${sample.id}"),
                                ) {
                                    Text("적용", style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp), color = colors.primary, fontWeight = FontWeight.Bold)
                                }
                                Box(
                                    Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(1.dp, colors.error.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                        .clickable {
                                            vm.playSound(UiSound.WARNING)
                                            deletingSample = sample
                                        }
                                        .testTag("sampleDelete:${sample.id}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(painterResource(R.drawable.ic_close), "샘플 삭제", Modifier.size(12.dp), tint = colors.error)
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            for (tag in sample.tags) {
                                val shown = if (translateTags) dict?.find(tag)?.displayLabel ?: tag else tag
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.surfaceContainer)
                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        shown,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(10.dp)) }
            }
        }
    }

    // 현재 프롬프트를 샘플(와일드카드)에 추가하는 다이얼로그
    if (addDialogOpen) {
        val currentTokens = remember(draft.prompt) { WorkbenchDictionary.splitPromptTokens(draft.prompt) }
        var newName by remember { mutableStateOf("") }
        var newCat by remember {
            mutableStateOf(if (selectedCategory == SamplePrompt.CAT_ALL) SamplePrompt.CAT_SFW else selectedCategory)
        }
        AlertDialog(
            onDismissRequest = { addDialogOpen = false },
            modifier = Modifier.testTag("addSampleDialog"),
            title = { Text("현재 프롬프트를 샘플로 추가") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        modifier = Modifier.fillMaxWidth().testTag("newSampleNameInput"),
                        placeholder = { Text(currentTokens.take(3).joinToString(" + ").ifEmpty { "샘플 이름" }, style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall,
                        shape = MaterialTheme.shapes.small,
                        colors = fieldColors(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((key, lbl) in listOf(
                            SamplePrompt.CAT_SFW to "SFW",
                            SamplePrompt.CAT_SENSUAL to "Sensual",
                            SamplePrompt.CAT_NSFW to "NSFW",
                            SamplePrompt.CAT_EXTREME to "Extreme",
                        )) {
                            val on = newCat == key
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (on) colors.primaryContainer else Color.Transparent)
                                    .border(1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(6.dp))
                                    .clickable {
                                        vm.playSound(UiSound.SELECT)
                                        newCat = key
                                    }
                                    .padding(vertical = 5.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    lbl,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                    color = if (on) colors.primary else colors.onSurfaceVariant,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                    Text(
                        "태그 ${currentTokens.size}개: ${currentTokens.take(8).joinToString(", ")}${if (currentTokens.size > 8) " …" else ""}",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        addDialogOpen = false
                        vm.addCurrentPromptAsSample(newName, newCat)
                    },
                    modifier = Modifier.testTag("confirmAddSample"),
                ) { Text("추가") }
            },
            dismissButton = {
                TextButton(onClick = { addDialogOpen = false }) { Text("취소") }
            },
        )
    }

    // 샘플 삭제 전 확인 다이얼로그
    deletingSample?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingSample = null },
            modifier = Modifier.testTag("confirmDeleteSampleDialog"),
            title = { Text("샘플을 삭제할까요?") },
            text = { Text("'${target.name}' 샘플이 목록에서 삭제됩니다.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingSample = null
                        vm.deleteSamplePrompt(target)
                    },
                    modifier = Modifier.testTag("confirmDeleteSample"),
                ) { Text("삭제", color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingSample = null }) { Text("취소") }
            },
        )
    }
}

/** 좌측 서랍 전용 캐릭터 탭: 상단에 즐겨찾기(★) 캐릭터가 항상 맨 위에 표시되고, 하단에 인기/검색 캐릭터 목록. */
@Composable
private fun DrawerCharacterContent(
    vm: MainViewModel,
    prompt: String,
    translateTags: Boolean,
    favoriteCharacters: Set<String>,
) {
    val colors = MaterialTheme.colorScheme
    val charColor = characterAccentColor()
    val starGold = Color(0xFFF59E0B)
    val listState = rememberLazyListState()
    var charQuery by rememberSaveable { mutableStateOf("") }
    // 첫 프레임부터 즐겨찾기 항목을 즉시 배치해 LazyColumn이 인기 캐릭터로 스크롤 고정되지 않도록 한다.
    var favTags by remember {
        mutableStateOf(
            favoriteCharacters.sorted().map { Tag(it, Tag.Kind.CHARACTER, 0, emptyList()) },
        )
    }
    var searchTags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    val presentNorms = remember(prompt) { WorkbenchDictionary.parseNormalizedTags(prompt).toSet() }

    LaunchedEffect(favoriteCharacters) {
        if (favoriteCharacters.isEmpty()) {
            favTags = emptyList()
        } else {
            val loaded = vm.loadFavoriteCharacterTags()
            favTags = loaded
            if (charQuery.isBlank()) listState.scrollToItem(0)
        }
    }
    LaunchedEffect(charQuery) {
        if (charQuery.isNotBlank()) delay(120L)
        searchTags = vm.searchCharacters(charQuery, limit = 80)
        listState.scrollToItem(0)
    }

    val filteredFavs = remember(favTags, favoriteCharacters, charQuery) {
        val base = if (favTags.isEmpty() && favoriteCharacters.isNotEmpty()) {
            favoriteCharacters.sorted().map { Tag(it, Tag.Kind.CHARACTER, 0, emptyList()) }
        } else {
            favTags
        }
        val q = charQuery.trim().lowercase()
        if (q.isEmpty()) base
        else base.filter { ch ->
            ch.name.lowercase().contains(q) || ch.keywords.any { it.lowercase().contains(q) }
        }
    }
    val nonFavSearchTags = remember(searchTags, favoriteCharacters, charQuery) {
        if (charQuery.isBlank()) {
            searchTags.filter { WorkbenchDictionary.canonicalNorm(it.name) !in favoriteCharacters }
        } else {
            searchTags
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = charQuery,
            onValueChange = { charQuery = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .heightIn(min = 42.dp)
                .testTag("characterSearch"),
            placeholder = { Text("캐릭터 검색 (한글 · 영문)", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) },
            trailingIcon = if (charQuery.isNotEmpty()) {
                {
                    IconButton(
                        onClick = {
                            vm.playSound(UiSound.CANCEL)
                            charQuery = ""
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_close), "검색어 지우기", Modifier.size(16.dp), tint = colors.error)
                    }
                }
            } else null,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
            shape = MaterialTheme.shapes.small,
            colors = fieldColors(),
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp).testTag("drawerCharacterList"),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (filteredFavs.isNotEmpty()) {
                item(key = "hdr:favs") {
                    CategorySectionDivider("★ 즐겨찾기 (${filteredFavs.size})", starGold, topPadding = 2.dp)
                }
                items(filteredFavs, key = { "fav:${it.name}" }) { ch ->
                    val norm = WorkbenchDictionary.canonicalNorm(ch.name)
                    CharacterListItem(
                        ch = ch,
                        active = norm in presentNorms,
                        favorited = true,
                        translateTags = translateTags,
                        charColor = charColor,
                        starGold = starGold,
                        onToggleTag = {
                            if (norm in presentNorms) vm.toggleRawPromptTag(ch.name) else vm.addSearchedTag(ch)
                        },
                        onToggleFav = { vm.toggleFavoriteCharacter(ch.name) },
                    )
                }
            }
            item(key = "hdr:allChars") {
                CategorySectionDivider(
                    if (charQuery.isBlank()) "인기 캐릭터" else "검색 결과 (${nonFavSearchTags.size})",
                    charColor,
                    topPadding = if (filteredFavs.isEmpty()) 2.dp else 8.dp,
                )
            }
            items(nonFavSearchTags, key = { "all:${it.name}" }) { ch ->
                val norm = WorkbenchDictionary.canonicalNorm(ch.name)
                CharacterListItem(
                    ch = ch,
                    active = norm in presentNorms,
                    favorited = norm in favoriteCharacters,
                    translateTags = translateTags,
                    charColor = charColor,
                    starGold = starGold,
                    onToggleTag = {
                        if (norm in presentNorms) vm.toggleRawPromptTag(ch.name) else vm.addSearchedTag(ch)
                    },
                    onToggleFav = { vm.toggleFavoriteCharacter(ch.name) },
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun CharacterListItem(
    ch: Tag,
    active: Boolean,
    favorited: Boolean,
    translateTags: Boolean,
    charColor: Color,
    starGold: Color,
    onToggleTag: () -> Unit,
    onToggleFav: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val korName = ch.keywords.firstOrNull().orEmpty()
    val traits = ch.keywords.drop(1).joinToString(", ")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(if (active) charColor.copy(alpha = 0.16f) else colors.surfaceContainerLowest)
            .border(if (active) 1.5.dp else 1.dp, if (active) charColor else colors.outlineVariant, MaterialTheme.shapes.small)
            .clickable(onClick = onToggleTag)
            .padding(horizontal = 6.dp, vertical = 5.dp)
            .testTag("charItem:${ch.name}"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggleFav)
                .testTag("favChar:${ch.name}"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (favorited) "★" else "☆",
                color = if (favorited) starGold else colors.onSurfaceVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                if (translateTags && korName.isNotBlank()) korName else ch.name,
                style = MaterialTheme.typography.bodySmall,
                color = if (active) charColor else colors.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(ch.name.takeIf { translateTags && korName.isNotBlank() }, traits.takeIf(String::isNotBlank)).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            if (active) "✓" else if (ch.count > 0) countText(ch.count) else "",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
            color = if (active) charColor else colors.onSurfaceVariant,
            fontWeight = if (active) FontWeight.Bold else null,
        )
    }
}

/** 좌우 스크롤 없이 ◇ 추천 + 12개 워크벤치 카테고리를 컴팩트 2줄(7 + 6) 그리드로 표시한다. */
@Composable
private fun DrawerTwoRowCategoryGrid(
    dict: WorkbenchDictionary,
    selectedCategory: String?,
    onSelect: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val entries = remember(dict, colors.primary) {
        buildList<Triple<String?, String, Color>> {
            add(Triple(null, "◇ 추천", colors.primary))
            for (g in dict.groups) {
                add(Triple(g.id, shortCategoryTitle(g.id, g.title), parseCategoryColor(g.accentRgb, colors.primary)))
            }
        }
    }
    val split = (entries.size + 1) / 2
    val rows = remember(entries) { listOf(entries.take(split), entries.drop(split)) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp).testTag("categoryTwoRowGrid"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (row in rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for ((id, label, accent) in row) {
                    val on = selectedCategory == id
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (on) accent.copy(alpha = 0.22f) else colors.surfaceContainerLowest)
                            .border(if (on) 1.2.dp else 0.8.dp, if (on) accent else colors.outlineVariant, RoundedCornerShape(6.dp))
                            .clickable { onSelect(if (id != null && selectedCategory == id) null else id) }
                            .padding(horizontal = 2.dp, vertical = 4.dp)
                            .testTag(if (id == null) "categoryChip:RECOMMEND" else "categoryChip:$id"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp, lineHeight = 10.sp),
                            color = if (on) accent else colors.onSurfaceVariant,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
        }
    }
}

private fun shortCategoryTitle(id: String, fallback: String): String = when (id) {
    "people" -> "인물"
    "basic" -> "자세"
    "limbs" -> "팔다리"
    "expression_view" -> "얼굴"
    "interaction" -> "행위"
    "genitals" -> "성기"
    "torso" -> "가슴/배"
    "clothing" -> "복장"
    "animal" -> "동물귀"
    "bondage" -> "구속"
    "tentacles" -> "촉수"
    "special" -> "구도"
    else -> fallback
}

/**
 * 워크벤치 태그 설명 문법(`**강조**` = 볼드+밑줄, `<태그참조>` = 하늘색 볼드)을 AnnotatedString으로 변환한다.
 * `**...**` 안에 `<...>`가 중첩된 경우도 워크벤치(`core/dictionary.js`)와 동일하게 처리한다.
 */
fun workbenchDescriptionAnnotatedString(raw: String, refColor: Color): AnnotatedString {
    val boldRegex = Regex("""\*\*([^*]+)\*\*""")
    val refRegex = Regex("""<([^<>\n]+)>""")
    return buildAnnotatedString {
        fun appendWithRefs(part: String, boldUnderlined: Boolean) {
            var pos = 0
            for (m in refRegex.findAll(part)) {
                if (m.range.first > pos) {
                    val plain = part.substring(pos, m.range.first)
                    if (boldUnderlined) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)) { append(plain) }
                    } else {
                        append(plain)
                    }
                }
                withStyle(
                    SpanStyle(
                        color = refColor,
                        fontWeight = FontWeight.Bold,
                        textDecoration = if (boldUnderlined) TextDecoration.Underline else null,
                    ),
                ) {
                    append(m.value)
                }
                pos = m.range.last + 1
            }
            if (pos < part.length) {
                val tail = part.substring(pos)
                if (boldUnderlined) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)) { append(tail) }
                } else {
                    append(tail)
                }
            }
        }
        var cursor = 0
        for (m in boldRegex.findAll(raw)) {
            if (m.range.first > cursor) appendWithRefs(raw.substring(cursor, m.range.first), boldUnderlined = false)
            appendWithRefs(m.groupValues[1], boldUnderlined = true)
            cursor = m.range.last + 1
        }
        if (cursor < raw.length) appendWithRefs(raw.substring(cursor), boldUnderlined = false)
    }
}

@Composable
fun workbenchDescriptionRefColor(): Color = if (isSystemInDarkTheme()) Color(0xFF6FB6FF) else Color(0xFF1D4ED8)

@Composable
private fun DrawerCategoryChip(label: String, selected: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) color.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (selected) color else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp),
            color = if (selected) color else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.Bold else null,
            maxLines = 1,
        )
    }
}

/** 좌측 태그 서랍 안의 참조 그림(SnapRef) 탭: Fidelity · 슬롯별 Strength · 최근 생성 이미지 사용 · 두 캐릭터 지원. */
@Composable
private fun DrawerReferencesContent(
    vm: MainViewModel,
    caps: Capabilities?,
    draft: Draft,
) {
    val colors = MaterialTheme.colorScheme
    val history by vm.history.collectAsStateWithLifecycle()
    if (caps == null || caps.refModes.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
            Text("이 기기에서는 참조 그림을 지원하지 않습니다.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        return
    }
    val modes = MainViewModel.modesOf(draft, caps)
    val visibleSlots = (draft.references.size + 1).coerceAtMost(caps.maxReferences)
    var dragFidelity by remember(draft.refFidelity) { mutableFloatStateOf(draft.refFidelity.coerceIn(0f, 1f)) }
    val shownFidelity = ((dragFidelity * 20f).roundToInt() / 20f).coerceIn(0f, 1f)

    Column(
        Modifier
            .fillMaxSize()
            .testTag("drawerReferences"),
    ) {
        // 상단 고정 영역: 헤더(전체 해제) + 컴팩트 두 캐릭터 토글 + Fidelity 슬라이더
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("참조 그림 (SnapRef)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${modes.size} / ${caps.maxReferences}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (draft.references.isNotEmpty()) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, colors.error.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                            .clickable { vm.clearAllReferences() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("clearAllReferences"),
                    ) {
                        Text("전체 해제", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = colors.error, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (caps.twoCharacters != null && modes.any { it.character }) {
                val problem = MainViewModel.tooManyCharacters(draft, caps)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.surfaceContainerLowest)
                        .border(1.dp, if (problem != null) colors.error else colors.outlineVariant, MaterialTheme.shapes.small)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("두 캐릭터 (Two Characters)", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), fontWeight = FontWeight.SemiBold)
                        if (problem != null) {
                            Text(problem, style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp), color = colors.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Switch(
                        checked = draft.twoCharacters,
                        onCheckedChange = vm::setTwoCharacters,
                        modifier = Modifier
                            .scale(0.78f)
                            .height(28.dp)
                            .testTag("two")
                            .semantics { contentDescription = "두 캐릭터 켜기" },
                    )
                }
            }

            // 워크벤치 SnapRef Fidelity 슬라이더 (상단 고정, 0.00 ~ 1.00, 기본 1.00)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.surfaceContainerLowest)
                    .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("Fidelity (충실도)", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (shownFidelity != 1.0f) {
                            Text(
                                "기본(1.00)",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                                color = colors.primary,
                                modifier = Modifier.clickable {
                                    vm.playSound(UiSound.SELECT)
                                    dragFidelity = 1.0f
                                    vm.setRefFidelity(1.0f)
                                },
                            )
                        }
                        Text(
                            "%.2f".format(Locale.ROOT, shownFidelity),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = colors.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("snapRefFidelityValue"),
                        )
                    }
                }
                Slider(
                    value = dragFidelity,
                    onValueChange = { dragFidelity = it },
                    onValueChangeFinished = {
                        val v = ((dragFidelity * 20f).roundToInt() / 20f).coerceIn(0f, 1f)
                        dragFidelity = v
                        vm.setRefFidelity(v)
                    },
                    valueRange = 0f..1f,
                    steps = 19,
                    modifier = Modifier.fillMaxWidth().height(24.dp).testTag("snapRefFidelitySlider"),
                )
            }
        }

        HorizontalDivider(color = colors.outlineVariant)

        // 하단 가변 스크롤 영역: 개별 레퍼런스 이미지 카드
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (slot in 0 until visibleSlots) {
                DrawerReferenceCard(
                    vm = vm,
                    caps = caps,
                    slot = slot,
                    reference = draft.references.getOrNull(slot),
                    hasHistory = history.isNotEmpty(),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DrawerReferenceCard(
    vm: MainViewModel,
    caps: Capabilities,
    slot: Int,
    reference: Reference?,
    hasHistory: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.setReference(slot, it) }
    }
    val pick = {
        vm.playSound(UiSound.SELECT)
        if (vm.mayPick()) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val name = "참조 그림 ${slot + 1}"
    if (reference == null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.surfaceContainerLowest)
                    .border(1.dp, colors.outline, MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "그림 고르기", role = Role.Button, onClick = pick)
                    .padding(horizontal = 12.dp)
                    .testTag("pick$slot"),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_add), "$name 넣기", Modifier.size(18.dp), tint = colors.primary)
                Text("레퍼런스 ${slot + 1} 추가", style = MaterialTheme.typography.bodySmall, color = colors.primary, fontWeight = FontWeight.SemiBold)
            }
            if (hasHistory) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.secondaryContainer.copy(alpha = 0.4f))
                        .border(1.dp, colors.secondary.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                        .clickable { vm.useLatestHistoryAsReference(slot) }
                        .padding(vertical = 7.dp)
                        .testTag("useLatestResultRef$slot"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "최근 생성 이미지를 레퍼런스 ${slot + 1}로 사용",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = colors.secondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        return
    }
    var dragStrength by remember(reference.strength) { mutableFloatStateOf(reference.strength.coerceIn(0f, 2f)) }
    val shownStrength = ((dragStrength * 20f).roundToInt() / 20f).coerceIn(0f, 2f)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceContainerLowest)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val image by rememberImage(reference.image.path?.let(::File), target = 320)
            Box(
                Modifier
                    .size(64.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.surfaceContainer)
                    .clickable(onClickLabel = "다른 그림 고르기", onClick = pick)
                    .testTag("reference$slot"),
                contentAlignment = Alignment.Center,
            ) {
                image?.let { Image(it, "고른 $name", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("레퍼런스 ${slot + 1}", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = colors.onSurfaceVariant, fontWeight = FontWeight.Bold)
                var modeOpen by remember { mutableStateOf(false) }
                val selected = caps.refModes.find { it.id == reference.mode }
                Box {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(colors.surfaceContainer)
                            .clickable(enabled = caps.refModes.size > 1, onClickLabel = "$name 따라 할 것 고르기", role = Role.DropdownList) {
                                modeOpen = true
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("mode$slot"),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically,
                    ) {
                        Text(selected?.label.orEmpty(), color = colors.primary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        if (caps.refModes.size > 1) Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(16.dp), tint = colors.primary)
                    }
                    DropdownMenu(modeOpen, { modeOpen = false }) {
                        caps.refModes.forEach { m ->
                            DropdownMenuItem(
                                { Text(m.label) },
                                {
                                    modeOpen = false
                                    vm.playSound(UiSound.SELECT)
                                    vm.setRefMode(slot, m.id)
                                },
                                leadingIcon = { RadioButton(m == selected, onClick = null) },
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = {
                    vm.playSound(UiSound.CANCEL)
                    vm.clearReference(slot)
                },
                modifier = Modifier.size(32.dp).testTag("clear$slot"),
            ) {
                Icon(painterResource(R.drawable.ic_close), "$name 지우기", Modifier.size(16.dp), tint = colors.error)
            }
        }
        // 워크벤치 슬롯별 Strength 슬라이더 (0.00 ~ 2.00, step 0.05, 기본 1.00)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Strength", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp), color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (shownStrength != 1.0f) {
                        Text(
                            "기본(1.00)",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                            color = colors.primary,
                            modifier = Modifier.clickable {
                                vm.playSound(UiSound.SELECT)
                                dragStrength = 1.0f
                                vm.setRefStrength(slot, 1.0f)
                            },
                        )
                    }
                    Text(
                        "%.2f".format(Locale.ROOT, shownStrength),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = colors.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("refStrengthValue$slot"),
                    )
                }
            }
            Slider(
                value = dragStrength,
                onValueChange = { dragStrength = it },
                onValueChangeFinished = {
                    val v = ((dragStrength * 20f).roundToInt() / 20f).coerceIn(0f, 2f)
                    dragStrength = v
                    vm.setRefStrength(slot, v)
                },
                valueRange = 0f..2f,
                steps = 39,
                modifier = Modifier.fillMaxWidth().height(26.dp).testTag("refStrength$slot"),
            )
        }
    }
}

/** 태그 상세 + 의존성 태그 전체 보기·개별 토글·일괄 추가 다이얼로그. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawerTagDetailDialog(
    vm: MainViewModel,
    item: WorkbenchTag,
    prompt: String,
    translateTags: Boolean,
    depsEnabled: Boolean,
    estimate: CandidateEstimate?,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val active = WorkbenchDictionary.hasTag(prompt, item)
    val presentNorms = remember(prompt) { WorkbenchDictionary.parseNormalizedTags(prompt).toSet() }
    val thumb by rememberTagCardImage(vm, item.tag)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(if (translateTags) item.displayLabel else item.tag, style = MaterialTheme.typography.titleMedium)
                Text("${item.tag} · ${item.groupTitle} / ${item.subgroupName}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (thumb != null) {
                    Image(
                        thumb!!, item.displayLabel,
                        Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.small),
                        contentScale = ContentScale.Fit,
                    )
                }
                if (estimate != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(workbenchStateLabel(estimate), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                        OutlinedScoreText(formatLift(estimate.combinedLift), workbenchScoreColor(estimate, colors.onSurfaceVariant), fontSize = 12.sp)
                    }
                }
                val descSource = item.detail.ifBlank { item.desc }
                if (descSource.isNotBlank()) {
                    val refColor = workbenchDescriptionRefColor()
                    val formatted = remember(descSource, refColor) { workbenchDescriptionAnnotatedString(descSource, refColor) }
                    Text(formatted, style = MaterialTheme.typography.bodySmall)
                }
                if (item.dependencies.isNotEmpty()) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("자동 의존 태그", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (depsEnabled) colors.primaryContainer else colors.surfaceContainerHighest)
                                .border(1.dp, if (depsEnabled) colors.primary else colors.outlineVariant, RoundedCornerShape(999.dp))
                                .clickable { vm.toggleTagDependencies(item) }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                if (depsEnabled) "의존+ ON" else "의존+ OFF",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                color = if (depsEnabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.65f),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (dep in item.dependencies) {
                            val hasDep = WorkbenchDictionary.canonicalNorm(dep) in presentNorms
                            val chipActive = depsEnabled && hasDep
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (chipActive) colors.primaryContainer else if (!depsEnabled) colors.surfaceContainerHighest else Color.Transparent)
                                    .border(1.dp, if (chipActive) colors.primary else colors.outlineVariant, RoundedCornerShape(999.dp))
                                    .clickable { vm.toggleRawPromptTag(dep) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("depChip:$dep"),
                            ) {
                                Text(
                                    if (hasDep) "✓ $dep" else "+ $dep",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = if (chipActive) colors.primary else colors.onSurfaceVariant.copy(alpha = if (depsEnabled) 1f else 0.6f),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.toggleWorkbenchTag(item)
                onDismiss()
            }) {
                Text(if (active) "프롬프트에서 제거" else "프롬프트에 추가")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("닫기") }
        },
    )
}
