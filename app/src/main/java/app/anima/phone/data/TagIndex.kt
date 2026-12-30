package app.anima.phone.data

import android.content.res.AssetManager
import app.anima.phone.wildcard.escape
import app.anima.phone.wildcard.escaped
import app.anima.phone.wildcard.lineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 자동완성 후보 하나. [keywords]는 한글 별명, [count]는 Danbooru에서 쓰인 수 */
data class Tag(val name: String, val kind: Kind, val count: Int, val keywords: List<String>) {
    enum class Kind(val label: String) { GENERAL("일반"), ARTIST("작가"), WORK("작품"), CHARACTER("캐릭터"), META("메타") }

    /** 프롬프트에 넣을 글. Anima는 작가 앞에 @가 있어야 하고, 이름의 괄호는 가중치 문법과 헷갈리지 않게 \를 붙인다. */
    val text get() = (if (kind == Kind.ARTIST) "@" else "") + name.replace("(", "\\(").replace(")", "\\)")
}

/**
 * assets/tags.tsv(uni/tags.py가 만든다, 많이 쓰인 순)에서 찾는다. 검색은 폰 안에서만 한다.
 * 줄마다 객체를 만들면 그림 만들 메모리를 수십 MB 차지하므로, 파일 그대로(약 10MB) 두고 훑는다.
 */
class TagIndex(private val data: ByteArray) {
    /** 영어는 태그의 앞부분, 한글은 별명으로 찾는다. 작가(kind=1)는 제외하고 캐릭터·일반 태그를 구분해 돌려준다. */
    fun search(query: String, limit: Int = LIMIT, kindFilter: Tag.Kind? = null, check: () -> Unit = {}): List<Tag> {
        if (query.trimStart().startsWith("@") && kindFilter != Tag.Kind.ARTIST) return emptyList()
        val q = query.trim().removePrefix("@").replace("\\", "").replace('_', ' ').lowercase().trim()
        val hangul = q.any { it in '가'..'힣' }
        if (q.isEmpty() || hangul && q.length < 2) return emptyList()
        val key = q.toByteArray()
        val same = ArrayList<Tag>()
        val first = ArrayList<Tag>()
        val second = ArrayList<Tag>()
        fun ArrayList<Tag>.put(from: Int, end: Int) {
            if (size < limit) add(read(from, end))
        }
        var from = 0
        var row = 0
        while (from < data.size && same.size < limit) {
            if (row++ % 4096 == 0) check()
            val tab = next(TAB, from)
            val end = next(NEWLINE, tab)
            val code = data[tab + 1]
            val skipArtist = code == ARTIST_CODE && kindFilter != Tag.Kind.ARTIST
            val kindOk = !skipArtist && when (kindFilter) {
                null -> true
                Tag.Kind.CHARACTER -> code == CHARACTER_CODE
                Tag.Kind.GENERAL -> code != CHARACTER_CODE && code != ARTIST_CODE
                Tag.Kind.ARTIST -> code == ARTIST_CODE
                else -> true
            }
            if (kindOk) {
                if (!hangul) {
                    if (startsWith(key, from, tab)) (if (tab - from == key.size) same else first).put(from, end)
                } else {
                    // 별명은 ", "로 나뉜다. 한 태그에서 가장 잘 맞는 별명을 친다
                    val words = next(TAB, next(TAB, tab + 1) + 1) + 1
                    var at = find(key, words, end)
                    var best = 0
                    while (at >= 0 && best < 3) {
                        val after = at + key.size
                        val head = at == words || data[at - 1] == SPACE && data[at - 2] == COMMA
                        best = maxOf(best, if (!head) 1 else if (after == end || data[after] == COMMA) 3 else 2)
                        at = find(key, after, end)
                    }
                    if (best > 0) (if (best == 3) same else if (best == 2) first else second).put(from, end)
                }
            }
            from = end + 1
        }
        return (same + first + second).take(limit)
    }

    /** 인기 캐릭터 태그 목록을 상위 [limit]개 반환한다 (검색어가 비어 있을 때 캐릭터 탭 표시용). */
    fun topByKind(kind: Tag.Kind, limit: Int = 60, check: () -> Unit = {}): List<Tag> {
        val target = when (kind) {
            Tag.Kind.CHARACTER -> CHARACTER_CODE
            Tag.Kind.ARTIST -> ARTIST_CODE
            else -> '0'.code.toByte()
        }
        val out = ArrayList<Tag>(limit)
        var from = 0
        var row = 0
        while (from < data.size && out.size < limit) {
            if (row++ % 4096 == 0) check()
            val tab = next(TAB, from)
            val end = next(NEWLINE, tab)
            if (data[tab + 1] == target) out.add(read(from, end))
            from = end + 1
        }
        return out
    }

