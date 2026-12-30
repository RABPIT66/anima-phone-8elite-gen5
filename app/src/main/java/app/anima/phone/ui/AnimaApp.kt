package app.anima.phone.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import app.anima.phone.gen.GenState
import kotlinx.coroutines.flow.collectLatest

/** 만들기 → 이전 결과 → 한 장 보기, 만들기 → 태그 도감 · 추천, 만들기 → 라이선스 → 전문, 만들기 → 설정 */
@Composable
fun AnimaApp(vm: MainViewModel = viewModel { MainViewModel(checkNotNull(this[APPLICATION_KEY])) }) {
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    var licenseFile by rememberSaveable { mutableStateOf<String?>(null) }
    var workbenchTab by rememberSaveable { mutableStateOf<WorkbenchTab?>(null) }
    var workbenchCategory by rememberSaveable { mutableStateOf<String?>(null) }
    val entries by vm.history.collectAsStateWithLifecycle()
    val open = openId?.let { id -> entries.find { it.id == id } }
    // 한 장을 보고 돌아와도 목록이 그 자리에 있게 여기서 들고 있는다. 이전 결과를 나가면 버려서, 새로 열면 최근 것부터 보인다.
    val grid = if (showHistory) rememberLazyGridState() else null
    val closeDetail = {
        // 옆으로 넘겨 목록에 안 보이던 그림까지 갔으면 그 그림이 보이게 한다.
        val index = entries.indexOfFirst { it.id == openId }
        if (grid != null && index >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.key == openId }) grid.requestScrollToItem(index)
        openId = null
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showExitConfirm by rememberSaveable { mutableStateOf(false) }

    // 화면이 켜져 있을 때는 잠들지 않게 두고, 백그라운드로 이동하면 GenerationService가 WakeLock으로 생성을 이어간다.
    val view = LocalView.current
    val generating = vm.generation.collectAsStateWithLifecycle().value is GenState.Running
    DisposableEffect(view, generating) {
        view.keepScreenOn = generating
        onDispose { view.keepScreenOn = false }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        vm.suggestions.release()
        vm.releaseWorkbenchMemory()
        if (!generating) vm.releaseResidentEngineMemory(silent = true)
    }
    LaunchedEffect(vm) {
        vm.messages.collectLatest { snackbar.showSnackbar(it) } // 새 알림이 오면 앞의 것은 바로 내린다
    }
    // 메인 화면에서 실수로 뒤로 가기를 눌러 종료되지 않도록 확인 창을 띄운다.
    BackHandler(enabled = true) {
        if (showExitConfirm) {
            showExitConfirm = false
        } else {
            showExitConfirm = true
        }
    }
    val adding by vm.adding.collectAsStateWithLifecycle()
    BackHandler(adding) { vm.setAdding(false) }
    // 나중에 적은 것이 먼저 받는다. 이전 결과나 라이선스에서 돌아오는 뒤로 가기는 그리는 중에도 막지 않는다.
    BackHandler(open != null || showHistory) { if (open != null) closeDetail() else showHistory = false }
    val leaveLicense = { if (licenseFile != null) licenseFile = null else showLicenses = false }
    BackHandler(showLicenses, leaveLicense)
    BackHandler(workbenchTab != null && !showSettings) { workbenchTab = null }
    BackHandler(showSettings) { showSettings = false }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box {
            when {
                open != null -> DetailScreen(
                    vm, entries, open, onShow = { openId = it.id },
                    onBack = closeDetail, onReuse = { openId = null; showHistory = false },
                )
                showLicenses -> LicenseScreens(vm, licenseFile, onOpen = { licenseFile = it }, onBack = leaveLicense)
                showSettings -> SettingsScreen(vm, onBack = { showSettings = false }, onLicenses = { showSettings = false; showLicenses = true })
                workbenchTab != null -> WorkbenchScreen(
                    vm = vm,
                    initialTab = workbenchTab!!,
                    initialCategoryId = workbenchCategory,
                    onBack = { workbenchTab = null; workbenchCategory = null },
                    onOpenSettings = { showSettings = true },
                )
                grid != null -> HistoryScreen(vm, grid, onBack = { showHistory = false }, onOpen = { openId = it.id })
                else -> MainScreen(
                    vm,
                    onHistory = { showHistory = true },
                    onSettings = { showSettings = true },
                    onLicenses = { showLicenses = true },
                    onWorkbench = { tab, catId ->
                        workbenchCategory = catId
                        workbenchTab = tab
                    },
                )
            }
            // 화면 하단 액션 바(메인 생성 바·대기열 재개 줄)를 가리지 않는 높이
            val onMain = open == null && !showLicenses && !showSettings && workbenchTab == null && grid == null
            val queue by vm.queue.collectAsStateWithLifecycle()
            val snackBottom = when {
                onMain && !generating && queue.waiting > 0 -> 148.dp
                onMain -> 104.dp
                open != null -> 84.dp
                else -> 24.dp
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = snackBottom))
        }
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            modifier = Modifier.testTag("exitConfirmDialog"),
            title = { Text(if (generating) "백그라운드로 이동할까요?" else "앱을 종료할까요?") },
            text = {
                Text(
                    if (generating) "나가더라도 백그라운드에서 그림 생성이 계속 진행되며, 완료 시 알림으로 알려드립니다."
                    else "작성 중인 프롬프트와 설정은 자동으로 저장됩니다.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExitConfirm = false
                        val activity = context as? Activity
                        if (generating) activity?.moveTaskToBack(true) else activity?.finish()
                    },
                    modifier = Modifier.testTag("confirmExitApp"),
                ) {
                    Text(if (generating) "백그라운드로" else "종료", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton({ showExitConfirm = false }, Modifier.testTag("cancelExitApp")) {
                    Text("계속 쓰기")
                }
            },
        )
    }
}
