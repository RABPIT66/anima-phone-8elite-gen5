package app.anima.phone.data

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Project Tagging Workbench(`user_data/wildcards/templates.json`)의 기본제공·복장·배경·조명 샘플 프롬프트 항목. */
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
    }
}

class SamplePromptStore(private val assets: AssetManager) {
    private val lock = Mutex()
    @Volatile private var cached: List<SamplePrompt>? = null

    fun peek(): List<SamplePrompt>? = cached

    suspend fun load(): List<SamplePrompt> = withContext(Dispatchers.IO) {
        cached?.let { return@withContext it }
        lock.withLock {
            cached?.let { return@withLock it }
            val loaded = runCatching {
                val raw = assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
                parse(raw)
            }.getOrElse { emptyList() }
            cached = loaded
            loaded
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
                val catLabel = o.optString("categoryLabel", catKey).trim()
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
