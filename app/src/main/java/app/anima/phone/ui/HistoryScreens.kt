package app.anima.phone.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.anima.phone.R
import app.anima.phone.data.HistoryEntry
import app.anima.phone.data.WorkbenchDictionary
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val FILTER_ALL = "__ALL__"
private const val FILTER_FAV = "__FAV__"
private const val FILTER_UNCAT = "__UNCAT__"
private val FAV_STAR_COLOR = Color(0xFFFACC15)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen(vm: MainViewModel, grid: LazyGridState, onBack: () -> Unit, onOpen: (HistoryEntry) -> Unit) {
    val entries by vm.history.collectAsStateWithLifecycle()
    val savedCategories by vm.historyCategories.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    /** 고른 그림의 id. 고르는 중이 아니면 null */
    var picked by rememberSaveable { mutableStateOf<Set<String>?>(null) }
    var filterKey by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var confirming by remember { mutableStateOf(false) }
    var showAddCategory by remember { mutableStateOf(false) }
    var showAssignCategory by remember { mutableStateOf(false) }
    var deletingCategory by remember { mutableStateOf<String?>(null) }

    val allCategories = remember(savedCategories, entries) {
        (savedCategories + entries.mapNotNull { it.category.takeIf(String::isNotBlank) }).distinct().sorted()
    }
    LaunchedEffect(allCategories, filterKey) {
        if (filterKey !in setOf(FILTER_ALL, FILTER_FAV, FILTER_UNCAT) && filterKey !in allCategories) {
            filterKey = FILTER_ALL
        }
    }
    val visibleEntries = remember(entries, filterKey) {
        when (filterKey) {
            FILTER_ALL -> entries
            FILTER_FAV -> entries.filter { it.favorite }
            FILTER_UNCAT -> entries.filter { it.category.isBlank() }
            else -> entries.filter { it.category == filterKey }
        }
    }
    val favCount = remember(entries) { entries.count { it.favorite } }
    val chosen = visibleEntries.filter { it.id in picked.orEmpty() }
    BackHandler(picked != null) { picked = null }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (picked == null) {
            TopBar("이전 결과", onBack, action = {
                if (visibleEntries.isNotEmpty()) TextAction("선택", { picked = emptySet() }, Modifier.padding(end = 12.dp))
            })
        } else {
            val all = chosen.size == visibleEntries.size && visibleEntries.isNotEmpty()
            TopBar(if (chosen.isEmpty()) "그림 선택" else "${chosen.size}장 선택", { picked = null }, closes = true, action = {
                TextAction(
                    if (all) "모두 해제" else "모두 선택",
                    { picked = if (all) emptySet() else visibleEntries.map { it.id }.toSet() }, Modifier.padding(end = 12.dp),
                )
            })
        }
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("만든 그림이 여기에 모입니다", color = colors.onSurfaceVariant)
            }
        } else {
        // 즐겨찾기 · 이미지 분류 필터 바
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("historyFilterBar"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HistoryFilterChip(
                label = "전체 ${entries.size}",
                selected = filterKey == FILTER_ALL,
                tag = "historyFilter:ALL",
                onClick = { vm.playSound(UiSound.SELECT); filterKey = FILTER_ALL },
            )
            HistoryFilterChip(
                label = "★ 즐겨찾기 $favCount",
                selected = filterKey == FILTER_FAV,
                accent = FAV_STAR_COLOR,
                tag = "historyFilter:FAV",
                onClick = { vm.playSound(UiSound.SELECT); filterKey = FILTER_FAV },
            )
            for (cat in allCategories) {
                val cnt = entries.count { it.category == cat }
                HistoryFilterChip(
                    label = "$cat $cnt",
                    selected = filterKey == cat,
                    tag = "historyFilter:$cat",
                    onClick = { vm.playSound(UiSound.SELECT); filterKey = cat },
                    onLongClick = { deletingCategory = cat },
                )
            }
            if (allCategories.isNotEmpty()) {
                val uncatCnt = entries.count { it.category.isBlank() }
                HistoryFilterChip(
                    label = "미분류 $uncatCnt",
                    selected = filterKey == FILTER_UNCAT,
                    tag = "historyFilter:UNCAT",
                    onClick = { vm.playSound(UiSound.SELECT); filterKey = FILTER_UNCAT },
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .border(1.dp, colors.primary.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                    .clickable {
                        vm.playSound(UiSound.SELECT)
                        showAddCategory = true
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("addHistoryCategory"),
            ) {
                Text("+ 분류", style = MaterialTheme.typography.bodySmall, color = colors.primary, fontWeight = FontWeight.SemiBold)
            }
        }
        if (visibleEntries.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                Text(
                    when (filterKey) {
                        FILTER_FAV -> "즐겨찾기한 그림이 없습니다"
                        FILTER_UNCAT -> "미분류 그림이 없습니다"
                        else -> "'$filterKey' 분류에 담긴 그림이 없습니다"
                    },
                    color = colors.onSurfaceVariant,
                )
            }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(150.dp),
                Modifier.weight(1f),
                grid,
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp,
                    // 고르는 중에는 아래 단추 자리가 내비게이션 바만큼을 이미 비운다.
                    bottom = 16.dp + if (picked == null) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(visibleEntries, key = { _, e -> e.id }) { idx, entry ->
                    val image by rememberImage(vm.thumbFile(entry))
                    val picking = picked != null
                    val on = entry.id in picked.orEmpty()
                    val toggle = { picked = picked.orEmpty().let { if (entry.id in it) it - entry.id else it + entry.id } }
                    val prevEntry = visibleEntries.getOrNull(idx + 1)
                    val diff = remember(entry.id, prevEntry?.id) { promptTagDiff(prevEntry?.info?.prompt, entry.info.prompt) }
                    Column(
                        Modifier.combinedClickable(
                            onClickLabel = if (!picking) "크게 보기" else if (on) "선택 해제" else "선택",
                            onLongClickLabel = if (picking) null else "여러 장 선택",
                            onLongClick = if (picking) null else toggle,
                            onClick = { if (picking) toggle() else onOpen(entry) },
                        ).semantics { if (picking) selected = on }.testTag("thumb"),
                    ) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.small)
                                .background(colors.surfaceContainerLowest),
                        ) {
                            image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                            // 좌측 상단: 즐겨찾기 ★ 토글
                            Box(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(6.dp)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .clickable { vm.toggleHistoryFavorite(entry) }
                                    .testTag("favHistory:${entry.id}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (entry.favorite) "★" else "☆",
                                    color = if (entry.favorite) FAV_STAR_COLOR else Color.White.copy(alpha = 0.85f),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            // 좌측 하단: 지정된 이미지 분류 배지
                            if (entry.category.isNotBlank()) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(6.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color.Black.copy(alpha = 0.62f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("catBadge:${entry.id}"),
                                ) {
                                    Text(
                                        entry.category,
                                        color = Color.White,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (picking) PickMark(on)
                        }
                        if (diff.first.isNotEmpty() || diff.second.isNotEmpty()) {
                            Text(
                                buildAnnotatedString {
                                    diff.first.forEachIndexed { i, t ->
                                        if (i > 0) append(" ")
                                        withStyle(SpanStyle(color = DIFF_ADD_COLOR, fontWeight = FontWeight.SemiBold)) { append("+$t") }
                                    }
                                    if (diff.first.isNotEmpty() && diff.second.isNotEmpty()) append(" ")
                                    diff.second.forEachIndexed { i, t ->
                                        if (i > 0) append(" ")
                                        withStyle(SpanStyle(color = DIFF_DEL_COLOR, fontWeight = FontWeight.SemiBold)) { append("-$t") }
                                    }
                                },
                                Modifier.padding(top = 4.dp).testTag("historyDiff:$idx"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            )
                        } else {
                            Text(
                                entry.info.prompt, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (picked != null) {
            BottomBar {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val any = chosen.isNotEmpty()
                    OutlinedButton(
                        { confirming = true }, Modifier.weight(1f).heightIn(min = 52.dp).testTag("deletePicked"), any,
                        shape = MaterialTheme.shapes.medium, border = buttonBorder(any),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    ) { Text("삭제") }
                    OutlinedButton(
                        { showAssignCategory = true }, Modifier.weight(1f).heightIn(min = 52.dp).testTag("categorizePicked"), any,
                        shape = MaterialTheme.shapes.medium, border = buttonBorder(any),
                    ) { Text("분류") }
                    PrimaryButton("저장", { vm.saveToGallery(chosen); picked = null }, Modifier.weight(1f).testTag("savePicked"), any)
                }
            }
        }
        }
    }
    if (confirming) {
        DeleteDialog(chosen.size, onDelete = { confirming = false; vm.delete(chosen); picked = null }, onDismiss = { confirming = false })
    }
    if (showAddCategory) {
        AddCategoryDialog(
            onConfirm = { name ->
                if (vm.addHistoryCategory(name)) {
                    filterKey = name.trim()
                }
                showAddCategory = false
            },
            onDismiss = { showAddCategory = false },
        )
    }
    if (showAssignCategory && chosen.isNotEmpty()) {
        CategoryAssignDialog(
            categories = allCategories,
            currentCategory = chosen.singleOrNull()?.category.orEmpty(),
            onSelect = { cat ->
                vm.setHistoryCategory(chosen, cat)
                showAssignCategory = false
                picked = null
            },
            onAddAndSelect = { name ->
                if (vm.addHistoryCategory(name)) {
                    vm.setHistoryCategory(chosen, name.trim())
                }
                showAssignCategory = false
                picked = null
            },
            onDismiss = { showAssignCategory = false },
        )
    }
    deletingCategory?.let { cat ->
        AlertDialog(
            onDismissRequest = { deletingCategory = null },
            title = { Text("'$cat' 분류를 삭제할까요?") },
            text = { Text("이 분류에 있던 그림은 삭제되지 않고 '미분류' 상태로 돌아갑니다.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteHistoryCategory(cat)
                    if (filterKey == cat) filterKey = FILTER_ALL
                    deletingCategory = null
                }) { Text("삭제", color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingCategory = null }) { Text("취소") }
            },
        )
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryFilterChip(
    label: String,
    selected: Boolean,
    tag: String,
    accent: Color? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fg = when {
        selected -> colors.primary
        accent != null -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) colors.primaryContainer else colors.surfaceContainerLow)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, RoundedCornerShape(999.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 11.dp, vertical = 5.dp)
            .testTag(tag),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = fg,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun AddCategoryDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onDismiss)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("새 이미지 분류 추가", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(24) },
                    placeholder = { Text("예: 캐릭터, 배경, 의상, 베스트") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("newCategoryInput"),
                )
                Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
                    TextButton(onDismiss) { Text("취소") }
                    TextButton(
                        onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                        enabled = text.isNotBlank(),
                        modifier = Modifier.testTag("confirmAddCategory"),
                    ) { Text("추가") }
                }
            }
        }
    }
}

@Composable
private fun CategoryAssignDialog(
    categories: List<String>,
    currentCategory: String,
    onSelect: (String) -> Unit,
    onAddAndSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onDismiss)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("이미지 분류 지정", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HistoryFilterChip(
                        label = "미분류",
                        selected = currentCategory.isEmpty(),
                        tag = "assignCat:NONE",
                        onClick = { onSelect("") },
                    )
                    for (cat in categories) {
                        HistoryFilterChip(
                            label = cat,
                            selected = currentCategory == cat,
                            tag = "assignCat:$cat",
                            onClick = { onSelect(cat) },
                        )
                    }
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(24) },
                    placeholder = { Text("새 분류 이름 직접 입력") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("assignNewCategoryInput"),
                )
                Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
                    TextButton(onDismiss) { Text("닫기") }
                    TextButton(
                        onClick = { if (newName.isNotBlank()) onAddAndSelect(newName.trim()) else onDismiss() },
                        enabled = newName.isNotBlank(),
                        modifier = Modifier.testTag("confirmAssignNewCategory"),
                    ) { Text("새 분류로 지정") }
                }
            }
        }
    }
}

