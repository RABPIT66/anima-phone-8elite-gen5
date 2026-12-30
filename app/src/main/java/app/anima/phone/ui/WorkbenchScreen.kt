package app.anima.phone.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.anima.phone.data.CandidateEstimate
import app.anima.phone.data.KagamiApplyMode
import app.anima.phone.data.KagamiScoredTag
import app.anima.phone.data.KagamiTagger
import app.anima.phone.data.PoseDepthMatch
import app.anima.phone.data.RecommendationSort
import app.anima.phone.data.RecommendationState
import app.anima.phone.data.WorkbenchDictionary
import app.anima.phone.data.WorkbenchGroup
import app.anima.phone.data.WorkbenchTag
import java.util.Locale
import kotlin.math.roundToInt

enum class WorkbenchTab(val label: String) {
    RECOMMEND("추천 카드"),
    CATALOG("태그 카드"),
    DEPTH("예상 Depth"),
    KAGAMI("Kagami-24k"),
}

/** Workbench의 "R,G,B" 카테고리 강조 색상을 Compose [Color]로 변환한다. */
fun parseCategoryColor(accentRgb: String?, fallback: Color = Color(0xFF5FB3A3)): Color {
    if (accentRgb.isNullOrBlank()) return fallback
    val parts = accentRgb.split(',')
    if (parts.size != 3) return fallback
    val r = parts[0].trim().toIntOrNull()?.coerceIn(0, 255) ?: return fallback
    val g = parts[1].trim().toIntOrNull()?.coerceIn(0, 255) ?: return fallback
    val b = parts[2].trim().toIntOrNull()?.coerceIn(0, 255) ?: return fallback
    return Color(r, g, b)
}

/** 명암비가 높은 Workbench 점수 팔레트(노란색 대신 라이트=딥 바이올렛/다크=선명한 라벤더, 추천=에메랄드, 비추천=크림슨). */
@Composable
fun workbenchStrongColor(): Color = if (isSystemInDarkTheme()) Color(0xFFC084FC) else Color(0xFF6D28D9)

@Composable
fun workbenchRecommendedColor(): Color = if (isSystemInDarkTheme()) Color(0xFF34D399) else Color(0xFF047857)

@Composable
fun workbenchDiscouragedColor(): Color = if (isSystemInDarkTheme()) Color(0xFFFCA5A5) else Color(0xFFB91C1C)

/** Workbench 점수 상태별 표시 색(>=10 바이올렛, 추천 에메랄드, 보통 회색, 비추천 크림슨). */
@Composable
fun workbenchScoreColor(estimate: CandidateEstimate?, fallback: Color): Color = when {
    estimate == null -> fallback
    estimate.combinedLift >= 10.0 -> workbenchStrongColor()
    estimate.state == RecommendationState.RECOMMENDED -> workbenchRecommendedColor()
    estimate.state == RecommendationState.DISCOURAGED -> workbenchDiscouragedColor()
    else -> fallback
}

fun workbenchStateLabel(estimate: CandidateEstimate): String = when {
    estimate.combinedLift >= 10.0 -> "강력 추천"
    estimate.state == RecommendationState.RECOMMENDED -> "추천"
    estimate.state == RecommendationState.DISCOURAGED -> "비추천"
    else -> "보통"
}

@Composable
fun rememberTagCardImage(vm: MainViewModel, tag: String): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null, tag) {
        value = vm.loadTagCardBitmap(tag)?.asImageBitmap()
    }

@Composable
fun rememberPoseDepthImage(vm: MainViewModel, match: PoseDepthMatch?): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null, match?.pakKey) {
        value = if (match != null) vm.loadPoseDepthBitmap(match)?.asImageBitmap() else null
    }

/**
 * 메인 화면과 도감 화면에서 공유하는 실시간 예상 Depth(OpenPose) 미리보기 카드.
 */