    /** 주어진 정규화 태그 이름들에 해당하는 전체 Tag 항목들을 조회한다 (즐겨찾기 캐릭터 표시용). */
    fun findTags(normalizedNames: Set<String>, check: () -> Unit = {}): List<Tag> {
        if (normalizedNames.isEmpty()) return emptyList()
        val remaining = normalizedNames.map(WorkbenchDictionary::canonicalNorm).toMutableSet()
        val found = ArrayList<Tag>(remaining.size)
        var from = 0
        var row = 0
        while (from < data.size && remaining.isNotEmpty()) {
            if (row++ % 8192 == 0) check()
            val tab = next(TAB, from)
            val end = next(NEWLINE, tab)
            val name = WorkbenchDictionary.canonicalNorm(String(data, from, tab - from, Charsets.UTF_8))
            if (name in remaining) {
                found.add(read(from, end))
                remaining.remove(name)
            }
            from = end + 1
        }
        return found
    }

    /** 주어진 정규화 태그 이름들(소문자, 밑줄→공백, 역슬래시 제거)의 Danbooru 종류(캐릭터·작가·작품 등)를 한 번의 스캔으로 조회한다. */
    fun findKinds(normalizedNames: Set<String>, check: () -> Unit = {}): Map<String, Tag.Kind> {
        if (normalizedNames.isEmpty()) return emptyMap()
        val remaining = normalizedNames.toMutableSet()
        val found = HashMap<String, Tag.Kind>(normalizedNames.size)
        var from = 0
        var row = 0
        while (from < data.size && remaining.isNotEmpty()) {
            if (row++ % 8192 == 0) check()
            val tab = next(TAB, from)
            val end = next(NEWLINE, tab)
            val name = String(data, from, tab - from, Charsets.UTF_8).lowercase()
            if (name in remaining) {
                val kindTab = next(TAB, tab + 1)
                val kindCode = String(data, tab + 1, kindTab - tab - 1, Charsets.UTF_8)
                found[name] = KINDS[kindCode] ?: Tag.Kind.GENERAL
                remaining.remove(name)
            }
            from = end + 1
        }
        return found
    }

    private fun next(byte: Byte, from: Int): Int {
        var i = from
        while (i < data.size && data[i] != byte) i++
        return i
    }

    private fun lower(b: Byte) = if (b in 65..90) (b + 32).toByte() else b

    private fun startsWith(key: ByteArray, from: Int, end: Int): Boolean {
        if (end - from < key.size) return false
        for (i in key.indices) if (lower(data[from + i]) != key[i]) return false
        return true
    }

    private fun find(key: ByteArray, from: Int, end: Int): Int = (from..end - key.size).firstOrNull { startsWith(key, it, end) } ?: -1

    private fun read(from: Int, end: Int): Tag {
        val (name, kind, count, keywords) = String(data, from, end - from, Charsets.UTF_8).split('\t')
        return Tag(name, KINDS[kind] ?: Tag.Kind.GENERAL, count.toInt(), keywords.split(", ").filter { it.isNotEmpty() })
    }

    private companion object {
        const val LIMIT = 30
        const val TAB = '\t'.code.toByte()
        const val NEWLINE = '\n'.code.toByte()
        const val SPACE = ' '.code.toByte()
        const val COMMA = ','.code.toByte()
        const val ARTIST_CODE = '1'.code.toByte()
        const val CHARACTER_CODE = '4'.code.toByte()
        val KINDS = mapOf("1" to Tag.Kind.ARTIST, "3" to Tag.Kind.WORK, "4" to Tag.Kind.CHARACTER, "5" to Tag.Kind.META)
    }
}

/** 처음 찾을 때 읽어 두고, 글을 다 쓰면 [release]로 놓는다. */
class TagStore(private val assets: AssetManager) {
    private val lock = Mutex()
    private var index: TagIndex? = null

