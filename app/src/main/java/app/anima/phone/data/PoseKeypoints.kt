package app.anima.phone.data

import android.content.res.AssetManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Project Tagging Workbench의 예상 Depth 신체 키포인트 정의(9개 앵커 · 7개 신체 부위). */
data class KeypointDef(
    val key: String,
    val label: String,
    val legendKey: String,
    val legendLabel: String,
    val colorHex: Long,
    val categoryGroupId: String,
    val categoryLabel: String,
)

/** 특정 자세+앵글(`S110_A11` 등)의 키포인트 좌표 정보. */
data class PoseKeypointAnnotation(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val points: Map<String, Pair<Float, Float>>,
) {
    fun hasPoint(key: String): Boolean {
        val p = points[key] ?: return false
        return p.first.isFinite() && p.second.isFinite() && (p.first != 0f || p.second != 0f)
    }

    /** 현재 자세에서 보이는 신체 부위 목록(범례 기준 중복 제거). */
    val visibleLegendDefs: List<KeypointDef>
        get() {
            val seen = HashSet<String>()
            return PoseKeypoints.DEFS.filter { hasPoint(it.key) && seen.add(it.legendKey) }
        }

    /** 현재 자세에서 가려지거나 보이지 않는 신체 부위 목록(범례 기준). */
    val hiddenLegendDefs: List<KeypointDef>
        get() {
            val visibleKeys = visibleLegendDefs.map { it.legendKey }.toSet()
            val seen = HashSet<String>()
            return PoseKeypoints.DEFS.filter { it.legendKey !in visibleKeys && seen.add(it.legendKey) }
        }
}

/** 프롬프트 내 개별 태그에 대한 키포인트 가시성 & 공분산 점수 경고 결과. */
data class TagGuidanceStatus(
    val missingBodyParts: List<String>,
    val lowScore: Boolean,
    val score: Double?,
) {
    val hasWarning: Boolean get() = missingBodyParts.isNotEmpty() || lowScore

    val warningMessage: String
        get() = buildList {
            if (missingBodyParts.isNotEmpty()) {
                add("구도 유지 권장: 현재 자세 예시에 ${missingBodyParts.joinToString(", ")} 키포인트가 없습니다. 이 태그를 표현하면 구도가 달라질 수 있습니다.")
            }
            if (lowScore && score != null) {
                add("현재 조합의 공분산 점수 ${"%.2f".format(score)} · 기준 0.75 미만")
            }
        }.joinToString("\n")
}

object PoseKeypoints {
    val DEFS: List<KeypointDef> = listOf(
        KeypointDef("face_center", "머리", "head", "머리", 0xFF32D8FF, "expression_view", "얼굴"),
        KeypointDef("chest", "가슴", "chest", "가슴", 0xFFE85D5D, "torso", "가슴/배"),
        KeypointDef("navel", "배꼽", "navel", "배", 0xFF65B96E, "torso", "가슴/배"),
        KeypointDef("perineum", "회음부", "perineum", "회음부", 0xFFFF4FC3, "genitals", "성기"),
        KeypointDef("buttock_center", "애널", "anal", "애널", 0xFFAD65FF, "genitals", "애널"),
        KeypointDef("right_elbow", "오른팔", "arms", "팔", 0xFF4D8FE8, "limbs", "팔/다리"),
        KeypointDef("left_elbow", "왼팔", "arms", "팔", 0xFF4D8FE8, "limbs", "팔/다리"),
        KeypointDef("right_knee", "오른다리", "legs", "다리", 0xFF425FA8, "limbs", "팔/다리"),
        KeypointDef("left_knee", "왼다리", "legs", "다리", 0xFF425FA8, "limbs", "팔/다리"),
    )

    private val KEY_LABEL = mapOf(
        "face_center" to "머리(얼굴)",
        "chest" to "가슴",
        "navel" to "복부",
        "perineum" to "회음부",
        "buttock_center" to "애널",
        "right_elbow" to "팔",
        "left_elbow" to "팔",
        "right_knee" to "다리",
        "left_knee" to "다리",
    )

    private val CHEST_SUBGROUPS = setOf("유두(형태)", "유두(행위)", "가슴(형태)", "가슴(행위)", "모유")
    private val ABDOMEN_SUBGROUPS = setOf("복부(형태)", "복부(행위)")
    private val PERINEUM_SUBGROUPS = setOf("여성기", "남성기", "음핵/요도")
    private val FACE_SKIP_SUBGROUPS = setOf("말풍선", "효과")
    private val ARM_SUBGROUPS = setOf("팔 형태", "한 팔 형태")
    private val LEG_SUBGROUPS = setOf("다리 형태", "발 형태")

