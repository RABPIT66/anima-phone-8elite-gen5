package app.anima.phone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anima.phone.data.CandidateEstimate
import app.anima.phone.data.CovarianceStore
import app.anima.phone.data.RecommendationState
import app.anima.phone.data.Tag
import app.anima.phone.data.TagSlot
import app.anima.phone.data.TagStore
import app.anima.phone.data.WorkbenchDictionary
import app.anima.phone.data.WorkbenchDictionaryStore
import app.anima.phone.data.WorkbenchTag
import app.anima.phone.wildcard.RefSlot
import app.anima.phone.wildcard.WildcardList
import app.anima.phone.wildcard.WildcardName
import app.anima.phone.wildcard.Wildcards
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 지금 쓰는 칸의 태그 후보. `${` 안에서는 와카아카 와일드카드의 이름 후보. 칸은 둘이지만 한 번에 하나만 쓰므로 목록도 하나다.
 * 고른 와일드카드는 [onWildcard]로도 알린다. 메인 스레드에서만 부른다.
 */
class TagSuggestions(
    private val store: TagStore,
    private val wildcards: Wildcards,
    private val scope: CoroutineScope,
    private val onWildcard: (WildcardName) -> Unit,
    private val workbench: WorkbenchDictionaryStore? = null,
    private val covariance: CovarianceStore? = null,
    private val showCovariance: () -> Boolean = { true },
    private val currentPrompt: () -> String = { "" },
) {
    var tags by mutableStateOf(emptyList<Tag>())
        private set
    var names by mutableStateOf(emptyList<WildcardName>())
        private set
    var descriptions by mutableStateOf<Map<String, WorkbenchTag>>(emptyMap())
        private set
    var estimates by mutableStateOf<Map<String, CandidateEstimate>>(emptyMap())
        private set

    /** 이름 후보를 보여 줄 수 없는 이유 */
    var notice by mutableStateOf<String?>(null)
        private set
    val open get() = tags.isNotEmpty() || names.isNotEmpty() || notice != null
    private var onName: (WildcardName) -> Unit = {}
    private var job: Job? = null
    private var onPick: (Tag) -> Unit = {}

    /** 입력이 잠깐 멈추면 [slot]의 후보를 찾는다. [excludeNorms]에 이미 도감 카드로 표시된 태그는 제외해 중복을 막는다. */
    fun look(
        slot: TagSlot?,
        typed: Boolean,
        allowExactMatch: Boolean = false,
        excludeNorms: Set<String> = emptySet(),
        onPick: (Tag) -> Unit,
    ) {
        // "고양ㅇ"처럼 조합하다 만 글자는 어느 별명과도 맞지 않는다
        val query = slot?.query?.trimEnd { it in 'ㄱ'..'ㅣ' }.orEmpty()
        if (query.isBlank()) return close()
        this.onPick = onPick
        job?.cancel()
        names = emptyList()
        notice = null
        job = scope.launch {
            delay(PAUSE_MILLIS)
            val dict = workbench?.peek()
            val storeFound = store.search(query)
            val computed = withContext(Dispatchers.Default) {
                val storeByPlain = storeFound.associateBy { plain(it.name) }
                fun wbToTag(wb: WorkbenchTag): Tag =
                    storeByPlain[plain(wb.tag)] ?: Tag(
                        name = wb.tag,
                        kind = Tag.Kind.GENERAL,
                        count = 0,
                        keywords = listOfNotNull(wb.korLabel.takeIf(String::isNotBlank)),
                    )
                // 검색창에서는 워크벤치 사전 태그(정확/전방일치 및 사전 등록 태그)를 최우선으로 표기하고,
                // 이어서 전방일치 Danbooru 태그 → 워크벤치 설명/부분일치 → 나머지 Danbooru 태그 순으로 배치한다.
                val found = if (allowExactMatch && dict != null) {
                    val qPlain = plain(query)
                    val wbStrong = dict.search(query, includeAdvanced = true, limit = 15, maxRank = 4).map(::wbToTag)
                    val wbBroad = dict.search(query, includeAdvanced = true, limit = 15, maxRank = 6).map(::wbToTag)
                    val storeInWb = storeFound.filter { dict.find(it.name) != null }
                    val storePrefix = storeFound.filter {
                        plain(it.name).startsWith(qPlain) || it.keywords.any { k -> plain(k).startsWith(qPlain) }
                    }
                    val seen = HashSet<String>(wbStrong.size + wbBroad.size + storeFound.size)
                    val merged = ArrayList<Tag>(wbStrong.size + wbBroad.size + storeFound.size)
                    for (t in wbStrong) if (seen.add(plain(t.name))) merged.add(t)
                    for (t in storeInWb) if (seen.add(plain(t.name))) merged.add(t)
                    for (t in storePrefix) if (seen.add(plain(t.name))) merged.add(t)
                    for (t in wbBroad) if (seen.add(plain(t.name))) merged.add(t)
                    for (t in storeFound) if (seen.add(plain(t.name))) merged.add(t)
                    merged
                } else {
                    storeFound
                }
                // 다 쓴 태그는 더 긴 태그를 찾는 중일 때만 보여 준다. 검색창(allowExactMatch)에서는 정확히 일치해도 바로 추가할 수 있게 유지한다.
                val complete = !allowExactMatch && found.any { plain(it.name) == plain(query) }
                val filtered = if (excludeNorms.isEmpty()) found else found.filterNot {
                    WorkbenchDictionary.canonicalNorm(it.name.removePrefix("@")) in excludeNorms
                }
                val visible = if (complete && (!typed || filtered.size == 1)) emptyList() else filtered
                val descMap = HashMap<String, WorkbenchTag>()
                val estMap = HashMap<String, CandidateEstimate>()
                if (visible.isNotEmpty() && dict != null) {
                    for (t in visible) {
                        dict.find(t.name)?.let { descMap[t.name] = it }
                    }
                    val cov = if (showCovariance()) covariance?.peek() else null
                    if (cov != null && descMap.isNotEmpty()) {
                        val seeds = WorkbenchDictionary.parseNormalizedTags(currentPrompt())
                        for (t in visible) {
                            if (t.name in descMap) {
                                cov.estimateForTag(t.name, seeds, dict)?.let { estMap[t.name] = it }
                            }
                        }
                    }
                }
                Triple(visible, descMap as Map<String, WorkbenchTag>, estMap as Map<String, CandidateEstimate>)
            }
            descriptions = computed.second
            estimates = computed.third
            tags = computed.first
        }
    }

    /** `${` 뒤에 친 [query]로 이름을 찾는다. */
    fun lookName(query: String, onPick: (WildcardName) -> Unit) {
        onName = onPick
        job?.cancel()
        tags = emptyList()
        job = scope.launch {
            delay(PAUSE_MILLIS)
            val list = wildcards.list()
            names = list.search(query)
            notice = when (list.state) {
                WildcardList.State.NO_USER -> "설정에서 와카아카 유저 아이디를 넣으면 이름 목록이 나옵니다."
                WildcardList.State.BAD_USER, WildcardList.State.NOT_FOUND -> "와카아카에 그런 유저가 없습니다. 설정에서 확인하세요."
                WildcardList.State.OFFLINE -> "와카아카 서버에 연결할 수 없습니다.".takeIf { list.items.isEmpty() }
                WildcardList.State.OK -> null
            }
        }
    }

    fun pick(name: WildcardName) {
        close()
        onWildcard(name)
        onName(name)
    }

    fun pick(tag: Tag) {
        close()
        onPick(tag)
    }

    fun close() {
        job?.cancel()
        tags = emptyList()
        names = emptyList()
        descriptions = emptyMap()
        estimates = emptyMap()
        notice = null
    }

    /** 목록을 닫고 태그 자료를 메모리에서 놓는다. 하던 검색이 뒤늦게 다시 읽지 않게 끝난 뒤에 놓는다. */
    fun release() {
        close()
        val last = job
        scope.launch {
            last?.join()
            store.release()
        }
    }

    private fun plain(text: String) = text.trim().removePrefix("@").replace("\\", "").replace('_', ' ').lowercase()

    private companion object {
        const val PAUSE_MILLIS = 150L
    }
}

