package app.anima.phone.data

import android.content.res.AssetManager
import android.util.Log
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class MoodTier(val level: String, val label: String, val tag: String)
data class MoodFamily(val id: String, val label: String, val accent: String, val tiers: List<MoodTier>)
data class MoodCategorySpec(val id: String, val title: String)
data class MoodEstimateItem(
    val tag: String,
    val familyId: String,
    val score: Double,
    val zScore: Double,
    val lift: Double,
    val rawLift: Double,
)
data class MoodEstimationResult(
    val best: MoodEstimateItem?,
    val byTag: Map<String, MoodEstimateItem>,
    val ranked: List<MoodEstimateItem>,
    val informativeCount: Int,
    val sceneSeeds: List<String>,
)
data class RankedPart(val tag: String, val score: Double, val blocked: Boolean)
data class ExpressionPair(val eye: String, val mouth: String, val score: Double)
data class PredictedEffect(
    val tag: String,
    val group: String,
    val lift: Double,
    val estProb: Double,
    val rankScore: Double,
    val isDefaultBlush: Boolean,
)

data class FxSliderOption(val tag: String?, val label: String)
data class FxSliderSpec(val key: String, val label: String, val options: List<FxSliderOption>)
data class AuxChipSpec(val tag: String, val label: String, val requiresOpenEyes: Boolean = false)

data class ExprLayerSpec(val pakKey: String, val alpha: Float = 1f)
data class ExprPreviewComposition(
    val layers: List<ExprLayerSpec>,
    val symbols: Set<String>,
)

/** 사용자가 표정 믹서에서 직접 선택/숨김한 상태 (프롬프트 외부 보조 상태). */
data class ExpressionMixerState(
    val moodAutoMode: Boolean = true,
    val autoMoodChoice: String? = null,
    val autoPairChoice: Pair<String, String>? = null,
    val eyeOverride: String? = null, // ExpressionEngine.NORMAL_NONE이면 명시적 일반 눈
    val mouthOverride: String? = null, // ExpressionEngine.NORMAL_NONE이면 명시적 일반 입
    val browOverride: String? = null,
    val mutedSlots: Set<String> = emptySet(), // "mood", "eye", "mouth"
    val mutedAutoEffects: Set<String> = emptySet(),
)

data class TopMoodItem(
    val rank: Int,
    val tag: String,
    val label: String,
    val score: Double,
    val zScore: Double,
    val lift: Double,
    val rawLift: Double,
    val active: Boolean,
)

/** 현재 프롬프트 + 자동 표정 설정을 종합한 실시간 표정 스냅샷. */
data class ExpressionSnapshot(
    val est: MoodEstimationResult,
    val effMood: String?,
    val finalEye: String?,
    val finalMouth: String?,
    val finalBrow: String,
    val userMood: String?,
    val userEye: String?,
    val userMouth: String?,
    val userEffects: List<String>,
    val autoMoodOut: String?,
    val autoEyeOut: String?,
    val autoMouthOut: String?,
    val autoEffects: List<String>,
    val autoTags: List<String>,
    val autoPromptTags: List<String>,
    val mergedEffects: Set<String>,
    val predictedAutoTags: Set<String>,
    val contextTags: List<String>,
    val mouthOccluded: Boolean,
    val isLiftAuto: Boolean,
    val top5Moods: List<TopMoodItem>,
    val recommendedPairs: List<ExpressionPair>,
)

/** `assets/expr_chibi_manifest.json` 파싱 결과 및 레이어 조합기. */
class ExprChibiManifest(
    val base: String,
    val blankFace: String,
    val defaultMouthLayer: String,
    val defaultBrowLayer: String,
    val eyeStates: Map<String, Map<String, String>>,
    val mouthLayers: Map<String, String>,
    val browLayers: Map<String, String>,
    val fx: Map<String, String>,
) {
    fun resolveLayers(
        mood: String?,
        effEye: String?,
        effMouth: String?,
        effBrow: String?,
        activeEffects: Set<String>,
    ): ExprPreviewComposition {
        val has: (String) -> Boolean = { it in activeEffects }
        val variant = ExpressionEngine.resolveEyeStateVariant(activeEffects, mood, effEye)

        val eyeKey = when {
            effEye != null && eyeStates.containsKey(effEye) -> effEye
            effEye == "one_third_closed" && eyeStates.containsKey("half-closed eyes") -> "half-closed eyes"
            else -> "__default__"
        }
        val bucket = eyeStates[eyeKey] ?: eyeStates["__default__"].orEmpty()
        val defBucket = eyeStates["__default__"].orEmpty()
        val baseRel = bucket[variant] ?: bucket["plain"] ?: base

        val out = ArrayList<ExprLayerSpec>(10)
        if (baseRel.isNotBlank()) out.add(ExprLayerSpec(baseRel, 1f))

        if (has("shaded face") && fx["shaded"] != null) {
            out.add(ExprLayerSpec(fx.getValue("shaded"), 0.85f))
        }

        val blushLayer = when {
            has("full-face blush") && fx["full_face_blush"] != null -> ExprLayerSpec(fx.getValue("full_face_blush"), 1f)
            has("ear blush") && (fx["ear_blush"] ?: fx["blush"]) != null -> ExprLayerSpec((fx["ear_blush"] ?: fx["blush"])!!, 1f)
            has("nose blush") && (fx["nose_blush"] ?: fx["blush"]) != null -> ExprLayerSpec((fx["nose_blush"] ?: fx["blush"])!!, 1f)
            (has("blush") || has("blush stickers") || has("body blush")) && fx["blush"] != null -> ExprLayerSpec(fx.getValue("blush"), 1f)
            else -> null
        }
        if (blushLayer != null) out.add(blushLayer)

        val mouthRel = (effMouth?.let { mouthLayers[it] }) ?: defaultMouthLayer
        if (mouthRel.isNotBlank()) out.add(ExprLayerSpec(mouthRel, 1f))

        val browRel = (effBrow?.let { browLayers[it] }) ?: defaultBrowLayer
        if (browRel.isNotBlank()) out.add(ExprLayerSpec(browRel, 1f))

        // 2026-12-30 워크벤치 v5 업데이트: 눈물을 별도 알파 레이어로 합성해 동공 효과·땀과 자유롭게 조합
        val tearRel = when {
            has("streaming tears") -> bucket["streaming_tears_alpha"] ?: defBucket["streaming_tears_alpha"] ?: fx["streaming_tears"]
            has("tearing up") -> bucket["tearing_up_alpha"] ?: defBucket["tearing_up_alpha"] ?: fx["tearing_up"]
            else -> null
        }
        if (!tearRel.isNullOrBlank()) out.add(ExprLayerSpec(tearRel, 1f))

        when {
            has("very sweaty") && fx["very_sweaty"] != null -> out.add(ExprLayerSpec(fx.getValue("very_sweaty"), 1f))
            has("sweat") && fx["sweat"] != null -> out.add(ExprLayerSpec(fx.getValue("sweat"), 1f))
            has("sweatdrop") && fx["sweatdrop"] != null -> out.add(ExprLayerSpec(fx.getValue("sweatdrop"), 1f))
        }

        if (has("heavy breathing") && fx["heavy_breathing"] != null) {
            out.add(ExprLayerSpec(fx.getValue("heavy_breathing"), 1f))
        }
        if (has("puff of air") && fx["puff_of_air"] != null) {
            out.add(ExprLayerSpec(fx.getValue("puff_of_air"), 1f))
        }
        when {
            has("twitching") && fx["twitching"] != null -> out.add(ExprLayerSpec(fx.getValue("twitching"), 1f))
            has("trembling") && fx["trembling"] != null -> out.add(ExprLayerSpec(fx.getValue("trembling"), 1f))
        }

        val symbols = ExpressionEngine.COMIC_SYMBOL_TAGS.filterTo(LinkedHashSet()) { it in activeEffects }
        return ExprPreviewComposition(out, symbols)
    }

    fun resolveMiniFaceLayers(
        mood: String?,
        eye: String,
        mouth: String,
        expectedBlush: String?,
    ): List<ExprLayerSpec> {
        val isBaseEye = eye == ExpressionEngine.NORMAL_NONE
        val isNoMouth = mouth == ExpressionEngine.NORMAL_NONE
        val eyeForStats = if (isBaseEye) null else eye
        val eyeKey = when {
            !isBaseEye && eyeStates.containsKey(eye) -> eye
            eye == "one_third_closed" && eyeStates.containsKey("half-closed eyes") -> "half-closed eyes"
            else -> "__default__"
        }
        val eyeBucket = eyeStates[eyeKey] ?: eyeStates["__default__"].orEmpty()
        val baseRel = eyeBucket["plain"] ?: base
        val mouthRel = if (!isNoMouth && mouthLayers.containsKey(mouth)) mouthLayers.getValue(mouth) else defaultMouthLayer
        val browId = ExpressionEngine.defaultBrowForMood(mood, eyeForStats)
        val browRel = browLayers[browId] ?: defaultBrowLayer
        val blushLayer = when {
            expectedBlush == "full-face blush" && fx["full_face_blush"] != null -> ExprLayerSpec(fx.getValue("full_face_blush"), 1f)
            expectedBlush == "ear blush" && (fx["ear_blush"] ?: fx["blush"]) != null -> ExprLayerSpec((fx["ear_blush"] ?: fx["blush"])!!, 1f)
            expectedBlush == "nose blush" && (fx["nose_blush"] ?: fx["blush"]) != null -> ExprLayerSpec((fx["nose_blush"] ?: fx["blush"])!!, 1f)
            expectedBlush == "blush" && fx["blush"] != null -> ExprLayerSpec(fx.getValue("blush"), 1f)
            else -> null
        }
        return buildList(4) {
            if (baseRel.isNotBlank()) add(ExprLayerSpec(baseRel, 1f))
            if (blushLayer != null) add(blushLayer)
            if (mouthRel.isNotBlank()) add(ExprLayerSpec(mouthRel, 1f))
            if (browRel.isNotBlank()) add(ExprLayerSpec(browRel, 1f))
        }
    }

    companion object {
        fun parse(jsonText: String): ExprChibiManifest {
            val root = JSONObject(jsonText)
            fun mapObj(obj: JSONObject?): Map<String, String> {
                if (obj == null) return emptyMap()
                val out = LinkedHashMap<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    out[k] = obj.optString(k, "")
                }
                return out
            }
            val eyeStates = LinkedHashMap<String, Map<String, String>>()
            val esObj = root.optJSONObject("eyeStates")
            if (esObj != null) {
                val keys = esObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    eyeStates[k] = mapObj(esObj.optJSONObject(k))
                }
            }
            return ExprChibiManifest(
                base = root.optString("base", ""),
                blankFace = root.optString("blankFace", ""),
                defaultMouthLayer = root.optString("defaultMouthLayer", ""),
                defaultBrowLayer = root.optString("defaultBrowLayer", ""),
                eyeStates = eyeStates,
                mouthLayers = mapObj(root.optJSONObject("mouthLayers")),
                browLayers = mapObj(root.optJSONObject("browLayers")),
                fx = mapObj(root.optJSONObject("fx")),
            )
        }
    }
}