@Composable
fun PoseDepthPreviewCard(
    vm: MainViewModel,
    prompt: String,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val matcher by vm.poseMatcher.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.ensurePoseMatcherLoaded() }
    val match = remember(matcher, prompt) { matcher?.match(prompt) }
    val image by rememberPoseDepthImage(vm, match)

    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.medium)
            .padding(12.dp)
            .testTag("poseDepthCard"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("예상 Depth (포즈 · 앵글)", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (match != null) "${match.poseTags.joinToString(" + ")} · ${match.horizontalLabel} · ${match.verticalLabel}"
                    else "자세 태그(예: standing, sitting, kneeling, lying)를 넣으면 예상 Depth가 표시됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (match != null) {
                Text(match.fullCode, style = MaterialTheme.typography.bodySmall, color = colors.primary, fontWeight = FontWeight.SemiBold)
            }
        }

        if (match != null) {
            if (compact) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(116.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        image?.let {
                            Image(it, "예상 Depth ${match.fullCode}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        } ?: CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AngleChoiceRow("좌우", PoseDepthMatch.HORIZONTAL_OPTIONS, match.horizontalCode, vm::setPoseHorizontalAngle)
                        AngleChoiceRow("상하", PoseDepthMatch.VERTICAL_OPTIONS, match.verticalCode, vm::setPoseVerticalAngle)
                        if (match.compatibility.level != "ok") {
                            Text(
                                match.compatibility.note.ifBlank { "이 자세와 앵글 조합은 구도가 불안정할 수 있습니다." },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (match.compatibility.level == "incompatible") colors.error else colors.tertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 360.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    image?.let {
                        Image(it, "예상 Depth ${match.fullCode}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    } ?: CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                }
                AngleChoiceRow("좌우 앵글", PoseDepthMatch.HORIZONTAL_OPTIONS, match.horizontalCode, vm::setPoseHorizontalAngle)
                AngleChoiceRow("상하 앵글", PoseDepthMatch.VERTICAL_OPTIONS, match.verticalCode, vm::setPoseVerticalAngle)
                if (match.compatibility.level != "ok") {
                    Text(
                        "앵글 호환성 주의 (${match.compatibility.level}): " +
                            match.compatibility.note.ifBlank { "이 자세와 앵글 조합은 구도가 어색할 수 있습니다." },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (match.compatibility.level == "incompatible") colors.error else colors.tertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun AngleChoiceRow(
    label: String,
    options: List<Pair<Int, String>>,
    selectedCode: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            for ((code, title) in options) {
                val on = code == selectedCode
                Box(
                    Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(if (on) colors.primaryContainer else colors.surfaceContainerLowest)
                        .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.extraSmall)
                        .clickable { onSelect(code) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (on) colors.primary else colors.onSurface,
                        fontWeight = if (on) FontWeight.Bold else null,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Project Tagging Workbench 참조 프롬프트 카드 도감·공분산 추천·예상 Depth·선택적 Kagami-24k 화면.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkbenchScreen(
    vm: MainViewModel,
    initialTab: WorkbenchTab = WorkbenchTab.RECOMMEND,
    initialCategoryId: String? = null,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    val dict by vm.workbenchDict.collectAsStateWithLifecycle()
    val covReady by vm.covarianceReady.collectAsStateWithLifecycle()
    val estimates by vm.covarianceEstimates.collectAsStateWithLifecycle()
    val showCovariance by vm.showCovariance.collectAsStateWithLifecycle()
    val showAdvanced by vm.showAdvancedTags.collectAsStateWithLifecycle()
    val kagamiEnabled by vm.kagamiEnabled.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.ensureWorkbenchLoaded() }

    val availableTabs = remember(kagamiEnabled) {
        if (kagamiEnabled) listOf(WorkbenchTab.RECOMMEND, WorkbenchTab.CATALOG, WorkbenchTab.DEPTH, WorkbenchTab.KAGAMI)
        else listOf(WorkbenchTab.RECOMMEND, WorkbenchTab.CATALOG, WorkbenchTab.DEPTH)
    }
    var selectedTab by rememberSaveable {
        mutableStateOf(if (initialTab == WorkbenchTab.KAGAMI && !kagamiEnabled) WorkbenchTab.RECOMMEND else initialTab)
    }
    if (selectedTab !in availableTabs) selectedTab = WorkbenchTab.RECOMMEND

    var inspectedTag by remember { mutableStateOf<WorkbenchTag?>(null) }
    val promptNorms = remember(draft.prompt) { WorkbenchDictionary.parseNormalizedTags(draft.prompt).toSet() }

    Column(Modifier.fillMaxSize().imePadding().testTag("workbenchScreen")) {
        TopBar("태그 카드 · 공분산 · Depth", onBack)
        Column(Modifier.padding(horizontal = 16.dp)) {
            Segments(availableTabs, selectedTab, { it.label }, Modifier.fillMaxWidth().testTag("workbenchTabs")) { selectedTab = it }
            Spacer(Modifier.height(10.dp))
            ActivePromptStrip(
                prompt = draft.prompt,
                dict = dict,
                onRemove = vm::toggleRawPromptTag,
                onInspect = { raw -> dict?.find(raw)?.let { inspectedTag = it } },
            )
            Spacer(Modifier.height(8.dp))
        }
        RowDivider()

        Box(Modifier.weight(1f).navigationBarsPadding()) {
            when (selectedTab) {
                WorkbenchTab.RECOMMEND -> CovarianceRecommendTab(
                    vm = vm,
                    dict = dict,
                    covReady = covReady,
                    showCovariance = showCovariance,
                    initialCategoryId = initialCategoryId,
                    prompt = draft.prompt,
                    promptNorms = promptNorms,
                    onInspect = { inspectedTag = it },
                    onOpenSettings = onOpenSettings,
                )
                WorkbenchTab.CATALOG -> CatalogTab(
                    vm = vm,
                    dict = dict,
                    estimates = estimates,
                    showCovariance = showCovariance,
                    showAdvanced = showAdvanced,
                    initialCategoryId = initialCategoryId,
                    prompt = draft.prompt,
                    promptNorms = promptNorms,
                    onInspect = { inspectedTag = it },
                )
                WorkbenchTab.DEPTH -> DepthTab(
                    vm = vm,
                    dict = dict,
                    prompt = draft.prompt,
                )
                WorkbenchTab.KAGAMI -> KagamiTab(
                    vm = vm,
                    dict = dict,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }

    inspectedTag?.let { tag ->
        val detailEst = remember(tag.tag, draft.prompt, covReady) { vm.estimateDetail(tag.tag) }
        val inPrompt = WorkbenchDictionary.hasTag(draft.prompt, tag)
        TagDetailDialog(
            vm = vm,
            tag = tag,
            estimate = detailEst,
            inPrompt = inPrompt,
            onToggle = { includeDeps ->
                vm.toggleWorkbenchTag(tag, includeDependencies = includeDeps)
                inspectedTag = null
            },
            onDismiss = { inspectedTag = null },
        )
    }
}

@Composable
private fun ActivePromptStrip(
    prompt: String,
    dict: WorkbenchDictionary?,
    onRemove: (String) -> Unit,
    onInspect: (String) -> Unit,
) {
    val tokens = remember(prompt) { WorkbenchDictionary.splitPromptTokens(prompt) }
    val colors = MaterialTheme.colorScheme
    if (tokens.isEmpty()) {
        Text(
            "프롬프트가 비어 있습니다. 아래 카드를 누르면 공분산 추천과 예상 Depth가 즉시 갱신됩니다.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        return
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("선택 ${tokens.size}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
        for (token in tokens) {
            val entry = dict?.find(token)
            val label = entry?.korLabel?.takeIf(String::isNotBlank) ?: token
            Row(
                Modifier
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.primaryContainer)
                    .border(1.dp, colors.primary.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                    .clickable { if (entry != null) onInspect(token) else onRemove(token) }
                    .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onPrimaryContainer, maxLines = 1)
                Text(
                    "×",
                    Modifier.clickable { onRemove(token) }.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun DepthTab(
    vm: MainViewModel,
    dict: WorkbenchDictionary?,
    prompt: String,
) {
    val matcher by vm.poseMatcher.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val poses = matcher?.poses.orEmpty()
    val grouped = remember(poses) { poses.groupBy { it.label.ifBlank { it.group } } }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("depthTabList"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            PoseDepthPreviewCard(vm = vm, prompt = prompt, compact = false)
        }
        item {
            Text("자세 빠른 선택 (${poses.size}종)", style = MaterialTheme.typography.titleMedium)
            Text("원하는 자세를 누르면 프롬프트에 해당 자세 태그를 넣고 예상 Depth를 즉시 미리 봅니다.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        for ((groupLabel, entries) in grouped) {
            item(key = "poseGroup:$groupLabel") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(colors.surfaceContainer)
                        .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(groupLabel, style = MaterialTheme.typography.titleMedium)
                    val selectedNorms = remember(prompt) { WorkbenchDictionary.parseNormalizedTags(prompt).toSet() }
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (entry in entries) {
                            val active = entry.tags.all { WorkbenchDictionary.canonicalNorm(it) in selectedNorms }
                            val display = entry.tags.joinToString(" + ") { t -> dict?.find(t)?.korLabel?.takeIf(String::isNotBlank) ?: t }
                            Box(
                                Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .background(if (active) colors.primaryContainer else colors.surfaceContainerLowest)
                                    .border(1.dp, if (active) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                                    .clickable {
                                        var next = prompt
                                        for (t in entry.tags) {
                                            val meta = dict?.find(t)
                                            if (meta != null && !WorkbenchDictionary.hasTag(next, meta)) {
                                                next = WorkbenchDictionary.toggleTagInPrompt(next, meta)
                                            } else if (meta == null && WorkbenchDictionary.canonicalNorm(t) !in WorkbenchDictionary.parseNormalizedTags(next)) {
                                                next = WorkbenchDictionary.toggleRawTagInPrompt(next, t)
                                            }
                                        }
                                        vm.setPrompt(next)
                                    }
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    display,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) colors.primary else colors.onSurface,
                                    fontWeight = if (active) FontWeight.Bold else null,
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
private fun CovarianceRecommendTab(
    vm: MainViewModel,
    dict: WorkbenchDictionary?,
    covReady: Boolean,
    showCovariance: Boolean,
    initialCategoryId: String?,
    prompt: String,
    promptNorms: Set<String>,
    onInspect: (WorkbenchTag) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (!showCovariance) {
        Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("추천 점수 표시가 꺼져 있습니다.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("설정에서 추천 점수 표시를 켜면 Workbench 기준 점수로 후보 카드를 정렬합니다.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            TextAction("설정 열기", onOpenSettings)
        }
        return
    }
    if (dict == null || !covReady) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }

    var selectedCategory by rememberSaveable(initialCategoryId) { mutableStateOf(initialCategoryId) }
    val showAdvanced by vm.showAdvancedTags.collectAsStateWithLifecycle()

    // Workbench와 동일한 단일 점수 기준(combinedLift, ×배율)으로 정렬
    val recommendations = remember(prompt, selectedCategory, showAdvanced, covReady) {
        vm.recommendList(categoryId = selectedCategory, sortBy = RecommendationSort.LIFT, includeInUse = false, limit = 60)
    }
    val rows = remember(recommendations) { recommendations.chunked(2) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("covarianceList"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            CategoryFilterRow(dict.groups, selectedCategory) { selectedCategory = it }
            Spacer(Modifier.height(8.dp))
            // Workbench 추천 범례 (고명암비 팔레트)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("● 강력 추천 (×10+)", style = MaterialTheme.typography.bodySmall, color = workbenchStrongColor(), fontWeight = FontWeight.SemiBold)
                Text("● 추천 (×1.5+)", style = MaterialTheme.typography.bodySmall, color = workbenchRecommendedColor(), fontWeight = FontWeight.SemiBold)
                Text("● 보통", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text("● 비추천 (×0.75↓)", style = MaterialTheme.typography.bodySmall, color = workbenchDiscouragedColor())
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Workbench 추천 점수 기준 (${if (promptNorms.isEmpty()) "기본 1girl" else "${promptNorms.size}개 태그"} 조합)",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        if (rows.isEmpty()) {
            item {
                Text("이 조건에서 추천할 후보 카드가 없습니다.", Modifier.padding(vertical = 24.dp), color = colors.onSurfaceVariant)
            }
        } else {
            items(rows, key = { pair -> pair.joinToString("|") { it.tag } }) { pair ->
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    for (est in pair) {
                        val meta = dict.find(est.tag)
                        VisualTagCard(
                            vm = vm,
                            tag = est.tag,
                            meta = meta,
                            estimate = est,
                            active = WorkbenchDictionary.canonicalNorm(est.tag) in promptNorms,
                            onToggle = {
                                if (meta != null) vm.toggleWorkbenchTag(meta) else vm.toggleRawPromptTag(est.tag)
                            },
                            onInspect = { meta?.let(onInspect) },
                            modifier = Modifier.weight(1f).testTag("rec:${est.tag}"),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

/** Workbench 스타일 시각 태그 카드 (WebP 일러스트 + 한글/영문 제목 + 설명 + 공분산/리프트 배지). */
@Composable
private fun VisualTagCard(
    vm: MainViewModel,
    tag: String,
    meta: WorkbenchTag?,
    estimate: CandidateEstimate?,
    active: Boolean,
    onToggle: () -> Unit,
    onInspect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val cardImage by rememberTagCardImage(vm, tag)
    val catColor = remember(meta?.groupAccentRgb) { parseCategoryColor(meta?.groupAccentRgb, colors.primary) }
    val scoreColor = workbenchScoreColor(estimate, colors.onSurfaceVariant)
    val activeColor = workbenchRecommendedColor()
    val borderColor = when {
        active -> activeColor
        meta != null -> catColor.copy(alpha = 0.55f)
        else -> colors.outlineVariant
    }

    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(if (active) activeColor.copy(alpha = 0.16f) else catColor.copy(alpha = 0.08f))
            .border(if (active) 2.dp else 1.dp, borderColor, MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.15f)
                .background(colors.surfaceContainerLowest),
            contentAlignment = Alignment.Center,
        ) {
            if (cardImage != null) {
                Image(cardImage!!, meta?.displayLabel ?: tag, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    meta?.displayLabel ?: tag,
                    Modifier.padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (estimate != null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(colors.surface.copy(alpha = 0.88f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        formatLift(estimate.combinedLift),
                        style = MaterialTheme.typography.bodySmall,
                        color = scoreColor,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (active) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(colors.primary)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("선택됨", style = MaterialTheme.typography.bodySmall, color = colors.onPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(
                    meta?.displayLabel ?: tag,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta != null) {
                    Text(
                        "설명",
                        Modifier.clickable(onClick = onInspect).padding(start = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(tag, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!meta?.desc.isNullOrBlank()) {
                Text(meta.desc, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (estimate != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    if (meta != null) {
                        Text(
                            meta.groupTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = catColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Text(
                        "${workbenchStateLabel(estimate)} ${formatLift(estimate.combinedLift)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = scoreColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogTab(
    vm: MainViewModel,
    dict: WorkbenchDictionary?,
    estimates: Map<String, CandidateEstimate>,
    showCovariance: Boolean,
    showAdvanced: Boolean,
    initialCategoryId: String?,
    prompt: String,
    promptNorms: Set<String>,
    onInspect: (WorkbenchTag) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    if (dict == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedGroupId by rememberSaveable(initialCategoryId) {
        mutableStateOf(initialCategoryId ?: dict.groups.firstOrNull()?.id.orEmpty())
    }
    val selectedGroup = dict.group(selectedGroupId) ?: dict.groups.firstOrNull()

    val girlCount = remember(prompt) { WorkbenchDictionary.currentPersonCount(prompt, isGirl = true) }
    val boyCount = remember(prompt) { WorkbenchDictionary.currentPersonCount(prompt, isGirl = false) }
    val searchResults = remember(query, showAdvanced, dict) {
        if (query.isBlank()) emptyList() else dict.search(query, includeAdvanced = showAdvanced, limit = 60)
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("catalogList"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().testTag("catalogSearch"),
                placeholder = { Text("태그, 한글 제목, 동의어, 설명 검색") },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                colors = fieldColors(),
            )
            Spacer(Modifier.height(10.dp))
            PersonCountCard(
                girlCount = girlCount,
                boyCount = boyCount,
                onGirls = { vm.setPersonCount(isGirl = true, count = it) },
                onBoys = { vm.setPersonCount(isGirl = false, count = it) },
            )
        }

        if (query.isNotBlank()) {
            item { Text("검색 결과 ${searchResults.size}개", style = MaterialTheme.typography.titleMedium) }
            if (searchResults.isEmpty()) {
                item { Text("일치하는 도감 카드가 없습니다.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            } else {
                val pairs = searchResults.chunked(2)
                items(pairs, key = { p -> "srch:" + p.joinToString("|") { it.id } }) { pair ->
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        for (tag in pair) {
                            VisualTagCard(
                                vm = vm,
                                tag = tag.tag,
                                meta = tag,
                                estimate = if (showCovariance) estimates[WorkbenchDictionary.canonicalNorm(tag.tag)] else null,
                                active = WorkbenchDictionary.hasTag(prompt, tag),
                                onToggle = { vm.toggleWorkbenchTag(tag) },
                                onInspect = { onInspect(tag) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            item {
                CategoryFilterRow(dict.groups, selectedGroup?.id, allowAll = false) {
                    if (it != null) selectedGroupId = it
                }
            }
            if (selectedGroup != null) {
                for (sub in selectedGroup.subgroups) {
                    val visibleTags = sub.tags.filter { showAdvanced || !it.advanced }
                    if (visibleTags.isEmpty()) continue
                    item(key = "hdr:${selectedGroup.id}:${sub.key}") {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(sub.name, style = MaterialTheme.typography.titleMedium)
                            Text("${visibleTags.size}장", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    val pairs = visibleTags.chunked(2)
                    items(pairs, key = { p -> "${selectedGroup.id}:${sub.key}:" + p.joinToString("|") { it.id } }) { pair ->
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                            for (tag in pair) {
                                val active = WorkbenchDictionary.hasTag(prompt, tag) || WorkbenchDictionary.canonicalNorm(tag.tag) in promptNorms
                                VisualTagCard(
                                    vm = vm,
                                    tag = tag.tag,
                                    meta = tag,
                                    estimate = if (showCovariance) estimates[WorkbenchDictionary.canonicalNorm(tag.tag)] else null,
                                    active = active,
                                    onToggle = { vm.toggleWorkbenchTag(tag) },
                                    onInspect = { onInspect(tag) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
private fun PersonCountCard(
    girlCount: Int,
    boyCount: Int,
    onGirls: (Int) -> Unit,
    onBoys: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("인원 수 빠른 설정", style = MaterialTheme.typography.titleMedium)
        PersonCountRow("여성", girlCount, onGirls)
        PersonCountRow("남성", boyCount, onBoys)
    }
}

@Composable
private fun PersonCountRow(label: String, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text(label, Modifier.width(36.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        for (n in 0..5) {
            val on = n == selected
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 34.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(if (on) colors.primaryContainer else Color.Transparent)
                    .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.extraSmall)
                    .clickable { onSelect(n) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (n == 0) "없음" else "${n}명",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (on) colors.primary else colors.onSurface,
                    fontWeight = if (on) FontWeight.Bold else null,
                )
            }
        }
    }
}

@Composable
private fun CategoryFilterRow(
    groups: List<WorkbenchGroup>,
    selectedId: String?,
    allowAll: Boolean = true,
    onSelect: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (allowAll) {
            val allOn = selectedId == null
            Box(
                Modifier
                    .clip(MaterialTheme.shapes.small)
                    .background(if (allOn) colors.primaryContainer else colors.surfaceContainer)
                    .border(1.dp, if (allOn) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                    .clickable { onSelect(null) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text("전체", style = MaterialTheme.typography.bodySmall, color = if (allOn) colors.primary else colors.onSurface, fontWeight = if (allOn) FontWeight.Bold else null)
            }
        }
        for (g in groups) {
            val on = selectedId == g.id
            val dotColor = parseAccentColor(g.accentRgb, colors.primary)
            Row(
                Modifier
                    .clip(MaterialTheme.shapes.small)
                    .background(if (on) colors.primaryContainer else colors.surfaceContainer)
                    .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                    .clickable { onSelect(g.id) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(8.dp).background(dotColor, CircleShape))
                Text(g.title, style = MaterialTheme.typography.bodySmall, color = if (on) colors.primary else colors.onSurface, fontWeight = if (on) FontWeight.Bold else null)
            }
        }
    }
}

@Composable
private fun TagDetailDialog(
    vm: MainViewModel,
    tag: WorkbenchTag,
    estimate: CandidateEstimate?,
    inPrompt: Boolean,
    onToggle: (includeDependencies: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val cardImage by rememberTagCardImage(vm, tag.tag)
    var includeDeps by remember(tag.id) { mutableStateOf(tag.dependencies.isNotEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(tag.displayLabel, style = MaterialTheme.typography.titleLarge)
                Text("${tag.tag} · ${tag.groupTitle} › ${tag.subgroupName}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cardImage?.let { bmp ->
                    Image(
                        bmp,
                        tag.displayLabel,
                        Modifier.fillMaxWidth().heightIn(max = 200.dp).clip(MaterialTheme.shapes.small),
                        contentScale = ContentScale.Fit,
                    )
                }
                if (tag.advanced) {
                    Text(
                        "고급 태그" + (tag.advancedNote?.let { " ($it)" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.tertiary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (tag.desc.isNotBlank()) {
                    Text(tag.desc, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                if (tag.detail.isNotBlank()) {
                    Text(styledDescription(tag.detail, colors.primary), style = MaterialTheme.typography.bodySmall)
                }
                if (tag.dependencies.isNotEmpty()) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Text("의존 태그: ${tag.dependencies.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (!inPrompt) {
                        Row(
                            Modifier.fillMaxWidth().clickable { includeDeps = !includeDeps },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(includeDeps, { includeDeps = it })
                            Text("추가할 때 의존 태그도 함께 넣기", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (estimate != null) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Text("공분산 · 추천 통계", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "배율 ${formatLift(estimate.combinedLift)} · 평균 공분산 ${formatSigned(estimate.averageCovariance, 5)} · φ ${formatSigned(estimate.averagePhi, 3)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "베이스라인 ${(estimate.baseline * 100).let { "%.2f".format(Locale.ROOT, it) }}% · 조건부 평균 ${(estimate.averageConditional * 100).let { "%.2f".format(Locale.ROOT, it) }}% · 보정 예상 ${(estimate.predictedProbability * 100).let { "%.2f".format(Locale.ROOT, it) }}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (estimate.breakdown.isNotEmpty()) {
                        Text("시드별 공분산 기여 (상위 ${minOf(5, estimate.breakdown.size)}개)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        for (pair in estimate.breakdown.take(5)) {
                            Text(
                                "• ${pair.seedTag}: Cov ${formatSigned(pair.covariance, 4)}, φ ${formatSigned(pair.phi, 2)}, ${formatLift(pair.lift)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onToggle(includeDeps && !inPrompt) }) {
                Text(if (inPrompt) "프롬프트에서 빼기" else "프롬프트에 넣기")
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("닫기") } },
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun KagamiTab(
    vm: MainViewModel,
    dict: WorkbenchDictionary?,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val installed by vm.kagamiInstalled.collectAsStateWithLifecycle()
    val analysis by vm.kagamiAnalysis.collectAsStateWithLifecycle()
    val threshold by vm.kagamiThreshold.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) vm.analyzeImageWithKagami(uri)
    }

    if (!installed) {
        Column(
            Modifier.fillMaxSize().padding(24.dp).testTag("kagamiNotInstalled"),
            Arrangement.Center,
            Alignment.CenterHorizontally,
        ) {
            Text("Kagami-24k 모델이 아직 설치되지 않았습니다", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                "선택 항목인 Kagami-24k(약 ${fileSize(vm.kagamiTotalBytes)})는 설정에서 내려받거나 폴더에서 넣을 수 있습니다.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("설정에서 Kagami-24k 설치하기", onOpenSettings)
        }
        return
    }

    val ready = analysis as? KagamiAnalysisState.Ready
    val grouped = remember(ready, threshold) {
        if (ready == null) emptyList() else KagamiTagger.groupByBucket(ready.tags, threshold)
    }
    var excludedBuckets by remember(ready?.imageUri) { mutableStateOf(setOf<String>()) }
    var deselectedTags by remember(ready?.imageUri) { mutableStateOf(setOf<String>()) }

    val selectedTags = remember(grouped, excludedBuckets, deselectedTags) {
        grouped.filterNot { it.id in excludedBuckets }
            .flatMap { it.tags }
            .filterNot { it.tag in deselectedTags }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 16.dp).testTag("kagamiTab"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        Modifier.weight(1f),
                        shape = MaterialTheme.shapes.small,
                        border = buttonBorder(),
                    ) { Text("그림 골라 분석") }
                    if (draft.references.isNotEmpty()) {
                        OutlinedButton(
                            { vm.analyzeImageWithKagami(draft.references.first().image) },
                            Modifier.weight(1f),
                            shape = MaterialTheme.shapes.small,
                            border = buttonBorder(),
                        ) { Text("참조 그림 1 분석") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("감지 임계값 (Threshold)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text("%.2f".format(Locale.ROOT, threshold), style = MaterialTheme.typography.bodySmall, color = colors.primary)
                }
                val sliderState = remember(threshold) { SliderState(threshold, trackRange = KagamiTagger.MIN_THRESHOLD..0.95f) }
                Slider(
                    state = sliderState,
                    onValueChange = {
                        val v = (it * 100).roundToInt() / 100f
                        sliderState.value = v
                        vm.setKagamiThreshold(v)
                    },
                )
            }

            when (val st = analysis) {
                KagamiAnalysisState.Idle -> item {
                    Text(
                        "그림을 고르면 기기 안에서 Kagami-24k로 태그를 추출하고 Workbench 카테고리별로 정리합니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                is KagamiAnalysisState.Running -> item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), Arrangement.Center, Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Kagami-24k로 이미지 태그 분석 중...")
                    }
                }
                is KagamiAnalysisState.Failed -> item {
                    Text(st.message, color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
                is KagamiAnalysisState.Ready -> {
                    item {
                        Text(
                            "분석 완료 (${seconds(st.elapsedMs)}) · 표시 ${grouped.sumOf { it.tags.size }}개 / 선택 ${selectedTags.size}개",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    items(grouped, key = { it.id }) { bucket ->
                        val bucketOn = bucket.id !in excludedBuckets
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(colors.surfaceContainer)
                                .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    excludedBuckets = if (bucketOn) excludedBuckets + bucket.id else excludedBuckets - bucket.id
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(bucketOn, { checked ->
                                    excludedBuckets = if (checked) excludedBuckets - bucket.id else excludedBuckets + bucket.id
                                })
                                Text("${bucket.label} (${bucket.tags.size})", style = MaterialTheme.typography.titleMedium)
                            }
                            if (bucketOn) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (t in bucket.tags) {
                                        val on = t.tag !in deselectedTags
                                        Row(
                                            Modifier
                                                .clip(MaterialTheme.shapes.small)
                                                .background(if (on) colors.primaryContainer else colors.surfaceContainerLowest)
                                                .border(1.dp, if (on) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small)
                                                .clickable {
                                                    deselectedTags = if (on) deselectedTags + t.tag else deselectedTags - t.tag
                                                }
                                                .padding(horizontal = 8.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                t.korLabel.ifBlank { t.tag },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                            )
                                            Text("${(t.score * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }

        if (ready != null && selectedTags.isNotEmpty()) {
            Surface(color = colors.surfaceContainer) {
                Column {
                    HorizontalDivider(color = colors.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            { vm.applyKagamiTags(selectedTags, KagamiApplyMode.ADD_DICTIONARY_ONLY) },
                            Modifier.weight(1f),
                            shape = MaterialTheme.shapes.small,
                            border = buttonBorder(),
                        ) { Text("사전 태그 추가", maxLines = 1) }
                        OutlinedButton(
                            { vm.applyKagamiTags(selectedTags, KagamiApplyMode.REPLACE_ALL) },
                            Modifier.weight(1f),
                            shape = MaterialTheme.shapes.small,
                            border = buttonBorder(),
                        ) { Text("교체", maxLines = 1) }
                        PrimaryButton(
                            "추가 (${selectedTags.size})",
                            { vm.applyKagamiTags(selectedTags, KagamiApplyMode.ADD_ALL) },
                            Modifier.weight(1.2f),
                        )
                    }
                }
            }
        }
    }
}

private fun styledDescription(text: String, refColor: Color) = buildAnnotatedString {
    val boldRegex = Regex("""\*\*([^*]+)\*\*""")
    var cursor = 0
    for (m in boldRegex.findAll(text)) {
        append(text.substring(cursor, m.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = refColor)) { append(m.groupValues[1]) }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

private fun parseAccentColor(rgb: String, fallback: Color): Color {
    val parts = rgb.split(',').mapNotNull { it.trim().toIntOrNull()?.coerceIn(0, 255) }
    return if (parts.size == 3) Color(parts[0], parts[1], parts[2]) else fallback
}

fun formatLift(lift: Double): String = when {
    lift >= 100.0 -> "×%.0f".format(Locale.ROOT, lift)
    lift >= 10.0 -> "×%.1f".format(Locale.ROOT, lift)
    else -> "×%.2f".format(Locale.ROOT, lift)
}

fun formatSigned(value: Double, decimals: Int): String =
    "%+.${decimals}f".format(Locale.ROOT, value)
