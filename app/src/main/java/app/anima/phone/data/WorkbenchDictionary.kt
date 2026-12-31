package app.anima.phone.data

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Project Tagging Workbench에서 가져온 구조화 태그 한 항목. */
data class WorkbenchTag(
    val id: String,
    val tag: String,
    val korLabel: String,
    val desc: String,
    val detail: String,
    val grade: Int,
    val aliases: List<String>,
    val promptTag: String?,
    val seedTag: String?,
    val dependencies: List<String>,
    val advanced: Boolean,
    val advancedNote: String?,
    val excludeRecommendation: Boolean,
    val specialBackground: Boolean,
    val groupId: String,
    val groupTitle: String,
    val groupAccentRgb: String,
    val subgroupKey: String,
    val subgroupName: String,
) {
    /** 프롬프트에 삽입할 실제 문자열. 괄호가 있으면 가중치 문법과 겹치지 않게 이스케이프한다. */
    val insertText: String
        get() = when {
            !promptTag.isNullOrEmpty() -> promptTag
            else -> tag.replace("(", "\\(").replace(")", "\\)")
        }

    /** 공분산 시드로 사용할 정규화 태그. seedTag가 ""이면 시드에서 제외한다. */
    val effectiveSeedTag: String?
        get() = when {
            seedTag != null -> seedTag.ifBlank { null }
            specialBackground -> null
            else -> tag
        }

    val displayLabel: String
        get() = korLabel.ifBlank { tag }
}

data class WorkbenchSubgroup(
    val key: String,
    val name: String,
    val tags: List<WorkbenchTag>,
    val relatedTags: List<String>,
    val separatorBefore: Boolean,
)

data class WorkbenchGroup(
    val id: String,
    val title: String,
    val accentRgb: String,
    val subgroups: List<WorkbenchSubgroup>,
) {
    val allTags: List<WorkbenchTag> get() = subgroups.flatMap { it.tags }
}

data class SeedGroupRule(val weight: Double, val bucket: String)

/** 프롬프트에 적힌 단일 토큰과 Workbench 사전 항목 연결. */
data class CategorizedPromptToken(
    val raw: String,
    val entry: WorkbenchTag?,
)

/** Workbench 카테고리별로 묶인 프롬프트 태그 블록. */
data class CategorizedPromptGroup(
    val groupId: String,
    val title: String,
    val accentRgb: String,
    val tokens: List<CategorizedPromptToken>,
)

/**
 * Project Tagging Workbench의 태그 사전(12개 대분류, 87개 중분류, 745개 태그).
 * 한글 제목, 간략/상세 프롬프트 설명, 동의어 검색, 의존 태그, 고급 태그 필터를 제공한다.
 */