/**
 * 태그 후보가 나오는 여러 줄 칸. 커서와 한글 조합 상태는 여기에만 있고 밖에는 글만 알린다.
 * [text]는 한 박자 늦게 올 수 있어 바뀌었다는 신호로만 쓰고, 비교는 늘 최신인 [latest]와 한다.
 * [text]와 바로 비교하면, 늦게 온 글이 방금 친 글자를 지우고 한글 조합을 끊을 수 있다.
 */
@Composable
fun PromptField(
    text: String, latest: () -> String, onChange: (String) -> Unit, suggestions: TagSuggestions,
    tag: String, name: String, typing: Boolean, hint: String? = null,
) {
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(text) {
        val now = latest()
        if (now != value.text) {
            value = TextFieldValue(now, TextRange(now.length))
            if (focused) suggestions.close()
        }
    }
    OutlinedTextField(
        value,
        { next ->
            val typed = next.text != value.text
            val moved = next.selection != value.selection
            value = next
            if (typed) onChange(next.text)
            if (typed || moved) {
                val at = next.selection.start.takeIf { next.selection.collapsed }
                val ref = at?.let { RefSlot.at(next.text, it) }
                val slot = if (ref == null) at?.let { TagSlot.at(next.text, it) } else null
                fun put(result: Pair<String, Int>) {
                    value = TextFieldValue(result.first, TextRange(result.second))
                    onChange(result.first)
                }
                if (ref != null) suggestions.lookName(ref.query) { put(RefSlot.put(next.text, ref, it)) }
                else suggestions.look(slot, typed) { put(TagSlot.put(next.text, slot!!, it)) }
            }
        },
        Modifier.fillMaxWidth().onFocusChanged {
            if (focused && !it.isFocused) suggestions.close()
            focused = it.isFocused
        }.testTag(tag).semantics { contentDescription = name },
        placeholder = hint?.let { { Text(it) } },
        minLines = if (typing && focused) 4 else 1, maxLines = 8,
        shape = MaterialTheme.shapes.small,
        colors = fieldColors(),
    )
}

