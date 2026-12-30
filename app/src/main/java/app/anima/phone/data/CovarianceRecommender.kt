package app.anima.phone.data

import android.content.res.AssetManager
import android.util.Log
import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 두 태그 (seed -> candidate) 사이의 정확한 베르누이 공분산·상관계수(phi)·리프트 통계. */
data class PairMetrics(
    val seedTag: String,
    val candidateTag: String,
    val jointProb: Double,
    val conditionalProb: Double,
    val covariance: Double,
    val effect: Double,
    val phi: Double,
    val lift: Double,
    val logLift: Double,
)

enum class RecommendationState { IN_USE, RECOMMENDED, NEUTRAL, DISCOURAGED }

enum class RecommendationSort(val label: String) {
    LIFT("추천 배율순"),
    COVARIANCE("공분산순"),
    PHI("상관계수(φ)순"),
}

/** 표정 자동 추정기용 장면 시드별 후보 추정치. */
data class SceneSeedEstimate(
    val used: Int,
    val combinedLift: Double,
    val averageLogLift: Double,
    val jointSum: Double,
)

/** 현재 프롬프트 시드 조합에 대한 후보 태그의 공분산·리프트 추정 결과. */
data class CandidateEstimate(
    val tag: String,
    val groupId: String,
    val baseline: Double,
    val candidateCount: Int,
    val predictedProbability: Double,
    val averageConditional: Double,
    val combinedLift: Double,
    val averageLogLift: Double,
    val covarianceSum: Double,
    val averageCovariance: Double,
    val phiSum: Double,
    val averagePhi: Double,
    val usedSeeds: Int,
    val state: RecommendationState,
    val breakdown: List<PairMetrics> = emptyList(),
)

/**
 * Project Tagging Workbench의 베르누이 동시출현/공분산 연산 엔진.
 *
 * 743×743 joint probability 행렬(`assets/tag_covariance.bin.gz`)로부터
 * - 공분산: Cov(A, B) = P(A ∩ B) - P(A)P(B)
 * - 파이 상관계수: φ(A, B) = Cov(A, B) / sqrt(P(A)(1-P(A)) P(B)(1-P(B)))
 * - 조건부 확률: P(B | A) = P(A ∩ B) / P(A)
 * - 리프트 / 로그2 리프트: lift = P(B | A) / P(B), log2(lift)
 * - 버킷 정규화(totalWeight^0.9) 기반 종합 추천 배율 및 보정 예상확률
 * 을 기기 안에서 실시간(<1ms)으로 계산한다.
 */
