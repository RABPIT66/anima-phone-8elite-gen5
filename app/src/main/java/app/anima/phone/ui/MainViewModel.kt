package app.anima.phone.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.anima.phone.AnimaApplication
import app.anima.phone.backend.Capabilities
import app.anima.phone.backend.ErrorCode
import app.anima.phone.backend.FakeBackend
import app.anima.phone.backend.FakeScenario
import app.anima.phone.backend.GenRequest
import app.anima.phone.backend.ImportEvent
import app.anima.phone.backend.LoraUse
import app.anima.phone.backend.MAX_SEED
import app.anima.phone.backend.ModelChoice
import app.anima.phone.backend.RefMode
import app.anima.phone.backend.Reference
import app.anima.phone.data.CandidateEstimate
import app.anima.phone.data.Draft
import app.anima.phone.data.ExprChibiManifest
import app.anima.phone.data.ExpressionEngine
import app.anima.phone.data.ExpressionMixerState
import app.anima.phone.data.ExpressionSnapshot
import app.anima.phone.data.HistoryEntry
import app.anima.phone.data.ImageExporter
import app.anima.phone.data.KagamiApplyMode
import app.anima.phone.data.KagamiResult
import app.anima.phone.data.KagamiScoredTag
import app.anima.phone.data.KagamiTagger
import app.anima.phone.data.LoraItem
import app.anima.phone.data.PoseDepthMatch
import app.anima.phone.data.PoseDepthMatcher
import app.anima.phone.data.PoseKeypointAnnotation
import app.anima.phone.data.PromptSource
import app.anima.phone.data.RecommendationSort
import app.anima.phone.data.SamplePrompt
import app.anima.phone.data.Tag
import app.anima.phone.data.UsedLora
import app.anima.phone.data.WorkbenchDictionary
import app.anima.phone.data.WorkbenchTag
import app.anima.phone.gen.Connection
import app.anima.phone.gen.GenJob
import app.anima.phone.gen.GenQueue
import app.anima.phone.gen.GenState
import app.anima.phone.gen.ImportState
import app.anima.phone.wildcard.Filled
import app.anima.phone.wildcard.Template
import app.anima.phone.wildcard.WildcardException
import app.anima.phone.wildcard.WildcardName
import app.anima.phone.wildcard.escape
import app.anima.phone.wildcard.stripCommentLines
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

sealed interface CapsState {
    data object Loading : CapsState
    data class Ready(val caps: Capabilities) : CapsState
    data class Error(val message: String) : CapsState
}

/** 생성하기 전에 와일드카드를 받아 펼치는 중. [error]가 있으면 그러다 실패한 것 */
data class Filling(val error: String? = null)

/** 선택 항목인 Kagami-24k 모델 내려받기/복사 상태 */
sealed interface KagamiTransferState {
    data object Idle : KagamiTransferState
    data class Running(val doneBytes: Long, val totalBytes: Long, val downloading: Boolean) : KagamiTransferState
    data class Failed(val message: String) : KagamiTransferState
}

/** 선택 항목인 Kagami-24k 이미지 태그 분석 상태 */
sealed interface KagamiAnalysisState {
    data object Idle : KagamiAnalysisState
    data class Running(val imageUri: Uri) : KagamiAnalysisState
    data class Ready(val imageUri: Uri, val tags: List<KagamiScoredTag>, val elapsedMs: Long) : KagamiAnalysisState
    data class Failed(val message: String) : KagamiAnalysisState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AnimaApplication
    private val controller = app.controller
    private val importer = app.importer
    private val fake = app.backend as? FakeBackend

    val isFake get() = fake != null
    val history = app.history.entries
    val generation: StateFlow<GenState> = controller.state
    val queue: StateFlow<GenQueue> = controller.queue

    /** 지난번에 앱이 종료되며 사라진, 기다리던 그림 수 */
    val lost get() = controller.lost

    /** 그리는 동안 다음에 그릴 것을 적는 중 */
    private val _adding = MutableStateFlow(false)
    val adding = _adding.asStateFlow()
    val models: StateFlow<ImportState> = importer.state

    /** 받다가 만 판마다 더 받을 바이트 */
    val unfinished: StateFlow<Map<String, Long>> = importer.unfinished

    /** 쓴 만큼 요금이 나올 수 있는 연결이라 받을지 물어보는 중 */
    private val _askMetered = MutableStateFlow<Connection?>(null)
    val askMetered = _askMetered.asStateFlow()

    private val _caps = MutableStateFlow<CapsState>(CapsState.Loading)
    val caps = _caps.asStateFlow()

    private val _draft = MutableStateFlow(app.drafts.load())
    val draft = _draft.asStateFlow()

    /** 태그와 와일드카드 이름 자동완성 */
    val suggestions = TagSuggestions(
        app.tags,
        app.wildcards,
        viewModelScope,
        ::rememberWildcard,
        workbench = app.workbench,
        covariance = app.covariance,
        showCovariance = { _showCovariance.value },
        currentPrompt = { _draft.value.prompt },
    )

    private val _showCovariance = MutableStateFlow(app.settings.showCovarianceRecommendations)
    val showCovariance = _showCovariance.asStateFlow()

    private val _showAdvancedTags = MutableStateFlow(app.settings.showAdvancedTags)
    val showAdvancedTags = _showAdvancedTags.asStateFlow()

    private val _translateTags = MutableStateFlow(app.settings.translateTags)
    val translateTags = _translateTags.asStateFlow()

    private val _searchExpandThreshold = MutableStateFlow(app.settings.searchExpandThreshold)
    val searchExpandThreshold = _searchExpandThreshold.asStateFlow()

    private val _autoUncensored = MutableStateFlow(app.settings.autoUncensored)
    val autoUncensored = _autoUncensored.asStateFlow()

    private val _autoExpressionEnabled = MutableStateFlow(app.settings.autoExpressionEnabled)
    val autoExpressionEnabled = _autoExpressionEnabled.asStateFlow()

    private val _expressionEngine = MutableStateFlow<ExpressionEngine?>(null)
    val expressionEngine = _expressionEngine.asStateFlow()

    private val _exprManifest = MutableStateFlow<ExprChibiManifest?>(null)
    val exprManifest = _exprManifest.asStateFlow()

    private val _expressionMixerState = MutableStateFlow(ExpressionMixerState())
    val expressionMixerState = _expressionMixerState.asStateFlow()

    private val _expressionSnapshot = MutableStateFlow<ExpressionSnapshot?>(null)
    val expressionSnapshot = _expressionSnapshot.asStateFlow()
    private var expressionJob: Job? = null

    private val _samplePrompts = MutableStateFlow<List<SamplePrompt>>(emptyList())
    val samplePrompts = _samplePrompts.asStateFlow()

    private val _soundEnabled = MutableStateFlow(app.settings.soundEnabled)
    val soundEnabled = _soundEnabled.asStateFlow()
    private val _soundVolume = MutableStateFlow(app.settings.soundVolume)
    val soundVolume = _soundVolume.asStateFlow()
    private val soundPlayer = UiSoundPlayer(app).apply {
        enabled = app.settings.soundEnabled
        volume = app.settings.soundVolume
    }

    private val _favoriteCharacters = MutableStateFlow(app.settings.favoriteCharacters)
    val favoriteCharacters = _favoriteCharacters.asStateFlow()

    private val _historyCategories = MutableStateFlow(app.settings.historyCategories.sorted())
    val historyCategories = _historyCategories.asStateFlow()

    /** 프롬프트 되돌리기 / 다시 실행 스택 (최대 60단계) */
    private val promptUndoStack = ArrayDeque<String>()
    private val promptRedoStack = ArrayDeque<String>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo = _canRedo.asStateFlow()

    private fun syncUndoRedoState() {
        _canUndo.value = promptUndoStack.isNotEmpty()
        _canRedo.value = promptRedoStack.isNotEmpty()
    }

    /** 카드 뽑기(◇)에서 이미 한 번 뽑힌 태그 정규화 키 집합 (중복 재추첨 방지) */
    private val drawnExcludeNorms = HashSet<String>()

    fun playSound(sound: UiSound) = soundPlayer.play(sound)

    override fun onCleared() {
        soundPlayer.release()
        super.onCleared()
    }

    /** 의존성 태그 자동 포함을 사용자가 끈 부모 태그 정규화 키 집합 (기본 비어 있음 = 모든 의존성 자동 포함 ON) */
    private val _disabledDepParents = MutableStateFlow<Set<String>>(emptySet())
    val disabledDepParents = _disabledDepParents.asStateFlow()

    /** 가장 마지막에 추가한 태그(정규화 키) — 우측 태그 레일에서 초록색 이중 테두리로 강조 */
    private val _lastAddedTagNorm = MutableStateFlow<String?>(null)
    val lastAddedTagNorm = _lastAddedTagNorm.asStateFlow()

    private val _kagamiEnabled = MutableStateFlow(app.settings.kagamiEnabled)
    val kagamiEnabled = _kagamiEnabled.asStateFlow()

    private val _kagamiThreshold = MutableStateFlow(app.settings.kagamiThreshold)
    val kagamiThreshold = _kagamiThreshold.asStateFlow()

    private val _keepModelResident = MutableStateFlow(app.settings.keepModelResident)
    val keepModelResident = _keepModelResident.asStateFlow()

    private val _useNegPip = MutableStateFlow(app.settings.useNegPip)
    val useNegPip = _useNegPip.asStateFlow()

    val deviceRamGb: Int get() = app.settings.displayRamGb
    val isHighRamDevice: Boolean get() = app.settings.isHighRamDevice

    private val _workbenchDict = MutableStateFlow<WorkbenchDictionary?>(null)
    val workbenchDict = _workbenchDict.asStateFlow()

    private val _covarianceReady = MutableStateFlow(false)
    val covarianceReady = _covarianceReady.asStateFlow()

    private val _covarianceEstimates = MutableStateFlow<Map<String, CandidateEstimate>>(emptyMap())
    val covarianceEstimates = _covarianceEstimates.asStateFlow()

    private val _topRecommendations = MutableStateFlow<List<CandidateEstimate>>(emptyList())
    val topRecommendations = _topRecommendations.asStateFlow()

    private val _kagamiInstalled = MutableStateFlow(app.kagamiStore.isReady())
    val kagamiInstalled = _kagamiInstalled.asStateFlow()

    private val _kagamiTransfer = MutableStateFlow<KagamiTransferState>(KagamiTransferState.Idle)
    val kagamiTransfer = _kagamiTransfer.asStateFlow()

    private val _kagamiAnalysis = MutableStateFlow<KagamiAnalysisState>(KagamiAnalysisState.Idle)
    val kagamiAnalysis = _kagamiAnalysis.asStateFlow()

    private val _poseMatcher = MutableStateFlow<PoseDepthMatcher?>(null)
    val poseMatcher = _poseMatcher.asStateFlow()

    private val _poseKeypoints = MutableStateFlow<Map<String, PoseKeypointAnnotation>>(emptyMap())
    val poseKeypoints = _poseKeypoints.asStateFlow()

    private val _showKeypoints = MutableStateFlow(true)
    val showKeypoints = _showKeypoints.asStateFlow()
    fun setShowKeypoints(on: Boolean) { _showKeypoints.value = on }

    private val _customModelImport = MutableStateFlow<KagamiTransferState>(KagamiTransferState.Idle)
    val customModelImport = _customModelImport.asStateFlow()

    private var kagamiTransferJob: Job? = null
    private var kagamiAnalyzeJob: Job? = null
    private var covarianceJob: Job? = null
    private var customModelJob: Job? = null

