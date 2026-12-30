package app.anima.phone.backend

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * 선택 항목인 Kagami-24k (Redstonexs/kagami-24k) ONNX 모델 저장소.
 *
 * 앱 기본 기능에는 필요하지 않으며, 사용자가 설정에서 Kagami-24k를 켠 뒤
 * Hugging Face에서 받거나 로컬 폴더에서 복사해 사용할 수 있다.
 * 파일: `onnx/model_prob.onnx` (약 660MB), `selected_tags.csv` (약 868KB).
 */
class KagamiStore internal constructor(val dir: File, private val sourceBase: String = DEFAULT_SOURCE) {
    constructor(context: Context) : this(File(context.filesDir, "kagami-24k"))

    private val verified = File(dir, "verified.tsv")

    val modelFile: File get() = File(dir, MODEL_ENTRY.path)
    val tagsFile: File get() = File(dir, TAGS_ENTRY.path)

    fun totalBytes(): Long = ENTRIES.sumOf { it.size }

    internal fun missing(): List<ModelStore.Entry> {
        val known = readVerified()
        return ENTRIES.filterNot { it in known && File(dir, it.path).length() == it.size }
    }

    fun isReady(): Boolean = missing().isEmpty()

    fun missingBytes(): Long = missing().sumOf { it.size }

    fun downloadedBytes(): Long {
        var bytes = 0L
        for (entry in ENTRIES) {
            val target = File(dir, entry.path)
            val part = part(entry)
            bytes += when {
                target.isFile && target.length() == entry.size -> entry.size
                part.isFile -> part.length().coerceAtMost(entry.size)
                else -> 0L
            }
        }
        return bytes
    }

    fun delete() {
        ENTRIES.forEach {
            File(dir, it.path).delete()
            part(it).delete()
        }
        verified.delete()
    }

    private fun part(entry: ModelStore.Entry) = File(dir, "${entry.path}.${entry.sha256.take(8)}$PART")

    /** Hugging Face `Redstonexs/kagami-24k`에서 없는 파일을 이어받기 지원으로 내려받는다. */
    fun download(): Flow<ImportEvent> = flow {
        val need = missing()
        val total = need.sumOf { it.size }
        if (need.isEmpty()) {
            emit(ImportEvent.Progress(0, 0))
            return@flow emit(ImportEvent.Done)
        }
        try {
            dir.mkdirs()
            val parts = need.associateWith(::part)
            parts.forEach { (entry, p) -> if (p.length() > entry.size) p.delete() }
            var done = parts.values.sumOf { it.length() }
            emit(ImportEvent.Progress(done, total))
            val room = dir.usableSpace + need.sumOf { File(dir, it.path).length() }
            if (room < total - done + SPARE) {
                return@flow emit(ImportEvent.Failed("저장 공간이 모자랍니다. 약 ${(total - done + SPARE - room) / 1_000_000}MB를 비워 주세요."))
            }
            val http = ModelDownload(sourceBase)
            var told = System.nanoTime()
            for ((entry, partFile) in parts) {
                val target = File(dir, entry.path)
                target.parentFile?.mkdirs()
                writeVerified(readVerified().filter { it.path != entry.path })
                target.delete()
                val others = done - partFile.length()
                http.fetch(entry, partFile) { size ->
                    done = others + size
                    val now = System.nanoTime()
                    if (now - told > TELL) {
                        told = now
                        emit(ImportEvent.Progress(done, total))
                    }
                }
                replace(partFile, target)
                writeVerified(readVerified() + entry)
                done = others + entry.size
            }
            emit(ImportEvent.Progress(total, total))
            emit(ImportEvent.Done)
        } catch (e: ModelDownload.Stopped) {
            emit(ImportEvent.Failed(e.message ?: "Kagami-24k 모델을 받지 못했습니다."))
        } catch (e: IOException) {
            emit(ImportEvent.Failed("Kagami-24k 파일을 저장하지 못했습니다: ${e.message}"))
        }
    }.flowOn(Dispatchers.IO)

    /** 로컬 폴더(`model_prob.onnx` 또는 `onnx/model_prob.onnx`, `selected_tags.csv`)에서 복사하고 SHA-256을 검사한다. */
    fun import(context: Context, folder: Uri): Flow<ImportEvent> = import { ModelStore.list(context, folder) }

