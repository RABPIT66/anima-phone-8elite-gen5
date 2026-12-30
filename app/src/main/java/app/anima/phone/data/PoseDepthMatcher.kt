package app.anima.phone.data

import android.content.res.AssetManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class PoseEntry(
    val code: String,
    val tags: List<String>,
    val group: String,
    val label: String,
)

data class PoseCompat(
    val level: String, // "ok", "low", "incompatible"
    val note: String,
)

/** 현재 프롬프트에 매칭된 예상 Depth(OpenPose) 이미지 정보. */
data class PoseDepthMatch(
    val poseCode: String,
    val poseTags: List<String>,
    val poseLabel: String,
    val horizontalCode: Int, // 1=straight-on, 2=from behind, 3=from side, 4=three quarter view
    val verticalCode: Int,   // 1=눈높이, 2=from above, 3=from below
    val pakKey: String,
    val compatibility: PoseCompat,
) {
    val fullCode: String get() = "${poseCode}_A${horizontalCode}${verticalCode}"
    val horizontalLabel: String get() = HORIZONTAL_OPTIONS.firstOrNull { it.first == horizontalCode }?.second ?: "반측면"
    val verticalLabel: String get() = VERTICAL_OPTIONS.firstOrNull { it.first == verticalCode }?.second ?: "눈높이"

    companion object {
        val HORIZONTAL_OPTIONS = listOf(
            1 to "정면",
            4 to "반측면",
            3 to "측면",
            2 to "후면",
        )
        val VERTICAL_OPTIONS = listOf(
            1 to "눈높이",
            2 to "위에서",
            3 to "아래에서",
        )
    }
}

/**
 * Project Tagging Workbench의 예상 Depth(OpenPose) 포즈·앵글 매처.
 * 프롬프트에서 자세 태그(S* / X*)와 앵글 태그를 분석해 대응되는 `pose_depth.pak` 키와 호환성 경고를 돌려준다.
 */