    val kagamiBinaryAvailable: Boolean get() = app.kagami.binaryAvailable
    val kagamiTotalBytes: Long get() = app.kagamiStore.totalBytes()

    private val _filling = MutableStateFlow<Filling?>(null)
    val filling = _filling.asStateFlow()
    private var fillJob: Job? = null

    private val _promptSearchQuery = MutableStateFlow("")
    val promptSearchQuery = _promptSearchQuery.asStateFlow()
    fun setPromptSearchQuery(query: String) {
        _promptSearchQuery.value = query
        cancelFilling()
    }

    private val _tagKinds = MutableStateFlow<Map<String, Tag.Kind>>(emptyMap())
    val tagKinds = _tagKinds.asStateFlow()
    private var kindResolveJob: Job? = null

    var wakaakaUser by app.settings::wakaakaUser
    suspend fun wildcardList(fresh: Boolean) = app.wildcards.list(fresh)

    private val _scenario = MutableStateFlow(fake?.scenario ?: FakeScenario.NORMAL)
    val scenario = _scenario.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        refreshCapabilities()
        viewModelScope.launch { dropOldReferences() }
        viewModelScope.launch {
            controller.state.collect {
                if (it !is GenState.Running) _adding.value = false // 적던 것은 그대로 생성 화면에 남는다
                when (it) {
                    is GenState.Cancelled -> {
                        say("생성을 취소했습니다")
                        controller.acknowledge()
                    }
                    is GenState.Failed -> {
                        if (it.code == ErrorCode.MODEL_MISSING || it.code == ErrorCode.UNSUPPORTED_DEVICE) refreshCapabilities()
                    }
                    is GenState.Done -> queue.value.failed.let { n -> if (n > 0) say("${n}장은 만들지 못했습니다") }
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            importer.state.collect {
                when (it) {
                    is ImportState.Cancelled -> {
                        say(
                            if (!it.downloading) "모델 넣기를 멈췄습니다. 다음에 남은 것부터 이어집니다."
                            else "모델 받기를 멈췄습니다. 받은 만큼은 남아 있습니다.",
                        )
                        importer.acknowledge()
                        refreshCapabilities()
                    }
                    is ImportState.Done -> refreshCapabilities()
                    is ImportState.Failed -> {
                        // 받는 동안 다른 판을 골랐으면 그림 자리에는 이 실패가 나오지 않는다.
                        if (readyCaps()?.chosen(_draft.value)?.id != it.modelId) say("${it.title}. ${it.message}")
                        refreshCapabilities()
                    }
                    else -> Unit
                }
            }
        }
    }

    /** 고른 판을 넣는다. */
    fun importModels(folder: Uri) {
        val model = readyCaps()?.chosen(_draft.value) ?: return
        controller.acknowledge()
        importer.start(folder, model.id)
    }

    /** 고른 판 받기를 시작했으면 true. 연결이 없으면 알리고, 쓴 만큼 요금이 나올 수 있으면 [askMetered]로 먼저 묻는다. */
    fun download(allowMetered: Boolean = false): Boolean {
        _askMetered.value = null
        val model = readyCaps()?.chosen(_draft.value) ?: return false
        val connection = Connection.now(app)
        when {
            connection == Connection.NONE -> say("인터넷에 연결돼 있지 않습니다. 연결한 뒤 다시 누르세요.")
            connection.metered && !allowMetered -> _askMetered.value = connection
            else -> {
                controller.acknowledge()
                importer.download(model.id, allowMetered)
                return true
            }
        }
        return false
    }
    fun declineMetered() { _askMetered.value = null }
    fun cancelImport() = importer.cancel()
    fun dismissImport() = importer.acknowledge()

    fun deleteModel(model: ModelChoice) {
        viewModelScope.launch {
            if (!app.backend.deleteModel(model.id)) return@launch say("그림을 그리거나 모델을 받는 중에는 지울 수 없습니다")
            importer.forget(model.id)
            importer.acknowledge()
            edit { if (it.modelId == model.id) it.copy(modelId = null) else it } // 남은 판이 있으면 그것을 쓴다
            say("${model.label} 모델을 지웠습니다")
            refreshCapabilities()
        }
    }

    fun refreshCapabilities() {
        viewModelScope.launch {
            _caps.value = try {
                val caps = app.backend.capabilities()
                edit { it.fitTo(caps) }
                CapsState.Ready(caps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AnimaUi", "capabilities 실패", e)
                CapsState.Error(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** 저장해 둔 입력이 지금 백엔드가 되는 범위를 벗어나면 맞춘다. */
    private fun Draft.fitTo(caps: Capabilities) = copy(
        size = size.takeIf { it in caps.sizes } ?: caps.sizes.firstOrNull(),
        planId = planId.takeIf { id -> caps.plans.any { it.id == id } } ?: caps.plans.firstOrNull()?.id,
        modelId = modelId.takeIf { id -> caps.choices.any { it.id == id } },
        references = references.map { r ->
            if (caps.refModes.isEmpty() || caps.refModes.any { it.id == r.mode }) r else r.copy(mode = caps.refModes.first().id)
        },
    )

    private fun edit(change: (Draft) -> Draft) {
        val next = change(_draft.value)
        if (next == _draft.value) return
        cancelFilling() // 받는 동안 고치면 고친 것과 다른 그림이 나온다
        _draft.value = next
        app.drafts.save(next)
    }

    fun setPrompt(text: String, recordUndo: Boolean = true) {
        val prev = _draft.value.prompt
        if (recordUndo && text != prev) {
            promptUndoStack.addLast(prev)
            while (promptUndoStack.size > MAX_UNDO_STEPS) promptUndoStack.removeFirst()
            promptRedoStack.clear()
            syncUndoRedoState()
        }
        edit { it.copy(prompt = text) }
        val present = WorkbenchDictionary.parseNormalizedTags(text).toSet()
        if (present.isEmpty()) drawnExcludeNorms.clear()
        val last = _lastAddedTagNorm.value
        if (last != null && last !in present) {
            _lastAddedTagNorm.value = null
        }
        if (_workbenchDict.value != null || _covarianceReady.value) recomputeCovariance()
        recomputeExpression()
        resolvePromptTagKinds(text)
    }

    fun undoPrompt() {
        if (promptUndoStack.isEmpty()) return
        val cur = _draft.value.prompt
        val prev = promptUndoStack.removeLast()
        promptRedoStack.addLast(cur)
        syncUndoRedoState()
        playSound(UiSound.CANCEL)
        setPrompt(prev, recordUndo = false)
    }

    fun redoPrompt() {
        if (promptRedoStack.isEmpty()) return
        val cur = _draft.value.prompt
        val next = promptRedoStack.removeLast()
        promptUndoStack.addLast(cur)
        syncUndoRedoState()
        playSound(UiSound.SELECT)
        setPrompt(next, recordUndo = false)
    }

    fun clearPromptWithSound() {
        if (_draft.value.prompt.isEmpty()) return
        playSound(UiSound.CANCEL)
        setPrompt("")
    }

    private fun resolvePromptTagKinds(prompt: String) {
        val tokens = WorkbenchDictionary.splitPromptTokens(prompt)
        val known = _tagKinds.value
        val dict = _workbenchDict.value
        val unknown = tokens.map { WorkbenchDictionary.canonicalNorm(it.removePrefix("@")) }
            .filter { it.isNotEmpty() && it !in known && (dict == null || dict.find(it) == null) }
            .distinct()
        if (unknown.isEmpty()) return
        kindResolveJob?.cancel()
        kindResolveJob = viewModelScope.launch {
            val found = app.tags.findKinds(unknown)
            if (found.isNotEmpty()) {
                val merged = _tagKinds.value + found
                _tagKinds.value = merged
                if (found.values.any { it == Tag.Kind.CHARACTER }) {
                    val cur = _draft.value.prompt
                    val sorted = _workbenchDict.value?.sortPromptByCategory(cur, merged)
                    if (sorted != null && sorted != cur) {
                        edit { it.copy(prompt = sorted) }
                    }
                }
            }
        }
    }
    fun setNegativePrompt(text: String) = edit { it.copy(negativePrompt = text) }

    fun setShowCovariance(on: Boolean) {
        app.settings.showCovarianceRecommendations = on
        _showCovariance.value = on
        if (on) ensureWorkbenchLoaded() else {
            _covarianceEstimates.value = emptyMap()
            _topRecommendations.value = emptyList()
        }
    }

    fun setShowAdvancedTags(on: Boolean) {
        app.settings.showAdvancedTags = on
        _showAdvancedTags.value = on
        if (_covarianceReady.value) recomputeCovariance()
    }

    fun setTranslateTags(on: Boolean) {
        app.settings.translateTags = on
        _translateTags.value = on
        recomputeExpression()
    }

    fun setSearchExpandThreshold(threshold: Int) {
        val clamped = threshold.coerceIn(0, 20)
        app.settings.searchExpandThreshold = clamped
        _searchExpandThreshold.value = clamped
    }

    fun setAutoUncensored(on: Boolean) {
        app.settings.autoUncensored = on
        _autoUncensored.value = on
    }

    fun setAutoExpressionEnabled(on: Boolean) {
        app.settings.autoExpressionEnabled = on
        _autoExpressionEnabled.value = on
        playSound(if (on) UiSound.SELECT else UiSound.CANCEL)
        _expressionMixerState.value = if (on) {
            _expressionMixerState.value.copy(
                moodAutoMode = true,
                autoMoodChoice = null,
                autoPairChoice = null,
                mutedSlots = emptySet(),
                mutedAutoEffects = emptySet(),
            )
        } else {
            _expressionMixerState.value.copy(autoPairChoice = null)
        }
        recomputeExpression()
    }

    suspend fun loadExprLayerBitmap(pakKey: String, maxSide: Int = 512): Bitmap? =
        app.exprChibiPak.loadBitmap(pakKey, maxSide = maxSide)

    fun recomputeExpression() {
        expressionJob?.cancel()
        val prompt = _draft.value.prompt
        val autoOn = _autoExpressionEnabled.value
        val mixer = _expressionMixerState.value
        val translate = _translateTags.value
        val defaultBlush = app.settings.autoExpressionDefaultBlush
        expressionJob = viewModelScope.launch {
            val engine = _expressionEngine.value ?: app.expressionStore.loadEngine()?.also { _expressionEngine.value = it } ?: return@launch
            if (_exprManifest.value == null) app.expressionStore.loadManifest()?.let { _exprManifest.value = it }
            val dict = _workbenchDict.value ?: app.workbench.peek() ?: app.workbench.load()?.also { _workbenchDict.value = it }
            val cov = app.covariance.peek() ?: app.covariance.load()?.also { _covarianceReady.value = true }
            val snap = kotlinx.coroutines.withContext(Dispatchers.Default) {
                engine.computeSnapshot(
                    prompt = prompt,
                    mixerState = mixer,
                    autoExprEnabled = autoOn,
                    covariance = cov,
                    dict = dict,
                    translateTags = translate,
                    defaultBlush = defaultBlush,
                )
            }
            _expressionSnapshot.value = snap
        }
    }

    private fun updatePromptTags(removeNorms: Set<String> = emptySet(), addTags: List<String> = emptyList()) {
        val dict = _workbenchDict.value
        val tokens = WorkbenchDictionary.splitPromptTokens(_draft.value.prompt).toMutableList()
        if (removeNorms.isNotEmpty()) {
            tokens.removeAll { WorkbenchDictionary.canonicalNorm(it.removePrefix("@")) in removeNorms }
        }
        val existing = tokens.mapTo(HashSet()) { WorkbenchDictionary.canonicalNorm(it.removePrefix("@")) }
        for (tag in addTags) {
            val nt = WorkbenchDictionary.canonicalNorm(tag)
            if (nt.isNotEmpty() && existing.add(nt)) {
                tokens.add(tag)
            }
        }
        val joined = tokens.joinToString(", ")
        val sorted = dict?.sortPromptByCategory(joined, _tagKinds.value) ?: joined
        setPrompt(sorted)
    }

    fun pickTopExpressionMood(tag: String) {
        val engine = _expressionEngine.value ?: return
        val n = ExpressionEngine.norm(tag)
        if (n !in engine.moodSet) return
        val snap = _expressionSnapshot.value
        playSound(UiSound.SELECT)
        if (_autoExpressionEnabled.value && snap?.userMood == null) {
            _expressionMixerState.value = _expressionMixerState.value.copy(
                moodAutoMode = true,
                autoMoodChoice = n,
                autoPairChoice = null,
                mutedSlots = _expressionMixerState.value.mutedSlots - "mood",
            )
            recomputeExpression()
        } else {
            _expressionMixerState.value = _expressionMixerState.value.copy(
                moodAutoMode = false,
                autoMoodChoice = null,
                autoPairChoice = null,
                mutedSlots = _expressionMixerState.value.mutedSlots - "mood",
                mutedAutoEffects = emptySet(),
            )
            updatePromptTags(removeNorms = engine.moodSet - n, addTags = listOf(n))
        }
    }

    fun setExpressionMoodTag(tag: String?) {
        val engine = _expressionEngine.value ?: return
        val n = tag?.let(ExpressionEngine::norm)?.takeIf { it.isNotEmpty() }
        playSound(if (n != null) UiSound.SELECT else UiSound.CANCEL)
        _expressionMixerState.value = _expressionMixerState.value.copy(
            moodAutoMode = n == null,
            autoMoodChoice = null,
            autoPairChoice = null,
            mutedSlots = _expressionMixerState.value.mutedSlots - "mood",
            mutedAutoEffects = emptySet(),
        )
        updatePromptTags(
            removeNorms = if (n != null) engine.moodSet - n else engine.moodSet,
            addTags = if (n != null) listOf(n) else emptyList(),
        )
    }

    fun selectExpressionEye(nextVal: String?) {
        val engine = _expressionEngine.value ?: return
        val next = when {
            nextVal == null -> null
            nextVal == ExpressionEngine.NORMAL_NONE -> ExpressionEngine.NORMAL_NONE
            else -> ExpressionEngine.norm(nextVal)
        }
        playSound(if (next != null && next != ExpressionEngine.NORMAL_NONE) UiSound.SELECT else UiSound.CANCEL)
        val remove = HashSet<String>(engine.eyeSet)
        if (next != null && next != ExpressionEngine.NORMAL_NONE) {
            remove.remove(next)
            if (next in ExpressionEngine.CLOSED_EYE_TAGS) remove.addAll(ExpressionEngine.EYE_FX_TAGS)
        }
        val nextMuted = if (next == ExpressionEngine.NORMAL_NONE) {
            _expressionMixerState.value.mutedSlots + "eye"
        } else {
            _expressionMixerState.value.mutedSlots - "eye"
        }
        _expressionMixerState.value = _expressionMixerState.value.copy(
            eyeOverride = if (next == ExpressionEngine.NORMAL_NONE) ExpressionEngine.NORMAL_NONE else null,
            autoPairChoice = null,
            mutedSlots = nextMuted,
        )
        updatePromptTags(
            removeNorms = remove,
            addTags = if (next != null && next != ExpressionEngine.NORMAL_NONE) listOf(next) else emptyList(),
        )
    }

    fun stepExpressionEye(delta: Int) {
        val engine = _expressionEngine.value ?: return
        val snap = _expressionSnapshot.value ?: return
        val ranked = engine.rankEyes(snap.effMood, snap.userMouth ?: _expressionMixerState.value.mouthOverride, snap.contextTags)
            .filter { !it.blocked }
            .map { it.tag }
        val seq = listOf(ExpressionEngine.NORMAL_NONE) + ranked
        val cur = snap.userEye ?: _expressionMixerState.value.eyeOverride ?: snap.finalEye ?: ExpressionEngine.NORMAL_NONE
        val curIdx = seq.indexOf(cur).coerceAtLeast(0)
        val next = seq[(curIdx + delta + seq.size) % seq.size]
        selectExpressionEye(next)
    }

    fun selectExpressionMouth(nextVal: String?) {
        val engine = _expressionEngine.value ?: return
        val next = when {
            nextVal == null -> null
            nextVal == ExpressionEngine.NORMAL_NONE -> ExpressionEngine.NORMAL_NONE
            else -> ExpressionEngine.norm(nextVal)
        }
        playSound(if (next != null && next != ExpressionEngine.NORMAL_NONE) UiSound.SELECT else UiSound.CANCEL)
        val remove = HashSet<String>(engine.mouthSet)
        if (next != null && next != ExpressionEngine.NORMAL_NONE) remove.remove(next)
        val nextMuted = if (next == ExpressionEngine.NORMAL_NONE) {
            _expressionMixerState.value.mutedSlots + "mouth"
        } else {
            _expressionMixerState.value.mutedSlots - "mouth"
        }
        _expressionMixerState.value = _expressionMixerState.value.copy(
            mouthOverride = if (next == ExpressionEngine.NORMAL_NONE) ExpressionEngine.NORMAL_NONE else null,
            autoPairChoice = null,
            mutedSlots = nextMuted,
        )
        updatePromptTags(
            removeNorms = remove,
            addTags = if (next != null && next != ExpressionEngine.NORMAL_NONE) listOf(next) else emptyList(),
        )
    }

    fun stepExpressionMouth(delta: Int) {
        val engine = _expressionEngine.value ?: return
        val snap = _expressionSnapshot.value ?: return
        val ranked = engine.rankMouths(snap.effMood, snap.userEye ?: _expressionMixerState.value.eyeOverride, snap.contextTags)
            .filter { !it.blocked }
            .map { it.tag }
        val seq = listOf(ExpressionEngine.NORMAL_NONE) + ranked
        val cur = snap.userMouth ?: _expressionMixerState.value.mouthOverride ?: snap.finalMouth ?: ExpressionEngine.NORMAL_NONE
        val curIdx = seq.indexOf(cur).coerceAtLeast(0)
        val next = seq[(curIdx + delta + seq.size) % seq.size]
        selectExpressionMouth(next)
    }

    fun applyExpressionPair(eye: String, mouth: String) {
        val engine = _expressionEngine.value ?: return
        val snap = _expressionSnapshot.value
        val ne = if (eye == ExpressionEngine.NORMAL_NONE) ExpressionEngine.NORMAL_NONE else ExpressionEngine.norm(eye)
        val nm = if (mouth == ExpressionEngine.NORMAL_NONE) ExpressionEngine.NORMAL_NONE else ExpressionEngine.norm(mouth)
        playSound(UiSound.SELECT)

        if (_autoExpressionEnabled.value) {
            val curChoice = _expressionMixerState.value.autoPairChoice
            val isSame = curChoice != null && curChoice.first == ne && curChoice.second == nm
            _expressionMixerState.value = _expressionMixerState.value.copy(
                eyeOverride = null,
                mouthOverride = null,
                browOverride = null,
                mutedSlots = _expressionMixerState.value.mutedSlots - setOf("eye", "mouth"),
                autoPairChoice = if (isSame) null else (ne to nm),
            )
            val remove = HashSet<String>(engine.eyeSet + engine.mouthSet)
            if (ne in ExpressionEngine.CLOSED_EYE_TAGS) remove.addAll(ExpressionEngine.EYE_FX_TAGS)
            updatePromptTags(removeNorms = remove)
            return
        }

        val curEye = snap?.userEye ?: _expressionMixerState.value.eyeOverride
        val curMouth = snap?.userMouth ?: _expressionMixerState.value.mouthOverride
        val isAlreadySame = (curEye == ne || (ne == ExpressionEngine.NORMAL_NONE && curEye == null)) && curMouth == nm
        if (isAlreadySame) {
            val remove = buildSet {
                if (ne != ExpressionEngine.NORMAL_NONE) add(ne)
                if (nm != ExpressionEngine.NORMAL_NONE) add(nm)
            }
            _expressionMixerState.value = _expressionMixerState.value.copy(eyeOverride = null, mouthOverride = null)
            updatePromptTags(removeNorms = remove)
        } else {
            val remove = HashSet<String>(engine.eyeSet + engine.mouthSet)
            if (ne in ExpressionEngine.CLOSED_EYE_TAGS) remove.addAll(ExpressionEngine.EYE_FX_TAGS)
            val adds = ArrayList<String>(3)
            val targetMood = snap?.userMood ?: snap?.effMood
            if (targetMood != null && snap?.userMood == null) {
                remove.addAll(engine.moodSet - targetMood)
                adds.add(targetMood)
            }
            if (ne != ExpressionEngine.NORMAL_NONE) {
                remove.remove(ne)
                adds.add(ne)
            }
            if (nm != ExpressionEngine.NORMAL_NONE) {
                remove.remove(nm)
                adds.add(nm)
            }
            _expressionMixerState.value = _expressionMixerState.value.copy(
                eyeOverride = if (ne == ExpressionEngine.NORMAL_NONE) ExpressionEngine.NORMAL_NONE else null,
                mouthOverride = if (nm == ExpressionEngine.NORMAL_NONE) ExpressionEngine.NORMAL_NONE else null,
                browOverride = null,
            )
            updatePromptTags(removeNorms = remove, addTags = adds)
        }
    }

    fun setExpressionEffectGroup(groupKey: String, nextTag: String?) {
        val engine = _expressionEngine.value ?: return
        val next = nextTag?.let(ExpressionEngine::norm)?.takeIf { it.isNotEmpty() }
        val groupTags = engine.effectGroups[groupKey].orEmpty()
        playSound(if (next != null) UiSound.SELECT else UiSound.CANCEL)
        val remove = groupTags.filter { it != next }.toSet()
        val nextMuted = (_expressionMixerState.value.mutedAutoEffects + remove) - setOfNotNull(next)
        _expressionMixerState.value = _expressionMixerState.value.copy(mutedAutoEffects = nextMuted)
        updatePromptTags(removeNorms = remove, addTags = listOfNotNull(next))
    }

    fun toggleExpressionExtraEffect(tag: String) {
        val engine = _expressionEngine.value ?: return
        val n = ExpressionEngine.norm(tag)
        val selectedNorms = WorkbenchDictionary.parseNormalizedTags(_draft.value.prompt).toSet()
        val turningOn = n !in selectedNorms
        playSound(if (turningOn) UiSound.SELECT else UiSound.CANCEL)
        val remove = HashSet<String>()
        val nextMuted = _expressionMixerState.value.mutedAutoEffects.toMutableSet()
        var nextEyeOverride = _expressionMixerState.value.eyeOverride
        val gKey = engine.effectGroupByTag[n]
        if (turningOn && gKey != null && gKey in ExpressionEngine.EXCLUSIVE_EFFECT_GROUPS) {
            for (other in engine.effectGroups[gKey].orEmpty()) {
                if (other != n) {
                    remove.add(other)
                    nextMuted.add(other)
                }
            }
        }
        if (turningOn && n in ExpressionEngine.EYE_FX_TAGS) {
            val effEye = _expressionSnapshot.value?.finalEye
            if (effEye != null && effEye in ExpressionEngine.CLOSED_EYE_TAGS) {
                remove.addAll(engine.eyeSet)
                nextEyeOverride = ExpressionEngine.NORMAL_NONE
            }
        }
        if (turningOn) nextMuted.remove(n) else {
            remove.add(n)
            nextMuted.add(n)
        }
        _expressionMixerState.value = _expressionMixerState.value.copy(
            eyeOverride = nextEyeOverride,
            mutedAutoEffects = nextMuted,
        )
        updatePromptTags(removeNorms = remove, addTags = if (turningOn) listOf(n) else emptyList())
    }

    fun dismissAutoExpressionTag(tag: String) {
        val engine = _expressionEngine.value ?: return
        val n = ExpressionEngine.norm(tag)
        if (n.isEmpty()) return
        playSound(UiSound.CANCEL)
        val cur = _expressionMixerState.value
        val next = when {
            n in engine.moodSet -> cur.copy(mutedSlots = cur.mutedSlots + "mood")
            n in engine.eyeSet -> cur.copy(mutedSlots = cur.mutedSlots + "eye", eyeOverride = ExpressionEngine.NORMAL_NONE)
            n in engine.mouthSet -> cur.copy(mutedSlots = cur.mutedSlots + "mouth", mouthOverride = ExpressionEngine.NORMAL_NONE)
            n in engine.allEffectTags -> {
                val gKey = engine.effectGroupByTag[n]
                val extra = if (gKey != null && gKey in ExpressionEngine.EXCLUSIVE_EFFECT_GROUPS) {
                    engine.effectGroups[gKey].orEmpty().toSet()
                } else {
                    setOf(n)
                }
                cur.copy(mutedAutoEffects = cur.mutedAutoEffects + extra)
            }
            else -> cur.copy(mutedAutoEffects = cur.mutedAutoEffects + n)
        }
        _expressionMixerState.value = next
        recomputeExpression()
    }

    fun clearExpressionMixer() {
        val engine = _expressionEngine.value ?: return
        playSound(UiSound.CANCEL)
        val remove = HashSet<String>().apply {
            addAll(engine.moodSet)
            addAll(engine.eyeSet)
            addAll(engine.mouthSet)
            addAll(ExpressionEngine.BROW_TAG_TO_ID.keys)
            addAll(engine.allEffectTags)
        }
        _expressionMixerState.value = ExpressionMixerState()
        updatePromptTags(removeNorms = remove)
    }

    fun ensureSamplesLoaded() {
        if (_samplePrompts.value.isNotEmpty()) return
        app.samplePrompts.peek()?.let {
            _samplePrompts.value = it
            return
        }
        viewModelScope.launch {
            _samplePrompts.value = app.samplePrompts.load()
        }
    }

    /**
     * 워크벤치 기본제공/사용자 샘플 프롬프트를 적용(교체 또는 추가)한다.
     * 기존 프롬프트의 캐릭터 태그와 인물 나이 태그는 변경하지 않고 계속 유지한다.
     */
    fun applySamplePrompt(sample: SamplePrompt, replace: Boolean) {
        val dict = _workbenchDict.value ?: app.workbench.peek()
        val kinds = _tagKinds.value
        val favChars = _favoriteCharacters.value
        val existing = WorkbenchDictionary.splitPromptTokens(_draft.value.prompt)

        fun isCharacterToken(tok: String): Boolean {
            val norm = WorkbenchDictionary.canonicalNorm(tok.removePrefix("@"))
            return kinds[norm] == Tag.Kind.CHARACTER || norm in favChars
        }

        val preservedChars = existing.filter(::isCharacterToken)
        val preservedAges = existing.filter { WorkbenchDictionary.isPersonAgeTag(it, dict) }
        val hasPreservedAge = preservedAges.isNotEmpty()

        val combined = ArrayList<String>(existing.size + sample.tags.size)
        val seenNorms = HashSet<String>()
        fun push(tok: String) {
            val norm = WorkbenchDictionary.canonicalNorm(tok.removePrefix("@"))
            if (norm.isNotEmpty() && seenNorms.add(norm)) combined.add(tok)
        }

        if (replace) {
            _disabledDepParents.value = emptySet()
            for (tok in preservedChars) push(tok)
            for (tok in preservedAges) push(tok)
            for (tag in sample.tags) {
                if (hasPreservedAge && WorkbenchDictionary.isPersonAgeTag(tag, dict)) continue
                push(tag)
            }
            val collapsed = WorkbenchDictionary.collapseImpliedDependencies(combined.joinToString(", "), dict)
            val sorted = dict?.sortPromptByCategory(collapsed, kinds) ?: collapsed
            setPrompt(sorted)
            playSound(UiSound.ACTION)
            say("샘플 '${sample.name}' 적용")
        } else {
            for (tok in existing) push(tok)
            for (tag in sample.tags) {
                if (hasPreservedAge && WorkbenchDictionary.isPersonAgeTag(tag, dict)) continue
                push(tag)
            }
            val collapsed = WorkbenchDictionary.collapseImpliedDependencies(combined.joinToString(", "), dict)
            val sorted = dict?.sortPromptByCategory(collapsed, kinds) ?: collapsed
            setPrompt(sorted)
            playSound(UiSound.SELECT)
            say("샘플 '${sample.name}' 추가")
        }
    }

    /** 현재 프롬프트를 새 샘플(와일드카드) 항목으로 저장한다. */
    fun addCurrentPromptAsSample(name: String, categoryKey: String) {
        val tokens = WorkbenchDictionary.splitPromptTokens(_draft.value.prompt)
        if (tokens.isEmpty()) {
            playSound(UiSound.WARNING)
            say("추가할 프롬프트 태그가 없습니다")
            return
        }
        val cleanName = name.trim().ifEmpty { tokens.take(3).joinToString(" + ") }
        viewModelScope.launch {
            _samplePrompts.value = app.samplePrompts.addSample(cleanName, categoryKey, tokens)
            playSound(UiSound.ACTION)
            say("샘플 '$cleanName' 추가됨")
        }
    }

    /** 샘플(와일드카드) 항목을 삭제한다. */
    fun deleteSamplePrompt(sample: SamplePrompt) {
        viewModelScope.launch {
            _samplePrompts.value = app.samplePrompts.deleteSample(sample.id)
            playSound(UiSound.CANCEL)
            say("샘플 '${sample.name}' 삭제됨")
        }
    }

    /**
     * 직접 입력 시도한 문자열에서 모든 사전(워크벤치 769 + Danbooru tags.tsv + WD 12만 분류표 + 표정 사전)에
     * 존재하지 않는 태그 목록을 반환한다. 주석(#) · 와일드카드({a|b}, ${...}) 문법은 검사에서 제외한다.
     */
    suspend fun findUnknownTags(rawText: String): List<String> = withContext(Dispatchers.Default) {
        val tokens = WorkbenchDictionary.splitPromptTokens(rawText)
            .filterNot { tok ->
                tok.startsWith("#") ||
                    tok.contains("{") ||
                    tok.contains("}") ||
                    tok.contains("\${")
            }
        if (tokens.isEmpty()) return@withContext emptyList()

        val dict = _workbenchDict.value ?: app.workbench.load()
        val exprEngine = _expressionEngine.value ?: app.expressionStore.peekEngine()
        val taxonomy = app.kagami.loadTaxonomy()

        val candidates = ArrayList<Pair<String, String>>() // (rawToken, canonicalNorm)
        for (tok in tokens) {
            val stripped = tok.removePrefix("@").trim()
            val norm = WorkbenchDictionary.canonicalNorm(stripped)
            if (norm.isEmpty()) continue
            if (dict?.find(stripped) != null) continue
            if (norm in taxonomy) continue
            if (exprEngine != null && (norm in exprEngine.moodSet || norm in exprEngine.eyeSet || norm in exprEngine.mouthSet || norm in exprEngine.allEffectTags)) continue
            candidates.add(tok to norm)
        }
        if (candidates.isEmpty()) return@withContext emptyList()

        val knownInTagsTsv = app.tags.findKinds(candidates.map { it.second }).keys
        candidates.filter { (_, norm) -> norm !in knownInTagsTsv }.map { it.first }.distinct()
    }

    fun setSoundEnabled(on: Boolean) {
        app.settings.soundEnabled = on
        _soundEnabled.value = on
        soundPlayer.enabled = on
        if (on) soundPlayer.play(UiSound.SELECT)
    }

    fun setSoundVolume(vol: Float, preview: Boolean = true) {
        val clamped = vol.coerceIn(0f, 1f)
        app.settings.soundVolume = clamped
        _soundVolume.value = clamped
        soundPlayer.volume = clamped
        if (preview && _soundEnabled.value && clamped > 0.01f) {
            soundPlayer.play(UiSound.SELECT)
        }
    }

    /** 캐릭터 태그 즐겨찾기(★)를 토글한다. */
    fun toggleFavoriteCharacter(rawName: String) {
        val norm = WorkbenchDictionary.canonicalNorm(rawName.removePrefix("@"))
        if (norm.isEmpty()) return
        val cur = _favoriteCharacters.value
        val added = norm !in cur
        val next = if (added) cur + norm else cur - norm
        app.settings.favoriteCharacters = next
        _favoriteCharacters.value = next
        playSound(if (added) UiSound.SELECT else UiSound.CANCEL)
    }

    suspend fun loadFavoriteCharacterTags(): List<Tag> {
        val favs = _favoriteCharacters.value
        if (favs.isEmpty()) return emptyList()
        val found = app.tags.findTags(favs)
        val byNorm = found.associateBy { WorkbenchDictionary.canonicalNorm(it.name) }
        return favs.map { norm ->
            byNorm[norm] ?: Tag(norm, Tag.Kind.CHARACTER, 0, emptyList())
        }.sortedByDescending { it.count }
    }

    /**
     * 카드 뽑기(◇): 워크벤치의 리프트 확률분포(ChooseWeighted) 방식으로
     * 현재 프롬프트 기준 추천 배율(combinedLift)에 비례하는 확률 가중 추첨으로 새 태그 1개를 추가한다.
     * 비어 있는 카테고리(서브그룹)는 2배 가중치를 부여하고, 이미 뽑혔거나 프롬프트에 있는 태그는 제외한다.
     */
    fun drawRandomTopRecommendation() {
        viewModelScope.launch {
            val dict = _workbenchDict.value ?: app.workbench.load()?.also { _workbenchDict.value = it }
            val cov = app.covariance.peek() ?: app.covariance.load()?.also { _covarianceReady.value = true }
            if (cov == null) {
                playSound(UiSound.WARNING)
                say("추천 데이터를 불러오는 중입니다")
                return@launch
            }
            val prompt = _draft.value.prompt
            val rawSeeds = WorkbenchDictionary.parseNormalizedTags(prompt)
            val presentSet = rawSeeds.toSet()
            val occupiedGroups = rawSeeds.mapNotNull { dict?.find(it)?.subgroupKey }.toSet()
            val seeds = if (rawSeeds.isEmpty()) listOf("1girl") else rawSeeds
            val recs = cov.recommend(
                promptTags = seeds,
                dictionary = dict,
                includeAdvanced = _showAdvancedTags.value,
                categoryId = null,
                includeInUse = false,
                sortBy = RecommendationSort.LIFT,
                limit = 80,
            ).filter { est ->
                val n = WorkbenchDictionary.canonicalNorm(est.tag)
                n !in presentSet && n !in drawnExcludeNorms && est.combinedLift >= 0.75
            }
            if (recs.isEmpty()) {
                playSound(UiSound.WARNING)
                say("더 이상 뽑을 새 추천 태그가 없습니다")
                return@launch
            }
            val pool = recs.take(12).map { est ->
                val meta = dict?.find(est.tag)
                val emptyBonus = if (meta != null && meta.subgroupKey !in occupiedGroups) 2.0 else 1.0
                val weight = (est.combinedLift * emptyBonus).coerceAtLeast(0.1)
                est to weight
            }
            val totalWeight = pool.sumOf { it.second }
            var cursor = Random.nextDouble() * totalWeight
            var picked = pool.last().first
            for ((est, w) in pool) {
                cursor -= w
                if (cursor <= 0.0) {
                    picked = est
                    break
                }
            }
            val pickedNorm = WorkbenchDictionary.canonicalNorm(picked.tag)
            drawnExcludeNorms.add(pickedNorm)
            val meta = dict?.find(picked.tag)
            if (meta != null) {
                toggleWorkbenchTag(meta)
            } else {
                toggleRawPromptTag(picked.tag)
            }
        }
    }

    fun isDependencyEnabled(tag: String): Boolean =
        WorkbenchDictionary.canonicalNorm(tag) !in _disabledDepParents.value

    /** 워크벤치 방식: 의존+를 눌러 해당 태그의 의존성 자동 추가를 끄거나(회색) 다시 켠다. */
    fun toggleTagDependencies(item: WorkbenchTag) {
        if (item.dependencies.isEmpty()) return
        val key = WorkbenchDictionary.canonicalNorm(item.tag)
        val currentlyDisabled = key in _disabledDepParents.value
        val nextDisabled = if (currentlyDisabled) _disabledDepParents.value - key else _disabledDepParents.value + key
        _disabledDepParents.value = nextDisabled
        playSound(if (currentlyDisabled) UiSound.SELECT else UiSound.CANCEL)
        // 혹시 기존 프롬프트에 수동/이전 방식으로 의존 태그가 직접 들어가 있었으면 비활성화 시 함께 정리한다.
        if (!currentlyDisabled) {
            val dict = _workbenchDict.value
            val curPrompt = _draft.value.prompt
            if (WorkbenchDictionary.hasTag(curPrompt, item)) {
                val cleaned = WorkbenchDictionary.removeDependenciesInPrompt(curPrompt, item, dict, nextDisabled)
                if (cleaned != curPrompt) setPrompt(dict?.sortPromptByCategory(cleaned, _tagKinds.value) ?: cleaned)
            }
        }
    }

    suspend fun searchCharacters(query: String, limit: Int = 60): List<Tag> =
        app.tags.searchCharacters(query, limit)

    fun setKagamiEnabled(on: Boolean) {
        app.settings.kagamiEnabled = on
        _kagamiEnabled.value = on
        if (on) _kagamiInstalled.value = app.kagamiStore.isReady()
    }

    fun setKagamiThreshold(value: Float) {
        val clamped = value.coerceIn(KagamiTagger.MIN_THRESHOLD, 0.95f)
        app.settings.kagamiThreshold = clamped
        _kagamiThreshold.value = clamped
    }

    fun setKeepModelResident(on: Boolean) {
        app.settings.keepModelResident = on
        _keepModelResident.value = on
        if (!on) releaseResidentEngineMemory(silent = true)
    }

    fun setUseNegPip(on: Boolean) {
        app.settings.useNegPip = on
        _useNegPip.value = on
    }

    fun releaseResidentEngineMemory(silent: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val wasActive = app.backend.isResidentActive()
            app.backend.releaseResidentMemory()
            if (!silent) {
                say(if (wasActive) "상주 NPU 모델 메모리를 해제했습니다" else "현재 상주 중인 모델이 없습니다")
            }
        }
    }

    /** Workbench 태그 사전과 공분산 행렬을 메모리에 올리고 현재 프롬프트 기준 점수를 계산한다. */
    fun ensureWorkbenchLoaded() {
        viewModelScope.launch {
            if (_poseMatcher.value == null) app.poseDepth.load()?.let { _poseMatcher.value = it }
            if (_poseKeypoints.value.isEmpty()) app.poseKeypoints.load().takeIf { it.isNotEmpty() }?.let { _poseKeypoints.value = it }
            val dict = _workbenchDict.value ?: app.workbench.load()?.also { _workbenchDict.value = it }
            if (_showCovariance.value && app.covariance.peek() == null) {
                app.covariance.load()?.let { _covarianceReady.value = true }
            } else if (app.covariance.peek() != null) {
                _covarianceReady.value = true
            }
            if (dict != null || app.covariance.peek() != null) recomputeCovariance()
            recomputeExpression()
            resolvePromptTagKinds(_draft.value.prompt)
        }
    }

    fun recomputeCovariance() {
        covarianceJob?.cancel()
        if (!_showCovariance.value) {
            _covarianceEstimates.value = emptyMap()
            _topRecommendations.value = emptyList()
            return
        }
        val prompt = _draft.value.prompt
        val includeAdv = _showAdvancedTags.value
        covarianceJob = viewModelScope.launch {
            val dict = _workbenchDict.value ?: app.workbench.load()?.also { _workbenchDict.value = it }
            val cov = app.covariance.peek() ?: app.covariance.load()?.also { _covarianceReady.value = true } ?: return@launch
            val seeds = WorkbenchDictionary.parseNormalizedTags(prompt)
            val estMap = cov.estimateMap(seeds, dict)
            val top = cov.recommend(
                promptTags = seeds,
                dictionary = dict,
                includeAdvanced = includeAdv,
                categoryId = null,
                includeInUse = false,
                sortBy = RecommendationSort.LIFT,
                limit = 24,
            )
            _covarianceEstimates.value = estMap
            _topRecommendations.value = top
            recomputeExpression()
        }
    }

    fun recommendList(
        categoryId: String?,
        sortBy: RecommendationSort,
        includeInUse: Boolean = false,
        limit: Int = 60,
    ): List<CandidateEstimate> {
        val cov = app.covariance.peek() ?: return emptyList()
        val dict = _workbenchDict.value
        val seeds = WorkbenchDictionary.parseNormalizedTags(_draft.value.prompt)
        return cov.recommend(
            promptTags = seeds,
            dictionary = dict,
            includeAdvanced = _showAdvancedTags.value,
            categoryId = categoryId,
            includeInUse = includeInUse,
            sortBy = sortBy,
            limit = limit,
        )
    }

    /** 단일 태그의 시드별 공분산/φ/리프트 상세 내역을 계산한다. */
    fun estimateDetail(tag: String): CandidateEstimate? {
        val cov = app.covariance.peek() ?: return null
        val seeds = WorkbenchDictionary.parseNormalizedTags(_draft.value.prompt)
        return cov.estimateForTag(tag, seeds, _workbenchDict.value, withBreakdown = true)
    }

    /**
     * 워크벤치 방식: 본 태그만 우측 태그 리스트(draft.prompt)에 추가/제거한다.
     * 의존 태그는 우측 리스트에 중복 표기하지 않고 `+N` 파란 배지로 표시되며, 생성 시 자동으로 프롬프트에 펼쳐 주입된다.
     */
    fun toggleWorkbenchTag(tag: WorkbenchTag, includeDependencies: Boolean = false) {
        val dict = _workbenchDict.value
        val wasPresent = WorkbenchDictionary.hasTag(_draft.value.prompt, tag)
        val toggled = WorkbenchDictionary.toggleTagInPrompt(_draft.value.prompt, tag, includeDependencies, dict)
        if (!wasPresent) _lastAddedTagNorm.value = WorkbenchDictionary.canonicalNorm(tag.insertText)
        playSound(if (wasPresent) UiSound.CANCEL else UiSound.SELECT)
        setPrompt(dict?.sortPromptByCategory(toggled, _tagKinds.value) ?: toggled)
    }

    fun toggleRawPromptTag(rawTag: String) {
        val dict = _workbenchDict.value
        val meta = dict?.find(rawTag)
        val before = _draft.value.prompt
        val wasPresent = if (meta != null) WorkbenchDictionary.hasTag(before, meta)
        else WorkbenchDictionary.canonicalNorm(rawTag) in WorkbenchDictionary.parseNormalizedTags(before)
        val toggled = if (meta != null) {
            WorkbenchDictionary.toggleTagInPrompt(before, meta, includeDependencies = false, dictionary = dict)
        } else {
            WorkbenchDictionary.toggleRawTagInPrompt(before, rawTag)
        }
        if (!wasPresent) {
            _lastAddedTagNorm.value = WorkbenchDictionary.canonicalNorm((meta?.insertText ?: rawTag).removePrefix("@"))
        }
        playSound(if (wasPresent) UiSound.CANCEL else UiSound.SELECT)
        setPrompt(dict?.sortPromptByCategory(toggled, _tagKinds.value) ?: toggled)
    }

    /** 의존성 태그 목록을 한 번에 프롬프트에 추가한다. */
    fun addDependencyTags(deps: List<String>) {
        if (deps.isEmpty()) return
        val next = WorkbenchDictionary.addDependenciesInPrompt(_draft.value.prompt, deps)
        deps.lastOrNull()?.let { _lastAddedTagNorm.value = WorkbenchDictionary.canonicalNorm(it.removePrefix("@")) }
        playSound(UiSound.SELECT)
        setPrompt(_workbenchDict.value?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    /** 검색 자동완성에서 고른 태그를 추가한다. 캐릭터/작가/작품 종류를 즉시 기록하고 캐릭터 태그는 최상단으로 정렬한다. */
    fun addSearchedTag(tag: Tag) {
        val norm = WorkbenchDictionary.canonicalNorm(tag.name)
        if (norm.isNotEmpty()) {
            _tagKinds.value = _tagKinds.value + (norm to tag.kind)
        }
        val dict = _workbenchDict.value
        val meta = if (tag.kind == Tag.Kind.GENERAL) dict?.find(tag.name) else null
        var next = _draft.value.prompt
        var addedNorm: String? = null
        if (meta != null) {
            if (!WorkbenchDictionary.hasTag(next, meta)) {
                next = WorkbenchDictionary.toggleTagInPrompt(next, meta, includeDependencies = false, dictionary = dict)
                addedNorm = WorkbenchDictionary.canonicalNorm(meta.insertText)
            }
        } else {
            val tokenText = tag.text
            val existing = WorkbenchDictionary.parseNormalizedTags(next).toSet()
            if (norm !in existing) {
                val trimmed = next.trim()
                next = if (trimmed.isEmpty()) tokenText else "$trimmed, $tokenText"
                addedNorm = norm
            }
        }
        if (addedNorm != null) {
            _lastAddedTagNorm.value = addedNorm
            playSound(UiSound.SELECT)
        }
        setPrompt(dict?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    /** 검색창에서 쉼표·줄바꿈·엔터로 입력한 태그들을 중복 없이 추가하고 카테고리순으로 정렬한다. 와일드카드·가중치·메모(`#`) 원문은 그대로 보존한다. */
    fun addPromptTags(input: String) {
        val trimmedInput = input.trim()
        if (trimmedInput.isEmpty()) return
        // `# 메모` 줄바꿈 프롬프트나 와일드카드·가중치 문법이 섞인 원문은 훼손 없이 그대로 이어 붙인다.
        val hasSpecialSyntax = trimmedInput.contains('\n') ||
            trimmedInput.any { it == '{' || it == '}' || it == '$' || it == '(' || it == ')' || it == '|' || it == '#' }
        if (hasSpecialSyntax) {
            val cur = _draft.value.prompt.trim()
            val joined = if (cur.isEmpty()) trimmedInput else "$cur, $trimmedInput"
            playSound(UiSound.SELECT)
            setPrompt(joined)
            return
        }
        val tokens = trimmedInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return
        var next = _draft.value.prompt
        val dict = _workbenchDict.value
        var lastAdded: String? = null
        for (tok in tokens) {
            val meta = dict?.find(tok)
            if (meta != null) {
                if (!WorkbenchDictionary.hasTag(next, meta)) {
                    next = WorkbenchDictionary.toggleTagInPrompt(next, meta, includeDependencies = false, dictionary = dict)
                    lastAdded = WorkbenchDictionary.canonicalNorm(meta.insertText)
                }
            } else {
                val existing = WorkbenchDictionary.parseNormalizedTags(next).toSet()
                val n = WorkbenchDictionary.canonicalNorm(tok.removePrefix("@"))
                if (n !in existing) {
                    next = WorkbenchDictionary.toggleRawTagInPrompt(next, tok)
                    lastAdded = n
                }
            }
        }
        if (lastAdded != null) {
            _lastAddedTagNorm.value = lastAdded
            playSound(UiSound.SELECT)
        }
        setPrompt(dict?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    fun setPersonCount(isGirl: Boolean, count: Int) {
        val next = WorkbenchDictionary.setPersonCountInPrompt(_draft.value.prompt, isGirl, count)
        playSound(if (count > 0) UiSound.SELECT else UiSound.CANCEL)
        setPrompt(next)
    }

    fun releaseWorkbenchMemory() {
        covarianceJob?.cancel()
        app.tagCardsPak.clearCache()
        app.posePak.clearCache()
        viewModelScope.launch {
            app.covariance.release()
            _covarianceReady.value = false
        }
    }

    fun downloadKagami() {
        if (kagamiTransferJob?.isActive == true) return
        if (Connection.now(app) == Connection.NONE) {
            say("인터넷에 연결돼 있지 않습니다. 연결한 뒤 다시 시도하세요.")
            return
        }
        kagamiTransferJob = viewModelScope.launch {
            app.kagamiStore.download().collect { event ->
                when (event) {
                    is ImportEvent.Progress -> _kagamiTransfer.value = KagamiTransferState.Running(event.doneBytes, event.totalBytes, downloading = true)
                    ImportEvent.Done -> {
                        _kagamiTransfer.value = KagamiTransferState.Idle
                        _kagamiInstalled.value = app.kagamiStore.isReady()
                        say("Kagami-24k 모델을 받았습니다")
                    }
                    is ImportEvent.Failed -> _kagamiTransfer.value = KagamiTransferState.Failed(event.message)
                }
            }
        }
    }

    fun importKagami(folder: Uri) {
        if (kagamiTransferJob?.isActive == true) return
        kagamiTransferJob = viewModelScope.launch {
            app.kagamiStore.import(app, folder).collect { event ->
                when (event) {
                    is ImportEvent.Progress -> _kagamiTransfer.value = KagamiTransferState.Running(event.doneBytes, event.totalBytes, downloading = false)
                    ImportEvent.Done -> {
                        _kagamiTransfer.value = KagamiTransferState.Idle
                        _kagamiInstalled.value = app.kagamiStore.isReady()
                        say("Kagami-24k 모델을 넣었습니다")
                    }
                    is ImportEvent.Failed -> _kagamiTransfer.value = KagamiTransferState.Failed(event.message)
                }
            }
        }
    }

    fun cancelKagamiTransfer() {
        kagamiTransferJob?.cancel()
        kagamiTransferJob = null
        _kagamiTransfer.value = KagamiTransferState.Idle
        say("Kagami-24k 전송을 멈췄습니다")
    }

    fun deleteKagami() {
        if (kagamiTransferJob?.isActive == true || kagamiAnalyzeJob?.isActive == true) {
            say("작업 중에는 Kagami-24k 모델을 지울 수 없습니다")
            return
        }
        app.kagamiStore.delete()
        _kagamiInstalled.value = false
        _kagamiAnalysis.value = KagamiAnalysisState.Idle
        say("Kagami-24k 모델을 지웠습니다")
    }

    fun analyzeImageWithKagami(imageUri: Uri) {
        if (controller.active) {
            say("그림을 그리는 중에는 이미지 분석을 실행할 수 없습니다")
            return
        }
        kagamiAnalyzeJob?.cancel()
        _kagamiAnalysis.value = KagamiAnalysisState.Running(imageUri)
        kagamiAnalyzeJob = viewModelScope.launch {
            val dict = _workbenchDict.value ?: app.workbench.load()?.also { _workbenchDict.value = it }
            when (val res = app.kagami.analyze(imageUri, dict)) {
                is KagamiResult.Success -> _kagamiAnalysis.value = KagamiAnalysisState.Ready(imageUri, res.tags, res.elapsedMs)
                is KagamiResult.Failure -> _kagamiAnalysis.value = KagamiAnalysisState.Failed(res.message)
            }
        }
    }

    fun analyzeLatestHistoryWithKagami() {
        val latest = history.value.firstOrNull()
        if (latest == null) {
            playSound(UiSound.WARNING)
            say("분석할 생성 이미지가 없습니다")
            return
        }
        playSound(UiSound.SELECT)
        analyzeImageWithKagami(Uri.fromFile(app.history.imageFile(latest.id)))
    }

    fun clearKagamiAnalysis() {
        kagamiAnalyzeJob?.cancel()
        _kagamiAnalysis.value = KagamiAnalysisState.Idle
    }

    fun applyKagamiTags(tags: List<KagamiScoredTag>, mode: KagamiApplyMode) {
        if (tags.isEmpty()) {
            say("적용할 태그가 없습니다")
            return
        }
        val next = KagamiTagger.applyToPrompt(_draft.value.prompt, tags, mode, _workbenchDict.value)
        setPrompt(next)
        say("Kagami 태그 ${tags.size}개를 프롬프트에 반영했습니다")
    }
    fun setPlan(id: String) = edit { it.copy(planId = id) }
    fun setSize(size: Size) = edit { it.copy(size = size) }
    fun setModel(id: String) = edit { it.copy(modelId = id) }
    fun setSteps(steps: Int) = edit { it.copy(steps = steps.coerceIn(4, 24)) }
    fun setCfg(cfg: Float) = edit { it.copy(cfg = Draft.snapCfg(cfg)) }

    fun ensurePoseMatcherLoaded() {
        if (_poseMatcher.value == null) {
            viewModelScope.launch {
                app.poseDepth.load()?.let { _poseMatcher.value = it }
            }
        }
        if (_poseKeypoints.value.isEmpty()) {
            viewModelScope.launch {
                val loaded = app.poseKeypoints.load()
                if (loaded.isNotEmpty()) _poseKeypoints.value = loaded
            }
        }
    }

    fun poseAnnotationFor(match: PoseDepthMatch?): PoseKeypointAnnotation? =
        match?.let { _poseKeypoints.value[it.fullCode] }

    fun matchPoseDepth(prompt: String = _draft.value.prompt): PoseDepthMatch? =
        _poseMatcher.value?.match(prompt)

    suspend fun loadPoseDepthBitmap(match: PoseDepthMatch): Bitmap? =
        app.posePak.loadBitmap(match.pakKey, maxSide = 640)

    suspend fun loadTagCardBitmap(tag: String): Bitmap? =
        app.tagCardsPak.loadTagCard(tag, maxSide = 360)

    fun setPoseHorizontalAngle(code: Int) {
        val next = PoseDepthMatcher.applyHorizontalAngle(_draft.value.prompt, code)
        playSound(UiSound.SELECT)
        setPrompt(_workbenchDict.value?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    fun setPoseVerticalAngle(code: Int) {
        val next = PoseDepthMatcher.applyVerticalAngle(_draft.value.prompt, code)
        playSound(UiSound.SELECT)
        setPrompt(_workbenchDict.value?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    fun cyclePoseDepth(delta: Int) {
        val matcher = _poseMatcher.value ?: return
        val next = matcher.cyclePose(_draft.value.prompt, delta)
        playSound(UiSound.SELECT)
        setPrompt(_workbenchDict.value?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    fun cyclePoseHorizontalAngle(delta: Int) {
        val matcher = _poseMatcher.value ?: return
        val next = matcher.cycleHorizontalAngle(_draft.value.prompt, delta)
        playSound(UiSound.SELECT)
        setPrompt(_workbenchDict.value?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    fun cyclePoseVerticalAngle(delta: Int) {
        val matcher = _poseMatcher.value ?: return
        val next = matcher.cycleVerticalAngle(_draft.value.prompt, delta)
        playSound(UiSound.SELECT)
        setPrompt(_workbenchDict.value?.sortPromptByCategory(next, _tagKinds.value) ?: next)
    }

    fun resetDefaultNegativePrompt() {
        setNegativePrompt(Draft.DEFAULT_NEGATIVE_PROMPT)
    }

    fun sortPromptByCategory() {
        val dict = _workbenchDict.value ?: return
        setPrompt(dict.sortPromptByCategory(_draft.value.prompt, _tagKinds.value))
    }

    /** 사용자가 NPU용으로 변환한 커스텀 체크포인트 폴더(예: WAI-ANIMA)를 가져온다. */
    fun importCustomModel(id: String, folder: Uri) {
        if (customModelJob?.isActive == true) return
        customModelJob = viewModelScope.launch {
            app.backend.importCustomModel(id, folder).collect { event ->
                when (event) {
                    is ImportEvent.Progress -> _customModelImport.value = KagamiTransferState.Running(event.doneBytes, event.totalBytes, downloading = false)
                    ImportEvent.Done -> {
                        _customModelImport.value = KagamiTransferState.Idle
                        say("커스텀 모델($id)을 추가했습니다")
                        refreshCapabilities()
                        setModel(id)
                    }
                    is ImportEvent.Failed -> {
                        _customModelImport.value = KagamiTransferState.Failed(event.message)
                        say(event.message)
                    }
                }
            }
        }
    }
    fun setRefMode(slot: Int, id: String) = edit { d ->
        d.copy(references = d.references.mapIndexed { i, r -> if (i == slot) r.copy(mode = id) else r })
    }
    fun setRefStrength(slot: Int, strength: Float) {
        val snapped = ((strength.coerceIn(0f, 2f) * 20f).toInt() / 20f)
        edit { d ->
            d.copy(references = d.references.mapIndexed { i, r -> if (i == slot) r.copy(strength = snapped) else r })
        }
    }
    fun setRefFidelity(fidelity: Float) {
        val snapped = ((fidelity.coerceIn(0f, 1f) * 20f).toInt() / 20f)
        edit { it.copy(refFidelity = snapped) }
    }
    fun setTwoCharacters(on: Boolean) = edit { it.copy(twoCharacters = on) }
    fun setSeedFixed(fixed: Boolean) = edit {
        it.copy(seedFixed = fixed, seedText = if (fixed && it.seedText.isEmpty()) randomSeed().toString() else it.seedText)
    }
    fun setCount(count: Int) = edit { it.copy(count = count) }
    fun setSeedText(text: String) = edit { it.copy(seedText = text.filter(Char::isDigit).take(SEED_DIGITS)) }
    fun fixSeed(seed: Long) {
        edit { it.copy(seedFixed = true, seedText = seed.toString()) }
        say("시드를 $seed(으)로 고정했습니다")
    }

    /** 이미 같은 시드로 고정되어 있으면 해제하고, 아니면 해당 시드로 고정한다. */
    fun toggleFixSeed(seed: Long) {
        val cur = _draft.value
        if (cur.seedFixed && cur.seedText == seed.toString()) {
            edit { it.copy(seedFixed = false) }
            playSound(UiSound.CANCEL)
            say("시드 고정을 풀었습니다")
        } else {
            playSound(UiSound.SELECT)
            fixSeed(seed)
        }
    }

    /** 메인 하단 시드 영역 탭 시 고정(빨강) ↔ 랜덤(해제) 토글. */
    fun toggleSeedFooter(latestSeed: Long?) {
        val cur = _draft.value
        if (cur.seedFixed) {
            edit { it.copy(seedFixed = false) }
            playSound(UiSound.CANCEL)
        } else {
            val target = latestSeed ?: cur.seedText.toLongOrNull() ?: randomSeed()
            edit { it.copy(seedFixed = true, seedText = target.toString()) }
            playSound(UiSound.SELECT)
        }
    }

    /** [slot]번째(0부터) 그림을 바꾼다(따라 할 것은 그대로). 빈칸이면 맨 뒤에 넣는다. */
    fun setReference(slot: Int, source: Uri) {
        viewModelScope.launch {
            try {
                val copy = app.references.import(source)
                val caps = readyCaps()
                edit { d ->
                    val prev = d.references.getOrNull(slot)
                    val mode = prev?.mode ?: newMode(d, caps ?: return@edit d)
                    val strength = prev?.strength ?: 1.0f
                    d.copy(references = d.references.take(slot) + Reference(copy, mode, strength) + d.references.drop(slot + 1))
                }
                dropOldReferences()
            } catch (e: IOException) {
                Log.w("AnimaUi", "참조 그림 읽기 실패", e)
                say("이 파일은 그림으로 읽을 수 없습니다. 다른 그림을 고르세요.")
            }
        }
    }

    fun clearReference(slot: Int) {
        edit { d -> d.copy(references = d.references.filterIndexed { i, _ -> i != slot }) }
        viewModelScope.launch { dropOldReferences() }
    }

    fun clearAllReferences() {
        if (_draft.value.references.isEmpty()) return
        playSound(UiSound.CANCEL)
        edit { it.copy(references = emptyList()) }
        viewModelScope.launch { dropOldReferences() }
    }

    fun useLatestHistoryAsReference(slot: Int) {
        if (!mayPick()) return
        val latest = history.value.firstOrNull()
        if (latest == null) {
            playSound(UiSound.WARNING)
            say("먼저 생성된 이미지가 없습니다")
            return
        }
        playSound(UiSound.SELECT)
        setReference(slot, Uri.fromFile(app.history.imageFile(latest.id)))
    }

    private suspend fun dropOldReferences() {
        if (controller.active) return
        val waiting = queue.value.batches.flatMap { it.jobs }.flatMap { it.request.references }
        app.references.deleteExcept((_draft.value.references + waiting).map { it.image })
    }

    fun addLora(file: Uri) {
        if (_draft.value.loras.any { it.file == file }) return say("이미 목록에 있는 LoRA입니다")
        viewModelScope.launch {
            try {
                // 앱을 다시 켜도 읽을 수 있게 권한을 붙잡아 둔다.
                app.contentResolver.takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Log.w("AnimaUi", "LoRA 파일 권한을 유지할 수 없음", e)
            }
            val info = try {
                app.backend.inspectLora(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AnimaUi", "LoRA 확인 실패", e)
                return@launch say("LoRA 파일을 읽지 못했습니다")
            }
            val item = LoraItem(file, info.name, info.rank, info.supported, info.reason)
            edit { it.copy(loras = it.loras + item) }
            if (info.supported) setLoraEnabled(file, true)
        }
    }

    /** 랭크 상한을 넘기면 켜지 않는다. 이유는 화면이 그 LoRA 아래에 적는다. */
    fun setLoraEnabled(file: Uri, enabled: Boolean) {
        val item = _draft.value.loras.find { it.file == file } ?: return
        val limit = rankLimit(_draft.value, readyCaps() ?: return)
        if (enabled && _draft.value.enabledRank + item.rank > limit) return
        editLora(file) { it.copy(enabled = enabled) }
    }

    fun setLoraStrength(file: Uri, strength: Float) = editLora(file) { it.copy(strength = strength) }
    fun setLoraTriggerWords(file: Uri, words: String) = editLora(file) { it.copy(triggerWords = words) }
    fun removeLora(file: Uri) = edit { d -> d.copy(loras = d.loras.filterNot { it.file == file }) }

    private fun editLora(file: Uri, change: (LoraItem) -> LoraItem) =
        edit { d -> d.copy(loras = d.loras.map { if (it.file == file) change(it) else it }) }

    /** 지금 입력으로 [Draft.count]장을 만든다. 그리는 중이면 대기열에 넣는다. */
    fun generate() {
        val caps = readyCaps() ?: return
        val d = _draft.value
        if (blockedReason(d, caps) != null) return
        if (fillJob?.isActive == true) return
        // 고정한 시드를 그대로 쓰면 똑같은 그림만 나오므로 장마다 1씩 늘린다
        val seeds = List(d.count) { i -> if (d.seedFixed) (d.seedText.toLong() + i) % (MAX_SEED + 1) else randomSeed() }
        val templates = listOf(Template(d.prompt), Template(d.negativePrompt))
        val names = templates.flatMap { it.refs }.mapNotNull { it.name?.lowercase() }
        edit { it.copy(wildcards = it.wildcards.filterKeys { name -> name.lowercase() in names }) }
        _filling.value = null
        if (templates.all { it.refs.isEmpty() }) {
            return start(d, caps, seeds, seeds.map { Filled(templates[0].expand(it), templates[1].expand(it)) })
        }
        _filling.value = Filling()
        fillJob = viewModelScope.launch {
            try {
                val filled = app.wildcards.fill(d.prompt, d.negativePrompt, seeds, d.wildcards)
                // 앱이 뒤에 있으면 시스템이 그리기를 막거나 앱을 종료한다
                if (!app.inForeground && !controller.active) throw WildcardException("앱을 벗어나 있어서 시작하지 않았습니다. 다시 누르세요.")
                _filling.value = null
                start(d, caps, seeds, filled)
            } catch (e: WildcardException) {
                _filling.value = Filling(e.message)
            }
        }
    }

    fun cancelFilling() {
        fillJob?.cancel()
        _filling.value = null
    }

    private fun rememberWildcard(picked: WildcardName) =
        edit { d -> d.copy(wildcards = d.wildcards.filterKeys { !it.equals(picked.name, ignoreCase = true) } + (picked.name to picked.id)) }

    private fun start(d: Draft, caps: Capabilities, seeds: List<Long>, filled: List<Filled>) {
        val jobs = seeds.zip(filled).filter { (_, text) -> text.prompt.isNotBlank() }.map { (seed, text) -> jobOf(d, caps, seed, text) }
        if (jobs.isEmpty()) {
            _filling.value = Filling("고른 보기가 모두 비어 프롬프트가 없습니다. 프롬프트나 시드를 바꾸세요.")
            return
        }
        importer.acknowledge()
        suggestions.release() // 그리는 동안에는 메모리가 빠듯하다
        releaseWorkbenchMemory()
        val dropped = seeds.size - jobs.size
        val notes = listOfNotNull("대기열에 ${jobs.size}장을 넣었습니다".takeIf { controller.active }, "빈 글이 나온 ${dropped}장은 뺐습니다".takeIf { dropped > 0 })
        if (notes.isNotEmpty()) say(notes.joinToString(". "))
        setAdding(false)
        playSound(UiSound.ACTION)
        controller.start(jobs)
    }

    private fun jobOf(d: Draft, caps: Capabilities, seed: Long, text: Filled): GenJob {
        val source = PromptSource(d.prompt.trim(), d.negativePrompt.trim(), text.ids)
        val changed = source.prompt != text.prompt || source.negativePrompt != text.negativePrompt
        val job = jobOf(d.copy(prompt = text.prompt, negativePrompt = text.negativePrompt), caps, seed)
        return job.copy(source = source.takeIf { changed }, seconds = app.backend.estimateSeconds(job.request))
    }

    fun setAdding(on: Boolean) {
        if (_adding.value == on) return
        _adding.value = on
        if (!on) suggestions.release()
    }

    /** 지금 입력으로 만들면 걸릴 시간. 0이면 모른다. 크기와 속도가 정해져 있을 때만 부른다. */
    fun estimateSeconds(d: Draft, caps: Capabilities) = app.backend.estimateSeconds(jobOf(d, caps, seed = 0).request)

    private fun jobOf(d: Draft, caps: Capabilities, seed: Long): GenJob {
        val plan = caps.plans.first { it.id == d.planId }
        val model = caps.chosen(d)
        val loras = if (caps.loraRankLimit > 0) d.loras.filter { it.enabled } else emptyList()
        val dict = _workbenchDict.value ?: app.workbench.peek()
        // 1) 활성 태그의 의존성 태그 자동 펼치기 (비활성화된 부모 제외)
        val withDeps = WorkbenchDictionary.expandEnabledDependencies(d.prompt.trim(), dict, _disabledDepParents.value)
        // 2) 자동 표정 ON이면 부족한 표정 태그(분위기/눈/입/효과 + 강제 의존성) 자동 보완
        val exprEngine = _expressionEngine.value ?: app.expressionStore.peekEngine()
        val exprSnap = if (_autoExpressionEnabled.value && exprEngine != null) {
            exprEngine.computeSnapshot(
                prompt = withDeps,
                mixerState = _expressionMixerState.value,
                autoExprEnabled = true,
                covariance = app.covariance.peek(),
                dict = dict,
                translateTags = _translateTags.value,
                defaultBlush = app.settings.autoExpressionDefaultBlush,
            )
        } else {
            _expressionSnapshot.value
        }
        val withExpression = ExpressionEngine.applyAutoExpressionToPrompt(withDeps, exprSnap, _autoExpressionEnabled.value)
        // 3) 특정 성기 태그 시 uncensored 자동 포함
        val withUncensored = WorkbenchDictionary.applyAutoUncensored(withExpression, dict, _autoUncensored.value)
        // 4) 켜진 LoRA의 트리거 워드를 프롬프트 맨 상단에 자동 주입 (본 태그 목록에는 미노출)
        val effectivePrompt = WorkbenchDictionary.prependLoraTriggers(
            withUncensored,
            loras.map { it.triggerWords }.filter { it.isNotBlank() },
        )
        val request = GenRequest(
            prompt = effectivePrompt,
            seed = seed,
            size = d.size!!,
            planId = plan.id,
            references = if (caps.refModes.isEmpty()) emptyList() else d.references.take(caps.maxReferences),
            loras = loras.map { LoraUse(it.file, it.strength) },
            negativePrompt = d.negativePrompt.trim(),
            twoCharacters = usesTwo(d, caps),
            modelId = model.id,
            steps = d.steps,
            cfg = d.cfg,
            useNegPip = _useNegPip.value,
            onePass = false,
            refFidelity = d.refFidelity,
        )
        return GenJob(request, plan, modesOf(d, caps), loras.map { UsedLora(it.name, it.strength) }, seconds = 0, model.label)
    }

    fun cancel() {
        playSound(UiSound.CANCEL)
        controller.cancel()
    }
    fun skip() {
        playSound(UiSound.CANCEL)
        controller.skip()
    }
    fun removeBatch(id: Int) {
        playSound(UiSound.CANCEL)
        controller.remove(id)
    }
    fun resumeQueue() {
        playSound(UiSound.ACTION)
        importer.acknowledge()
        suggestions.release()
        controller.resume()
    }
    fun clearQueue() {
        playSound(UiSound.CANCEL)
        controller.clearWaiting()
        viewModelScope.launch { dropOldReferences() }
    }

    /** 다른 창을 열어도 되면 true. 그리는 중에 다른 창이 앱을 가리면 시스템이 앱을 종료할 수 있다. */
    fun mayPick(): Boolean {
        if (controller.active) say("그리는 중에는 파일을 고를 수 없습니다. 다 그린 뒤에 고르세요.")
        return !controller.active
    }
    fun warnLeaving() = say(LEAVE_WARNING)
    fun dismissError() = controller.acknowledge()

    fun saveToGallery(entry: HistoryEntry) = saveToGallery(listOf(entry))

    /** 하나가 안 돼도 나머지는 저장한다. 갤러리에서도 최근 것이 앞에 오게 오래된 것부터 넣는다. */
    fun saveToGallery(entries: List<HistoryEntry>) {
        viewModelScope.launch {
            var saved = 0
            for (entry in entries.sortedBy { it.createdAt }) {
                try {
                    app.exporter.saveToGallery(entry)
                    saved++
                } catch (e: IOException) {
                    Log.e("AnimaUi", "갤러리 저장 실패", e)
                }
            }
            say(
                when {
                    saved == 0 -> "저장하지 못했습니다. 저장 공간을 확인하세요."
                    saved < entries.size -> "${entries.size}장 중 ${saved}장만 저장했습니다. 저장 공간을 확인하세요."
                    saved == 1 -> "갤러리의 ${ImageExporter.ALBUM} 앨범에 저장했습니다"
                    else -> "${saved}장을 갤러리의 ${ImageExporter.ALBUM} 앨범에 저장했습니다"
                },
            )
            playSound(if (saved > 0) UiSound.ACTION else UiSound.WARNING)
        }
    }

    fun toggleHistoryFavorite(entry: HistoryEntry) {
        val next = !entry.favorite
        playSound(if (next) UiSound.SELECT else UiSound.CANCEL)
        viewModelScope.launch {
            app.history.setFavorite(entry.id, next)
        }
    }

    fun setHistoryCategory(entries: List<HistoryEntry>, category: String) {
        val clean = category.trim()
        if (clean.isNotEmpty() && clean !in _historyCategories.value) {
            val nextCats = (app.settings.historyCategories + clean).sorted()
            app.settings.historyCategories = nextCats.toSet()
            _historyCategories.value = nextCats
        }
        playSound(if (clean.isNotEmpty()) UiSound.SELECT else UiSound.CANCEL)
        viewModelScope.launch {
            app.history.setCategory(entries.map { it.id }, clean)
            say(if (clean.isEmpty()) "분류를 해제했습니다" else "'$clean' 분류로 지정했습니다")
        }
    }

    fun addHistoryCategory(rawName: String): Boolean {
        val clean = rawName.trim().take(24)
        if (clean.isEmpty()) return false
        val next = (app.settings.historyCategories + clean).sorted()
        app.settings.historyCategories = next.toSet()
        _historyCategories.value = next
        playSound(UiSound.SELECT)
        return true
    }

    fun deleteHistoryCategory(category: String) {
        val clean = category.trim()
        if (clean.isEmpty()) return
        val next = (app.settings.historyCategories - clean).sorted()
        app.settings.historyCategories = next.toSet()
        _historyCategories.value = next
        playSound(UiSound.CANCEL)
        viewModelScope.launch {
            app.history.clearCategory(clean)
            say("'$clean' 분류를 삭제했습니다")
        }
    }

    /** 출처를 브라우저로 연다. 그리는 중에는 null */
    fun linkIntent(url: String): Intent? {
        if (!controller.active) return Intent(Intent.ACTION_VIEW, Uri.parse(url))
        say("그리는 중에는 링크를 열 수 없습니다. 다 그린 뒤에 여세요.")
        return null
    }
    fun linkFailed(url: String) = say("링크를 열 앱이 없습니다. 주소: $url")
    val licenses get() = app.licenses

    fun imageFile(entry: HistoryEntry) = app.history.imageFile(entry.id)
    fun thumbFile(entry: HistoryEntry) = app.history.thumbFile(entry.id)

    fun delete(entries: List<HistoryEntry>) {
        playSound(UiSound.CANCEL)
        viewModelScope.launch {
            entries.forEach { app.history.delete(it.id) }
            say(if (entries.size == 1) "삭제했습니다" else "${entries.size}장을 삭제했습니다")
        }
    }

    /** 같은 그림이 나오게 그림에 쓴 글을 불러온다. [original]이면 펼치기 전의 글을 불러와 새 조합을 뽑는다. */
    fun reuse(entry: HistoryEntry, original: Boolean = false) {
        val source = entry.info.source.takeIf { original }
        val caps = readyCaps()
        val size = Size(entry.width, entry.height).takeIf { it in caps?.sizes.orEmpty() }
        val model = caps?.choices?.find { it.id == entry.info.modelId }
        val dict = _workbenchDict.value ?: app.workbench.peek()
        // '이 설정으로 만들기' 시 생성 직전 펼쳐졌던 의존성 태그들이 개별 태그로 파편화되지 않도록 부모 태그(+N)로 다시 묶는다.
        val rawReused = source?.prompt ?: escape(entry.info.prompt)
        val restoredPrompt = if (source != null) rawReused else WorkbenchDictionary.collapseImpliedDependencies(rawReused, dict)
        _disabledDepParents.value = emptySet()
        edit { d ->
            val plans = caps?.plans.orEmpty()
            d.copy(
                prompt = restoredPrompt, // 그림에 쓴 글은 다시 펼쳐지지 않게 한다
                negativePrompt = source?.negativePrompt ?: escape(entry.info.negativePrompt), // 안 쓴 결과면 지금 칸을 비운다
                wildcards = source?.wildcards.orEmpty(),
                seedFixed = source == null,
                count = if (source == null) 1 else d.count,
                seedText = entry.info.seed.toString(),
                planId = entry.info.planId.takeIf { id -> plans.any { it.id == id } } ?: d.planId,
                size = size ?: d.size,
                modelId = model?.id ?: d.modelId, // 아직 없는 판이어도 고른다. 다른 판으로 그리면 다른 그림이 나온다
                steps = entry.info.steps,
                cfg = entry.info.cfg,
            )
        }
        if (source == null && dict == null) {
            viewModelScope.launch {
                val loaded = app.workbench.load() ?: return@launch
                _workbenchDict.value = loaded
                val collapsed = WorkbenchDictionary.collapseImpliedDependencies(_draft.value.prompt, loaded)
                if (collapsed != _draft.value.prompt) {
                    edit { it.copy(prompt = collapsed) }
                }
            }
        }
        val again = listOfNotNull("참조 그림".takeIf { entry.info.refModes.isNotEmpty() }, "LoRA".takeIf { entry.info.loras.isNotEmpty() })
        val lost = listOfNotNull("크기".takeIf { size == null }, "모델".takeIf { model == null })
        say(
            (if (source == null) "프롬프트와 설정을 불러왔습니다." else "적은 글과 설정을 불러왔습니다. 시드가 무작위라 새 조합이 나옵니다.") +
                (if (lost.isEmpty()) "" else " 이제 쓸 수 없는 ${lost.joinToString(", ")}: 지금 값을 그대로 씁니다.") +
                (if (model?.ready == false) " ${model.label} 모델은 받아야 그릴 수 있습니다." else "") +
                if (again.isEmpty()) "" else " 따로 고를 것: ${again.joinToString(", ")}",
        )
    }

    fun setScenario(scenario: FakeScenario) {
        fake?.scenario = scenario
        _scenario.value = scenario
        controller.acknowledge()
        importer.acknowledge()
        refreshCapabilities()
    }

    private fun readyCaps() = (_caps.value as? CapsState.Ready)?.caps
    private fun say(text: String) {
        _messages.trySend(text)
    }

    companion object {
        const val LEAVE_WARNING = "지금 나가면 그림이 중단될 수 있습니다. 나가려면 한 번 더 누르세요."
        private const val MAX_UNDO_STEPS = 60
        private const val SEED_DIGITS = 18 // Long 범위 안
        private fun randomSeed() = Random.nextLong(MAX_SEED + 1)

        /** 넣은 그림마다의 모드(칸 순서) */
        fun modesOf(d: Draft, caps: Capabilities): List<RefMode> =
            d.references.take(caps.maxReferences).mapNotNull { r -> caps.refModes.find { it.id == r.mode } }

        /** '두 캐릭터'가 실제로 쓰이는가. 캐릭터를 따라 하는 그림이 없으면 켜 두어도 뜻이 없다. */
        fun usesTwo(d: Draft, caps: Capabilities) =
            d.twoCharacters && caps.twoCharacters != null && modesOf(d, caps).any { it.character }

        /** '두 캐릭터'를 켰는데 캐릭터 그림이 너무 많을 때의 안내. 괜찮으면 null */
        fun tooManyCharacters(d: Draft, caps: Capabilities): String? {
            val max = caps.twoCharacters?.maxImages ?: return null
            if (!usesTwo(d, caps) || modesOf(d, caps).count { it.character } <= max) return null
            val other = caps.refModes.find { !it.character }
            return "두 캐릭터를 켜면 캐릭터 그림은 ${max}장까지입니다. " +
                if (other != null) "남는 그림은 ${other.label}만 따라 하게 바꾸세요." else "남는 그림을 지우세요."
        }

        /** 새로 넣는 그림의 모드. 두 캐릭터의 자리가 다 찼으면 바로 막히지 않게 캐릭터가 아닌 것으로 한다. */
        private fun newMode(d: Draft, caps: Capabilities): String {
            val full = usesTwo(d, caps) && modesOf(d, caps).count { it.character } >= caps.twoCharacters!!.maxImages
            return (caps.refModes.find { !it.character }.takeIf { full } ?: caps.refModes.first()).id
        }

        /** 지금 넣은 참조 그림들과 함께 쓸 때, 켠 LoRA들의 랭크 합 상한 */
        fun rankLimit(d: Draft, caps: Capabilities): Int {
            val modes = modesOf(d, caps)
            if (modes.isEmpty()) return caps.loraRankLimit
            val limit = modes.minOf { it.loraRankLimit }
            return if (usesTwo(d, caps)) minOf(limit, caps.twoCharacters!!.loraRankLimit) else limit
        }

        /** 생성할 수 없는 이유. 없으면 null */
        fun blockedReason(d: Draft, caps: Capabilities): String? = when {
            !caps.deviceSupported -> "이 기기에서는 생성할 수 없습니다."
            !caps.modelReady -> "모델 파일이 있어야 생성할 수 있습니다."
            !caps.chosen(d).ready -> "${caps.chosen(d).label} 모델을 받거나 다른 모델을 고르세요."
            d.size == null || caps.plans.none { it.id == d.planId } -> "크기나 속도를 고를 수 없습니다."
            stripCommentLines(d.prompt).isBlank() -> "프롬프트를 입력하세요."
            Template.problem(d.prompt) != null -> "프롬프트: ${Template.problem(d.prompt)}."
            Template.problem(d.negativePrompt) != null -> "부정 프롬프트: ${Template.problem(d.negativePrompt)}."
            d.seedFixed && d.seedText.isEmpty() -> "고정할 시드를 입력하세요."
            d.seedFixed && d.seedText.toLong() > MAX_SEED -> "시드는 0부터 ${MAX_SEED}까지 쓸 수 있습니다."
            tooManyCharacters(d, caps) != null -> tooManyCharacters(d, caps)
            caps.loraRankLimit > 0 && d.enabledRank > rankLimit(d, caps) ->
                "켠 LoRA의 랭크 합이 상한을 넘습니다. " + when {
                    d.enabledRank <= rankLimit(d.copy(twoCharacters = false), caps) -> "LoRA나 두 캐릭터를 끄세요."
                    d.enabledRank <= caps.loraRankLimit -> "LoRA를 끄거나 참조 그림을 바꾸세요."
                    else -> "LoRA를 끄세요."
                }
            else -> null
        }
    }
}