/** 태그 후보 목록. [compact] 모드에서는 태그 서랍 리스트 맨 아래에 이질감 없이 작게 통합된다. */
@Composable
fun TagList(
    suggestions: TagSuggestions,
    translateTags: Boolean = true,
    compact: Boolean = false,
    favoriteCharacters: Set<String> = emptySet(),
    onToggleFavoriteCharacter: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onSettings: () -> Unit,
) {
    val tags = suggestions.tags
    val names = suggestions.names
    // 화면이 낮거나 글자가 크면 쓰던 줄이 가려지지 않게 한 줄 줄인다
    val rows = if (LocalConfiguration.current.run { screenHeightDp / fontScale } < 700) 2.5f else 3.5f
    val rowMinHeight = if (compact) COMPACT_ROW else ROW
    Surface(
        modifier = modifier,
        color = if (compact) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            if (!compact) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            suggestions.notice?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().clickable { suggestions.close(); onSettings() }
                        .heightIn(min = rowMinHeight)
                        .padding(horizontal = if (compact) 8.dp else 16.dp, vertical = if (compact) 10.dp else 14.dp)
                        .testTag("wildcardNotice"),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            key(tags, names) { // 새 후보는 맨 위부터 — 캐릭터 태그와 일반 태그를 구분해 정렬
                val charTags = remember(tags) { tags.filter { it.kind == Tag.Kind.CHARACTER } }
                val generalTags = remember(tags) { tags.filter { it.kind != Tag.Kind.CHARACTER } }
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = rowMinHeight * (if (compact) 4.5f else rows))
                        .testTag("tags"),
                ) {
                    if (charTags.isNotEmpty() && generalTags.isNotEmpty()) {
                        item(key = "hdr:gen") {
                            Text(
                                "일반 태그",
                                Modifier.padding(horizontal = if (compact) 6.dp else 16.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    items(generalTags) { tag ->
                        val meta = suggestions.descriptions[tag.name]
                        val est = suggestions.estimates[tag.name]
                        val liftBadge = est?.let { formatLift(it.combinedLift) }
                        val countLabel = if (tag.count > 0) "${tag.kind.label} ${countText(tag.count)}" else meta?.groupTitle
                        val side = listOfNotNull(liftBadge, countLabel).joinToString(" · ")
                        val subtitle = meta?.let {
                            listOfNotNull(
                                it.korLabel.takeIf { s -> translateTags && s.isNotBlank() },
                                it.desc.takeIf(String::isNotBlank),
                            ).joinToString(" — ")
                        }?.takeIf { it.isNotBlank() }
                        val scoreColor = workbenchScoreColor(est, MaterialTheme.colorScheme.onSurfaceVariant)
                        val dotColor = meta?.let { parseCategoryColor(it.groupAccentRgb, MaterialTheme.colorScheme.primary) }
                        SuggestionRow(
                            name = tag.name,
                            detail = if (translateTags) tag.keywords.joinToString(", ") else "",
                            side = side,
                            subtitle = if (compact) null else subtitle,
                            sideColor = if (est != null) scoreColor else null,
                            isCharacter = false,
                            workbenchDotColor = dotColor,
                            compact = compact,
                        ) { suggestions.pick(tag) }
                    }
                    if (charTags.isNotEmpty() && generalTags.isNotEmpty()) {
                        item(key = "hdr:char") {
                            Text(
                                "캐릭터",
                                Modifier.padding(horizontal = if (compact) 6.dp else 16.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                                color = characterAccentColor(),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    items(charTags) { tag ->
                        val favNorm = WorkbenchDictionary.canonicalNorm(tag.name)
                        val isFav = favNorm in favoriteCharacters
                        SuggestionRow(
                            name = tag.name,
                            detail = if (translateTags) tag.keywords.joinToString(", ") else "",
                            side = if (tag.count > 0) countText(tag.count) else "",
                            isCharacter = true,
                            isFavoriteCharacter = isFav,
                            onToggleFavorite = onToggleFavoriteCharacter?.let { fn -> { fn(tag.name) } },
                            compact = compact,
                        ) { suggestions.pick(tag) }
                    }
                    items(names) { SuggestionRow(it.name, "", "와일드카드", compact = compact) { suggestions.pick(it) } }
                }
            }
        }
    }
}

@Composable
fun characterAccentColor(): Color = if (isSystemInDarkTheme()) Color(0xFFF472B6) else Color(0xFFDB2777)

@Composable
private fun SuggestionRow(
    name: String,
    detail: String,
    side: String,
    subtitle: String? = null,
    sideColor: Color? = null,
    isCharacter: Boolean = false,
    isFavoriteCharacter: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    workbenchDotColor: Color? = null,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val charColor = characterAccentColor()
    val starGold = Color(0xFFF59E0B)
    val accent = if (isCharacter) charColor else (sideColor ?: muted)
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (isCharacter) Modifier.background(charColor.copy(alpha = 0.08f)) else Modifier)
                .clickable(onClick = onClick)
                .heightIn(min = if (compact) COMPACT_ROW else ROW)
                .padding(horizontal = if (compact) 6.dp else 16.dp, vertical = if (compact) 4.dp else 6.dp)
                .testTag("tag"),
            Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
            Alignment.CenterVertically,
        ) {
            if (isCharacter) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .then(if (onToggleFavorite != null) Modifier.clickable(onClick = onToggleFavorite) else Modifier)
                        .testTag("favChar:$name"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (isFavoriteCharacter) "★" else "☆",
                        color = if (isFavoriteCharacter) starGold else muted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else if (workbenchDotColor != null) {
                Box(Modifier.size(if (compact) 6.dp else 8.dp).clip(CircleShape).background(workbenchDotColor))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    buildAnnotatedString {
                        if (isCharacter) {
                            withStyle(SpanStyle(color = charColor, fontWeight = FontWeight.Bold)) { append(name) }
                        } else {
                            append(name)
                        }
                        if (detail.isNotEmpty()) withStyle(SpanStyle(color = muted)) { append("  $detail") }
                    },
                    style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(subtitle, color = muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                side,
                color = accent,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = if (compact) 10.sp else 12.sp),
                maxLines = 1,
                fontWeight = if (isCharacter) FontWeight.SemiBold else null,
            )
        }
        if (compact) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        }
    }
}

/** 6.4M, 12.3k, 870 */
fun countText(count: Int): String = when {
    count >= 999_950 -> String.format(Locale.ROOT, "%.1fM", count / 1e6)
    count >= 1000 -> String.format(Locale.ROOT, "%.1fk", count / 1e3)
    else -> count.toString()
}

private val ROW = 48.dp
private val COMPACT_ROW = 44.dp
