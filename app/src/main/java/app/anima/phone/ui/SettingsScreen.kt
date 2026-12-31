package app.anima.phone.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.anima.phone.backend.KagamiStore
import app.anima.phone.wildcard.WildcardList
import app.anima.phone.wildcard.Wildcards
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** 그림마다 바꾸지 않는 시스템/앱 설정 화면. 통합 설정 시트의 '시스템' 탭에서도 동일하게 재사용한다. */
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, onLicenses: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar("설정", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp)) {
            SystemSettingsContent(vm, onLicenses)
        }
    }
}

@Composable
fun SystemSettingsContent(vm: MainViewModel, onLicenses: (() -> Unit)? = null) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val showCovariance by vm.showCovariance.collectAsStateWithLifecycle()
    val showAdvanced by vm.showAdvancedTags.collectAsStateWithLifecycle()
    val showKeypoints by vm.showKeypoints.collectAsStateWithLifecycle()
    val translateTags by vm.translateTags.collectAsStateWithLifecycle()
    val autoUncensored by vm.autoUncensored.collectAsStateWithLifecycle()
    val autoExpression by vm.autoExpressionEnabled.collectAsStateWithLifecycle()
    val soundEnabled by vm.soundEnabled.collectAsStateWithLifecycle()
    val soundVolume by vm.soundVolume.collectAsStateWithLifecycle()
    val useNegPip by vm.useNegPip.collectAsStateWithLifecycle()
    val searchExpandThreshold by vm.searchExpandThreshold.collectAsStateWithLifecycle()
    val kagamiEnabled by vm.kagamiEnabled.collectAsStateWithLifecycle()
    val kagamiInstalled by vm.kagamiInstalled.collectAsStateWithLifecycle()
    val kagamiTransfer by vm.kagamiTransfer.collectAsStateWithLifecycle()
    val keepModelResident by vm.keepModelResident.collectAsStateWithLifecycle()
    val capsState by vm.caps.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val customModelImport by vm.customModelImport.collectAsStateWithLifecycle()
    var showSyntaxHelp by rememberSaveable { mutableStateOf(false) }

    val pickKagamiFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) vm.importKagami(folder)
    }
    val pickWaiFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) vm.importCustomModel(app.anima.phone.backend.ModelStore.WAI_ANIMA, folder)
    }

    // 1. 프롬프트 · 표시
    CategorySectionDivider("프롬프트 · 표시", colors.primary, topPadding = 10.dp)
    ToggleSettingRow("공분산 추천", showCovariance, "toggleCovariance", vm::setShowCovariance)
    ToggleSettingRow("고급 태그 표시", showAdvanced, "toggleAdvancedTags", vm::setShowAdvancedTags)
    ToggleSettingRow("Depth 키포인트 · 가림 경고", showKeypoints, "toggleKeypoints", vm::setShowKeypoints)
    ToggleSettingRow("태그 한/영 번역", translateTags, "toggleTranslateTags", vm::setTranslateTags)
    ToggleSettingRow("특정 태그 시 uncensored 자동 포함", autoUncensored, "toggleAutoUncensored", vm::setAutoUncensored)
    ToggleSettingRow("자동 표정 추정 · 적용", autoExpression, "toggleAutoExpression", vm::setAutoExpressionEnabled)
    ToggleSettingRow("버튼 사운드", soundEnabled, "toggleSound", vm::setSoundEnabled)
    run {
        var dragVol by remember(soundVolume) { mutableFloatStateOf(soundVolume) }
        val pct = (dragVol * 100f).roundToInt().coerceIn(0, 100)
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(
                    "SE 효과음 크기",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (soundEnabled) colors.onSurface else colors.onSurfaceVariant,
                )
                Text(
                    if (!soundEnabled || pct == 0) "음소거" else "${pct}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (soundEnabled && pct > 0) colors.primary else colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("soundVolumeValue"),
                )
            }
            Slider(
                value = dragVol,
                onValueChange = { dragVol = ((it * 20f).roundToInt() / 20f).coerceIn(0f, 1f) },
                onValueChangeFinished = { vm.setSoundVolume(dragVol, preview = true) },
                enabled = soundEnabled,
                valueRange = 0f..1f,
                steps = 19,
                modifier = Modifier.fillMaxWidth().height(32.dp).testTag("soundVolumeSlider"),
            )
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("확장 태그(730+) 검색 기준", style = MaterialTheme.typography.bodyMedium)
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp).testTag("searchExpandThresholdRow"),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            for ((n, label) in listOf(0 to "끄기", 2 to "2 미만", 4 to "4 미만", 6 to "6 미만", 10 to "10 미만")) {
                val on = searchExpandThreshold == n
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (on) colors.primaryContainer else Color.Transparent)
                        .border(1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(8.dp))
                        .clickable { vm.setSearchExpandThreshold(n) }
                        .padding(vertical = 6.dp)
                        .testTag("searchThreshold:$n"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (on) colors.primary else colors.onSurface,
                        fontWeight = if (on) FontWeight.Bold else null,
                        maxLines = 1,
                    )
                }
            }
        }
    }

    // 2. 성능 · 메모리 · 백그라운드
    CategorySectionDivider("성능 · 백그라운드", colors.primary, topPadding = 14.dp)
    val ramTag = if (vm.deviceRamGb > 0) " (${vm.deviceRamGb}GB)" else ""
    ToggleSettingRow("무오프로드 상주 모드$ramTag", keepModelResident, "toggleNoOffload", vm::setKeepModelResident)
    ToggleSettingRow("NegPiP (CFG 1.0 전용)", useNegPip, "toggleNegPip", vm::setUseNegPip)
    val pm = context.getSystemService(PowerManager::class.java)
    val ignoringBattery = remember(context) { pm?.isIgnoringBatteryOptimizations(context.packageName) == true }
    if (keepModelResident || !ignoringBattery) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            if (keepModelResident) {
                TextAction("상주 메모리 비우기", { vm.releaseResidentEngineMemory() }, Modifier.testTag("releaseResidentMemory"))
            }
            if (!ignoringBattery) {
                @SuppressLint("BatteryLife")
                TextAction("배터리 최적화 해제", {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            },
                        )
                    } catch (_: ActivityNotFoundException) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        } catch (_: ActivityNotFoundException) {
                            // 기기에서 배터리 최적화 설정 화면을 제공하지 않으면 무시한다.
                        }
                    }
                }, Modifier.testTag("ignoreBatteryOpt"))
            }
        }
    }

    // 3. 확장 도구 (모델 관리 · Kagami · 와카아카)
    CategorySectionDivider("확장 도구", colors.primary, topPadding = 14.dp)
    val readyCaps = (capsState as? CapsState.Ready)?.caps
    val unfinished by vm.unfinished.collectAsStateWithLifecycle()
    val modelsImport by vm.models.collectAsStateWithLifecycle()
    if (readyCaps != null && readyCaps.choices.isNotEmpty()) {
        val chosenModel = readyCaps.chosen(draft)
        val resumable = unfinished[chosenModel.id] != null
        val isImporting = modelsImport is app.anima.phone.gen.ImportState.Running
        var confirmingDeleteModel by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("선택 모델: ${chosenModel.label}", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (readyCaps.choices.none { it.id == app.anima.phone.backend.ModelStore.WAI_ANIMA }) {
                    TextAction("WAI 추가", { if (vm.mayPick()) pickWaiFolder.launch(null) }, Modifier.testTag("importWaiAnima"))
                }
                if (!isImporting && chosenModel.ready) {
                    TextAction("모델 삭제", { confirmingDeleteModel = true }, Modifier.testTag("deleteModel"), colors.error)
                } else if (!isImporting && resumable) {
                    TextAction("받던 것 지우기", { confirmingDeleteModel = true }, Modifier.testTag("deleteModel"), colors.error)
                }
            }
        }
        when (val tr = customModelImport) {
            is KagamiTransferState.Running -> {
                val frac = if (tr.totalBytes > 0) (tr.doneBytes.toFloat() / tr.totalBytes).coerceIn(0f, 1f) else 0f
                Note("WAI-ANIMA 복사 중: ${fileSize(tr.doneBytes)} / ${fileSize(tr.totalBytes)}")
                LinearProgressIndicator({ frac }, Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            is KagamiTransferState.Failed -> Note(tr.message, bad = true)
            KagamiTransferState.Idle -> Unit
        }
        if (confirmingDeleteModel) {
            AlertDialog(
                onDismissRequest = { confirmingDeleteModel = false },
                title = { Text(if (chosenModel.ready) "${chosenModel.label} 모델을 지울까요?" else "받던 ${chosenModel.label} 모델을 지울까요?") },
                text = { Text(if (chosenModel.ready) "저장 공간 ${fileSize(chosenModel.ownBytes)}가 비워집니다. 다시 쓰려면 처음부터 받아야 합니다." else "받은 만큼 지워집니다.") },
                confirmButton = {
                    TextButton({ confirmingDeleteModel = false; vm.deleteModel(chosenModel) }) {
                        Text("지우기", color = colors.error)
                    }
                },
                dismissButton = { TextButton({ confirmingDeleteModel = false }) { Text("그대로 두기") } },
            )
        }
    }
    ToggleSettingRow("Kagami-24k 이미지 태그 분석", kagamiEnabled, "toggleKagami", vm::setKagamiEnabled)
    if (kagamiEnabled) {
        when (val tr = kagamiTransfer) {
            is KagamiTransferState.Running -> {
                val frac = if (tr.totalBytes > 0) (tr.doneBytes.toFloat() / tr.totalBytes).coerceIn(0f, 1f) else 0f
                Note("${if (tr.downloading) "받는 중" else "복사 중"}: ${fileSize(tr.doneBytes)} / ${fileSize(tr.totalBytes)}")
                LinearProgressIndicator({ frac }, Modifier.fillMaxWidth().padding(top = 6.dp))
                TextAction("취소", vm::cancelKagamiTransfer)
            }
            is KagamiTransferState.Failed -> Note(tr.message, bad = true)
            KagamiTransferState.Idle -> {
                Note(
                    if (kagamiInstalled) "설치됨" else "미설치 (${fileSize(vm.kagamiTotalBytes)})",
                    Modifier.testTag("kagamiStatus"),
                )
            }
        }
        if (kagamiTransfer !is KagamiTransferState.Running) {
            var confirmingDeleteKagami by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                if (!kagamiInstalled) {
                    TextAction("인터넷에서 받기", vm::downloadKagami, Modifier.testTag("downloadKagami"))
                    TextAction("폴더에서 넣기", { pickKagamiFolder.launch(null) }, Modifier.testTag("importKagami"))
                } else {
                    TextAction("모델 지우기", { confirmingDeleteKagami = true }, Modifier.testTag("deleteKagami"), colors.error)
                }
                TextAction("저장소 열기", {
                    val intent = vm.linkIntent(KagamiStore.REPO_PAGE)
                    if (intent != null) try {
                        context.startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
                        vm.linkFailed(KagamiStore.REPO_PAGE)
                    }
                })
            }
            if (confirmingDeleteKagami) {
                AlertDialog(
                    onDismissRequest = { confirmingDeleteKagami = false },
                    title = { Text("Kagami-24k 모델을 지울까요?") },
                    text = { Text("저장된 모델 파일이 삭제됩니다.") },
                    confirmButton = {
                        TextButton(onClick = { confirmingDeleteKagami = false; vm.deleteKagami() }) {
                            Text("지우기", color = colors.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmingDeleteKagami = false }) { Text("취소") }
                    },
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("와카아카 와일드카드", style = MaterialTheme.typography.bodyMedium)
        TextAction("와카아카 열기", {
            val intent = vm.linkIntent(Wildcards.SITE)
            if (intent != null) try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                vm.linkFailed(Wildcards.SITE)
            }
        })
    }
    WakaakaUser(vm)

    // 4. 정보 · 도움말
    CategorySectionDivider("정보 · 도움말", colors.primary, topPadding = 14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { showSyntaxHelp = !showSyntaxHelp }
            .padding(vertical = 8.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Text("프롬프트 문법 요약", style = MaterialTheme.typography.bodyMedium)
        Text(if (showSyntaxHelp) "접기 ▴" else "펼치기 ▾", style = MaterialTheme.typography.bodySmall, color = colors.primary)
    }
    if (showSyntaxHelp) {
        Usage("(tag:1.2)", "태그 강도 조절 · 괄호는 \\( \\)")
        Usage("@artist_name", "작가 태그")
        Usage("{a|b} / {3*a|b}", "무작위 선택 / 가중치 선택")
        Usage("\${이름}", "와카아카 와일드카드")
        Usage("# 메모", "주석 줄")
    }
    if (onLicenses != null) {
        TextAction("오픈소스 라이선스", onLicenses, Modifier.testTag("openLicenses"))
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun ToggleSettingRow(
    title: String,
    checked: Boolean,
    tag: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggle(!checked) }
            .padding(vertical = 4.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onToggle, Modifier.testTag(tag).semantics { contentDescription = title })
    }
}

@Composable
private fun WakaakaUser(vm: MainViewModel) {
    val focus = LocalFocusManager.current
    var user by remember { mutableStateOf(vm.wakaakaUser) }
    var list by remember { mutableStateOf<WildcardList?>(null) }
    LaunchedEffect(user) {
        list = null
        if (user.isNotEmpty()) delay(PAUSE_MILLIS) // 치는 도중의 아이디로 서버를 부르지 않는다
        list = vm.wildcardList(fresh = true)
    }
    OutlinedTextField(
        user, { user = it.trim(); vm.wakaakaUser = user },
        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("wakaakaUser").semantics { contentDescription = "와카아카 유저 아이디" },
        placeholder = { Text("유저 아이디") }, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        shape = MaterialTheme.shapes.small, colors = fieldColors(),
    )
    val now = list
    val (text, bad) = when (now?.state) {
        null -> "확인하는 중" to false
        WildcardList.State.NO_USER -> "아이디를 넣으면 그 유저의 와일드카드를 이름으로 쓸 수 있습니다." to false
        WildcardList.State.BAD_USER -> "유저 아이디는 영문, 숫자, _, -로 된 3~32자입니다." to true
        WildcardList.State.NOT_FOUND -> "와카아카에 그런 유저가 없습니다." to true
        WildcardList.State.OK -> (if (now.items.isEmpty()) "아직 만든 와일드카드가 없습니다." else "와일드카드 ${now.items.size}개를 쓸 수 있습니다.") to false
        WildcardList.State.OFFLINE ->
            ("와카아카 서버에 연결할 수 없습니다." + if (now.items.isEmpty()) "" else " 전에 받은 목록 ${now.items.size}개를 씁니다.") to true
    }
    Note(text, Modifier.testTag("wakaakaStatus"), bad)
}

@Composable
private fun Usage(example: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(12.dp)) {
        Text(example, Modifier.width(132.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier, bad: Boolean = false) = Text(
    text, modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
    color = if (bad) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
)

private const val PAUSE_MILLIS = 800L