    /** 자료를 읽지 못하면 후보가 없는 것으로 한다. 글쓰기를 막지 않는다. */
    suspend fun search(query: String, kindFilter: Tag.Kind? = null): List<Tag> = withContext(Dispatchers.Default) {
        try {
            val found = lock.withLock { index ?: TagIndex(assets.open("tags.tsv").use { it.readBytes() }).also { index = it } }
            found.search(query, kindFilter = kindFilter) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 캐릭터 전용 목록/검색: 검색어가 비어 있으면 인기 캐릭터 상위 목록을 돌려준다. */
    suspend fun searchCharacters(query: String, limit: Int = 60): List<Tag> = withContext(Dispatchers.Default) {
        try {
            val found = lock.withLock { index ?: TagIndex(assets.open("tags.tsv").use { it.readBytes() }).also { index = it } }
            if (query.isBlank()) found.topByKind(Tag.Kind.CHARACTER, limit) { ensureActive() }
            else found.search(query, limit = limit, kindFilter = Tag.Kind.CHARACTER) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 즐겨찾기한 캐릭터 이름 목록에 대한 Tag 정보를 조회한다. */
    suspend fun findTags(normalizedNames: Set<String>): List<Tag> = withContext(Dispatchers.Default) {
        if (normalizedNames.isEmpty()) return@withContext emptyList()
        try {
            val found = lock.withLock { index ?: TagIndex(assets.open("tags.tsv").use { it.readBytes() }).also { index = it } }
            found.findTags(normalizedNames) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 프롬프트에 포함된 태그들의 Danbooru 종류(캐릭터·작가·작품 등)를 조회한다. */
    suspend fun findKinds(rawTags: Collection<String>): Map<String, Tag.Kind> = withContext(Dispatchers.Default) {
        val norms = rawTags.map {
            WorkbenchDictionary.canonicalNorm(it.removePrefix("@"))
        }.filter { it.isNotEmpty() }.toSet()
        if (norms.isEmpty()) return@withContext emptyMap()
        try {
            val found = lock.withLock { index ?: TagIndex(assets.open("tags.tsv").use { it.readBytes() }).also { index = it } }
            found.findKinds(norms) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }

    suspend fun release() = lock.withLock { index = null }
}

/**
 * 프롬프트 [text]의 [caret] 자리에서 쓰고 있는 낱말. 쉼표와 줄바꿈으로 나누고, 가중치 문법 "(태그:1.2)"의 괄호와 숫자는 뺀다.
 * 선택지 "{3*가|나}" 안([inChoice])에서는 보기마다 나눈다.
 */
data class TagSlot(val start: Int, val end: Int, val query: String, val inChoice: Boolean = false) {
    companion object {
        private val HEAD = Regex("""^(?:\s|(?<!\\)\()*""")
        private val TAIL = Regex("""(?::[+-]?\d*\.?\d*)?(?:\s|(?<!\\)\))*$""")

        private val CHOICE_WEIGHT = Regex("""^[0-9.]+\*""")

        /** 커서가 낱말 밖(가중치 숫자, 메모 줄 등)에 있거나 쓴 것이 없으면 null */
        fun at(text: String, caret: Int): TagSlot? {
            if (text.startsWith("#", lineStart(text, caret))) return null
            val inChoice = (0 until caret).fold(0) { depth, i ->
                when { text[i] != '{' && text[i] != '}' || escaped(text, i) -> depth; text[i] == '{' -> depth + 1; else -> maxOf(0, depth - 1) }
            } > 0
            fun edge(i: Int) = text[i] == ',' || text[i] == '\n' || (text[i] == '{' || text[i] == '}' || inChoice && text[i] == '|') && !escaped(text, i)
            val from = (caret - 1 downTo 0).firstOrNull(::edge)?.plus(1) ?: 0
            val to = (caret until text.length).firstOrNull(::edge) ?: text.length
            val part = text.substring(from, to)
            val weight = if (inChoice && text[from - 1] != ',') CHOICE_WEIGHT.find(part)?.value?.length ?: 0 else 0
            val head = weight + HEAD.find(part.substring(weight))!!.value.length
            val word = part.substring(head)
            val tail = TAIL.find(word)!!.value.length
            val start = from + head
            val end = start + word.length - tail
            // "long " 처럼 뒤에 띄어쓰기만 더 쳤을 때는 아직 쓰는 중이다
            if (start == end || caret < start || caret > end && text.substring(end, caret).isNotBlank()) return null
            return TagSlot(start, end, text.substring(start, end), inChoice)
        }

        /** [slot]을 [tag]로 바꾼 글과 새 커서 자리. 뒤에 쉼표가 없으면 ", "를 붙이되, 가중치 괄호와 선택지 안에서는 붙이지 않는다. */
        fun put(text: String, slot: TagSlot, tag: Tag): Pair<String, Int> {
            val word = escape(tag.text, slot.inChoice, slot.start == lineStart(text, slot.start))
            if (slot.inChoice) return (text.substring(0, slot.start) + word).let { it + text.substring(slot.end) to it.length }
            val rest = text.substring(slot.end).trimStart(' ')
            val open = rest.startsWith(")") || rest.startsWith(":")
            val after = if (rest.startsWith(",") || open) rest else ", $rest"
            // 작가 이름을 @까지 친 경우 @도 낱말에 들어 있으므로 겹치지 않는다
            val head = text.substring(0, slot.start) + word
            val caret = head.length + if (open) 0 else minOf(2, after.length)
            return head + after to caret
        }
    }
}