/** 고르는 중인 섬네일 위에 덮는 표시. 그림 색과 상관없이 보이게 동그라미 안을 채운다. */
@Composable
private fun PickMark(on: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().then(
            if (on) Modifier.background(colors.primary.copy(alpha = 0.25f)).border(3.dp, colors.primary, MaterialTheme.shapes.small) else Modifier,
        ),
    ) {
        Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape)
                .background(if (on) colors.primary else colors.surface.copy(alpha = 0.7f))
                .border(1.5.dp, if (on) colors.primary else colors.outline, CircleShape),
            Alignment.Center,
        ) {
            if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), colors.onPrimary)
        }
    }
}

@Composable
private fun DeleteDialog(count: Int, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "이 그림을 삭제할까요?" else "그림 ${count}장을 삭제할까요?") },
        text = { Text("앱 안의 원본이 지워지고 되돌릴 수 없습니다. 갤러리에 저장한 그림은 남습니다.") },
        confirmButton = { TextButton(onDelete) { Text("삭제", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onDismiss) { Text("그대로 두기") } },
    )
}

/** [entries] 가운데 [entry]를 크게 본다. 옆으로 밀면 이웃한 것으로 넘어가고 [onShow]로 알린다. */
@Composable
fun DetailScreen(
    vm: MainViewModel, entries: List<HistoryEntry>, entry: HistoryEntry,
    onShow: (HistoryEntry) -> Unit, onBack: () -> Unit, onReuse: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    var showCategoryPicker by remember { mutableStateOf(false) }
    val savedCategories by vm.historyCategories.collectAsStateWithLifecycle()
    val allCategories = remember(savedCategories, entries) {
        (savedCategories + entries.mapNotNull { it.category.takeIf(String::isNotBlank) }).distinct().sorted()
    }
    val currentEntry = entries.find { it.id == entry.id } ?: entry
    val latest by rememberUpdatedState(entries)
    val show by rememberUpdatedState(onShow)
    // 저장해 두지 않는다. 다시 만들어질 때는 쪽 번호가 아니라 보던 그림에서 시작해야 그 사이 늘어난 결과에 밀리지 않는다.
    val pager = remember { PagerState(entries.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)) { latest.size } }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { page -> latest.getOrNull(page)?.let(show) } }
    val danger = MaterialTheme.colorScheme.error
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        TopBar(
            DATE.format(Instant.ofEpochMilli(currentEntry.createdAt).atZone(ZoneId.systemDefault())), onBack,
            action = { TextAction("삭제", { confirming = true }, Modifier.padding(end = 12.dp), danger) },
        )
        // 보는 동안 새 결과가 앞에 들어와도 key 덕분에 보던 그림에 머문다.
        HorizontalPager(pager, Modifier.weight(1f), key = { entries[it].id }) { page ->
            DetailPage(
                vm = vm,
                entry = entries[page],
                previous = entries.getOrNull(page + 1),
                onOriginal = { vm.reuse(entries[page], original = true); onReuse() },
                onPickCategory = { showCategoryPicker = true },
            )
        }
        BottomBar { PrimaryButton("이 설정으로 만들기", { vm.reuse(currentEntry); onReuse() }) }
    }
    if (confirming) {
        DeleteDialog(1, onDelete = { confirming = false; onBack(); vm.delete(listOf(currentEntry)) }, onDismiss = { confirming = false })
    }
    if (showCategoryPicker) {
        CategoryAssignDialog(
            categories = allCategories,
            currentCategory = currentEntry.category,
            onSelect = { cat ->
                vm.setHistoryCategory(listOf(currentEntry), cat)
                showCategoryPicker = false
            },
            onAddAndSelect = { name ->
                if (vm.addHistoryCategory(name)) {
                    vm.setHistoryCategory(listOf(currentEntry), name.trim())
                }
                showCategoryPicker = false
            },
            onDismiss = { showCategoryPicker = false },
        )
    }
    }
}