    /** Workbench `selection-guidance.js`와 동일한 신체 부위 키포인트 요구 규칙. */
    fun requiredKeypointGroups(meta: WorkbenchTag?): List<List<String>> {
        if (meta == null) return emptyList()
        val req = ArrayList<List<String>>(2)
        when (meta.groupId) {
            "torso" -> {
                if (meta.subgroupName in CHEST_SUBGROUPS) req.add(listOf("chest"))
                if (meta.subgroupName in ABDOMEN_SUBGROUPS) req.add(listOf("navel"))
            }
            "genitals" -> {
                when (meta.subgroupName) {
                    "애널" -> req.add(listOf("buttock_center"))
                    in PERINEUM_SUBGROUPS -> req.add(listOf("perineum"))
                }
            }
            "expression_view" -> {
                if (meta.subgroupName !in FACE_SKIP_SUBGROUPS) req.add(listOf("face_center"))
            }
            "limbs" -> {
                if (meta.subgroupName in ARM_SUBGROUPS) req.add(listOf("right_elbow", "left_elbow"))
                if (meta.subgroupName in LEG_SUBGROUPS) req.add(listOf("right_knee", "left_knee"))
            }
        }
        return req
    }

    /** 단일 태그에 대한 키포인트 가시성 및 공분산 저점수 경고를 계산한다. */
    fun analyzeTag(
        rawTag: String,
        dict: WorkbenchDictionary?,
        annotation: PoseKeypointAnnotation?,
        estimates: Map<String, CandidateEstimate>,
    ): TagGuidanceStatus {
        val meta = dict?.find(rawTag)
        val norm = WorkbenchDictionary.canonicalNorm(rawTag)
        val est = estimates[norm] ?: meta?.let { estimates[WorkbenchDictionary.canonicalNorm(it.tag)] }
        val lift = est?.combinedLift
        val lowScore = lift != null && lift.isFinite() && lift < 0.75
        val missing = if (annotation != null) {
            requiredKeypointGroups(meta).filter { keys ->
                keys.none { annotation.hasPoint(it) }
            }.map { keys ->
                keys.mapNotNull { KEY_LABEL[it] }.distinct().joinToString(" 또는 ")
            }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        return TagGuidanceStatus(missingBodyParts = missing, lowScore = lowScore, score = lift)
    }

    /** 프롬프트 내 모든 토큰의 키포인트/공분산 경고 맵(key = canonicalNorm)을 생성한다. */
    fun analyzePrompt(
        prompt: String,
        dict: WorkbenchDictionary?,
        annotation: PoseKeypointAnnotation?,
        estimates: Map<String, CandidateEstimate>,
    ): Map<String, TagGuidanceStatus> {
        val tokens = WorkbenchDictionary.splitPromptTokens(prompt)
        if (tokens.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, TagGuidanceStatus>(tokens.size)
        for (raw in tokens) {
            val norm = WorkbenchDictionary.canonicalNorm(raw.removePrefix("@"))
            val status = analyzeTag(raw, dict, annotation, estimates)
            if (status.hasWarning) out[norm] = status
        }
        return out
    }

    fun parseAll(jsonText: String): Map<String, PoseKeypointAnnotation> {
        val root = JSONObject(jsonText)
        val out = HashMap<String, PoseKeypointAnnotation>(root.length() * 2)
        val keys = root.keys()
        while (keys.hasNext()) {
            val code = keys.next()
            val obj = root.optJSONObject(code) ?: continue
            val w = obj.optInt("w", 768)
            val h = obj.optInt("h", 768)
            val ptsObj = obj.optJSONObject("p")
            val pts = LinkedHashMap<String, Pair<Float, Float>>()
            if (ptsObj != null) {
                val pKeys = ptsObj.keys()
                while (pKeys.hasNext()) {
                    val pk = pKeys.next()
                    val arr = ptsObj.optJSONArray(pk) ?: continue
                    if (arr.length() >= 2) {
                        pts[pk] = arr.getDouble(0).toFloat() to arr.getDouble(1).toFloat()
                    }
                }
            }
            out[code] = PoseKeypointAnnotation(w, h, pts)
        }
        return out
    }
}

class PoseKeypointStore(private val assets: AssetManager) {
    private val lock = Mutex()
    private var cached: Map<String, PoseKeypointAnnotation>? = null

    suspend fun load(): Map<String, PoseKeypointAnnotation> = withContext(Dispatchers.IO) {
        lock.withLock {
            cached ?: runCatching {
                assets.open("pose_keypoints.json").bufferedReader(Charsets.UTF_8).use { PoseKeypoints.parseAll(it.readText()) }
            }.onFailure {
                Log.w("AnimaPose", "pose_keypoints.json을 읽지 못함", it)
            }.getOrDefault(emptyMap()).also { cached = it }
        }
    }

    fun peek(): Map<String, PoseKeypointAnnotation>? = cached
}