/**
 * Project Tagging Workbench의 표정 자동 추정·적용 및 표정 믹서 통계 엔진.
 * `expression_stats.json` (118개 표정/상황 태그 동시출현 행렬) + `tag_covariance.acov` (743×743 하이브리드 Lift)를
 * 결합해 기기 안에서 실시간(<2ms)으로 분위기/눈/입/효과를 추정한다.
 */
class ExpressionEngine(
    val totalRows: Long,
    val tags: List<String>,
    private val counts: IntArray,
    private val upper: IntArray,
    val labels: Map<String, String>,
    val moodFamilies: List<MoodFamily>,
    val eyeList: List<String>,
    val mouthList: List<String>,
    val contextList: List<String>,
    val effectGroups: Map<String, List<String>>,
) {
    private val n = tags.size
    private val index: Map<String, Int> = buildMap(n * 2) {
        tags.forEachIndexed { idx, t -> put(norm(t), idx) }
    }
    val moodSet: Set<String>
    val moodList: List<String>
    val moodFamilyByTag: Map<String, Pair<MoodFamily, MoodTier>>
    val eyeSet: Set<String> = eyeList.toSet()
    val mouthSet: Set<String> = mouthList.toSet()
    val contextSet: Set<String> = contextList.toSet()
    val effectGroupByTag: Map<String, String>
    val allEffectTags: Set<String>

    private val esMoodStats: Map<String, Pair<Double, Double>>
    @Volatile private var cachedWbCov: CovarianceRecommender? = null
    @Volatile private var cachedWbMoodStats: Map<String, Pair<Double, Double>>? = null

    init {
        val ms = LinkedHashSet<String>()
        val ml = ArrayList<String>()
        val mfam = LinkedHashMap<String, Pair<MoodFamily, MoodTier>>()
        for (fam in moodFamilies) {
            for (tier in fam.tiers) {
                val nt = norm(tier.tag)
                if (ms.add(nt)) ml.add(nt)
                mfam[nt] = fam to tier
            }
        }
        moodSet = ms
        moodList = ml
        moodFamilyByTag = mfam

        val egMap = LinkedHashMap<String, String>()
        val allEf = LinkedHashSet<String>()
        for ((gKey, list) in effectGroups) {
            for (t in list) {
                egMap[t] = gKey
                allEf.add(t)
            }
        }
        effectGroupByTag = egMap
        allEffectTags = allEf
        esMoodStats = buildEsMoodStats()
    }

    private fun buildEsMoodStats(): Map<String, Pair<Double, Double>> {
        val out = HashMap<String, Pair<Double, Double>>(moodList.size * 2)
        for (moodTag in moodList) {
            val vals = ArrayList<Double>(contextList.size)
            for (ctx in contextList) {
                if (joint(ctx, moodTag) >= 10) vals.add(log2Lift(ctx, moodTag, 15))
            }
            if (vals.size >= 3) {
                val mean = vals.sum() / vals.size
                var varSum = 0.0
                for (v in vals) {
                    val d = v - mean
                    varSum += d * d
                }
                out[moodTag] = mean to max(0.45, sqrt(varSum / vals.size))
            }
        }
        return out
    }

    private fun ensureWbMoodStats(cov: CovarianceRecommender?): Map<String, Pair<Double, Double>>? {
        if (cov == null) return null
        if (cachedWbCov === cov && cachedWbMoodStats != null) return cachedWbMoodStats
        val computed = cov.computeMoodLogLiftStats(moodList)
        cachedWbCov = cov
        cachedWbMoodStats = computed
        return computed
    }

    fun isExpressionTag(tag: String, dict: WorkbenchDictionary? = null): Boolean {
        val nt = norm(tag)
        if (nt.isEmpty()) return false
        if (nt in moodSet || nt in eyeSet || nt in mouthSet || nt in allEffectTags || nt in BROW_TAG_TO_ID) return true
        val gid = dict?.find(nt)?.groupId
        return gid == "expression_meta" || gid == "expression_view"
    }

    fun idx(tag: String): Int = index[norm(tag)] ?: -1
    fun count(tag: String): Int {
        val i = idx(tag)
        return if (i < 0) 0 else counts[i]
    }
    fun prob(tag: String): Double = count(tag).toDouble() / totalRows.toDouble()

    fun joint(a: String, b: String): Int {
        var i = idx(a)
        var j = idx(b)
        if (i < 0 || j < 0) return 0
        if (i > j) {
            val tmp = i
            i = j
            j = tmp
        }
        val pos = i * n - (i * (i - 1)) / 2 + (j - i)
        return if (pos in upper.indices) upper[pos] else 0
    }

    fun condProb(seed: String, target: String): Double {
        val c = count(seed)
        return if (c > 0) joint(seed, target).toDouble() / c.toDouble() else 0.0
    }

    fun lift(a: String, b: String, minJoint: Int = 8): Double {
        val ca = count(a).toDouble()
        val cb = count(b).toDouble()
        if (ca <= 0.0 || cb <= 0.0) return 0.0
        val jc = joint(a, b).toDouble()
        if (jc <= 0.0) return 0.0
        val raw = (jc * totalRows.toDouble()) / (ca * cb)
        return if (jc < minJoint) 1.0 + (raw - 1.0) * (jc / minJoint.toDouble()) else raw
    }

    fun log2Lift(a: String, b: String, minJoint: Int = 8): Double {
        val l = lift(a, b, minJoint)
        return if (l <= 0.0) -3.0 else (ln(l) / LN2).coerceIn(-3.0, 6.0)
    }

    fun korOf(tag: String): String {
        val nt = norm(tag)
        return labels[nt] ?: nt
    }

    fun isMouthOccluded(contextTags: Collection<String>): Boolean =
        contextTags.any { norm(it) in MOUTH_BLOCKING_CONTEXTS }

    fun isMouthBlocked(mouthTag: String, contextTags: Collection<String>, moodTag: String? = null): Boolean {
        if (isMouthOccluded(contextTags)) return true
        if (moodTag != null && moodTag in POSITIVE_MOODS && mouthTag in NEGATIVE_MOUTH_FOR_POSITIVE) return true
        if (moodTag != null && moodTag in NEGATIVE_MOODS && mouthTag in POSITIVE_MOUTH_FOR_NEGATIVE) return true
        if (moodTag != null && moodTag in SAD_MOODS && mouthTag in SAD_CONFLICT_MOUTHS) return true
        if (moodTag != null && moodTag in PLEASURE_MOODS && mouthTag in PLEASURE_CONFLICT_MOUTHS) return true
        if (moodTag != null && moodTag in NEUTRAL_MOODS && mouthTag in MOUTH_CONFLICTS_WITH_NEUTRAL) return true
        return false
    }

    fun isEyeBlocked(eyeTag: String, moodTag: String?): Boolean {
        if (moodTag == "sleeping" && eyeTag in EYES_CONFLICTS_WITH_SLEEPING) return true
        if (moodTag != null && moodTag in POSITIVE_MOODS && eyeTag in NEGATIVE_EYE_FOR_POSITIVE) return true
        if (moodTag != null && moodTag in SAD_MOODS && eyeTag in SAD_CONFLICT_EYES) return true
        if (moodTag != null && moodTag in SHY_MOODS && eyeTag in SHY_CONFLICT_EYES) return true
        if (moodTag != null && moodTag in PLEASURE_MOODS && eyeTag in PLEASURE_CONFLICT_EYES) return true
        return false
    }

    fun estimateMoodFromTags(
        selectedNorms: Set<String>,
        covariance: CovarianceRecommender?,
        dict: WorkbenchDictionary?,
    ): MoodEstimationResult {
        val sceneSeeds = selectedNorms.filter { it.isNotEmpty() && !isExpressionTag(it, dict) }
        val informativeSeeds = sceneSeeds.filter { !BARE_DEFAULT_SEED_RE.matches(it) }
        val ctxTags = selectedNorms.filter { it in contextSet && !isExpressionTag(it, dict) }

        if (informativeSeeds.isEmpty() && ctxTags.isEmpty()) {
            return MoodEstimationResult(null, emptyMap(), emptyList(), 0, emptyList())
        }

        val wbStats = ensureWbMoodStats(covariance)
        val scored = ArrayList<MoodEstimateItem>(moodList.size)

        for (moodTag in moodList) {
            var wbScore: Double? = null
            var wbLift = 1.0
            if (covariance != null && informativeSeeds.isNotEmpty()) {
                val est = covariance.estimateForSceneSeeds(moodTag, sceneSeeds, dict)
                if (est != null && est.used > 0 && est.combinedLift.isFinite() && est.combinedLift > 0.0) {
                    val damp = min(1.0, est.jointSum / 30.0)
                    val logL = if (est.averageLogLift.isFinite()) est.averageLogLift else (ln(est.combinedLift) / LN2)
                    val stat = wbStats?.get(moodTag)
                    var z = if (stat != null) damp * ((logL - stat.first) / stat.second) else damp * logL
                    if (est.combinedLift < 1.0) z = min(z, logL - 1.0)
                    wbScore = z
                    wbLift = est.combinedLift
                }
            }

            var esScore: Double? = null
            var esLift = 1.0
            if (ctxTags.isNotEmpty()) {
                var llSum = 0.0
                var hits = 0
                for (ctx in ctxTags) {
                    if (joint(ctx, moodTag) >= 10) hits++
                    llSum += log2Lift(ctx, moodTag, 15)
                }
                if (hits > 0) {
                    val avgLL = llSum / ctxTags.size.toDouble().pow(0.8)
                    esLift = 2.0.pow(avgLL)
                    val stat = esMoodStats[moodTag]
                    var z = if (stat != null) (avgLL - stat.first) / stat.second else avgLL
                    if (esLift < 1.0) z = min(z, avgLL - 1.0)
                    esScore = z
                }
            }

            if (wbScore == null && esScore == null) continue
            val finalScore: Double
            val displayLift: Double
            if (wbScore != null && esScore != null) {
                finalScore = 0.80 * wbScore + 0.20 * esScore
                displayLift = wbLift.pow(0.80) * esLift.pow(0.20)
            } else if (wbScore != null) {
                finalScore = wbScore
                displayLift = wbLift
            } else {
                finalScore = esScore!!
                displayLift = esLift
            }

            val adjustedScore = finalScore + Z_BASE_OFFSET
            val meta = moodFamilyByTag[moodTag]
            scored.add(
                MoodEstimateItem(
                    tag = moodTag,
                    familyId = meta?.first?.id ?: "",
                    score = adjustedScore,
                    zScore = finalScore,
                    lift = 2.0.pow(adjustedScore),
                    rawLift = displayLift,
                ),
            )
        }

        scored.sortByDescending { it.score }
        val byTag = scored.associateBy { it.tag }
        val top = scored.firstOrNull { it.rawLift >= 1.05 } ?: scored.firstOrNull()
        val confidentBest = if (top != null && (top.score >= 0.0 || top.rawLift >= 1.05)) top else null
        return MoodEstimationResult(
            best = confidentBest,
            byTag = byTag,
            ranked = scored,
            informativeCount = informativeSeeds.size + ctxTags.size,
            sceneSeeds = sceneSeeds,
        )
    }

    fun rankEyes(mood: String?, mouth: String?, contextTags: List<String>): List<RankedPart> {
        val seeds = ArrayList<Pair<String, Double>>()
        if (mood != null) seeds.add(mood to 1.0)
        if (mouth != null && mouth != NORMAL_NONE) seeds.add(mouth to 0.55)
        for (c in contextTags) seeds.add(c to 0.35)
        return eyeList.map { eye ->
            val blocked = isEyeBlocked(eye, mood)
            if (seeds.isEmpty()) {
                RankedPart(eye, log10(max(10, count(eye)).toDouble()), blocked)
            } else {
                var sum = 0.0
                var wSum = 0.0
                for ((sTag, w) in seeds) {
                    if (sTag == eye) continue
                    sum += w * log2Lift(sTag, eye, 10)
                    wSum += w
                }
                val avgLog2 = if (wSum > 0.0) sum / wSum.pow(0.8) else 0.0
                val jcMood = if (mood != null) joint(mood, eye) else count(eye)
                val cpMood = if (mood != null) condProb(mood, eye) else 0.05
                val score = if (blocked) -99.0 else avgLog2 + 0.3 * (ln(cpMood * 100.0 + 1.0) / LN2) + (if (jcMood < 12) -0.6 else 0.0)
                RankedPart(eye, score, blocked)
            }
        }.sortedByDescending { it.score }
    }

    fun rankMouths(mood: String?, eye: String?, contextTags: List<String>): List<RankedPart> {
        val seeds = ArrayList<Pair<String, Double>>()
        if (mood != null) seeds.add(mood to 1.0)
        if (eye != null && eye != NORMAL_NONE) seeds.add(eye to 0.55)
        for (c in contextTags) seeds.add(c to 0.35)
        return mouthList.map { mouth ->
            val blocked = isMouthBlocked(mouth, contextTags, mood)
            if (seeds.isEmpty()) {
                RankedPart(mouth, log10(max(10, count(mouth)).toDouble()) + (if (mouth in GENERIC_MOUTHS) -0.8 else 0.0), blocked)
            } else {
                var sum = 0.0
                var wSum = 0.0
                for ((sTag, w) in seeds) {
                    if (sTag == mouth) continue
                    sum += w * log2Lift(sTag, mouth, 10)
                    wSum += w
                }
                val avgLog2 = if (wSum > 0.0) sum / wSum.pow(0.8) else 0.0
                val jcMood = if (mood != null) joint(mood, mouth) else count(mouth)
                val cpMood = if (mood != null) condProb(mood, mouth) else 0.05
                val score = if (blocked) -99.0 else avgLog2 + 0.32 * (ln(cpMood * 100.0 + 1.0) / LN2) + (if (jcMood < 12) -0.6 else 0.0)
                RankedPart(mouth, score, blocked)
            }
        }.sortedByDescending { it.score }
    }

    fun getRecommendedPairList(
        mood: String?,
        contextTags: List<String>,
        sceneSeeds: List<String> = emptyList(),
        covariance: CovarianceRecommender? = null,
        dict: WorkbenchDictionary? = null,
        limit: Int = 12,
    ): List<ExpressionPair> {
        val candidates = ArrayList<ExpressionPair>()
        val effMood = mood ?: "smile"
        val minPairSupport = min(20, max(6, (count(effMood) * 0.002).toInt()))

        val wbEyeBonus = HashMap<String, Double>()
        val wbMouthBonus = HashMap<String, Double>()
        if (covariance != null && sceneSeeds.isNotEmpty()) {
            for (eye in eyeList) {
                val est = covariance.estimateForSceneSeeds(eye, sceneSeeds, dict)
                if (est != null && est.used > 0 && est.averageLogLift.isFinite()) {
                    wbEyeBonus[eye] = (est.averageLogLift * 0.35).coerceIn(-1.2, 1.6)
                }
            }
            for (mouth in mouthList) {
                val est = covariance.estimateForSceneSeeds(mouth, sceneSeeds, dict)
                if (est != null && est.used > 0 && est.averageLogLift.isFinite()) {
                    wbMouthBonus[mouth] = (est.averageLogLift * 0.35).coerceIn(-1.2, 1.6)
                }
            }
        }

        val mouthOccluded = isMouthOccluded(contextTags)
        val eyeCandidates = listOf(NORMAL_NONE) + eyeList
        if (mouthOccluded) {
            for (eye in eyeCandidates) {
                val isBaseEye = eye == NORMAL_NONE
                if (isBaseEye && mood == "sleeping") continue
                if (!isBaseEye && isEyeBlocked(eye, mood)) continue
                val score = if (isBaseEye) {
                    if (effMood in PLEASURE_MOODS) 1.45 else 2.45
                } else {
                    val lME = lift(effMood, eye, 15)
                    val cpME = condProb(effMood, eye)
                    (ln(max(0.25, lME)) / LN2) + 0.35 * (ln(cpME * 100.0 + 1.0) / LN2) + (wbEyeBonus[eye] ?: 0.0)
                }
                candidates.add(ExpressionPair(eye, NORMAL_NONE, score))
            }
            candidates.sortByDescending { it.score }
            return candidates.take(limit)
        }

        for (eye in eyeCandidates) {
            val isBaseEye = eye == NORMAL_NONE
            if (isBaseEye && mood == "sleeping") continue
            if (!isBaseEye && isEyeBlocked(eye, mood)) continue
            val logME = if (isBaseEye) {
                if (effMood in PLEASURE_MOODS) 1.45 else 2.45
            } else {
                val lME = lift(effMood, eye, 15)
                val jME = joint(effMood, eye)
                val cpME = condProb(effMood, eye)
                if (mood != null && (lME < 1.05 || jME < minPairSupport)) continue
                (ln(max(0.25, lME)) / LN2) + 0.35 * (ln(cpME * 100.0 + 1.0) / LN2) + (wbEyeBonus[eye] ?: 0.0)
            }

            for (mouth in mouthList) {
                if (mouth in PAIR_EXCLUDED_MOUTHS) continue
                if (isMouthBlocked(mouth, contextTags, mood)) continue
                val lMM = lift(effMood, mouth, 15)
                val jMM = joint(effMood, mouth)
                val cpMM = condProb(effMood, mouth)
                val isBasicMouth = mouth in GENERIC_MOUTHS
                if (mood != null && !isBasicMouth && (lMM < 1.05 || jMM < minPairSupport)) continue
                val lEM = if (isBaseEye) 1.0 else lift(eye, mouth, 10)
                if (!isBaseEye && lEM < 0.65) continue

                var ctxBonus = 0.0
                if (contextTags.isNotEmpty()) {
                    var cs = 0.0
                    for (c in contextTags) {
                        cs += if (isBaseEye) log2Lift(c, mouth, 10) else 0.5 * (log2Lift(c, eye, 10) + log2Lift(c, mouth, 10))
                    }
                    ctxBonus = (cs / contextTags.size) * 0.35
                }
                val logMM = (ln(max(0.35, lMM)) / LN2) + 0.35 * (ln(cpMM * 100.0 + 1.0) / LN2) + (wbMouthBonus[mouth] ?: 0.0) + (if (isBasicMouth) 0.35 else 0.0)
                val pairBonus = if (isBaseEye) 0.0 else 0.45 * (ln(max(0.4, lEM)) / LN2)
                candidates.add(ExpressionPair(eye, mouth, logME + logMM + pairBonus + ctxBonus))
            }
        }

        if (candidates.size < 8) {
            val seen = candidates.mapTo(HashSet()) { "${it.eye}||${it.mouth}" }
            for (eye in eyeList) {
                if (isEyeBlocked(eye, mood)) continue
                for (mouth in mouthList) {
                    if (mouth in PAIR_EXCLUDED_MOUTHS || isMouthBlocked(mouth, contextTags, mood)) continue
                    val k = "$eye||$mouth"
                    if (!seen.add(k)) continue
                    val score =
                        (ln(max(0.25, lift(effMood, eye, 5))) / LN2) +
                            (ln(max(0.25, lift(effMood, mouth, 5))) / LN2) +
                            0.45 * (ln(max(0.25, lift(eye, mouth, 5))) / LN2) +
                            (wbEyeBonus[eye] ?: 0.0) +
                            (wbMouthBonus[mouth] ?: 0.0) - 2.5
                    candidates.add(ExpressionPair(eye, mouth, score))
                }
            }
        }

        candidates.sortByDescending { it.score }
        val out = ArrayList<ExpressionPair>(limit)
        val usedKeys = HashSet<String>()
        while (out.size < limit) {
            val roundEyes = HashSet<String>()
            val roundMouths = HashSet<String>()
            var added = 0
            for (c in candidates) {
                val pk = "${c.eye}||${c.mouth}"
                if (pk in usedKeys || c.eye in roundEyes || c.mouth in roundMouths) continue
                out.add(c)
                usedKeys.add(pk)
                roundEyes.add(c.eye)
                roundMouths.add(c.mouth)
                added++
                if (out.size >= limit || added >= 4) break
            }
            if (added == 0) break
        }
        return out
    }

    fun predictAutoEffects(
        mood: String?,
        eye: String?,
        mouth: String?,
        contextTags: List<String>,
        defaultBlush: Boolean = true,
        maxAuto: Int = 3,
    ): List<PredictedEffect> {
        val seeds = ArrayList<Pair<String, Double>>()
        if (mood != null) seeds.add(mood to 1.0)
        if (eye != null && eye != NORMAL_NONE) seeds.add(eye to 0.7)
        if (mouth != null && mouth != NORMAL_NONE) seeds.add(mouth to 0.7)
        for (c in contextTags) seeds.add(c to 0.55)
        if (seeds.isEmpty()) return emptyList()

        val pickedByGroup = ArrayList<PredictedEffect>()
        val wNorm = seeds.sumOf { it.second }.pow(0.78)

        for (gKey in AUTO_EFFECT_GROUPS) {
            val groupTags = effectGroups[gKey].orEmpty()
            var best: PredictedEffect? = null
            for (ef in groupTags) {
                if (ef in MANUAL_ONLY_EFFECTS) continue
                val baseP = prob(ef)
                if (baseP <= 0.0) continue
                if (mood != null && condProb(mood, ef) < (if (baseP >= 0.05) 0.08 else 0.01)) continue
                var llSum = 0.0
                var supportHits = 0
                for ((sTag, w) in seeds) {
                    if (sTag == ef) continue
                    if (joint(sTag, ef) >= 10) supportHits++
                    llSum += w * log2Lift(sTag, ef, 15)
                }
                if (supportHits == 0) continue
                val combLift = 2.0.pow(llSum / max(0.8, wNorm))
                val estProb = min(0.98, baseP * combLift)
                val passes = when {
                    ef == "sweat" -> estProb >= 0.22 && combLift >= 1.65
                    ef == "full-face blush" -> combLift >= 2.2 && (if (mood != null) mood in FULL_BLUSH_MOODS else estProb >= 0.02)
                    baseP >= 0.05 -> estProb >= 0.42 && combLift >= 1.3
                    else -> combLift >= 4.5 && estProb >= 0.02
                }
                if (!passes) continue
                val specificityBonus = if (ef == "full-face blush" && mood != null && mood in FULL_BLUSH_MOODS) 2.4 else 0.0
                val rankScore = (ln(combLift) / LN2) + 0.5 * (ln(max(0.01, estProb * 10.0)) / LN2) + specificityBonus
                if (best == null || rankScore > best.rankScore) {
                    best = PredictedEffect(ef, gKey, combLift, estProb, rankScore, isDefaultBlush = false)
                }
            }
            if (best != null) pickedByGroup.add(best)
        }

        pickedByGroup.sortByDescending { it.rankScore }
        val result = pickedByGroup.take(maxAuto).toMutableList()
        if (defaultBlush && result.none { it.group == "blush" } && (mood == null || mood !in LOW_BLUSH_MOODS)) {
            val expected = predictExpectedBlush(mood, eye, mouth, contextTags)
            if (expected != null) {
                val blushLift = max(1.0, if (mood != null) lift(mood, expected, 10) else 1.0)
                result.add(
                    0,
                    PredictedEffect(
                        tag = expected,
                        group = "blush",
                        lift = blushLift,
                        estProb = (prob(expected) * blushLift).coerceIn(0.05, 0.95),
                        rankScore = 0.0,
                        isDefaultBlush = true,
                    ),
                )
            }
        }
        return result
    }

    fun predictExpectedBlush(mood: String?, eye: String?, mouth: String?, contextTags: List<String> = emptyList()): String? {
        val m = mood?.let(::norm)
        if (m != null && m in LOW_BLUSH_MOODS) return null
        if (m != null && m in FULL_BLUSH_MOODS) return "full-face blush"
        if (m != null && m in SHY_MOODS) {
            if (lift(m, "full-face blush", 15) >= 3.2) return "full-face blush"
            if (lift(m, "ear blush", 15) >= 2.6) return "ear blush"
            return "nose blush"
        }
        if (m != null && m in PLEASURE_MOODS) return "ear blush"
        val seeds = ArrayList<Pair<String, Double>>()
        if (m != null) seeds.add(m to 1.0)
        if (eye != null && eye != NORMAL_NONE) seeds.add(norm(eye) to 0.6)
        if (mouth != null && mouth != NORMAL_NONE) seeds.add(norm(mouth) to 0.6)
        for (c in contextTags) seeds.add(norm(c) to 0.45)
        if (seeds.isEmpty()) return null
        var llBlush = 0.0
        var wSum = 0.0
        for ((sTag, w) in seeds) {
            llBlush += w * log2Lift(sTag, "blush", 15)
            wSum += w
        }
        val blushLift = 2.0.pow(llBlush / max(0.8, wSum.pow(0.8)))
        return when {
            blushLift >= 2.1 -> "nose blush"
            blushLift >= 1.1 -> "blush"
            else -> null
        }
    }

    /** 프롬프트 문자열 + 믹서 상태 + 자동 표정 설정으로부터 현재 표정 스냅샷을 계산한다. */
    fun computeSnapshot(
        prompt: String,
        mixerState: ExpressionMixerState,
        autoExprEnabled: Boolean,
        covariance: CovarianceRecommender?,
        dict: WorkbenchDictionary?,
        translateTags: Boolean = true,
        defaultBlush: Boolean = true,
    ): ExpressionSnapshot {
        val selectedNorms = WorkbenchDictionary.parseNormalizedTags(prompt).toSet()
        val contextTags = selectedNorms.filter { it in contextSet || it in MOUTH_BLOCKING_CONTEXTS }
        val mouthOccluded = isMouthOccluded(contextTags)
        val est = estimateMoodFromTags(selectedNorms, covariance, dict)

        val userMood = moodSet.firstOrNull { it in selectedNorms }
        var userEye: String? = null
        for (e in eyeList) {
            if (e !in selectedNorms) continue
            if (userEye == null || (userEye in GENERIC_EYE_FALLBACKS && e !in GENERIC_EYE_FALLBACKS)) {
                userEye = e
                if (e !in GENERIC_EYE_FALLBACKS) break
            }
        }
        var userMouth: String? = null
        for (mo in mouthList) {
            if (mo !in selectedNorms) continue
            if (userMouth == null || (userMouth in GENERIC_MOUTH_FALLBACKS && mo !in GENERIC_MOUTH_FALLBACKS)) {
                userMouth = mo
                if (mo !in GENERIC_MOUTH_FALLBACKS) break
            }
        }
        val userBrow = BROW_TAG_TO_ID.entries.firstOrNull { it.key in selectedNorms }?.value

        val userEffects = ArrayList<String>()
        val occupiedEffectGroups = HashSet<String>()
        for (nTag in selectedNorms) {
            if (nTag in allEffectTags) {
                userEffects.add(nTag)
                val gKey = effectGroupByTag[nTag]
                if (gKey != null && gKey in EXCLUSIVE_EFFECT_GROUPS) occupiedEffectGroups.add(gKey)
            }
        }

        val top5Ranked = est.ranked.take(5)
        val chosenAuto = mixerState.autoMoodChoice?.takeIf { choice -> top5Ranked.any { it.tag == choice } }
        val autoMood = chosenAuto ?: est.best?.tag ?: est.ranked.firstOrNull()?.tag ?: (if (autoExprEnabled) "smile" else null)
        val effMood = userMood ?: if (autoExprEnabled || mixerState.moodAutoMode) autoMood else null
        val recPairs = getRecommendedPairList(effMood, contextTags, est.sceneSeeds, covariance, dict, limit = 12)
        val topPair = recPairs.firstOrNull()

        val autoTags = ArrayList<String>()
        val autoMoodOut = if (autoExprEnabled && userMood == null && "mood" !in mixerState.mutedSlots && autoMood != null) autoMood else null
        val chosenEye = mixerState.autoPairChoice?.first ?: topPair?.eye
        val chosenMouth = mixerState.autoPairChoice?.second ?: topPair?.mouth
        val autoEyeOut = if (autoExprEnabled && userEye == null && "eye" !in mixerState.mutedSlots && mixerState.eyeOverride != NORMAL_NONE && chosenEye != null && chosenEye != NORMAL_NONE) {
            chosenEye
        } else {
            null
        }
        val autoMouthOut = if (autoExprEnabled && !mouthOccluded && userMouth == null && "mouth" !in mixerState.mutedSlots && mixerState.mouthOverride != NORMAL_NONE && chosenMouth != null && chosenMouth != NORMAL_NONE) {
            chosenMouth
        } else {
            null
        }

        if (autoMoodOut != null) autoTags.add(autoMoodOut)
        if (autoEyeOut != null) autoTags.add(autoEyeOut)
        if (autoMouthOut != null) autoTags.add(autoMouthOut)

        val baseEyeExplicit = chosenEye == NORMAL_NONE || "eye" in mixerState.mutedSlots || mixerState.eyeOverride == NORMAL_NONE
        val finalEye = when {
            userEye != null -> userEye
            mixerState.eyeOverride == NORMAL_NONE -> null
            autoEyeOut != null -> autoEyeOut
            baseEyeExplicit -> null
            else -> defaultEyeForMood(effMood)
        }
        val finalMouth = when {
            userMouth != null -> userMouth
            mouthOccluded || mixerState.mouthOverride == NORMAL_NONE || "mouth" in mixerState.mutedSlots -> null
            autoMouthOut != null -> autoMouthOut
            chosenMouth == NORMAL_NONE -> null
            else -> defaultMouthForMood(effMood)
        }
        val finalBrow = userBrow ?: mixerState.browOverride ?: defaultBrowForMood(effMood, finalEye)

        val predicted = if (effMood != null || finalEye != null || finalMouth != null) {
            predictAutoEffects(effMood, finalEye, finalMouth, contextTags, defaultBlush = defaultBlush, maxAuto = 3)
        } else {
            emptyList()
        }
        val predictedTags = predicted.mapTo(LinkedHashSet()) { it.tag }

        val autoEffects = ArrayList<String>()
        if (autoExprEnabled) {
            for (item in predicted) {
                if (item.tag in mixerState.mutedAutoEffects) continue
                if (item.tag in selectedNorms) continue
                val gKey = effectGroupByTag[item.tag]
                if (gKey != null && gKey in occupiedEffectGroups) continue
                autoEffects.add(item.tag)
                autoTags.add(item.tag)
            }
        }

        // 강제 의존성 확장 (예: `> <` -> `closed eyes`, `screaming` -> `open mouth`)
        val autoPromptTags = ArrayList<String>()
        val seenOut = HashSet<String>()
        fun pushOut(t: String) {
            val nt = norm(t)
            if (nt.isEmpty() || !seenOut.add(nt)) return
            autoPromptTags.add(t)
        }
        for (t in autoTags) {
            pushOut(t)
            val deps = dict?.find(t)?.dependencies.orEmpty()
            for (d in deps) pushOut(d)
        }

        val mergedEffects = LinkedHashSet<String>(userEffects)
        if (autoExprEnabled) {
            mergedEffects.addAll(autoEffects)
        }

        val activeMood = userMood ?: if (autoExprEnabled) autoMoodOut else (if (mixerState.moodAutoMode) (chosenAuto ?: est.best?.tag) else null)
        val top5Moods = top5Ranked.mapIndexed { i, item ->
            TopMoodItem(
                rank = i + 1,
                tag = item.tag,
                label = if (translateTags) korOf(item.tag) else item.tag,
                score = item.score,
                zScore = item.zScore,
                lift = item.lift,
                rawLift = item.rawLift,
                active = activeMood == item.tag,
            )
        }
        val isLiftAuto = (mixerState.moodAutoMode || autoExprEnabled) && est.best != null && effMood == est.best.tag && userMood == null

        return ExpressionSnapshot(
            est = est,
            effMood = effMood,
            finalEye = finalEye,
            finalMouth = finalMouth,
            finalBrow = finalBrow,
            userMood = userMood,
            userEye = userEye,
            userMouth = userMouth,
            userEffects = userEffects,
            autoMoodOut = autoMoodOut,
            autoEyeOut = autoEyeOut,
            autoMouthOut = autoMouthOut,
            autoEffects = autoEffects,
            autoTags = autoTags,
            autoPromptTags = autoPromptTags,
            mergedEffects = mergedEffects,
            predictedAutoTags = predictedTags,
            contextTags = contextTags,
            mouthOccluded = mouthOccluded,
            isLiftAuto = isLiftAuto,
            top5Moods = top5Moods,
            recommendedPairs = recPairs,
        )
    }

    companion object {
        const val NORMAL_NONE = "__none__"
        private const val LN2 = 0.6931471805599453
        private const val Z_BASE_OFFSET = 0.70

        val MOOD_CATEGORIES = listOf(
            MoodCategorySpec("pleasure", "쾌락류 분위기"),
            MoodCategorySpec("shyness", "부끄러움류 분위기"),
            MoodCategorySpec("fatigue", "졸림/탈진류"),
            MoodCategorySpec("fear", "놀람/공포류"),
            MoodCategorySpec("teasing", "유혹/장난"),
            MoodCategorySpec("joy", "즐거움/행복함"),
            MoodCategorySpec("sadness", "슬픔/침울함"),
            MoodCategorySpec("neutral", "무표정/무신경"),
            MoodCategorySpec("anger", "짜증/분노"),
        )

        val FX_SLIDERS = listOf(
            FxSliderSpec(
                "blush",
                "홍조",
                listOf(
                    FxSliderOption(null, "없음"),
                    FxSliderOption("blush", "홍조"),
                    FxSliderOption("nose blush", "코"),
                    FxSliderOption("ear blush", "귀"),
                    FxSliderOption("full-face blush", "전체"),
                ),
            ),
            FxSliderSpec(
                "tears",
                "눈물",
                listOf(
                    FxSliderOption(null, "없음"),
                    FxSliderOption("tearing up", "고임"),
                    FxSliderOption("streaming tears", "흐름"),
                ),
            ),
            FxSliderSpec(
                "sweat",
                "땀",
                listOf(
                    FxSliderOption(null, "없음"),
                    FxSliderOption("sweat", "땀"),
                    FxSliderOption("very sweaty", "범벅"),
                ),
            ),
            FxSliderSpec(
                "tremble",
                "떨림",
                listOf(
                    FxSliderOption(null, "없음"),
                    FxSliderOption("trembling", "떨림"),
                    FxSliderOption("twitching", "경련"),
                ),
            ),
        )

        val AUX_EYE_FX = listOf(
            AuxChipSpec("empty eyes", "죽은 눈", requiresOpenEyes = true),
            AuxChipSpec("@ @", "뱅글 눈", requiresOpenEyes = true),
            AuxChipSpec("heart-shaped pupils", "하트 동공", requiresOpenEyes = true),
            AuxChipSpec("constricted pupils", "축소 동공", requiresOpenEyes = true),
        )
        val AUX_EXTRA = listOf(
            AuxChipSpec("heavy breathing", "거친 숨"),
            AuxChipSpec("saliva", "침"),
            AuxChipSpec("drooling", "군침"),
            AuxChipSpec("shaded face", "음영"),
        )
        val AUX_SYMBOLS = listOf(
            AuxChipSpec("sweatdrop", "💧"),
            AuxChipSpec("spoken heart", "♥"),
            AuxChipSpec("spoken anger vein", "💢"),
            AuxChipSpec("spoken ellipsis", "…"),
            AuxChipSpec("zzz", "Zzz"),
            AuxChipSpec("question mark", "?"),
            AuxChipSpec("exclamation mark", "!"),
            AuxChipSpec("puff of air", "💨"),
        )

        val COMIC_SYMBOL_TAGS = setOf(
            "spoken heart", "spoken anger vein", "spoken ellipsis", "zzz", "question mark", "exclamation mark",
        )
        val AUTO_EFFECT_GROUPS = listOf("blush", "sweat", "breath", "tremble", "tears", "saliva")
        val EXCLUSIVE_EFFECT_GROUPS = setOf("blush", "sweat", "breath", "tremble", "tears", "saliva", "eye_fx")
        val MANUAL_ONLY_EFFECTS = setOf(
            "sweatdrop", "light blush", "blush stickers", "ear blush", "body blush", "saliva trail", "puff of air",
        )
        val FULL_BLUSH_MOODS = setOf("flustered", "fucked silly")
        val BROW_TAG_TO_ID = mapOf(
            "furrowed brow" to "angry",
            "v-shaped eyebrows" to "angry",
            "raised eyebrows" to "surprised",
            "raised eyebrow" to "surprised",
        )

        val REMOVED_EYES = setOf("narrowed eyes", "uneven eyes")
        val REMOVED_MOODS = setOf("ahegao")
        val GENERIC_MOUTHS = setOf("open mouth", "closed mouth")
        val GENERIC_EYE_FALLBACKS = setOf("closed eyes")
        val GENERIC_MOUTH_FALLBACKS = setOf("open mouth", "closed mouth")
        val PAIR_EXCLUDED_MOUTHS = setOf("smug")
        val POSITIVE_MOODS = setOf("smile", "happy", "excited", "naughty face", "seductive smile")
        val NEGATIVE_MOUTH_FOR_POSITIVE = setOf("screaming", ">:(", ":<", "clenched teeth", "pout", "wavy mouth")
        val NEGATIVE_EYE_FOR_POSITIVE = setOf("rolling eyes", "wince")
        val POSITIVE_MOUTH_FOR_NEGATIVE = setOf(":d", "grin", ">:)", "smug")
        val NEGATIVE_MOODS = setOf("crying", "sad", "scared", "angry", "frown", "annoyed", "nervous")
        val SAD_MOODS = setOf("crying", "sad")
        val SAD_CONFLICT_EYES = setOf("^ ^", "one eye closed")
        val SAD_CONFLICT_MOUTHS = setOf("tongue out")
        val SHY_MOODS = setOf("shy", "embarrassed", "flustered")
        val SHY_CONFLICT_EYES = setOf("jitome")
        val PLEASURE_MOODS = setOf("torogao", "fucked silly")
        val PLEASURE_CONFLICT_EYES = setOf("jitome")
        val PLEASURE_CONFLICT_MOUTHS = setOf("pout", "dot mouth", ":<", ">:(")
        val NEUTRAL_MOODS = setOf("expressionless", "blank stare")
        val MOUTH_CONFLICTS_WITH_NEUTRAL = setOf("screaming", ":d", "grin", "tongue out", ">:)")
        val CLOSED_EYE_TAGS = setOf("> <", "^ ^", "closed eyes", "u u", "= =")
        val EYE_FX_TAGS = setOf("heart-shaped pupils", "constricted pupils", "empty eyes", "@ @")
        val MOUTH_BLOCKING_CONTEXTS = setOf(
            "gag", "ball gag", "bit gag", "cloth gag", "ring gag", "tape gag", "wiffle gag",
            "irrumatio", "deepthroat", "fellatio", "cunnilingus", "standing cunnilingus", "anilingus",
            "kiss", "french kiss", "licking penis", "tentacle in mouth", "cum in mouth",
            "covering own mouth", "covering face",
        )
        val EYES_CONFLICTS_WITH_SLEEPING = setOf("wide-eyed", "rolling eyes", "jitome", "one eye closed")
        val LOW_BLUSH_MOODS = setOf("expressionless", "blank stare", "angry", "annoyed", "sleeping")
        private val BARE_DEFAULT_SEED_RE = Regex("^(?:1girl|solo)$")

        fun norm(tag: String?): String = WorkbenchDictionary.canonicalNorm(tag.orEmpty())

        fun defaultEyeForMood(mood: String?): String? = when (mood) {
            "torogao", "sleepy" -> "half-closed eyes"
            "fucked silly" -> "rolling eyes"
            "exhausted" -> "one_third_closed"
            "sleeping" -> "u u"
            "flustered", "nervous", "surprised", "scared", "excited" -> "wide-eyed"
            "naughty face", "seductive smile" -> "narrowed eyes"
            "happy" -> "^ ^"
            "crying" -> "closed eyes"
            "pout", "annoyed" -> "jitome"
            else -> null
        }

        fun defaultMouthForMood(mood: String?): String? = when (mood) {
            "happy", "excited" -> ":d"
            "naughty face", "seductive smile" -> ">:)"
            "embarrassed", "shy", "flustered", "scared", "nervous", "crying", "sad" -> "wavy mouth"
            "frown" -> ">:("
            "pout", "annoyed" -> "pout"
            "angry" -> "clenched teeth"
            "surprised" -> ":o"
            "torogao", "fucked silly", "sleeping", "sleepy", "exhausted" -> "parted lips"
            "expressionless", "blank stare" -> "closed mouth"
            else -> null
        }

        fun defaultBrowForMood(mood: String?, effEye: String?): String {
            when (mood) {
                "angry", "annoyed", "frown", "pout" -> return "angry"
                "surprised" -> return "surprised"
                "crying", "sad", "shy", "embarrassed", "flustered", "torogao", "fucked silly", "nervous", "scared" -> return "sad"
                "happy", "excited", "smile", "naughty face", "seductive smile" -> return "happy"
                "sleepy", "exhausted", "sleeping", "expressionless", "blank stare" -> return "flat"
            }
            return when (effEye) {
                "jitome", "= =", "half-closed eyes" -> "flat"
                "wide-eyed", "o o" -> "surprised"
                "wince", "rolling eyes" -> "sad"
                "narrowed eyes" -> "angry"
                "^ ^" -> "happy"
                else -> "neutral"
            }
        }

        fun resolveEyeStateVariant(activeEffects: Set<String>, @Suppress("UNUSED_PARAMETER") mood: String?, effEye: String?): String {
            val eyesClosed = effEye != null && effEye in CLOSED_EYE_TAGS
            if (!eyesClosed) {
                if ("@ @" in activeEffects) return "spiral_eyes"
                if ("heart-shaped pupils" in activeEffects) return "heart_pupils"
                if ("constricted pupils" in activeEffects) return "constricted_pupils"
                if ("empty eyes" in activeEffects) return "empty_eyes"
            }
            return "plain"
        }

        /** 자동 표정 ON일 때 생성 프롬프트 끝에 부족한 자동 표정 태그들을 중복 없이 덧붙인다. */
        fun applyAutoExpressionToPrompt(
            prompt: String,
            snapshot: ExpressionSnapshot?,
            enabled: Boolean,
        ): String {
            if (!enabled || snapshot == null || snapshot.autoPromptTags.isEmpty()) return prompt
            val tokens = prompt.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            val existing = tokens.mapTo(HashSet()) { norm(it) }
            for (tag in snapshot.autoPromptTags) {
                val nt = norm(tag)
                if (nt.isNotEmpty() && existing.add(nt)) {
                    tokens.add(tag)
                }
            }
            return tokens.joinToString(", ")
        }

        fun parse(jsonText: String): ExpressionEngine {
            val root = JSONObject(jsonText)
            val totalRows = max(1L, root.optLong("totalRows", 1L))
            val tagsArr = root.optJSONArray("tags") ?: JSONArray()
            val tags = List(tagsArr.length()) { tagsArr.getString(it) }
            val countsArr = root.optJSONArray("counts") ?: JSONArray()
            val counts = IntArray(countsArr.length()) { countsArr.getInt(it) }
            val upperArr = root.optJSONArray("jointUpper") ?: JSONArray()
            val upper = IntArray(upperArr.length()) { upperArr.getInt(it) }

            val labels = LinkedHashMap<String, String>()
            val labelsObj = root.optJSONObject("labels")
            if (labelsObj != null) {
                val keys = labelsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    labels[norm(k)] = labelsObj.optString(k, k)
                }
            }

            val moodFamilies = ArrayList<MoodFamily>()
            val famArr = root.optJSONArray("moodFamilies") ?: JSONArray()
            for (i in 0 until famArr.length()) {
                val fo = famArr.getJSONObject(i)
                val tArr = fo.optJSONArray("tiers") ?: JSONArray()
                val tiers = ArrayList<MoodTier>()
                for (j in 0 until tArr.length()) {
                    val to = tArr.getJSONObject(j)
                    val tag = to.getString("tag")
                    if (norm(tag) in REMOVED_MOODS) continue
                    tiers.add(MoodTier(to.optString("level", ""), to.optString("label", ""), tag))
                }
                moodFamilies.add(MoodFamily(fo.getString("id"), fo.optString("label", ""), fo.optString("accent", "#94a3b8"), tiers))
            }

            val slotsObj = root.optJSONObject("slots") ?: JSONObject()
            fun strList(arr: JSONArray?): List<String> =
                if (arr == null) emptyList() else List(arr.length()) { norm(arr.getString(it)) }

            val eyeList = strList(slotsObj.optJSONArray("eyes")).filter { it !in REMOVED_EYES }
            val mouthList = strList(slotsObj.optJSONArray("mouth"))
            val contextList = strList(slotsObj.optJSONArray("context"))

            val effectGroups = LinkedHashMap<String, MutableList<String>>()
            val efObj = slotsObj.optJSONObject("effects")
            if (efObj != null) {
                val keys = efObj.keys()
                while (keys.hasNext()) {
                    val gKey = keys.next()
                    if (gKey == "mouth_fx") continue
                    val list = strList(efObj.optJSONArray(gKey))
                        .filter { it != "crying with eyes open" && it != "fang" && it != "tears" }
                        .toMutableList()
                    if (gKey == "breath") list.removeAll { it == "puff of air" }
                    if (gKey == "sweat") list.removeAll { it == "sweatdrop" }
                    if (gKey == "blush") {
                        list.removeAll { it == "light blush" }
                        if ("ear blush" !in list) list.add("ear blush")
                    }
                    if (gKey == "symbol" || gKey == "symbols") {
                        if ("puff of air" !in list) list.add("puff of air")
                        if ("sweatdrop" !in list) list.add("sweatdrop")
                    }
                    effectGroups[gKey] = list
                }
            }
            val symKey = if ("symbol" in effectGroups) "symbol" else "symbols"
            val symList = effectGroups.getOrPut(symKey) { mutableListOf() }
            if ("puff of air" !in symList) symList.add("puff of air")
            if ("sweatdrop" !in symList) symList.add("sweatdrop")

            return ExpressionEngine(
                totalRows = totalRows,
                tags = tags,
                counts = counts,
                upper = upper,
                labels = labels,
                moodFamilies = moodFamilies,
                eyeList = eyeList,
                mouthList = mouthList,
                contextList = contextList,
                effectGroups = effectGroups,
            )
        }
    }
}