    internal fun import(list: () -> Map<String, ModelStore.Source>): Flow<ImportEvent> = flow {
        val need = missing()
        val total = need.sumOf { it.size }
        emit(ImportEvent.Progress(0, total))
        if (need.isEmpty()) return@flow emit(ImportEvent.Done)
        try {
            val found = list()
            // ComfyUI 폴더(model_prob.onnx)와 HF 구조(onnx/model_prob.onnx) 모두 허용한다
            fun resolve(entry: ModelStore.Entry): ModelStore.Source? =
                found[entry.path] ?: found[entry.path.substringAfterLast('/')]

            val absent = need.filter { resolve(it) == null }
            if (absent.isNotEmpty()) {
                return@flow emit(ImportEvent.Failed("폴더에 Kagami-24k 파일이 없습니다: ${absent.joinToString { it.path.substringAfterLast('/') }}"))
            }
            dir.mkdirs()
            var done = 0L
            val buffer = ByteArray(1 shl 20)
            for (entry in need) {
                val src = resolve(entry)!!
                if (src.size != entry.size) {
                    return@flow emit(ImportEvent.Failed("파일 크기가 다릅니다: ${entry.path.substringAfterLast('/')}"))
                }
                val target = File(dir, entry.path)
                val partFile = File(dir, entry.path + PART)
                target.parentFile?.mkdirs()
                writeVerified(readVerified().filter { it.path != entry.path })
                target.delete()
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    src.open().use { from ->
                        partFile.outputStream().use { to ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = from.read(buffer)
                                if (n < 0) break
                                to.write(buffer, 0, n)
                                digest.update(buffer, 0, n)
                                val before = done
                                done += n
                                if (done / STEP != before / STEP) emit(ImportEvent.Progress(done, total))
                            }
                            to.fd.sync()
                        }
                    }
                    if (digest.digest().joinToString("") { "%02x".format(it) } != entry.sha256) {
                        return@flow emit(ImportEvent.Failed("파일이 손상됐거나 공식 Kagami-24k 파일이 아닙니다: ${entry.path}"))
                    }
                    replace(partFile, target)
                } finally {
                    partFile.delete()
                }
                writeVerified(readVerified() + entry)
            }
            emit(ImportEvent.Progress(total, total))
            emit(ImportEvent.Done)
        } catch (e: IOException) {
            emit(ImportEvent.Failed("Kagami-24k 파일을 복사하지 못했습니다: ${e.message}"))
        } catch (e: SecurityException) {
            emit(ImportEvent.Failed("고른 폴더를 읽을 권한이 없습니다."))
        }
    }.flowOn(Dispatchers.IO)

    private fun readVerified(): Set<ModelStore.Entry> =
        if (verified.exists()) ModelStore.parse(verified.readText()).toSet() else emptySet()

    private fun writeVerified(entries: Collection<ModelStore.Entry>) {
        dir.mkdirs()
        val tmp = File(dir, "verified.tsv$PART")
        tmp.writeText(entries.joinToString("") { "${it.sha256}\t${it.size}\t${it.path}\n" })
        replace(tmp, verified)
    }

    private fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        const val REPO_PAGE = "https://huggingface.co/Redstonexs/kagami-24k"
        const val REVISION = "fbf04252c68c9cbf03c8b343e537e3cd7594c8a1"
        const val DEFAULT_SOURCE = "https://huggingface.co/Redstonexs/kagami-24k/resolve/$REVISION/"

        internal val MODEL_ENTRY = ModelStore.Entry(
            sha256 = "d7dc9b48a47668cffaff185dcc81cc6903173a29f27cca8a80a918fd7071ef92",
            size = 659_930_533L,
            path = "onnx/model_prob.onnx",
        )
        internal val TAGS_ENTRY = ModelStore.Entry(
            sha256 = "37282c29f2971e025ca3ba31f00ff131d36a05abac0b0d7c7327c7c5caaa5b0f",
            size = 867_626L,
            path = "selected_tags.csv",
        )
        internal val ENTRIES = listOf(MODEL_ENTRY, TAGS_ENTRY)

        private const val PART = ".part"
        private const val SPARE = 200_000_000L
        private const val STEP = 16L shl 20
        private const val TELL = 250_000_000L
    }
}