class CovarianceRecommender(
    val totalRows: Long,
    val tags: List<String>,
    private val counts: IntArray,
    private val probs: FloatArray,
    private val jointProbs: FloatArray,
) {
    private val n = tags.size
    private val indexByNorm: Map<String, Int> = buildMap(n * 2) {
        tags.forEachIndexed { idx, tag -> putIfAbsent(WorkbenchDictionary.canonicalNorm(tag), idx) }
    }

    /** 두 태그 사이의 정확한 공분산·φ·조건부확률·리프트를 계산한다. */
    fun pairMetrics(seedTag: String, candidateTag: String): PairMetrics? {
        val si = indexByNorm[WorkbenchDictionary.canonicalNorm(seedTag)] ?: return null
        val ci = indexByNorm[WorkbenchDictionary.canonicalNorm(candidateTag)] ?: return null
        return computePair(si, ci)
    }

    private fun computePair(si: Int, ci: Int): PairMetrics {
        val ps = probs[si].toDouble()
        val pc = probs[ci].toDouble()
        val jp = jointProbs[si * n + ci].toDouble()
        val cp = if (ps > 0.0) jp / ps else 0.0
        val cov = jp - ps * pc
        val effect = cp - pc
        val denom = sqrt(max(ps * (1.0 - ps) * pc * (1.0 - pc), 0.0))
        val phi = if (denom > 0.0) cov / denom else 0.0
        val rawLift = if (pc > 0.0) cp / pc else 0.0
        val lift = if (rawLift.isFinite() && rawLift > 0.0) rawLift else 0.0
        val logLift = if (lift > 0.0) ln(lift) / LN2 else 0.0
        return PairMetrics(
            seedTag = tags[si],
            candidateTag = tags[ci],
            jointProb = jp,
            conditionalProb = cp,
            covariance = cov,
            effect = effect,
            phi = phi,
            lift = lift,
            logLift = logLift,
        )
    }

    private data class WeightedSeed(
        val index: Int,
        val tag: String,
        val norm: String,
        val groupId: String,
        val bucketId: String,
        val weight: Double,
    )

    private fun resolveSeeds(promptTags: Collection<String>, dictionary: WorkbenchDictionary?): List<WeightedSeed> {
        val seen = HashSet<String>()
        val raw = ArrayList<Triple<Int, String, String>>() // index, groupId, bucketId
        var hasExplicitCount = false

        fun addSeed(rawTag: String) {
            val norm = WorkbenchDictionary.canonicalNorm(rawTag)
            if (norm.isEmpty() || norm.startsWith("background-")) return
            if (COUNT_TAG_REGEX.matches(norm)) hasExplicitCount = true
            val dictEntry = dictionary?.find(norm)
            val seedName = dictEntry?.effectiveSeedTag ?: norm
            val seedNorm = WorkbenchDictionary.canonicalNorm(seedName)
            val idx = indexByNorm[seedNorm] ?: indexByNorm[norm] ?: return
            if (counts[idx] < MIN_SEED_SUPPORT) return
            val groupId = dictEntry?.groupId ?: if (COUNT_TAG_REGEX.matches(norm)) "character" else ""
            if (!seen.add("$groupId|$seedNorm")) return
            val bucket = dictionary?.seedBucket(groupId) ?: groupId.ifBlank { "misc" }
            raw.add(Triple(idx, groupId, bucket))
        }

        for (tag in promptTags) addSeed(tag)
        // Workbench와 동일하게 인원 수 태그가 없으면 기본 시드로 1girl을 사용한다
        if (!hasExplicitCount) addSeed("1girl")

        if (raw.isEmpty()) return emptyList()
        val bucketCounts = HashMap<String, Int>()
        for ((_, _, bucket) in raw) bucketCounts[bucket] = (bucketCounts[bucket] ?: 0) + 1

        return raw.map { (idx, groupId, bucket) ->
            val bw = dictionary?.bucketWeight(bucket, groupId) ?: 1.0
            val w = max(0.01, bw / max(1, bucketCounts[bucket] ?: 1))
            WeightedSeed(idx, tags[idx], WorkbenchDictionary.canonicalNorm(tags[idx]), groupId, bucket, w)
        }
    }

    /** 단일 후보 태그의 공분산·리프트 추정값을 계산한다. */
    fun estimateForTag(
        candidateTag: String,
        promptTags: Collection<String>,
        dictionary: WorkbenchDictionary?,
        withBreakdown: Boolean = false,
    ): CandidateEstimate? {
        val ci = indexByNorm[WorkbenchDictionary.canonicalNorm(candidateTag)] ?: return null
        val seeds = resolveSeeds(promptTags, dictionary)
        if (seeds.isEmpty()) return null
        val selectedNorms = promptTags.map(WorkbenchDictionary::canonicalNorm).toSet()
        val interactionMode = detectInteractionMode(selectedNorms)
        return computeCandidate(ci, seeds, selectedNorms, dictionary, interactionMode, withBreakdown)
    }

    /** 표정 자동 추정기용: 지정된 비표정 시드 목록만으로 후보 태그의 리프트·평균 log2-lift·동시출현 합을 계산한다. */
    fun estimateForSceneSeeds(
        candidateTag: String,
        sceneSeedTags: Collection<String>,
        dictionary: WorkbenchDictionary?,
    ): SceneSeedEstimate? {
        val ci = indexByNorm[WorkbenchDictionary.canonicalNorm(candidateTag)] ?: return null
        val seeds = resolveSeeds(sceneSeedTags, dictionary)
        if (seeds.isEmpty()) return null
        val selectedNorms = sceneSeedTags.map(WorkbenchDictionary::canonicalNorm).toSet()
        val interactionMode = detectInteractionMode(selectedNorms)
        val est = computeCandidate(ci, seeds, selectedNorms, dictionary, interactionMode, withBreakdown = false) ?: return null
        var jointSum = 0.0
        for (seed in seeds) {
            if (seed.index == ci) continue
            jointSum += jointProbs[seed.index * n + ci].toDouble() * totalRows.toDouble()
        }
        return SceneSeedEstimate(
            used = est.usedSeeds,
            combinedLift = est.combinedLift,
            averageLogLift = est.averageLogLift,
            jointSum = jointSum,
        )
    }

    /** 표정 자동 추정기용: 분위기 태그별 전체 비-분위기 시드 대비 log2-lift 평균/표준편차(Z-score 표준화용). */
    fun computeMoodLogLiftStats(moodTags: Collection<String>): Map<String, Pair<Double, Double>> {
        val moodNorms = moodTags.map(WorkbenchDictionary::canonicalNorm).toSet()
        val moodIndices = moodNorms.mapNotNull { m -> indexByNorm[m]?.let { m to it } }
        if (moodIndices.isEmpty()) return emptyMap()
        val buckets = moodIndices.associate { (m, _) -> m to ArrayList<Double>(n) }
        for (si in 0 until n) {
            val sNorm = WorkbenchDictionary.canonicalNorm(tags[si])
            if (sNorm in moodNorms) continue
            val ps = probs[si].toDouble()
            if (ps <= 0.0) continue
            val rowOff = si * n
            for ((moodNorm, ci) in moodIndices) {
                val pc = probs[ci].toDouble()
                if (pc <= 0.0) continue
                val jp = jointProbs[rowOff + ci].toDouble()
                val jc = jp * totalRows.toDouble()
                if (jc < 10.0) continue
                val lift = (jp / ps) / pc
                if (lift > 0.0 && lift.isFinite()) {
                    val ll = (ln(lift) / LN2).coerceIn(-3.0, 6.0)
                    buckets.getValue(moodNorm).add(ll)
                }
            }
        }
        val out = HashMap<String, Pair<Double, Double>>(moodIndices.size * 2)
        for ((moodNorm, vals) in buckets) {
            if (vals.size >= 5) {
                val mean = vals.sum() / vals.size
                var varSum = 0.0
                for (v in vals) {
                    val d = v - mean
                    varSum += d * d
                }
                val std = max(0.4, sqrt(varSum / vals.size))
                out[moodNorm] = mean to std
            }
        }
        return out
    }

    /** 현재 프롬프트 태그 조합을 기준으로 전체(또는 카테고리별) 공분산 추천 목록을 계산한다. */
    fun recommend(
        promptTags: Collection<String>,
        dictionary: WorkbenchDictionary?,
        includeAdvanced: Boolean = false,
        categoryId: String? = null,
        includeInUse: Boolean = false,
        sortBy: RecommendationSort = RecommendationSort.LIFT,
        limit: Int = 36,
    ): List<CandidateEstimate> {
        val seeds = resolveSeeds(promptTags, dictionary)
        if (seeds.isEmpty()) return emptyList()
        val selectedNorms = promptTags.map(WorkbenchDictionary::canonicalNorm).toSet()
        val interactionMode = detectInteractionMode(selectedNorms)
        val excludedGroups = dictionary?.excludedGroups ?: setOf("scene_background")

        val out = ArrayList<CandidateEstimate>(n)
        for (ci in 0 until n) {
            val tag = tags[ci]
            val norm = WorkbenchDictionary.canonicalNorm(tag)
            val inUse = norm in selectedNorms
            if (!includeInUse && inUse) continue
            val dictItem = dictionary?.find(tag)
            if (dictItem != null) {
                if (dictItem.excludeRecommendation) continue
                if (!includeAdvanced && dictItem.advanced) continue
                if (dictItem.groupId in excludedGroups) continue
                if (categoryId != null && dictItem.groupId != categoryId) continue
            } else if (categoryId != null) {
                continue
            }
            val est = computeCandidate(ci, seeds, selectedNorms, dictionary, interactionMode, withBreakdown = false)
            if (est != null) out.add(est)
        }

        out.sortWith(
            when (sortBy) {
                RecommendationSort.LIFT -> compareByDescending<CandidateEstimate> { it.combinedLift }
                    .thenByDescending { it.predictedProbability }
                    .thenBy { it.tag }
                RecommendationSort.COVARIANCE -> compareByDescending<CandidateEstimate> { it.averageCovariance }
                    .thenByDescending { it.averagePhi }
                    .thenBy { it.tag }
                RecommendationSort.PHI -> compareByDescending<CandidateEstimate> { it.averagePhi }
                    .thenByDescending { it.combinedLift }
                    .thenBy { it.tag }
            },
        )
        return if (limit > 0) out.take(limit) else out
    }

    /** 전체 후보에 대한 추정 맵(norm -> CandidateEstimate)을 한 번에 계산한다. */
    fun estimateMap(
        promptTags: Collection<String>,
        dictionary: WorkbenchDictionary?,
    ): Map<String, CandidateEstimate> {
        val seeds = resolveSeeds(promptTags, dictionary)
        if (seeds.isEmpty()) return emptyMap()
        val selectedNorms = promptTags.map(WorkbenchDictionary::canonicalNorm).toSet()
        val interactionMode = detectInteractionMode(selectedNorms)
        val map = HashMap<String, CandidateEstimate>(n)
        for (ci in 0 until n) {
            val est = computeCandidate(ci, seeds, selectedNorms, dictionary, interactionMode, withBreakdown = false) ?: continue
            map[WorkbenchDictionary.canonicalNorm(est.tag)] = est
        }
        return map
    }

    private fun computeCandidate(
        ci: Int,
        seeds: List<WeightedSeed>,
        selectedNorms: Set<String>,
        dictionary: WorkbenchDictionary?,
        interactionMode: String?,
        withBreakdown: Boolean,
    ): CandidateEstimate? {
        val tag = tags[ci]
        val candNorm = WorkbenchDictionary.canonicalNorm(tag)
        val baseline = probs[ci].toDouble()
        val candCount = counts[ci]

        var used = 0
        var totalWeight = 0.0
        var weightedConditionalSum = 0.0
        var weightedLogLiftSum = 0.0
        var covarianceSum = 0.0
        var phiSum = 0.0
        val breakdown = if (withBreakdown) ArrayList<PairMetrics>(seeds.size) else null

        for (seed in seeds) {
            if (seed.index == ci || seed.norm == candNorm) continue
            val pair = computePair(seed.index, ci)
            val w = seed.weight
            weightedConditionalSum += pair.conditionalProb * w
            weightedLogLiftSum += pair.logLift * w
            covarianceSum += pair.covariance * w
            phiSum += pair.phi * w
            totalWeight += w
            used++
            breakdown?.add(pair)
        }
        if (used == 0 || totalWeight <= 0.0) return null

        val averageConditional = weightedConditionalSum / totalWeight
        val normWeight = totalWeight.pow(WEIGHT_NORMALIZATION_EXPONENT)
        var averageLogLift = weightedLogLiftSum / normWeight
        var combinedLift = 2.0.pow(averageLogLift)

        // Workbench의 성행위 계열 바이어스
        if (interactionMode != null) {
            val rule = INTERACTION_FAMILY_RULES[interactionMode]
            if (rule != null) {
                when (candNorm) {
                    in rule.boost -> {
                        averageLogLift += INTERACTION_BOOST_LOG2
                        combinedLift *= 2.0.pow(INTERACTION_BOOST_LOG2)
                    }
                    in rule.discourage -> {
                        averageLogLift += INTERACTION_PENALTY_LOG2
                        combinedLift *= 2.0.pow(INTERACTION_PENALTY_LOG2)
                    }
                }
            }
        }
        // 정면(straight-on) 시드일 때 카메라 응시(looking at viewer) 보정
        if (candNorm == "looking at viewer" && seeds.any { it.norm == "straight-on" }) {
            averageLogLift += 3.0
            combinedLift *= 8.0
        }
        // three quarter view 보정
        if (candNorm == "three quarter view") {
            combinedLift *= 3.0
            averageLogLift += ln(3.0) / LN2
        }

        val predicted = (baseline * combinedLift).coerceIn(0.0, 1.0)
        val inUse = candNorm in selectedNorms
        val state = when {
            inUse -> RecommendationState.IN_USE
            combinedLift <= DISCOURAGE_LIFT_THRESHOLD -> RecommendationState.DISCOURAGED
            combinedLift >= RECOMMEND_LIFT_THRESHOLD -> RecommendationState.RECOMMENDED
            else -> RecommendationState.NEUTRAL
        }

        breakdown?.sortByDescending { abs(it.covariance) }
        return CandidateEstimate(
            tag = tag,
            groupId = dictionary?.groupIdOf(tag).orEmpty(),
            baseline = baseline,
            candidateCount = candCount,
            predictedProbability = predicted,
            averageConditional = averageConditional,
            combinedLift = combinedLift,
            averageLogLift = averageLogLift,
            covarianceSum = covarianceSum,
            averageCovariance = covarianceSum / totalWeight,
            phiSum = phiSum,
            averagePhi = phiSum / totalWeight,
            usedSeeds = used,
            state = state,
            breakdown = breakdown.orEmpty(),
        )
    }

    private fun detectInteractionMode(selectedNorms: Set<String>): String? {
        for ((mode, rule) in INTERACTION_FAMILY_RULES) {
            if (rule.boost.any { it in selectedNorms }) return mode
        }
        return null
    }

    private data class FamilyRule(val boost: Set<String>, val discourage: Set<String>)

    companion object {
        const val MIN_SEED_SUPPORT = 50
        const val WEIGHT_NORMALIZATION_EXPONENT = 0.9
        const val RECOMMEND_LIFT_THRESHOLD = 10.0
        const val DISCOURAGE_LIFT_THRESHOLD = 1.0
        private const val INTERACTION_BOOST_LOG2 = 4.0
        private const val INTERACTION_PENALTY_LOG2 = -4.0
        private val LN2 = ln(2.0)
        private val COUNT_TAG_REGEX = Regex("""^(?:\d+\+?\s*(?:girls?|boys?|others?)|multiple (?:girls|boys|others)|no humans)$""")

        private val PENETRATIVE = setOf("vaginal", "anal", "double penetration")
        private val NON_PENETRATIVE = setOf(
            "frottage", "fingering", "handjob", "penis grab", "double handjob",
            "nursing handjob", "paizuri", "cooperative paizuri", "footjob",
        )
        private val ORAL = setOf(
            "fellatio", "69", "cooperative fellatio", "licking penis", "irrumatio",
            "deepthroat", "cum in nose", "gokkun", "cunnilingus", "clitoral stimulation", "anilingus",
        )
        private val INTERACTION_FAMILY_RULES = mapOf(
            "penetrative" to FamilyRule(PENETRATIVE, NON_PENETRATIVE + ORAL),
            "non_penetrative" to FamilyRule(NON_PENETRATIVE, PENETRATIVE + ORAL),
            "oral" to FamilyRule(ORAL, PENETRATIVE + NON_PENETRATIVE),
        )

        /** gzip 압축된 `tag_covariance.bin.gz` 스트림을 읽는다. */
        fun loadGzip(input: InputStream): CovarianceRecommender =
            GZIPInputStream(BufferedInputStream(input, 1 shl 16)).use(::loadRaw)

        fun loadRaw(input: InputStream): CovarianceRecommender {
            val bytes = input.readBytes()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            require(magic == "ACOV") { "잘못된 공분산 파일 형식: $magic" }
            val version = buf.int
            require(version == 1) { "지원하지 않는 공분산 파일 판: $version" }
            val totalRows = buf.long
            val n = buf.int
            val tags = ArrayList<String>(n)
            for (i in 0 until n) {
                val len = buf.short.toInt() and 0xFFFF
                val arr = ByteArray(len)
                buf.get(arr)
                tags.add(String(arr, Charsets.UTF_8))
            }
            val counts = IntArray(n) { buf.int }
            val probs = FloatArray(n) { buf.float }
            val jointProbs = FloatArray(n * n) { buf.float }
            return CovarianceRecommender(totalRows, tags, counts, probs, jointProbs)
        }
    }
}

/** 공분산 행렬(약 2.2MB)을 필요할 때 올리고 생성 중에는 내려 메모리를 아낀다. */
class CovarianceStore(private val assets: AssetManager) {
    private val lock = Mutex()
    private var cached: CovarianceRecommender? = null

    suspend fun load(): CovarianceRecommender? = withContext(Dispatchers.IO) {
        lock.withLock {
            cached ?: runCatching {
                assets.open(ASSET_NAME).use { CovarianceRecommender.loadGzip(it) }
            }.onFailure {
                Log.w("AnimaCovariance", "공분산 행렬을 읽지 못함", it)
            }.getOrNull()?.also { cached = it }
        }
    }

    fun peek(): CovarianceRecommender? = cached

    suspend fun release() = lock.withLock { cached = null }

    companion object {
        const val ASSET_NAME = "tag_covariance.acov"
    }
}