class PoseDepthMatcher(
    val poses: List<PoseEntry>,
    private val compat: Map<String, PoseCompat>,
) {
    fun match(prompt: String): PoseDepthMatch? {
        val selected = WorkbenchDictionary.parseNormalizedTags(prompt).toSet()
        if (selected.isEmpty()) return null

        val positionHit = selectCatalog(selected, positions = true)
        val standaloneHit = selectCatalog(selected, positions = false)
        val chosen = positionHit ?: standaloneHit ?: return null

        var horizontal = 4 // three quarter view 기본
        for ((tag, code) in HORIZONTAL_TAG_CODES) {
            if (tag in selected) horizontal = code
        }
        var vertical = 1 // 기본 눈높이
        for ((tag, code) in VERTICAL_TAG_CODES) {
            if (tag in selected) vertical = code
        }
        val fullCode = "${chosen.code}_A${horizontal}${vertical}"
        return PoseDepthMatch(
            poseCode = chosen.code,
            poseTags = chosen.tags,
            poseLabel = chosen.label,
            horizontalCode = horizontal,
            verticalCode = vertical,
            pakKey = "pose_img/OpenPose/$fullCode.png",
            compatibility = compat[fullCode] ?: PoseCompat("ok", ""),
        )
    }

    /** 현재 자세를 이전/다음(delta = -1 / +1) 자세로 순환한다. */
    fun cyclePose(prompt: String, delta: Int): String {
        if (poses.isEmpty()) return prompt
        val current = match(prompt)
        val curIdx = if (current != null) poses.indexOfFirst { it.code == current.poseCode } else -1
        val nextIdx = if (curIdx < 0) 0 else Math.floorMod(curIdx + delta, poses.size)
        val nextPose = poses[nextIdx]
        val removeNorms = current?.poseTags?.map(WorkbenchDictionary::canonicalNorm)?.toSet().orEmpty()
        val kept = WorkbenchDictionary.splitPromptTokens(prompt)
            .filterNot { WorkbenchDictionary.canonicalNorm(it) in removeNorms }
            .toMutableList()
        val existing = kept.map(WorkbenchDictionary::canonicalNorm).toMutableSet()
        for (t in nextPose.tags) {
            val n = WorkbenchDictionary.canonicalNorm(t)
            if (n !in existing) {
                kept.add(t)
                existing.add(n)
            }
        }
        return kept.joinToString(", ")
    }

    /** 좌우 앵글을 순환한다. */
    fun cycleHorizontalAngle(prompt: String, delta: Int): String {
        val current = match(prompt)?.horizontalCode ?: 4
        val opts = PoseDepthMatch.HORIZONTAL_OPTIONS
        val idx = opts.indexOfFirst { it.first == current }.coerceAtLeast(0)
        val nextCode = opts[Math.floorMod(idx + delta, opts.size)].first
        return applyHorizontalAngle(prompt, nextCode)
    }

    /** 상하 앵글을 순환한다. */
    fun cycleVerticalAngle(prompt: String, delta: Int): String {
        val current = match(prompt)?.verticalCode ?: 1
        val opts = PoseDepthMatch.VERTICAL_OPTIONS
        val idx = opts.indexOfFirst { it.first == current }.coerceAtLeast(0)
        val nextCode = opts[Math.floorMod(idx + delta, opts.size)].first
        return applyVerticalAngle(prompt, nextCode)
    }

    private fun selectCatalog(selected: Set<String>, positions: Boolean): PoseEntry? {
        val matches = poses.filter { row ->
            row.code.startsWith("X") == positions &&
                row.tags.isNotEmpty() &&
                row.tags.all { WorkbenchDictionary.canonicalNorm(it) in selected }
        }
        if (matches.isEmpty()) return null
        return matches.sortedWith(
            compareByDescending<PoseEntry> { it.tags.size }
                .thenBy { if (it.group == "base") 1 else 0 },
        ).first()
    }

    companion object {
        private val HORIZONTAL_TAG_CODES = linkedMapOf(
            "three quarter view" to 4,
            "from behind" to 2,
            "from side" to 3,
            "straight-on" to 1,
        )
        private val HORIZONTAL_CODE_TO_TAG = mapOf(
            1 to "straight-on",
            2 to "from behind",
            3 to "from side",
            4 to "three quarter view",
        )
        private val VERTICAL_TAG_CODES = linkedMapOf(
            "from above" to 2,
            "from below" to 3,
        )
        private val VERTICAL_CODE_TO_TAG = mapOf(
            2 to "from above",
            3 to "from below",
        )

        /** 좌우 앵글 태그를 프롬프트에 설정/교체한다. */
        fun applyHorizontalAngle(prompt: String, code: Int): String {
            val target = HORIZONTAL_CODE_TO_TAG[code] ?: return prompt
            val tokens = WorkbenchDictionary.splitPromptTokens(prompt)
                .filterNot { WorkbenchDictionary.canonicalNorm(it) in HORIZONTAL_TAG_CODES }
                .toMutableList()
            tokens.add(target)
            return tokens.joinToString(", ")
        }

        /** 상하 앵글 태그를 프롬프트에 설정/교체한다. code == 1(눈높이)이면 상하 앵글 태그를 제거한다. */
        fun applyVerticalAngle(prompt: String, code: Int): String {
            val tokens = WorkbenchDictionary.splitPromptTokens(prompt)
                .filterNot { WorkbenchDictionary.canonicalNorm(it) in VERTICAL_TAG_CODES }
                .toMutableList()
            VERTICAL_CODE_TO_TAG[code]?.let { tokens.add(it) }
            return tokens.joinToString(", ")
        }

        fun parse(jsonText: String): PoseDepthMatcher {
            val root = JSONObject(jsonText)
            val posesArr = root.getJSONArray("poses")
            val poses = ArrayList<PoseEntry>(posesArr.length())
            for (i in 0 until posesArr.length()) {
                val p = posesArr.getJSONObject(i)
                val tArr = p.getJSONArray("tags")
                val tags = List(tArr.length()) { tArr.getString(it) }
                poses.add(PoseEntry(p.getString("code"), tags, p.optString("group"), p.optString("label")))
            }
            val compatObj = root.optJSONObject("compat")
            val compat = HashMap<String, PoseCompat>()
            if (compatObj != null) {
                val keys = compatObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = compatObj.optJSONObject(k) ?: continue
                    compat[k] = PoseCompat(v.optString("c", "ok"), v.optString("n", ""))
                }
            }
            return PoseDepthMatcher(poses, compat)
        }
    }
}

class PoseDepthStore(private val assets: AssetManager) {
    private val lock = Mutex()
    private var cached: PoseDepthMatcher? = null

    suspend fun load(): PoseDepthMatcher? = withContext(Dispatchers.IO) {
        lock.withLock {
            cached ?: runCatching {
                assets.open("pose_meta.json").bufferedReader(Charsets.UTF_8).use { PoseDepthMatcher.parse(it.readText()) }
            }.onFailure {
                Log.w("AnimaPose", "pose_meta.json을 읽지 못함", it)
            }.getOrNull()?.also { cached = it }
        }
    }

    fun peek(): PoseDepthMatcher? = cached
}
