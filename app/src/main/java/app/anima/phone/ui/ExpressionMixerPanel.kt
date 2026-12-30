package app.anima.phone.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.anima.phone.data.ExprLayerSpec
import app.anima.phone.data.ExpressionEngine
import app.anima.phone.data.ExpressionPair
import app.anima.phone.data.WorkbenchDictionary
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 제로 플리커 다중 레이어 치비 표정 미리보기 캔버스.
 * WebP 레이어(base -> shade -> blush -> mouth -> brow -> detail -> sweat -> breath -> puff -> motion)를
 * 정확한 알파값으로 합성하고, 코믹 기호(♥, 💢, …, Zzz, ?, !)를 벡터로 겹쳐 그린다.
 */
@Composable
fun ExpressionFacePreview(
    layers: List<ExprLayerSpec>,
    symbols: Set<String>,
    loadBitmap: suspend (String, Int) -> Bitmap?,
    modifier: Modifier = Modifier,
    maxSide: Int = 512,
) {
    var resolved by remember { mutableStateOf<List<Pair<ImageBitmap, Float>>>(emptyList()) }
    LaunchedEffect(layers, maxSide) {
        if (layers.isEmpty()) {
            resolved = emptyList()
            return@LaunchedEffect
        }
        val next = ArrayList<Pair<ImageBitmap, Float>>(layers.size)
        for (layer in layers) {
            val bmp = loadBitmap(layer.pakKey, maxSide)
            if (bmp != null) next.add(bmp.asImageBitmap() to layer.alpha)
        }
        if (next.isNotEmpty()) resolved = next
    }

    Box(
        modifier = modifier.background(Color(0xFFF6F4F8)),
        contentAlignment = Alignment.Center,
    ) {
        for ((img, alpha) in resolved) {
            Image(
                bitmap = img,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().alpha(alpha),
                contentScale = ContentScale.Crop,
            )
        }
        if (symbols.isNotEmpty()) {
            ComicSymbolOverlay(symbols = symbols, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun ComicSymbolOverlay(symbols: Set<String>, modifier: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val sx = size.width / 200f
            val sy = size.height / 200f
            if ("spoken heart" in symbols) {
                val p = Path().apply {
                    moveTo(172f * sx, 34f * sy)
                    cubicTo(166f * sx, 26f * sy, 157f * sx, 31f * sy, 161f * sx, 40f * sy)
                    lineTo(172f * sx, 50f * sy)
                    lineTo(183f * sx, 40f * sy)
                    cubicTo(187f * sx, 31f * sy, 178f * sx, 26f * sy, 172f * sx, 34f * sy)
                    close()
                }
                drawPath(p, color = Color(0xFFFF5D9E))
            }
            if ("spoken anger vein" in symbols) {
                val stroke = Stroke(width = 2.6f * sx, cap = StrokeCap.Round)
                val c = Color(0xFFFF4F5A)
                drawPath(Path().apply { moveTo(158f * sx, 34f * sy); quadraticTo(163f * sx, 40f * sy, 157f * sx, 45f * sy) }, c, style = stroke)
                drawPath(Path().apply { moveTo(171f * sx, 34f * sy); quadraticTo(166f * sx, 40f * sy, 172f * sx, 45f * sy) }, c, style = stroke)
                drawPath(Path().apply { moveTo(157f * sx, 32f * sy); quadraticTo(164f * sx, 37f * sy, 171f * sx, 32f * sy) }, c, style = stroke)
                drawPath(Path().apply { moveTo(157f * sx, 47f * sy); quadraticTo(164f * sx, 42f * sy, 171f * sx, 47f * sy) }, c, style = stroke)
            }
            if ("spoken ellipsis" in symbols) {
                val c = Color(0xFF456585)
                drawCircle(c, radius = 3.2f * sx, center = Offset(156f * sx, 36f * sy))
                drawCircle(c, radius = 3.2f * sx, center = Offset(166f * sx, 36f * sy))
                drawCircle(c, radius = 3.2f * sx, center = Offset(176f * sx, 36f * sy))
            }
        }
        val textBadge = when {
            "zzz" in symbols -> "Zzz" to Color(0xFF4F8CC4)
            "question mark" in symbols -> "?" to Color(0xFFE69A28)
            "exclamation mark" in symbols -> "!" to Color(0xFFE84A4A)
            else -> null
        }
        if (textBadge != null) {
            Text(
                text = textBadge.first,
                color = textBadge.second,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 12.dp),
            )
        }
    }
}

/**
 * 좌측 태그 서랍(`LeftTagDrawer`)의 `표정` 탭 전체 패널.
 * - 상단 자동 표정 토글 + 초기화
 * - Top-5 추천 분위기 퀵 스위처 + 9개 카테고리 분위기 드롭다운
 * - 실시간 다중 레이어 치비 표정 미리보기 + 캡션
 * - 눈/입 인라인 스테퍼 + 4단 효과 슬라이더(홍조·눈물·땀·떨림) + 접이식 추가 효과(눈효과·보조·기호)
 * - 추천 표정 12종 비주얼 카드 그리드
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpressionMixerPanel(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val engine by vm.expressionEngine.collectAsStateWithLifecycle()
    val manifest by vm.exprManifest.collectAsStateWithLifecycle()
    val snapshot by vm.expressionSnapshot.collectAsStateWithLifecycle()
    val autoEnabled by vm.autoExpressionEnabled.collectAsStateWithLifecycle()
    val mixerState by vm.expressionMixerState.collectAsStateWithLifecycle()
    val translateTags by vm.translateTags.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        vm.ensureWorkbenchLoaded()
        vm.recomputeExpression()
    }

    val eng = engine
    val snap = snapshot
    if (eng == null || snap == null) {
        Box(modifier.fillMaxSize().testTag("expressionMixerLoading"), Alignment.Center) {
            Text("표정 엔진을 불러오는 중입니다...", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        return
    }

    val selectedNorms = remember(draft.prompt) { WorkbenchDictionary.parseNormalizedTags(draft.prompt).toSet() }
    val activeEffects = remember(snap, selectedNorms, eng) {
        if (autoEnabled) {
            snap.mergedEffects
        } else {
            selectedNorms.filterTo(LinkedHashSet()) { it in eng.allEffectTags }
        }
    }
    val heroComp = remember(manifest, snap.effMood, snap.finalEye, snap.finalMouth, snap.finalBrow, activeEffects) {
        manifest?.resolveLayers(snap.effMood, snap.finalEye, snap.finalMouth, snap.finalBrow, activeEffects)
    }

    var moodMenuOpen by remember { mutableStateOf(false) }
    var extraExpanded by remember { mutableStateOf(false) }
    val eyesClosed = snap.finalEye != null && snap.finalEye in ExpressionEngine.CLOSED_EYE_TAGS
    val autoAccent = Color(0xFF9333EA)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("expressionMixerPanel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 1. 상단 바: 자동 표정 토글 + 초기화 버튼
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (autoEnabled) autoAccent.copy(alpha = 0.12f) else colors.surfaceContainerLow)
                .border(1.dp, if (autoEnabled) autoAccent.copy(alpha = 0.5f) else colors.outlineVariant, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (autoEnabled) "⚡ 자동 표정 켜짐" else "자동 표정",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = if (autoEnabled) autoAccent else colors.onSurface,
                )
                Text(
                    if (autoEnabled) {
                        if (snap.autoTags.isNotEmpty()) "생성 시 +${snap.autoTags.size}개 자동 보완" else "장면 태그에 맞춰 자동 보완"
                    } else {
                        "ON 시 장면 Lift로 부족한 표정 자동 추가"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(7.dp))
                        .clickable { vm.clearExpressionMixer() }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                        .testTag("exprClearBtn"),
                ) {
                    Text("↺ 초기화", style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = colors.onSurfaceVariant)
                }
                Switch(
                    checked = autoEnabled,
                    onCheckedChange = vm::setAutoExpressionEnabled,
                    modifier = Modifier.testTag("exprAutoToggle"),
                )
            }
        }

        // 2. Top-5 추천 분위기 퀵 스위처
        if (snap.top5Moods.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("exprTop5Row"),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (item in snap.top5Moods) {
                    val active = item.active
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) colors.primaryContainer else colors.surfaceContainerLow)
                            .border(1.dp, if (active) colors.primary else colors.outlineVariant, RoundedCornerShape(8.dp))
                            .clickable { vm.pickTopExpressionMood(item.tag) }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("exprTopMood:${item.tag}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${item.rank}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                            color = if (active) colors.primary else colors.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            item.label,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = if (active) colors.primary else colors.onSurface,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        Text(
                            "×${String.format(Locale.US, "%.1f", item.lift)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                            color = if (active) colors.primary else colors.tertiary,
                        )
                    }
                }
            }
        }

        // 3. 분위기 선택 드롭다운 (9개 카테고리)
        Box(Modifier.fillMaxWidth()) {
            val moodMeta = snap.effMood?.let { eng.moodFamilyByTag[it]?.first }
            val moodText = when {
                snap.effMood != null -> {
                    val kor = eng.korOf(snap.effMood)
                    if (snap.isLiftAuto) "⚡ 자동: $kor (${snap.effMood})"
                    else "${moodMeta?.label?.let { "$it · " } ?: ""}$kor (${snap.effMood})"
                }
                else -> "⚡ 분위기 자동 추정 (태그 추가 시 지정)"
            }
            val liftRec = snap.effMood?.let { snap.est.byTag[it] }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (snap.isLiftAuto) autoAccent.copy(alpha = 0.08f) else colors.surfaceContainerLow)
                    .border(
                        1.dp,
                        when {
                            snap.isLiftAuto -> autoAccent.copy(alpha = 0.55f)
                            snap.userMood != null -> colors.primary
                            else -> colors.outlineVariant
                        },
                        RoundedCornerShape(9.dp),
                    )
                    .clickable { moodMenuOpen = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("exprMoodTrigger"),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text(
                    moodText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (snap.isLiftAuto) autoAccent else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (snap.isLiftAuto && liftRec != null) {
                        Text(
                            "×${String.format(Locale.US, "%.1f", liftRec.lift)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                            color = autoAccent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text("▾", color = colors.onSurfaceVariant)
                }
            }
            DropdownMenu(
                expanded = moodMenuOpen,
                onDismissRequest = { moodMenuOpen = false },
                modifier = Modifier.fillMaxWidth(0.75f),
            ) {
                DropdownMenuItem(
                    text = { Text("⚡ 분위기 자동 추정 / 해제", fontWeight = FontWeight.SemiBold) },
                    onClick = {
                        moodMenuOpen = false
                        vm.setExpressionMoodTag(null)
                    },
                )
                val famById = eng.moodFamilies.associateBy { it.id }
                for (cat in ExpressionEngine.MOOD_CATEGORIES) {
                    val fam = famById[cat.id] ?: continue
                    if (fam.tiers.isEmpty()) continue
                    HorizontalDivider()
                    Text(
                        cat.title,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                        color = colors.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    for (tier in fam.tiers) {
                        val nt = ExpressionEngine.norm(tier.tag)
                        val rec = snap.est.byTag[nt]
                        val selected = nt == snap.effMood
                        DropdownMenuItem(
                            text = {
                                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                    Text(
                                        "${eng.korOf(nt)} ($nt)",
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) colors.primary else colors.onSurface,
                                    )
                                    if (rec != null) {
                                        Text(
                                            "×${String.format(Locale.US, "%.1f", rec.lift)}",
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                            color = colors.tertiary,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                moodMenuOpen = false
                                vm.setExpressionMoodTag(nt)
                            },
                        )
                    }
                }
            }
        }

        // 4. Hero 표정 미리보기 + 눈/입 스테퍼 나란히 배치
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // 좌측: 치비 표정 프리뷰 캔버스
            Column(
                Modifier.width(124.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier
                        .size(124.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(
                            1.5.dp,
                            if (autoEnabled && snap.autoTags.isNotEmpty()) autoAccent.copy(alpha = 0.65f) else colors.outlineVariant,
                            RoundedCornerShape(12.dp),
                        )
                        .testTag("exprHeroPreview"),
                ) {
                    if (heroComp != null) {
                        ExpressionFacePreview(
                            layers = heroComp.layers,
                            symbols = heroComp.symbols,
                            loadBitmap = { k, s -> vm.loadExprLayerBitmap(k, s) },
                            modifier = Modifier.fillMaxSize(),
                            maxSide = 384,
                        )
                    }
                }
                val caption = buildList {
                    snap.effMood?.let { m ->
                        val prefix = if (snap.isLiftAuto) "⚡ " else ""
                        add("$prefix${eng.korOf(m)}")
                    }
                    when {
                        mixerState.eyeOverride == ExpressionEngine.NORMAL_NONE -> add("일반 눈")
                        snap.finalEye != null && (snap.userEye != null || autoEnabled) ->
                            add(if (translateTags) eng.korOf(snap.finalEye) else snap.finalEye)
                    }
                    when {
                        mixerState.mouthOverride == ExpressionEngine.NORMAL_NONE -> add("일반 입")
                        snap.finalMouth != null && (snap.userMouth != null || autoEnabled) ->
                            add(if (translateTags) eng.korOf(snap.finalMouth) else snap.finalMouth)
                    }
                }.joinToString(" · ").ifEmpty { "분위기나 추천 표정을 고르세요" }
                Text(
                    caption,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("exprHeroCaption"),
                )
            }

            // 우측: 눈/입 인라인 스테퍼 + 4단 효과 슬라이더
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val isAutoEye = snap.userEye == null && snap.autoEyeOut != null
                val eyeTagShown = snap.userEye ?: snap.autoEyeOut
                val eyeLabel = when {
                    eyeTagShown != null -> (if (isAutoEye) "⚡ " else "") + (if (translateTags) eng.korOf(eyeTagShown) else eyeTagShown)
                    else -> "일반"
                }
                PartStepperRow(
                    title = "눈",
                    value = eyeLabel,
                    isAuto = isAutoEye,
                    isUser = snap.userEye != null,
                    autoAccent = autoAccent,
                    onPrev = { vm.stepExpressionEye(-1) },
                    onNext = { vm.stepExpressionEye(1) },
                    onReset = { vm.selectExpressionEye(ExpressionEngine.NORMAL_NONE) },
                    tagPrefix = "exprEye",
                )

                val isAutoMouth = snap.userMouth == null && !snap.mouthOccluded && snap.autoMouthOut != null
                val mouthTagShown = snap.userMouth ?: snap.autoMouthOut
                val mouthLabel = when {
                    mouthTagShown != null -> (if (isAutoMouth) "⚡ " else "") + (if (translateTags) eng.korOf(mouthTagShown) else mouthTagShown)
                    snap.mouthOccluded -> "생략(가림)"
                    else -> "일반"
                }
                PartStepperRow(
                    title = "입",
                    value = mouthLabel,
                    isAuto = isAutoMouth,
                    isUser = snap.userMouth != null,
                    autoAccent = autoAccent,
                    onPrev = { vm.stepExpressionMouth(-1) },
                    onNext = { vm.stepExpressionMouth(1) },
                    onReset = { vm.selectExpressionMouth(ExpressionEngine.NORMAL_NONE) },
                    tagPrefix = "exprMouth",
                )

                // 4단 효과 슬라이더 (홍조, 눈물, 땀, 떨림)
                for (spec in ExpressionEngine.FX_SLIDERS) {
                    var curIdx = 0
                    var matchedTag: String? = null
                    for (i in 1 until spec.options.size) {
                        val optTag = spec.options[i].tag
                        if (optTag != null && optTag in activeEffects) {
                            curIdx = i
                            matchedTag = optTag
                            break
                        }
                    }
                    val isAutoFx = curIdx > 0 && matchedTag != null && matchedTag in snap.predictedAutoTags && matchedTag !in selectedNorms
                    val isUserFx = curIdx > 0 && !isAutoFx
                    Row(
                        Modifier.fillMaxWidth().height(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            spec.label,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.width(26.dp),
                        )
                        Slider(
                            value = curIdx.toFloat(),
                            onValueChange = { v ->
                                val nextIdx = v.roundToInt().coerceIn(0, spec.options.lastIndex)
                                if (nextIdx != curIdx) vm.setExpressionEffectGroup(spec.key, spec.options[nextIdx].tag)
                            },
                            valueRange = 0f..(spec.options.lastIndex).toFloat(),
                            steps = (spec.options.size - 2).coerceAtLeast(0),
                            colors = SliderDefaults.colors(
                                thumbColor = when {
                                    isAutoFx -> autoAccent
                                    isUserFx -> colors.primary
                                    else -> colors.outline
                                },
                                activeTrackColor = if (isAutoFx) autoAccent else colors.primary,
                            ),
                            modifier = Modifier.weight(1f).testTag("exprSlider:${spec.key}"),
                        )
                        Box(
                            Modifier
                                .width(38.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    when {
                                        isAutoFx -> autoAccent.copy(alpha = 0.14f)
                                        isUserFx -> colors.primaryContainer
                                        else -> Color.Transparent
                                    },
                                )
                                .border(
                                    1.dp,
                                    when {
                                        isAutoFx -> autoAccent.copy(alpha = 0.55f)
                                        isUserFx -> colors.primary
                                        else -> colors.outlineVariant
                                    },
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable {
                                    val nextIdx = (curIdx + 1) % spec.options.size
                                    vm.setExpressionEffectGroup(spec.key, spec.options[nextIdx].tag)
                                }
                                .padding(vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                (if (isAutoFx) "⚡" else "") + spec.options[curIdx].label,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                                color = when {
                                    isAutoFx -> autoAccent
                                    isUserFx -> colors.primary
                                    else -> colors.onSurfaceVariant
                                },
                                fontWeight = if (curIdx > 0) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // 5. 접이식 추가 효과 (눈효과 · 보조 · 기호)
        val allAux = remember { ExpressionEngine.AUX_EYE_FX + ExpressionEngine.AUX_EXTRA + ExpressionEngine.AUX_SYMBOLS }
        val activeAuxCount = remember(allAux, activeEffects, eyesClosed) {
            allAux.count { !(it.requiresOpenEyes && eyesClosed) && ExpressionEngine.norm(it.tag) in activeEffects }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(colors.surfaceContainerLow)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(9.dp)),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { extraExpanded = !extraExpanded }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("exprExtraToggle"),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text(
                    "${if (extraExpanded) "▼" else "▶"} 추가 효과 (눈효과 · 보조 · 기호)",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                if (activeAuxCount > 0) {
                    Text(
                        "${activeAuxCount}개",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                        color = colors.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (extraExpanded) {
                Column(
                    Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AuxChipGroup("눈효과", ExpressionEngine.AUX_EYE_FX, activeEffects, snap.predictedAutoTags, selectedNorms, eyesClosed, autoAccent, vm::toggleExpressionExtraEffect)
                    AuxChipGroup("보조", ExpressionEngine.AUX_EXTRA, activeEffects, snap.predictedAutoTags, selectedNorms, eyesClosed, autoAccent, vm::toggleExpressionExtraEffect)
                    AuxChipGroup("기호", ExpressionEngine.AUX_SYMBOLS, activeEffects, snap.predictedAutoTags, selectedNorms, eyesClosed, autoAccent, vm::toggleExpressionExtraEffect)
                }
            }
        }

        // 6. 추천 표정 12종 비주얼 카드 그리드
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Text("추천 표정", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
            Text(
                if (snap.isLiftAuto) "Lift 추천 ${snap.recommendedPairs.size}종" else "${snap.recommendedPairs.size}종 · 탭하여 적용",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                color = colors.onSurfaceVariant,
            )
        }

        val curEyeKey = snap.userEye ?: if (autoEnabled) (snap.autoEyeOut ?: ExpressionEngine.NORMAL_NONE) else (snap.finalEye ?: ExpressionEngine.NORMAL_NONE)
        val curMouthKey = snap.userMouth ?: if (autoEnabled) snap.autoMouthOut else snap.finalMouth
        val pairRows = remember(snap.recommendedPairs) { snap.recommendedPairs.chunked(3) }
        Column(Modifier.fillMaxWidth().testTag("exprRecommendedGrid"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            pairRows.forEachIndexed { rowIdx, rowItems ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((colIdx, pair) in rowItems.withIndex()) {
                        val rankIdx = rowIdx * 3 + colIdx
                        val isActive = pair.eye == curEyeKey && pair.mouth == curMouthKey && (snap.userEye != null || snap.userMouth != null || autoEnabled)
                        RecommendedFaceCard(
                            pair = pair,
                            rank = rankIdx + 1,
                            mood = snap.effMood,
                            contextTags = snap.contextTags,
                            engine = eng,
                            manifest = manifest,
                            translateTags = translateTags,
                            active = isActive,
                            loadBitmap = { k, s -> vm.loadExprLayerBitmap(k, s) },
                            onClick = { vm.applyExpressionPair(pair.eye, pair.mouth) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun PartStepperRow(
    title: String,
    value: String,
    isAuto: Boolean,
    isUser: Boolean,
    autoAccent: Color,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onReset: () -> Unit,
    tagPrefix: String,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
            color = colors.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(20.dp),
        )
        Box(
            Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainerLow)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
                .clickable(onClick = onPrev)
                .testTag("${tagPrefix}Prev"),
            contentAlignment = Alignment.Center,
        ) { Text("◀", fontSize = 9.sp, color = colors.onSurface) }
        Box(
            Modifier
                .weight(1f)
                .height(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(
                    when {
                        isAuto -> autoAccent.copy(alpha = 0.14f)
                        isUser -> colors.primaryContainer
                        else -> colors.surfaceContainerLow
                    },
                )
                .border(
                    1.dp,
                    when {
                        isAuto -> autoAccent.copy(alpha = 0.55f)
                        isUser -> colors.primary
                        else -> colors.outlineVariant
                    },
                    RoundedCornerShape(6.dp),
                )
                .clickable(onClick = onNext)
                .padding(horizontal = 4.dp)
                .testTag("${tagPrefix}Val"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                value,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                color = when {
                    isAuto -> autoAccent
                    isUser -> colors.primary
                    else -> colors.onSurface
                },
                fontWeight = if (isAuto || isUser) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainerLow)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
                .clickable(onClick = onNext)
                .testTag("${tagPrefix}Next"),
            contentAlignment = Alignment.Center,
        ) { Text("▶", fontSize = 9.sp, color = colors.onSurface) }
        if (isUser || isAuto) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onReset),
                contentAlignment = Alignment.Center,
            ) { Text("×", fontSize = 12.sp, color = colors.onSurfaceVariant) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AuxChipGroup(
    label: String,
    items: List<app.anima.phone.data.AuxChipSpec>,
    activeEffects: Set<String>,
    predictedAuto: Set<String>,
    selectedNorms: Set<String>,
    eyesClosed: Boolean,
    autoAccent: Color,
    onToggle: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp), color = colors.onSurfaceVariant, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (item in items) {
                val nt = ExpressionEngine.norm(item.tag)
                val disabled = item.requiresOpenEyes && eyesClosed
                val isOn = !disabled && nt in activeEffects
                val isAuto = isOn && nt in predictedAuto && nt !in selectedNorms
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            when {
                                disabled -> colors.surfaceContainer.copy(alpha = 0.4f)
                                isAuto -> autoAccent.copy(alpha = 0.16f)
                                isOn -> colors.primaryContainer
                                else -> colors.surface
                            },
                        )
                        .border(
                            1.dp,
                            when {
                                disabled -> colors.outlineVariant.copy(alpha = 0.4f)
                                isAuto -> autoAccent.copy(alpha = 0.6f)
                                isOn -> colors.primary
                                else -> colors.outlineVariant
                            },
                            RoundedCornerShape(7.dp),
                        )
                        .clickable(enabled = !disabled) { onToggle(item.tag) }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                        .testTag("exprAux:$nt"),
                ) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                        color = when {
                            disabled -> colors.onSurfaceVariant.copy(alpha = 0.4f)
                            isAuto -> autoAccent
                            isOn -> colors.primary
                            else -> colors.onSurface
                        },
                        fontWeight = if (isOn) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecommendedFaceCard(
    pair: ExpressionPair,
    rank: Int,
    mood: String?,
    contextTags: List<String>,
    engine: ExpressionEngine,
    manifest: app.anima.phone.data.ExprChibiManifest?,
    translateTags: Boolean,
    active: Boolean,
    loadBitmap: suspend (String, Int) -> Bitmap?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isBaseEye = pair.eye == ExpressionEngine.NORMAL_NONE
    val isNoMouth = pair.mouth == ExpressionEngine.NORMAL_NONE
    val expectedBlush = remember(mood, pair.eye, pair.mouth, contextTags) {
        engine.predictExpectedBlush(mood, if (isBaseEye) null else pair.eye, if (isNoMouth) null else pair.mouth, contextTags)
    }
    val layers = remember(manifest, mood, pair.eye, pair.mouth, expectedBlush) {
        manifest?.resolveMiniFaceLayers(mood, pair.eye, pair.mouth, expectedBlush).orEmpty()
    }
    val eyeLbl = if (isBaseEye) "기본 눈" else if (translateTags) engine.korOf(pair.eye) else pair.eye
    val mouthLbl = if (isNoMouth) "입 생략" else if (translateTags) engine.korOf(pair.mouth) else pair.mouth

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainerLow)
            .border(if (active) 1.5.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(3.dp)
            .testTag("exprPairCard:$rank"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(7.dp)),
        ) {
            if (layers.isNotEmpty()) {
                ExpressionFacePreview(
                    layers = layers,
                    symbols = emptySet(),
                    loadBitmap = loadBitmap,
                    modifier = Modifier.fillMaxSize(),
                    maxSide = 192,
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text("$rank", style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.sp), color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        Text(
            "$eyeLbl · $mouthLbl",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp, lineHeight = 10.sp),
            color = if (active) colors.primary else colors.onSurface,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/**
 * 우측 24% 태그 레일에 표시되는 컴팩트 자동 표정 블록.
 * - 상단 미니 ON/OFF 토글 + 미니 치비 아바타 + 추정 분위기 + `+N` 자동 태그 수
 * - 탭하면 좌측 서랍의 `표정` 탭을 바로 연다.
 * - 자동 표정이 ON일 때 자동 보완되는 표정 태그 칩(× 개별 숨김 가능)도 함께 보여준다.
 */
@Composable
fun RightRailAutoExpressionCard(
    vm: MainViewModel,
    translateTags: Boolean,
    onOpenExpressionMixer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val engine by vm.expressionEngine.collectAsStateWithLifecycle()
    val manifest by vm.exprManifest.collectAsStateWithLifecycle()
    val snapshot by vm.expressionSnapshot.collectAsStateWithLifecycle()
    val autoEnabled by vm.autoExpressionEnabled.collectAsStateWithLifecycle()
    val autoAccent = Color(0xFF9333EA)

    val eng = engine
    val man = manifest
    val snap = snapshot
    val miniLayers = remember(man, snap?.effMood, snap?.finalEye, snap?.finalMouth, snap?.mergedEffects) {
        if (man == null || snap == null) emptyList()
        else {
            val expectedBlush = when {
                "full-face blush" in snap.mergedEffects -> "full-face blush"
                "ear blush" in snap.mergedEffects -> "ear blush"
                "nose blush" in snap.mergedEffects -> "nose blush"
                "blush" in snap.mergedEffects -> "blush"
                else -> null
            }
            man.resolveMiniFaceLayers(
                snap.effMood,
                snap.finalEye ?: ExpressionEngine.NORMAL_NONE,
                snap.finalMouth ?: ExpressionEngine.NORMAL_NONE,
                expectedBlush,
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (autoEnabled) autoAccent.copy(alpha = 0.13f) else colors.surfaceContainer)
            .border(1.dp, if (autoEnabled) autoAccent.copy(alpha = 0.55f) else colors.outlineVariant, RoundedCornerShape(7.dp))
            .padding(4.dp)
            .testTag("rightRailAutoExprCard"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            Arrangement.SpaceBetween,
            Alignment.CenterVertically,
        ) {
            Text(
                if (autoEnabled) "✨표정" else "표정",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp, lineHeight = 10.sp),
                color = if (autoEnabled) autoAccent else colors.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.clickable(onClick = onOpenExpressionMixer),
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (autoEnabled) autoAccent else colors.outlineVariant.copy(alpha = 0.5f))
                    .clickable { vm.setAutoExpressionEnabled(!autoEnabled) }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
                    .testTag("railAutoExprToggle"),
            ) {
                Text(
                    if (autoEnabled) "ON" else "OFF",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 7.5.sp, lineHeight = 9.sp),
                    color = if (autoEnabled) Color.White else colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(5.dp))
                .clickable(onClick = onOpenExpressionMixer)
                .padding(vertical = 1.dp)
                .testTag("railOpenExprMixer"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp)),
            ) {
                if (miniLayers.isNotEmpty()) {
                    ExpressionFacePreview(
                        layers = miniLayers,
                        symbols = emptySet(),
                        loadBitmap = { k, s -> vm.loadExprLayerBitmap(k, s) },
                        modifier = Modifier.fillMaxSize(),
                        maxSide = 128,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                val moodLabel = snap?.effMood?.let { m ->
                    if (eng != null && translateTags) eng.korOf(m) else m
                } ?: "믹서 열기"
                Text(
                    moodLabel,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp, lineHeight = 10.sp),
                    color = if (autoEnabled) autoAccent else colors.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subText = when {
                    autoEnabled && snap != null && snap.autoTags.isNotEmpty() -> "+${snap.autoTags.size} 자동"
                    snap?.est?.best != null -> "×${String.format(Locale.US, "%.1f", snap.est.best.lift)}"
                    else -> "미리보기"
                }
                Text(
                    subText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 7.5.sp, lineHeight = 9.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        if (autoEnabled && eng != null && snap != null && snap.autoTags.isNotEmpty()) {
            val haptic = LocalHapticFeedback.current
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
                for (tag in snap.autoTags) {
                    @OptIn(ExperimentalFoundationApi::class)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 22.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(autoAccent.copy(alpha = 0.14f))
                            .border(0.7.dp, autoAccent.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                            .combinedClickable(
                                onClickLabel = "표정 믹서 열기",
                                onLongClickLabel = "자동 표정 태그 제외",
                                onClick = onOpenExpressionMixer,
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.dismissAutoExpressionTag(tag)
                                },
                            )
                            .padding(horizontal = 4.dp, vertical = 3.5.dp)
                            .testTag("dismissAutoExpr:$tag"),
                        Arrangement.Start,
                        Alignment.CenterVertically,
                    ) {
                        Text(
                            "⚡${if (translateTags) eng.korOf(tag) else tag}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 8.5.sp, lineHeight = 10.sp),
                            color = autoAccent,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