/** `assets/expression_stats.json` 및 `assets/expr_chibi_manifest.json` 지연 로더. */
class ExpressionStore(private val assets: AssetManager) {
    private val lock = Mutex()
    @Volatile private var engine: ExpressionEngine? = null
    @Volatile private var manifest: ExprChibiManifest? = null

    fun peekEngine(): ExpressionEngine? = engine
    fun peekManifest(): ExprChibiManifest? = manifest

    suspend fun loadEngine(): ExpressionEngine? = engine ?: lock.withLock {
        engine ?: withContext(Dispatchers.IO) {
            runCatching {
                assets.open("expression_stats.json").bufferedReader(Charsets.UTF_8).use { ExpressionEngine.parse(it.readText()) }
            }.onFailure { Log.w(TAG, "expression_stats.json 로드 실패", it) }.getOrNull()
        }?.also { engine = it }
    }

    suspend fun loadManifest(): ExprChibiManifest? = manifest ?: lock.withLock {
        manifest ?: withContext(Dispatchers.IO) {
            runCatching {
                assets.open("expr_chibi_manifest.json").bufferedReader(Charsets.UTF_8).use { ExprChibiManifest.parse(it.readText()) }
            }.onFailure { Log.w(TAG, "expr_chibi_manifest.json 로드 실패", it) }.getOrNull()
        }?.also { manifest = it }
    }

    private companion object {
        const val TAG = "ExpressionStore"
    }
}
