package app.anima.phone.data

import android.content.res.AssetManager
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Project Tagging Workbench(`user_data/wildcards/templates.json`)의 기본제공 및 사용자 추가 샘플 프롬프트 항목. */
data class SamplePrompt(
    val id: String,
    val name: String,
    val categoryKey: String,
    val categoryLabel: String,
    val scope: String,
    val hashtags: List<String>,
    val tags: List<String>,
) {
    val promptText: String get() = tags.joinToString(", ")

    companion object {
        const val CAT_ALL = "all"
        const val CAT_SFW = "sfw"
        const val CAT_SENSUAL = "sensual"
        const val CAT_NSFW = "nsfw"
        const val CAT_EXTREME = "extreme"

        fun labelForCategory(key: String): String = when (key) {
            CAT_SFW -> "SFW"
            CAT_SENSUAL -> "Sensual"
            CAT_NSFW -> "NSFW"
            CAT_EXTREME -> "Extreme"
            else -> key
        }
    }
}

class SamplePromptStore(
    private val assets: AssetManager,
    private val storeDir: File? = null,
) {
    private val lock = Mutex()
    @Volatile private var cached: List<SamplePrompt>? = null

    private val userFile: File? get() = storeDir?.let { File(it, "user_samples.json") }
    private val deletedFile: File? get() = storeDir?.let { File(it, "deleted_samples.json") }

    fun peek(): List<SamplePrompt>? = cached

    suspend fun load(): List<SamplePrompt> = withContext(Dispatchers.IO) {
        cached?.let { return@withContext it }
        lock.withLock {
            cached?.let { return@withLock it }
            val loaded = reloadUnlocked()
            cached = loaded
            loaded
        }
    }

    /** 현재 프롬프트를 새 샘플로 저장하고 갱신된 전체 목록을 반환한다. */
    suspend fun addSample(name: String, categoryKey: String, tags: List<String>): List<SamplePrompt> = withContext(Dispatchers.IO) {
        lock.withLock {
            val cleanName = name.trim().take(80)
            val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleanName.isEmpty() || cleanTags.isEmpty()) return@withLock cached ?: reloadUnlocked()
            val newSample = SamplePrompt(
                id = "user-sample-${UUID.randomUUID()}",
                name = cleanName,
                categoryKey = categoryKey,
                categoryLabel = SamplePrompt.labelForCategory(categoryKey),
                scope = "user",
                hashtags = emptyList(),
                tags = cleanTags,
            )
            val existingUser = readUserSamplesUnlocked().toMutableList()
            existingUser.add(0, newSample)
            writeUserSamplesUnlocked(existingUser)
            val next = reloadUnlocked()
            cached = next
            next
        }
    }

    /** 샘플(기본제공 또는 사용자 추가)을 삭제하고 갱신된 전체 목록을 반환한다. */
    suspend fun deleteSample(id: String): List<SamplePrompt> = withContext(Dispatchers.IO) {
        lock.withLock {
            val existingUser = readUserSamplesUnlocked()
            val filteredUser = existingUser.filterNot { it.id == id }
            if (filteredUser.size != existingUser.size) {
                writeUserSamplesUnlocked(filteredUser)
            } else {
                val deleted = readDeletedIdsUnlocked().toMutableSet()
                if (deleted.add(id)) writeDeletedIdsUnlocked(deleted)
            }
            val next = reloadUnlocked()
            cached = next
            next
        }
    }

    private fun reloadUnlocked(): List<SamplePrompt> {
        val deletedIds = readDeletedIdsUnlocked()
        val userSamples = readUserSamplesUnlocked()
        val builtins = runCatching {
            val raw = assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(raw)
        }.getOrElse { emptyList() }.filterNot { it.id in deletedIds }
        return userSamples + builtins
    }

    private fun readUserSamplesUnlocked(): List<SamplePrompt> {
        val f = userFile ?: return emptyList()
        if (!f.isFile) return emptyList()
        return runCatching { parse(f.readText(Charsets.UTF_8)) }.getOrElse { emptyList() }
    }

    private fun writeUserSamplesUnlocked(items: List<SamplePrompt>) {
        val f = userFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val arr = JSONArray()
            for (s in items) {
                val o = JSONObject()
                o.put("id", s.id)
                o.put("name", s.name)
                o.put("categoryKey", s.categoryKey)
                o.put("categoryLabel", s.categoryLabel)
                o.put("scope", s.scope)
                o.put("hashtags", JSONArray(s.hashtags))
                o.put("tags", JSONArray(s.tags))
                arr.put(o)
            }
            f.writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    private fun readDeletedIdsUnlocked(): Set<String> {
        val f = deletedFile ?: return emptySet()
        if (!f.isFile) return emptySet()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildSet(arr.length()) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }.getOrElse { emptySet() }
    }

    private fun writeDeletedIdsUnlocked(ids: Set<String>) {
        val f = deletedFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(JSONArray(ids.sorted()).toString(), Charsets.UTF_8)
        }
    }

    companion object {
        const val ASSET_NAME = "sample_prompts.json"

        fun parse(json: String): List<SamplePrompt> {
            val arr = JSONArray(json)
            val out = ArrayList<SamplePrompt>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val tagsArr = o.optJSONArray("tags") ?: continue
                val tags = ArrayList<String>(tagsArr.length())
                for (j in 0 until tagsArr.length()) {
                    val t = tagsArr.optString(j).trim()
                    if (t.isNotEmpty()) tags.add(t)
                }
                if (tags.isEmpty()) continue
                val hashArr = o.optJSONArray("hashtags")
                val hashtags = ArrayList<String>(hashArr?.length() ?: 0)
                if (hashArr != null) {
                    for (j in 0 until hashArr.length()) {
                        val h = hashArr.optString(j).trim()
                        if (h.isNotEmpty()) hashtags.add(h)
                    }
                }
                val catKey = o.optString("categoryKey", SamplePrompt.CAT_SFW).trim()
                val catLabel = o.optString("categoryLabel", SamplePrompt.labelForCategory(catKey)).trim()
                val scope = o.optString("scope", "builtin").trim()
                out.add(
                    SamplePrompt(
                        id = id,
                        name = name,
                        categoryKey = catKey,
                        categoryLabel = catLabel,
                        scope = scope,
                        hashtags = hashtags,
                        tags = tags,
                    ),
                )
            }
            return out
        }
    }
}