class WorkbenchDictionary(
    val groups: List<WorkbenchGroup>,
    val excludedGroups: Set<String>,
    val seedGroups: Map<String, SeedGroupRule>,
    val bucketWeights: Map<String, Double>,
) {
    private class SearchRecord(
        val item: WorkbenchTag,
        val tagN: String,
        val korN: String,
        val aliasesN: List<String>,
        val descN: String,
        val detailN: String,
        val ctxN: String,
    )

    val allTags: List<WorkbenchTag> = groups.flatMap { it.allTags }
    private val byNorm: Map<String, WorkbenchTag>
    private val byPromptNorm: Map<String, WorkbenchTag>
    private val groupById: Map<String, WorkbenchGroup> = groups.associateBy { it.id }
    private val searchRecords: List<SearchRecord>
    private val searchRecordsByGroup: Map<String, List<SearchRecord>>

    init {
        val normMap = LinkedHashMap<String, WorkbenchTag>(allTags.size * 2)
        val promptMap = LinkedHashMap<String, WorkbenchTag>(allTags.size)
        val recs = ArrayList<SearchRecord>(allTags.size)
        val byGroup = HashMap<String, MutableList<SearchRecord>>(groups.size * 2)
        for (item in allTags) {
            normMap.putIfAbsent(normalizeTag(item.tag), item)
            if (!item.promptTag.isNullOrBlank()) {
                val pNorm = normalizeTag(stripWeightWrapper(item.promptTag))
                promptMap.putIfAbsent(pNorm, item)
                if (!item.specialBackground) normMap.putIfAbsent(pNorm, item)
            }
            val rec = SearchRecord(
                item = item,
                tagN = normalizeSearch(item.tag),
                korN = normalizeSearch(item.korLabel),
                aliasesN = item.aliases.map(::normalizeSearch),
                descN = normalizeSearch(item.desc),
                detailN = normalizeSearch(item.detail),
                ctxN = normalizeSearch("${item.groupTitle} ${item.subgroupName}"),
            )
            recs.add(rec)
            byGroup.getOrPut(item.groupId) { ArrayList() }.add(rec)
        }
        byNorm = normMap
        byPromptNorm = promptMap
        searchRecords = recs
        searchRecordsByGroup = byGroup
    }

    fun group(id: String): WorkbenchGroup? = groupById[id]

    private val groupOrder: Map<String, Int> = groups.mapIndexed { idx, g -> g.id to idx }.toMap()
    private val tagOrder: Map<String, Int> = allTags.mapIndexed { idx, t -> canonicalNorm(t.tag) to idx }.toMap()

    /** 프롬프트에 적힌 태그들을 워크벤치 기준으로 분류한다. 캐릭터 태그는 항상 최상단에 배치한다. */
    fun groupPromptTokens(
        prompt: String,
        knownKinds: Map<String, Tag.Kind> = emptyMap(),
    ): List<CategorizedPromptGroup> {
        val tokens = splitPromptTokens(prompt)
        if (tokens.isEmpty()) return emptyList()
        val characters = ArrayList<CategorizedPromptToken>()
        val buckets = LinkedHashMap<String, MutableList<CategorizedPromptToken>>()
        val custom = ArrayList<CategorizedPromptToken>()
        for (raw in tokens) {
            val norm = canonicalNorm(raw.removePrefix("@"))
            val isChar = knownKinds[norm] == Tag.Kind.CHARACTER
            val entry = find(raw)
            when {
                isChar -> characters.add(CategorizedPromptToken(raw, entry))
                entry != null -> buckets.getOrPut(entry.groupId) { ArrayList() }.add(CategorizedPromptToken(raw, entry))
                else -> custom.add(CategorizedPromptToken(raw, null))
            }
        }
        val out = ArrayList<CategorizedPromptGroup>(buckets.size + 2)
        if (characters.isNotEmpty()) {
            out.add(CategorizedPromptGroup(CHARACTER_GROUP_ID, "캐릭터", CHARACTER_ACCENT_RGB, characters))
        }
        for (g in groups) {
            val list = buckets[g.id] ?: continue
            out.add(CategorizedPromptGroup(g.id, g.title, g.accentRgb, list))
        }
        if (custom.isNotEmpty()) {
            out.add(CategorizedPromptGroup(CUSTOM_GROUP_ID, "직접 입력 · 기타", CUSTOM_ACCENT_RGB, custom))
        }
        return out
    }

    /** 프롬프트 태그를 워크벤치 순서(캐릭터 최상단 → 인원 → 자세/앵글 → … → 기타)대로 정렬한다(주석 줄 유지). */
    fun sortPromptByCategory(
        prompt: String,
        knownKinds: Map<String, Tag.Kind> = emptyMap(),
    ): String {
        val comments = prompt.lines().filter { it.trimStart().startsWith("#") }
        val tokens = splitPromptTokens(prompt)
        if (tokens.isEmpty()) return prompt
        val indexed = tokens.mapIndexed { idx, raw ->
            val norm = canonicalNorm(raw.removePrefix("@"))
            val isChar = knownKinds[norm] == Tag.Kind.CHARACTER
            val entry = find(raw)
            val gOrd = when {
                isChar -> -1
                entry != null -> groupOrder[entry.groupId] ?: Int.MAX_VALUE
                else -> Int.MAX_VALUE
            }
            val tOrd = if (isChar) idx else (entry?.let { tagOrder[canonicalNorm(it.tag)] } ?: idx)
            Triple(raw, gOrd, tOrd * 10000 + idx)
        }
        val sorted = indexed.sortedWith(compareBy<Triple<String, Int, Int>> { it.second }.thenBy { it.third }).map { it.first }
        val body = sorted.joinToString(", ")
        return if (comments.isEmpty()) body else (comments + body).joinToString("\n")
    }

    fun find(rawTag: String): WorkbenchTag? {
        val norm = canonicalNorm(rawTag)
        if (norm.isEmpty()) return null
        return byNorm[norm] ?: byPromptNorm[norm]
    }

    fun groupIdOf(rawTag: String): String = find(rawTag)?.groupId ?: ""

    fun seedWeight(groupId: String): Double = seedGroups[groupId]?.weight?.takeIf { it > 0 } ?: 1.0

    fun seedBucket(groupId: String): String = seedGroups[groupId]?.bucket?.ifBlank { null } ?: groupId.ifBlank { "misc" }

    fun bucketWeight(bucketId: String, fallbackGroupId: String): Double =
        bucketWeights[bucketId]?.takeIf { it > 0 } ?: seedWeight(fallbackGroupId)

    /** 영어 태그, 한글 제목, 동의어(search_tags), 설명, 카테고리 이름으로 검색한다(사전 정규화 인덱스 사용). */
    fun search(
        query: String,
        includeAdvanced: Boolean = false,
        categoryId: String? = null,
        limit: Int = 50,
        maxRank: Int = 6,
    ): List<WorkbenchTag> {
        val q = normalizeSearch(query)
        val pool = if (categoryId != null) searchRecordsByGroup[categoryId].orEmpty() else searchRecords
        if (q.isEmpty()) {
            val out = ArrayList<WorkbenchTag>(minOf(limit, pool.size))
            for (rec in pool) {
                if (!includeAdvanced && rec.item.advanced) continue
                out.add(rec.item)
                if (out.size >= limit) break
            }
            return out
        }

        val terms = q.split(' ').filter { it.isNotEmpty() }
        data class Scored(val item: WorkbenchTag, val rank: Int)

        val matched = ArrayList<Scored>()
        for (rec in pool) {
            if (!includeAdvanced && rec.item.advanced) continue
            val tagN = rec.tagN
            val korN = rec.korN
            val aliasesN = rec.aliasesN

            val rank = when {
                tagN == q -> 0
                korN == q -> 1
                aliasesN.any { it == q } -> 2
                tagN.startsWith(q) || korN.startsWith(q) -> 3
                aliasesN.any { it.startsWith(q) } -> 4
                terms.all { t -> tagN.contains(t) || korN.contains(t) || aliasesN.any { it.contains(t) } } -> 5
                maxRank >= 6 && terms.all { t -> rec.descN.contains(t) || rec.detailN.contains(t) || rec.ctxN.contains(t) } -> 6
                else -> -1
            }
            if (rank in 0..maxRank) matched.add(Scored(rec.item, rank))
        }
        matched.sortWith(compareBy<Scored> { it.rank }.thenBy { it.item.tag.length }.thenBy { it.item.tag })
        return matched.take(limit).map { it.item }
    }

    companion object {
        const val CHARACTER_GROUP_ID = "character"
        const val CHARACTER_ACCENT_RGB = "236,72,153"
        const val CUSTOM_GROUP_ID = "custom"
        const val CUSTOM_ACCENT_RGB = "148,163,184"
        const val UNCENSORED_TRIGGER_GROUP_ID = "genitals"
        private val UNCENSORED_EXCLUDE_TAGS = setOf(
            "dildo", "vibrator", "vibrator cord", "chastity belt", "egg vibrator", "hitachi magic wand",
            "fertillization", "fertilization", "x-ray", "inset",
            "cum on stomach", "cum on legs", "cum", "cum string", "cum on hair", "cum in mouth",
            "cum on ass", "cum on body", "facial", "cum on breasts", "cum on clothes", "cum on tongue",
            "cum on feet", "cum on hands",
            "nipple rings", "nipple piercing", "nipple bar", "nipple chain", "piercing",
        )
        private val WEIGHT_WRAPPER = Regex("""^\((.+):[+-]?(?:\d+(?:\.\d*)?|\.\d+)\)$""")
        private val TAG_RENAMES = mapOf(
            "bird's-eye view" to "bird's eye view",
            "arm at sides" to "arm at side",
            "standing doggy style" to "standing doggystyle",
            "hand between legs" to "hand between own legs",
            "presenting" to "presenting own body",
            "legnth markings" to "length markings",
        )
        private val BACKSLASH_PAREN_REGEX = Regex("""\\+(?=[()])""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val GIRL_COUNT_REGEX = Regex("""^([1-5])girls?$""")
        private val BOY_COUNT_REGEX = Regex("""^([1-5])boys?$""")
        private val PERSON_COUNT_TAGS = setOf("multiple girls", "multiple boys")
        private val PERSON_AGE_TAGS = setOf(
            "baby girl", "toddler girl", "kindy girl",
            "js girl(low)", "js girl(up)", "jc girl", "jk girl", "adult girl", "mature girl",
            "child girl", "child loli", "loli", "petite",
            "baby boy", "toddler boy", "kindy boy",
            "ds boy(low)", "ds boy(up)", "dc boy", "dk boy", "adult boy", "mature boy",
            "child boy", "child shota", "shota", "short male",
            "mature female", "milf", "mature male", "child", "toddler", "teen", "old man", "old woman",
        )

        /** 인물 나이 태그 여부 (female_age / male_age의 연령대 태그 및 해당 promptTag 포함, 인원 수 태그는 제외). */
        fun isPersonAgeTag(rawTag: String, dictionary: WorkbenchDictionary?): Boolean {
            val norm = canonicalNorm(rawTag.removePrefix("@"))
            if (norm.isEmpty()) return false
            if (GIRL_COUNT_REGEX.matches(norm) || BOY_COUNT_REGEX.matches(norm) || norm in PERSON_COUNT_TAGS) return false
            if (norm in PERSON_AGE_TAGS) return true
            val meta = dictionary?.find(rawTag) ?: return false
            return meta.groupId == "people" && (meta.subgroupKey == "female_age" || meta.subgroupKey == "male_age")
        }

        fun normalizeTag(raw: String): String =
            raw.replace(BACKSLASH_PAREN_REGEX, "")
                .replace('_', ' ')
                .replace(WHITESPACE_REGEX, " ")
                .trim()
                .lowercase()

        fun canonicalNorm(raw: String): String {
            val stripped = stripWeightWrapper(raw)
            val norm = normalizeTag(stripped)
            return TAG_RENAMES[norm] ?: norm
        }

        fun stripWeightWrapper(raw: String): String {
            var cur = raw.trim()
            while (true) {
                val m = WEIGHT_WRAPPER.matchEntire(cur)
                if (m != null) {
                    cur = m.groupValues[1].trim()
                    continue
                }
                if (cur.startsWith("(") && cur.endsWith(")") && cur.length > 2 && !cur.endsWith("\\)")) {
                    cur = cur.substring(1, cur.length - 1).trim()
                    continue
                }
                break
            }
            return cur
        }

        private fun normalizeSearch(raw: String): String =
            raw.replace(BACKSLASH_PAREN_REGEX, "")
                .replace('_', ' ')
                .replace('#', ' ')
                .replace(WHITESPACE_REGEX, " ")
                .trim()
                .lowercase()

        /** 프롬프트 문자열을 개별 태그 목록(정규화 전 원문 토큰)으로 분해한다. `#` 메모 줄은 건너뛴다. */
        fun splitPromptTokens(prompt: String): List<String> {
            val result = ArrayList<String>()
            for (line in prompt.lines()) {
                if (line.trimStart().startsWith("#")) continue
                for (part in line.split(',')) {
                    val trimmed = part.trim()
                    if (trimmed.isNotEmpty()) result.add(trimmed)
                }
            }
            return result
        }

        /** 프롬프트에서 공분산/사전 매칭용 정규화 태그 집합을 뽑는다. */
        fun parseNormalizedTags(prompt: String): List<String> =
            splitPromptTokens(prompt)
                .filterNot { it.startsWith("{") || it.startsWith("\${") || it.startsWith("@") }
                .map(::canonicalNorm)
                .filter { it.isNotEmpty() }
                .distinct()

        /** 프롬프트에 해당 태그가 들어 있는지 확인한다. */
        fun hasTag(prompt: String, tag: WorkbenchTag): Boolean {
            val existing = parseNormalizedTags(prompt).toSet()
            val normTag = canonicalNorm(tag.tag)
            if (normTag in existing) return true
            val pTag = tag.promptTag?.takeIf { it.isNotBlank() }?.let(::canonicalNorm)
            return pTag != null && pTag in existing
        }

        /** 프롬프트에 태그를 추가하거나 제거한다. 추가 시 의존 태그(연쇄 의존 포함)를 함께 프롬프트에 넣을 수 있다. */
        fun toggleTagInPrompt(
            prompt: String,
            tag: WorkbenchTag,
            includeDependencies: Boolean = false,
            dictionary: WorkbenchDictionary? = null,
        ): String {
            val tokens = splitPromptTokens(prompt)
            val targetNorms = buildSet {
                add(canonicalNorm(tag.tag))
                tag.promptTag?.takeIf { it.isNotBlank() }?.let { add(canonicalNorm(it)) }
            }
            val present = tokens.any { canonicalNorm(it) in targetNorms }
            return if (present) {
                tokens.filterNot { canonicalNorm(it) in targetNorms }.joinToString(", ")
            } else {
                val out = tokens.toMutableList()
                val existing = tokens.map(::canonicalNorm).toMutableSet()
                if (includeDependencies) {
                    val visited = HashSet<String>()
                    fun addDeps(t: WorkbenchTag) {
                        for (dep in t.dependencies) {
                            val depNorm = canonicalNorm(dep)
                            if (depNorm.isEmpty() || !visited.add(depNorm)) continue
                            dictionary?.find(dep)?.let(::addDeps)
                            if (depNorm !in existing) {
                                out.add(dep)
                                existing.add(depNorm)
                            }
                        }
                    }
                    addDeps(tag)
                }
                val insert = tag.insertText
                if (canonicalNorm(insert) !in existing) out.add(insert)
                out.joinToString(", ")
            }
        }

        /** 태그 문자열을 프롬프트에 추가(중복 방지) 또는 제거한다. */
        fun toggleRawTagInPrompt(prompt: String, rawTag: String): String {
            val tokens = splitPromptTokens(prompt)
            val norm = canonicalNorm(rawTag)
            if (norm.isEmpty()) return prompt
            val present = tokens.any { canonicalNorm(it) == norm }
            return if (present) {
                tokens.filterNot { canonicalNorm(it) == norm }.joinToString(", ")
            } else {
                val escaped = rawTag.replace("(", "\\(").replace(")", "\\)")
                (tokens + escaped).joinToString(", ")
            }
        }

        /** 현재 프롬프트의 여성/남성 인원 수(0~5)를 읽는다. */
        fun currentPersonCount(prompt: String, isGirl: Boolean): Int {
            val regex = if (isGirl) GIRL_COUNT_REGEX else BOY_COUNT_REGEX
            for (norm in parseNormalizedTags(prompt)) {
                val m = regex.matchEntire(norm)
                if (m != null) return m.groupValues[1].toInt()
            }
            return 0
        }

        /** 프롬프트의 여성/남성 인원 수 태그(1girl~5girls / 1boy~5boys)를 갱신한다. 0이면 제거한다. */
        fun setPersonCountInPrompt(prompt: String, isGirl: Boolean, count: Int): String {
            val regex = if (isGirl) GIRL_COUNT_REGEX else BOY_COUNT_REGEX
            val tokens = splitPromptTokens(prompt).filterNot { regex.matches(canonicalNorm(it)) }.toMutableList()
            if (count in 1..5) {
                val label = if (isGirl) {
                    if (count == 1) "1girl" else "${count}girls"
                } else {
                    if (count == 1) "1boy" else "${count}boys"
                }
                // 인원 수 태그는 프롬프트 맨 앞에 둔다 (Anima / Workbench 권장 순서)
                val insertAt = if (isGirl) 0 else tokens.indexOfFirst { GIRL_COUNT_REGEX.matches(canonicalNorm(it)) }.let { if (it >= 0) it + 1 else 0 }
                tokens.add(insertAt, label)
            }
            return tokens.joinToString(", ")
        }

        /** 해당 태그의 의존성 태그 중 현재 프롬프트에 빠져 있는 항목을 돌려준다. */
        fun missingDependencies(prompt: String, entry: WorkbenchTag): List<String> {
            if (entry.dependencies.isEmpty()) return emptyList()
            val present = parseNormalizedTags(prompt).toSet()
            return entry.dependencies.filter { canonicalNorm(it) !in present }
        }

        /** 지정한 의존성 태그들을 중복 없이 프롬프트에 추가한다. */
        fun addDependenciesInPrompt(prompt: String, deps: List<String>): String {
            if (deps.isEmpty()) return prompt
            val tokens = splitPromptTokens(prompt).toMutableList()
            val existing = tokens.map(::canonicalNorm).toMutableSet()
            for (dep in deps) {
                val n = canonicalNorm(dep)
                if (n.isNotEmpty() && existing.add(n)) {
                    tokens.add(dep)
                }
            }
            return tokens.joinToString(", ")
        }

        /** 연쇄 의존성까지 포함해 해당 태그가 요구하는 모든 의존 태그 목록을 수집한다. */
        fun collectAllDependencies(tag: WorkbenchTag, dictionary: WorkbenchDictionary? = null): List<String> {
            val out = ArrayList<String>()
            val visited = HashSet<String>()
            visited.add(canonicalNorm(tag.tag))
            fun walk(t: WorkbenchTag) {
                for (dep in t.dependencies) {
                    val norm = canonicalNorm(dep)
                    if (norm.isEmpty() || !visited.add(norm)) continue
                    dictionary?.find(dep)?.let(::walk)
                    out.add(dep)
                }
            }
            walk(tag)
            return out
        }

        /**
         * [target] 태그의 의존성을 비활성화했을 때, 다른 활성 부모 태그가 필요로 하지 않는
         * [target] 전용 의존 태그들만 프롬프트에서 제거한다.
         */
        fun removeDependenciesInPrompt(
            prompt: String,
            target: WorkbenchTag,
            dictionary: WorkbenchDictionary? = null,
            disabledDepParents: Set<String> = emptySet(),
        ): String {
            val targetDeps = collectAllDependencies(target, dictionary).map(::canonicalNorm).toSet()
            if (targetDeps.isEmpty()) return prompt
            val targetNorm = canonicalNorm(target.tag)
            val tokens = splitPromptTokens(prompt)
            val protectedDeps = HashSet<String>()
            if (dictionary != null) {
                for (tok in tokens) {
                    val meta = dictionary.find(tok) ?: continue
                    val pNorm = canonicalNorm(meta.tag)
                    if (pNorm == targetNorm || pNorm in disabledDepParents) continue
                    for (dep in collectAllDependencies(meta, dictionary)) {
                        protectedDeps.add(canonicalNorm(dep))
                    }
                }
            }
            val toRemove = targetDeps - protectedDeps
            if (toRemove.isEmpty()) return prompt
            val comments = prompt.lines().filter { it.trimStart().startsWith("#") }
            val body = tokens.filterNot { canonicalNorm(it) in toRemove }.joinToString(", ")
            return if (comments.isEmpty()) body else (comments + body).joinToString("\n")
        }

        /** Workbench 규칙: genitals 카테고리 중 제외 목록에 없는 태그이면 uncensored 자동 추가 대상이다. */
        fun isUncensoredTrigger(rawTag: String, dictionary: WorkbenchDictionary?): Boolean {
            if (dictionary == null) return false
            val norm = canonicalNorm(rawTag.removePrefix("@"))
            if (norm.isEmpty() || norm == "uncensored" || norm in UNCENSORED_EXCLUDE_TAGS) return false
            val meta = dictionary.find(rawTag) ?: return false
            return meta.groupId == UNCENSORED_TRIGGER_GROUP_ID
        }

        /** 프롬프트에 uncensored 자동 추가 대상 태그가 있고 아직 uncensored가 없으면 true. */
        fun shouldAutoAddUncensored(prompt: String, dictionary: WorkbenchDictionary?): Boolean {
            if (dictionary == null || prompt.isBlank()) return false
            val tokens = splitPromptTokens(prompt)
            if (tokens.any { canonicalNorm(it) == "uncensored" }) return false
            return tokens.any { isUncensoredTrigger(it, dictionary) }
        }

        /** 옵션이 켜져 있고 대상 태그가 포함돼 있으면 프롬프트에 uncensored를 자동 삽입한다. */
        fun applyAutoUncensored(prompt: String, dictionary: WorkbenchDictionary?, enabled: Boolean): String {
            if (!enabled || !shouldAutoAddUncensored(prompt, dictionary)) return prompt
            val trimmed = prompt.trim()
            return if (trimmed.isEmpty()) trimmed else "$trimmed, uncensored"
        }

        /**
         * 생성 직전에 활성 태그들의 의존성 태그(비활성화되지 않은 부모 태그)를 자동으로 펼쳐 주입한다.
         * 우측 태그 레일에는 의존 태그를 따로 표시하지 않으면서도 생성 프롬프트·히스토리에는 정확히 포함되도록 한다.
         */
        fun expandEnabledDependencies(
            prompt: String,
            dictionary: WorkbenchDictionary?,
            disabledDepParents: Set<String> = emptySet(),
        ): String {
            if (dictionary == null || prompt.isBlank()) return prompt
            val comments = prompt.lines().filter { it.trimStart().startsWith("#") }
            val tokens = splitPromptTokens(prompt)
            if (tokens.isEmpty()) return prompt
            val existing = tokens.map(::canonicalNorm).toMutableSet()
            val out = ArrayList<String>(tokens.size + 8)
            for (tok in tokens) {
                val meta = dictionary.find(tok)
                if (meta != null && meta.dependencies.isNotEmpty() && canonicalNorm(meta.tag) !in disabledDepParents) {
                    for (dep in collectAllDependencies(meta, dictionary)) {
                        val depNorm = canonicalNorm(dep)
                        if (depNorm.isNotEmpty() && existing.add(depNorm)) {
                            out.add(dep)
                        }
                    }
                }
                out.add(tok)
            }
            val body = out.joinToString(", ")
            return if (comments.isEmpty()) body else (comments + body).joinToString("\n")
        }

        /**
         * 히스토리('이 설정으로 만들기')나 샘플 프롬프트처럼 이미 펼쳐진 프롬프트에서
         * 다른 활성 부모 태그가 의존성으로 포함하는 하위 태그들을 제거해 부모 태그(+N 배지) 하나로 묶어 복원한다.
         * 상호 의존 순환이 있더라도 부모 태그가 함께 사라지지 않도록 안전하게 처리한다.
         */
        fun collapseImpliedDependencies(
            prompt: String,
            dictionary: WorkbenchDictionary?,
        ): String {
            if (dictionary == null || prompt.isBlank()) return prompt
            val comments = prompt.lines().filter { it.trimStart().startsWith("#") }
            val tokens = splitPromptTokens(prompt)
            if (tokens.size < 2) return prompt

            val norms = tokens.map(::canonicalNorm)
            val depsByNorm = HashMap<String, Set<String>>(tokens.size)
            for (tok in tokens) {
                val meta = dictionary.find(tok) ?: continue
                if (meta.dependencies.isEmpty()) continue
                val pNorm = canonicalNorm(meta.tag)
                val deps = collectAllDependencies(meta, dictionary)
                    .map(::canonicalNorm)
                    .filter { it.isNotEmpty() && it != pNorm }
                    .toSet()
                if (deps.isNotEmpty()) depsByNorm[pNorm] = deps
            }
            if (depsByNorm.isEmpty()) return prompt

            // 뒤쪽(구체적/상위) 태그부터 우선 유지하되, 이미 유지하기로 결정된 부모가 의존하는 하위 태그는 생략한다.
            val keptNorms = HashSet<String>(tokens.size)
            val impliedByKept = HashSet<String>()
            // 1차: 다른 어떤 태그의 의존성도 아닌 최상위 부모 태그들을 먼저 유지
            val allImplied = depsByNorm.values.flatten().toSet()
            for (n in norms) {
                if (n !in allImplied) {
                    keptNorms.add(n)
                    depsByNorm[n]?.let { impliedByKept.addAll(it) }
                }
            }
            // 2차: 순환 의존 등으로 allImplied에 속했지만 아직 어떤 유지된 부모에도 포함되지 않은 태그만 유지
            for (n in norms) {
                if (n !in keptNorms && n !in impliedByKept) {
                    keptNorms.add(n)
                    depsByNorm[n]?.let { impliedByKept.addAll(it) }
                }
            }
            val collapsed = tokens.filterIndexed { idx, _ -> norms[idx] in keptNorms }
            val body = collapsed.joinToString(", ")
            return if (comments.isEmpty()) body else (comments + body).joinToString("\n")
        }

        /** 활성화된 LoRA의 트리거 워드들을 프롬프트 맨 상단에 중복 없이 주입한다. */
        fun prependLoraTriggers(prompt: String, triggers: List<String>): String {
            val triggerTokens = triggers
                .flatMap { it.split(',', '\n') }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (triggerTokens.isEmpty()) return prompt
            val existing = splitPromptTokens(prompt).map(::canonicalNorm).toSet()
            val seen = HashSet<String>(existing)
            val prefix = ArrayList<String>()
            for (t in triggerTokens) {
                val n = canonicalNorm(t)
                if (n.isNotEmpty() && seen.add(n)) prefix.add(t)
            }
            if (prefix.isEmpty()) return prompt
            val trimmed = prompt.trim()
            return if (trimmed.isEmpty()) prefix.joinToString(", ") else "${prefix.joinToString(", ")}, $trimmed"
        }

        fun parse(jsonText: String): WorkbenchDictionary {
            val root = JSONObject(jsonText)
            val groupsJson = root.getJSONArray("groups")
            val groups = ArrayList<WorkbenchGroup>(groupsJson.length())
            for (gi in 0 until groupsJson.length()) {
                val g = groupsJson.getJSONObject(gi)
                val groupId = g.getString("id")
                val groupTitle = g.optString("title", groupId)
                val accent = g.optString("accent", "95,179,163")
                val subsJson = g.getJSONArray("subgroups")
                val subs = ArrayList<WorkbenchSubgroup>(subsJson.length())
                for (si in 0 until subsJson.length()) {
                    val s = subsJson.getJSONObject(si)
                    val subKey = s.getString("key")
                    val subName = s.optString("name", subKey)
                    val tagsJson = s.getJSONArray("tags")
                    val tags = ArrayList<WorkbenchTag>(tagsJson.length())
                    for (ti in 0 until tagsJson.length()) {
                        val t = tagsJson.getJSONObject(ti)
                        tags.add(
                            WorkbenchTag(
                                id = t.optString("id"),
                                tag = t.getString("tag"),
                                korLabel = t.optString("kor"),
                                desc = t.optString("desc"),
                                detail = t.optString("detail"),
                                grade = t.optInt("grade", 1),
                                aliases = t.optJSONArray("aliases").toStringList(),
                                promptTag = if (t.has("promptTag")) t.getString("promptTag") else null,
                                seedTag = if (t.has("seedTag")) t.getString("seedTag") else null,
                                dependencies = t.optJSONArray("deps").toStringList(),
                                advanced = t.optBoolean("advanced", false),
                                advancedNote = if (t.has("advancedNote")) t.getString("advancedNote") else null,
                                excludeRecommendation = t.optBoolean("excludeRec", false),
                                specialBackground = t.optBoolean("specialBg", false),
                                groupId = groupId,
                                groupTitle = groupTitle,
                                groupAccentRgb = accent,
                                subgroupKey = subKey,
                                subgroupName = subName,
                            ),
                        )
                    }
                    subs.add(
                        WorkbenchSubgroup(
                            key = subKey,
                            name = subName,
                            tags = tags,
                            relatedTags = s.optJSONArray("relatedTags").toStringList(),
                            separatorBefore = s.optBoolean("separatorBefore", false),
                        ),
                    )
                }
                groups.add(WorkbenchGroup(groupId, groupTitle, accent, subs))
            }

            val excluded = root.optJSONArray("excludedGroups").toStringList().toSet()
            val seedGroupsObj = root.optJSONObject("seedGroups")
            val seedGroups = LinkedHashMap<String, SeedGroupRule>()
            if (seedGroupsObj != null) {
                val keys = seedGroupsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val obj = seedGroupsObj.optJSONObject(k) ?: continue
                    seedGroups[k] = SeedGroupRule(obj.optDouble("weight", 1.0), obj.optString("bucket", k))
                }
            }
            val bucketWeightsObj = root.optJSONObject("bucketWeights")
            val bucketWeights = LinkedHashMap<String, Double>()
            if (bucketWeightsObj != null) {
                val keys = bucketWeightsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    bucketWeights[k] = bucketWeightsObj.optDouble(k, 1.0)
                }
            }
            return WorkbenchDictionary(groups, excluded, seedGroups, bucketWeights)
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return List(length()) { optString(it) }.filter { it.isNotEmpty() }
        }
    }
}

/** 처음 열 때만 메모리에 올리고 생성 중에는 놓을 수 있게 관리한다. */
class WorkbenchDictionaryStore(private val assets: AssetManager) {
    private val lock = Mutex()
    private var cached: WorkbenchDictionary? = null

    suspend fun load(): WorkbenchDictionary? = withContext(Dispatchers.IO) {
        lock.withLock {
            cached ?: runCatching {
                assets.open("workbench_tags.json").bufferedReader(Charsets.UTF_8).use { WorkbenchDictionary.parse(it.readText()) }
            }.getOrNull()?.also { cached = it }
        }
    }

    fun peek(): WorkbenchDictionary? = cached

    suspend fun release() = lock.withLock { cached = null }
}
