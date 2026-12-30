package app.anima.phone.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import app.anima.phone.backend.KagamiStore
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Kagami-24k가 그림에서 감지한 태그 하나. */
data class KagamiScoredTag(
    val tag: String,
    val score: Float,
    val rawCategory: Int,
    val bucketId: String,
    val bucketLabel: String,
    val korLabel: String,
    val desc: String,
    val inDictionary: Boolean,
)

data class KagamiBucketGroup(
    val id: String,
    val label: String,
    val tags: List<KagamiScoredTag>,
)

enum class KagamiApplyMode(val label: String) {
    ADD_ALL("전체 태그 추가"),
    REPLACE_ALL("프롬프트 교체"),
    ADD_DICTIONARY_ONLY("사전 태그만 추가"),
}

sealed interface KagamiResult {
    data class Success(val tags: List<KagamiScoredTag>, val elapsedMs: Long) : KagamiResult
    data class Failure(val message: String) : KagamiResult
}

/**
 * 선택 항목인 Kagami-24k 온디바이스 이미지 태그 분석기.
 * 별도 프로세스(`libanima_kagami.so`)로 추론해 작업이 끝나면 ONNX 메모리를 즉시 OS에 반환한다.
 */
class KagamiTagger(
    private val context: Context,
    val store: KagamiStore,
) {
    private val libs = File(context.applicationInfo.nativeLibraryDir ?: "")
    private val work = File(context.cacheDir, "kagami")
    @Volatile private var cachedTaxonomy: Map<String, String>? = null

    val binaryAvailable: Boolean
        get() = libs.path.isNotEmpty() && File(libs, BINARY_NAME).let { it.isFile && it.canExecute() }

    internal fun loadTaxonomy(): Map<String, String> {
        cachedTaxonomy?.let { return it }
        val loaded = runCatching {
            val map = HashMap<String, String>(130_000)
            // aapt2는 .gz 에셋을 빌드 시 자동 압축 해제하며 확장자를 제거(wd_taxonomy.tsv)한다.
            // APK 런타임(wd_taxonomy.tsv)과 Robolectric 테스트(wd_taxonomy.tsv.gz) 모두 지원한다.
            val raw: InputStream = runCatching { context.assets.open(WD_TAXONOMY_ASSET_PLAIN) }
                .getOrElse { context.assets.open(WD_TAXONOMY_ASSET) }
            PushbackInputStream(raw, 2).use { pb ->
                val head = ByteArray(2)
                val n = pb.read(head)
                if (n > 0) pb.unread(head, 0, n)
                val isGzip = n == 2 && (head[0].toInt() and 0xFF) == 0x1F && (head[1].toInt() and 0xFF) == 0x8B
                val stream: InputStream = if (isGzip) GZIPInputStream(pb, 1 shl 15) else pb
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        val tab = line.indexOf('\t')
                        if (tab > 0 && tab < line.length - 1) {
                            map[line.substring(0, tab)] = line.substring(tab + 1)
                        }
                        line = br.readLine()
                    }
                }
            }
            map
        }.getOrElse { emptyMap() }
        cachedTaxonomy = loaded
        return loaded
    }

    /** [imageUri]를 분석해 [minThreshold](기본 0.05) 이상의 모든 확률 결과를 받아 온다. 슬라이더 조절은 재추론 없이 즉시 필터링한다. */
    suspend fun analyze(
        imageUri: Uri,
        dictionary: WorkbenchDictionary?,
        minThreshold: Float = FETCH_MIN_THRESHOLD,
    ): KagamiResult = withContext(Dispatchers.IO) {
        if (!store.isReady()) return@withContext KagamiResult.Failure("Kagami-24k 모델 파일이 설치되지 않았습니다. 설정에서 먼저 받아 주세요.")
        val binary = File(libs, BINARY_NAME)
        if (!binary.isFile) {
            return@withContext KagamiResult.Failure("이 APK에 Kagami-24k 실행 파일($BINARY_NAME)이 포함되어 있지 않습니다. 'runner/build.sh engine kagami'로 빌드하세요.")
        }
        val started = System.nanoTime()
        work.mkdirs()
        val rgbFile = File(work, "input.rgb")
        try {
            writePreparedRgb(imageUri, rgbFile)
            val proc = ProcessBuilder(
                binary.path,
                store.modelFile.path,
                store.tagsFile.path,
                rgbFile.path,
                "%.4f".format(minThreshold.coerceIn(0.01f, 0.99f)),
            ).redirectErrorStream(true).apply {
                environment()["LD_LIBRARY_PATH"] = "${libs.path}:/system/lib64:/vendor/lib64"
            }.start()

            val lines = proc.inputStream.bufferedReader(Charsets.UTF_8).readLines()
            val finished = proc.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@withContext KagamiResult.Failure("Kagami-24k 분석 시간이 초과되었습니다.")
            }
            val taxonomy = loadTaxonomy()
            val parsed = parseRunnerOutput(lines, dictionary, taxonomy)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            when (parsed) {
                is ParseResult.Ok -> KagamiResult.Success(parsed.tags, elapsedMs)
                is ParseResult.Err -> KagamiResult.Failure(parsed.message)
            }
        } catch (e: IOException) {
            KagamiResult.Failure("그림을 읽지 못했습니다: ${e.message}")
        } catch (e: Exception) {
            KagamiResult.Failure("Kagami-24k 실행 실패: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            rgbFile.delete()
        }
    }

    /** 448×448 이하 흰색 배경 RGB로 준비한다(투명 영역은 흰색으로 합성). */
    private fun writePreparedRgb(uri: Uri, out: File) {
        val source = if (uri.scheme == "file") {
            ImageDecoder.createSource(File(uri.path!!))
        } else {
            ImageDecoder.createSource(context.contentResolver, uri)
        }
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            var sample = 1
            while (maxOf(info.size.width, info.size.height) / sample > MAX_DECODE_SIDE) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
        val flat = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).run {
            drawColor(Color.WHITE)
            drawBitmap(decoded, 0f, 0f, null)
        }
        decoded.recycle()

        val row = IntArray(flat.width)
        val bytes = ByteArray(flat.width * 3)
        out.outputStream().buffered(1 shl 16).use { o ->
            o.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(flat.width).putInt(flat.height).array())
            for (y in 0 until flat.height) {
                flat.getPixels(row, 0, flat.width, 0, y, flat.width, 1)
                for (x in row.indices) {
                    bytes[x * 3] = (row[x] shr 16).toByte()
                    bytes[x * 3 + 1] = (row[x] shr 8).toByte()
                    bytes[x * 3 + 2] = row[x].toByte()
                }
                o.write(bytes)
            }
        }
        flat.recycle()
    }

    internal sealed interface ParseResult {
        data class Ok(val tags: List<KagamiScoredTag>) : ParseResult
        data class Err(val message: String) : ParseResult
    }

    companion object {
        const val BINARY_NAME = "libanima_kagami.so"
        const val WD_TAXONOMY_ASSET_PLAIN = "wd_taxonomy.tsv"
        const val WD_TAXONOMY_ASSET = "wd_taxonomy.tsv.gz"
        const val DEFAULT_THRESHOLD = 0.22f
        const val MIN_THRESHOLD = 0.01f
        const val FETCH_MIN_THRESHOLD = 0.05f
        private const val MAX_DECODE_SIDE = 1024
        private const val TIMEOUT_SECONDS = 45L

        /** 워크벤치 wd-category-model.js와 완전 일치하는 15개 카테고리 순서 및 한국어 라벨 */
        private val BUCKET_ORDER = listOf(
            "character" to "캐릭터",
            "people" to "인물·인원",
            "appearance" to "외형·머리·눈",
            "pose" to "자세·동작",
            "expression" to "표정·시선",
            "body" to "신체부위·관련 표현",
            "clothing" to "복장·장신구",
            "equipment" to "소품·도구",
            "scene" to "배경·구도",
            "creature" to "생물·특징",
            "bondage" to "구속",
            "tentacles" to "촉수",
            "style" to "스타일·메타",
            "source" to "출처·작가",
            "unknown" to "미분류",
        )
        private val BUCKET_LABELS = BUCKET_ORDER.toMap()
        private val BUCKET_RANK = BUCKET_ORDER.mapIndexed { idx, (id, _) -> id to idx }.toMap()

        /** 워크벤치 wd-runtime.js의 기본 5분류 (defaultCategories = people, pose, expression, body, equipment) */
        val DEFAULT_5_BUCKETS = setOf("people", "pose", "expression", "body", "equipment")
        val PRESET_POSE_EXPR = DEFAULT_5_BUCKETS
        val DEFAULT_INJECT_BUCKETS = DEFAULT_5_BUCKETS

        private val FORCED_UNKNOWN = setOf("pointy ears", "flat chest", "collarbone", "breasts", "long pointy ears")

        private val PROJECT_GROUP_TO_BUCKET = mapOf(
            "people" to "people",
            "basic" to "pose",
            "limbs" to "pose",
            "expression_view" to "expression",
            "interaction" to "pose",
            "genitals" to "body",
            "torso" to "body",
            "clothing" to "clothing",
            "animal" to "creature",
            "bondage" to "bondage",
            "tentacles" to "tentacles",
            "special" to "scene",
        )

        /**
         * Workbench wd-category-model.js 기준 분류:
         * 1) forcedUnknown 예외 -> 미분류
         * 2) 프로젝트 태그 사전 우선 매핑
         * 3) Mexes/Danbooru 분류표(wd_taxonomy.tsv.gz)
         * 4) Danbooru category 코드(4=캐릭터, 1/3=작품·작가, 5=스타일, 기타=미분류)
         */
        fun classify(
            rawTag: String,
            score: Float,
            rawCategory: Int,
            dictionary: WorkbenchDictionary?,
            taxonomy: Map<String, String>? = null,
        ): KagamiScoredTag {
            val clean = rawTag.trim().replace('_', ' ')
            val norm = WorkbenchDictionary.canonicalNorm(clean)
            val entry = if (norm in FORCED_UNKNOWN) null else dictionary?.find(clean)
            val bucketId = when {
                norm in FORCED_UNKNOWN -> "unknown"
                entry != null -> PROJECT_GROUP_TO_BUCKET[entry.groupId] ?: "unknown"
                taxonomy != null && norm in taxonomy -> taxonomy[norm] ?: "unknown"
                rawCategory == 4 -> "character"
                rawCategory == 1 || rawCategory == 3 -> "source"
                rawCategory == 5 -> "style"
                else -> "unknown"
            }
            return KagamiScoredTag(
                tag = entry?.tag ?: clean,
                score = score,
                rawCategory = rawCategory,
                bucketId = bucketId,
                bucketLabel = BUCKET_LABELS[bucketId] ?: "미분류",
                korLabel = entry?.korLabel.orEmpty(),
                desc = entry?.desc.orEmpty(),
                inDictionary = entry != null,
            )
        }

        internal fun parseRunnerOutput(
            lines: List<String>,
            dictionary: WorkbenchDictionary?,
            taxonomy: Map<String, String>? = null,
        ): ParseResult {
            val fail = lines.firstOrNull { it.startsWith("@fail ") }
            if (fail != null) return ParseResult.Err(fail.removePrefix("@fail ").trim())
            val out = ArrayList<KagamiScoredTag>()
            var sawDone = false
            for (line in lines) {
                when {
                    line == "@done" -> sawDone = true
                    line.startsWith("@tag ") -> {
                        val parts = line.removePrefix("@tag ").split('\t', limit = 3)
                        if (parts.size == 3) {
                            val score = parts[0].toFloatOrNull() ?: continue
                            val cat = parts[1].toIntOrNull() ?: 0
                            val name = parts[2].trim()
                            if (name.isNotEmpty() && score in 0f..1f) {
                                out.add(classify(name, score, cat, dictionary, taxonomy))
                            }
                        }
                    }
                }
            }
            if (!sawDone && out.isEmpty()) return ParseResult.Err("Kagami-24k 분석이 정상적으로 끝나지 않았습니다.")
            return ParseResult.Ok(out.sortedByDescending { it.score })
        }

        /** threshold 이상인 태그를 Workbench 카테고리 버킷별로 묶는다. */
        fun groupByBucket(tags: List<KagamiScoredTag>, threshold: Float): List<KagamiBucketGroup> {
            val filtered = tags.filter { it.score >= threshold }
            val byBucket = LinkedHashMap<String, MutableList<KagamiScoredTag>>()
            for (t in filtered) byBucket.getOrPut(t.bucketId) { ArrayList() }.add(t)
            return byBucket.entries
                .sortedBy { BUCKET_RANK[it.key] ?: Int.MAX_VALUE }
                .map { (id, list) -> KagamiBucketGroup(id, BUCKET_LABELS[id] ?: id, list.sortedByDescending { it.score }) }
        }

        /** 선택한 카테고리 버킷에 속하는 threshold 이상 태그만 추출한다. */
        fun filterByBuckets(
            tags: List<KagamiScoredTag>,
            threshold: Float,
            enabledBuckets: Set<String>,
        ): List<KagamiScoredTag> = tags.filter { it.score >= threshold && it.bucketId in enabledBuckets }

        /** 선택된 Kagami 태그들을 현재 프롬프트에 반영한다. */
        fun applyToPrompt(
            currentPrompt: String,
            tags: List<KagamiScoredTag>,
            mode: KagamiApplyMode,
            dictionary: WorkbenchDictionary?,
        ): String {
            val picked = when (mode) {
                KagamiApplyMode.ADD_DICTIONARY_ONLY -> tags.filter { it.inDictionary }
                KagamiApplyMode.ADD_ALL, KagamiApplyMode.REPLACE_ALL -> tags
            }
            val formatted = picked.map { item ->
                val dict = dictionary?.find(item.tag)
                when {
                    item.rawCategory == 1 -> "@" + item.tag.replace("(", "\\(").replace(")", "\\)")
                    dict != null -> dict.insertText
                    else -> item.tag.replace("(", "\\(").replace(")", "\\)")
                }
            }
            if (mode == KagamiApplyMode.REPLACE_ALL) {
                return formatted.distinctBy(WorkbenchDictionary::canonicalNorm).joinToString(", ")
            }
            val existingTokens = WorkbenchDictionary.splitPromptTokens(currentPrompt).toMutableList()
            val existingNorms = existingTokens.map(WorkbenchDictionary::canonicalNorm).toMutableSet()
            for (token in formatted) {
                val norm = WorkbenchDictionary.canonicalNorm(token)
                if (norm.isNotEmpty() && existingNorms.add(norm)) {
                    existingTokens.add(token)
                }
            }
            return existingTokens.joinToString(", ")
        }
    }
}
