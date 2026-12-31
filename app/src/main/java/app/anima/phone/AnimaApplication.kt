package app.anima.phone

import android.app.Application
import android.content.ComponentCallbacks2
import app.anima.phone.backend.AnimaBackend
import app.anima.phone.backend.BackendProvider
import app.anima.phone.backend.KagamiStore
import app.anima.phone.data.AssetPakReader
import app.anima.phone.data.CovarianceStore
import app.anima.phone.data.DraftStore
import app.anima.phone.data.ExpressionStore
import app.anima.phone.data.HistoryStore
import app.anima.phone.data.ImageExporter
import app.anima.phone.data.KagamiTagger
import app.anima.phone.data.LicenseStore
import app.anima.phone.data.PoseDepthStore
import app.anima.phone.data.PoseKeypointStore
import app.anima.phone.data.ReferenceStore
import app.anima.phone.data.SamplePromptStore
import app.anima.phone.data.SettingsStore
import app.anima.phone.data.TagStore
import app.anima.phone.data.WorkbenchDictionaryStore
import app.anima.phone.gen.Connection
import app.anima.phone.gen.GenerationController
import app.anima.phone.gen.GenerationService
import app.anima.phone.gen.ModelImporter
import app.anima.phone.wildcard.Wildcards
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 화면보다 오래 사는 것들을 여기 둔다. */
open class AnimaApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val backend: AnimaBackend by lazy { createBackend() }
    val history by lazy { HistoryStore(File(filesDir, "history")) }
    val exporter by lazy { ImageExporter(this, history) }
    val drafts by lazy { DraftStore(this) }
    val references by lazy { ReferenceStore(this) }
    val licenses by lazy { LicenseStore(assets) }
    val tags by lazy { TagStore(assets) }
    val workbench by lazy { WorkbenchDictionaryStore(assets) }
    val samplePrompts by lazy { SamplePromptStore(assets, File(filesDir, "samples")) }
    val covariance by lazy { CovarianceStore(assets) }
    val poseDepth by lazy { PoseDepthStore(assets) }
    val poseKeypoints by lazy { PoseKeypointStore(assets) }
    val posePak by lazy { AssetPakReader(assets, "pose_depth.pak", cacheMaxEntries = if (settings.isHighRamDevice) 64 else 24) }
    val tagCardsPak by lazy { AssetPakReader(assets, "tag_cards.pak", cacheMaxEntries = if (settings.isHighRamDevice) 180 else 72) }
    val expressionStore by lazy { ExpressionStore(assets) }
    val exprChibiPak by lazy { AssetPakReader(assets, "expr_chibi.pak", cacheMaxEntries = if (settings.isHighRamDevice) 160 else 64) }
    val kagamiStore by lazy { KagamiStore(this) }
    val kagami by lazy { KagamiTagger(this, kagamiStore) }
    val settings by lazy { SettingsStore(this) }
    val wildcards by lazy { Wildcards(scope, File(filesDir, "wildcards"), wildcardServer) { settings.wakaakaUser } }
    val controller by lazy { GenerationController(scope, backend, history, File(filesDir, "generating")) { GenerationService.start(this) } }
    val importer by lazy {
        ModelImporter(scope, backend, contentResolver, File(filesDir, "downloading"), { Connection.now(this) }) {
            GenerationService.start(this, importing = true)
        }
    }

    /** 화면이 보이는 동안은 완료 알림을 띄우지 않는다. */
    var inForeground = false

    protected open val wildcardServer get() = Wildcards.SITE
    protected open fun createBackend(): AnimaBackend = BackendProvider.create(this)

    override fun onCreate() {
        super.onCreate()
        GenerationService.createChannels(this)
        scope.launch { history.load() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && controller.state.value !is app.anima.phone.gen.GenState.Running) {
            scope.launch(Dispatchers.IO) { backend.releaseResidentMemory() }
        }
    }
}