@Composable
private fun DetailPage(
    vm: MainViewModel,
    entry: HistoryEntry,
    previous: HistoryEntry?,
    onOriginal: () -> Unit,
    onPickCategory: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // 세로로 긴 그림은 폭을 다 채우면 한눈에 안 들어온다. 자리는 폭을 다 쓰게 두어 확대했을 때 넓게 본다.
        val screen = LocalConfiguration.current
        val ratio = maxOf(entry.width.toFloat() / entry.height, screen.screenWidthDp / maxPictureHeight().value)
        Box(Modifier.fillMaxWidth().aspectRatio(ratio)) { ZoomableImage(vm, entry) }
        Column(Modifier.padding(horizontal = 16.dp)) {
            ResultActions(vm, entry) {
                Box(
                    Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (entry.favorite) FAV_STAR_COLOR.copy(alpha = 0.2f) else colors.surfaceContainerLow)
                        .border(1.dp, if (entry.favorite) FAV_STAR_COLOR else colors.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { vm.toggleHistoryFavorite(entry) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("detailFavorite"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (entry.favorite) "★ 즐겨찾기" else "☆ 즐겨찾기",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (entry.favorite) colors.onSurface else colors.onSurfaceVariant,
                        fontWeight = if (entry.favorite) FontWeight.Bold else FontWeight.Medium,
                    )
                }
                Box(
                    Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (entry.category.isNotBlank()) colors.secondaryContainer else colors.surfaceContainerLow)
                        .border(1.dp, if (entry.category.isNotBlank()) colors.secondary else colors.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable(onClick = onPickCategory)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("detailCategory"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        entry.category.ifBlank { "분류 지정" },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (entry.category.isNotBlank()) colors.secondary else colors.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Details(entry, previous, onOriginal)
        }
    }
}

/** 두 손가락으로 확대하고, 두 번 두드리면 원래 크기로 */
@Composable
private fun ZoomableImage(vm: MainViewModel, entry: HistoryEntry) {
    val image by rememberImage(vm.imageFile(entry))
    val thumb by rememberImage(vm.thumbFile(entry))
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var width by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) {
                // 확대 전에는 한 손가락으로 화면을 스크롤하고 옆으로 넘긴다.
                detectZoom(canPan = { scale > 1f }) { zoom, pan ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    val x = width * (scale - 1) / 2
                    val y = height * (scale - 1) / 2
                    offset = (offset + pan).let { Offset(it.x.coerceIn(-x, x), it.y.coerceIn(-y, y)) }
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero }) },
    ) {
        // 넘기는 동안 비어 보이지 않게, 원본을 다 읽을 때까지 섬네일을 늘려 보인다.
        if (image == null) thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        image?.let {
            Image(
                it, entry.info.prompt,
                Modifier.fillMaxSize().testTag("detail").graphicsLayer {
                    width = size.width
                    height = size.height
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

/**
 * 두 손가락이 닿으면 바로 움직임을 가져간다. `transformable`은 조금 움직인 뒤에야 가져가서, 한 손가락만 움직여 벌리면
 * 바깥의 스크롤이나 넘기기가 먼저 채 가고 확대가 안 된다.
 */
private suspend fun PointerInputScope.detectZoom(canPan: () -> Boolean, onMove: (zoom: Float, pan: Offset) -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    var moving = false
    var waited = Offset.Zero // 한 손가락은 조금 움직일 때까지 기다린다. 두 번 두드리기의 떨림을 움직임으로 보지 않는다
    do {
        val event = awaitPointerEvent()
        if (event.changes.any { it.isConsumed }) continue // 바깥에서 이미 스크롤하는 중
        val pan = event.calculatePan()
        if (event.changes.count { it.pressed } > 1) moving = true
        else if (canPan()) {
            waited += pan
            if (waited.getDistance() > viewConfiguration.touchSlop) moving = true
        } else moving = false
        if (moving) {
            onMove(event.calculateZoom(), pan)
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } while (event.changes.any { it.pressed })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(entry: HistoryEntry, previous: HistoryEntry?, onOriginal: () -> Unit) {
    val info = entry.info
    val diff = remember(entry.id, previous?.id) { promptTagDiff(previous?.info?.prompt, info.prompt) }
    Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (diff.first.isNotEmpty() || diff.second.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().testTag("detailTagDiff"), Arrangement.spacedBy(12.dp)) {
                Text("변경 태그", Modifier.width(68.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (t in diff.first) {
                        Text(
                            "+$t",
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(DIFF_ADD_COLOR.copy(alpha = 0.16f))
                                .border(0.5.dp, DIFF_ADD_COLOR.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            color = DIFF_ADD_COLOR,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    for (t in diff.second) {
                        Text(
                            "-$t",
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(DIFF_DEL_COLOR.copy(alpha = 0.16f))
                                .border(0.5.dp, DIFF_DEL_COLOR.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            color = DIFF_DEL_COLOR,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
        Fact("프롬프트", info.prompt)
        if (info.negativePrompt.isNotEmpty()) Fact("부정 프롬프트", info.negativePrompt)
        info.source?.let {
            Fact("적은 글", it.prompt)
            if (it.negativePrompt != info.negativePrompt) Fact("적은 부정 글", it.negativePrompt)
            TextAction("적은 글로 새로 만들기", onOriginal, Modifier.testTag("original"))
        }
        if (info.promptCut) Fact("", "글이 너무 길어 뒤쪽은 반영되지 않음", muted = true)
        if (info.modelLabel.isNotEmpty()) Fact("모델", info.modelLabel)
        Fact("속도", info.planLabel)
        Fact("스텝 / CFG", "${info.steps}스텝 · CFG ${String.format(java.util.Locale.US, "%.1f", info.cfg)}")
        Fact("시드", info.seed.toString())
        if (info.refModes.isNotEmpty()) Fact("참조 그림", referenceLabel(info.refModes, info.twoCharacters))
        info.loras.forEach { Fact("LoRA", "${it.name}, 강도 ${strengthText(it.strength)}") }
        Fact("크기", "${entry.width} × ${entry.height}")
        Fact("걸린 시간", seconds(info.timings.values.sum()))
        // 단계별 시간은 백엔드를 다듬을 때 쓴다.
        info.timings.forEach { (stage, ms) -> Fact("", "${stage.label} ${seconds(ms)}", muted = true) }
    }
}

@Composable
private fun Fact(name: String, value: String, muted: Boolean = false) {
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    Row {
        Text(name, Modifier.width(104.dp), color = gray)
        SelectionContainer { Text(value, Modifier.fillMaxWidth(), color = if (muted) gray else MaterialTheme.colorScheme.onSurface) }
    }
}

private val DATE = DateTimeFormatter.ofPattern("M월 d일 HH:mm")
private val DIFF_ADD_COLOR = Color(0xFF16A34A)
private val DIFF_DEL_COLOR = Color(0xFFDC2626)

/** 이전 생성 프롬프트 대비 추가(초록) / 삭제(빨강) 태그 목록을 계산한다 (워크벤치 히스토리 표기). */
internal fun promptTagDiff(previousPrompt: String?, currentPrompt: String): Pair<List<String>, List<String>> {
    if (previousPrompt == null) return emptyList<String>() to emptyList()
    val prevTokens = WorkbenchDictionary.splitPromptTokens(previousPrompt)
    val curTokens = WorkbenchDictionary.splitPromptTokens(currentPrompt)
    val prevMap = LinkedHashMap<String, String>(prevTokens.size)
    for (t in prevTokens) prevMap.putIfAbsent(WorkbenchDictionary.canonicalNorm(t), t)
    val curMap = LinkedHashMap<String, String>(curTokens.size)
    for (t in curTokens) curMap.putIfAbsent(WorkbenchDictionary.canonicalNorm(t), t)
    val added = curMap.entries.filter { it.key !in prevMap }.map { it.value }
    val removed = prevMap.entries.filter { it.key !in curMap }.map { it.value }
    return added to removed
}
