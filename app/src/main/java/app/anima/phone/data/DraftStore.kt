package app.anima.phone.data

import android.content.Context
import android.net.Uri
import android.util.Size
import androidx.core.content.edit
import app.anima.phone.backend.Reference
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class LoraItem(
    val file: Uri,
    val name: String,
    val rank: Int,
    val supported: Boolean,
    val reason: String?,
    val strength: Float = 1f,
    val enabled: Boolean = false,
    /** 이 LoRA가 켜져 있을 때 생성 프롬프트 최상단에 자동 주입할 트리거 워드 (본 태그 목록에는 미노출) */
    val triggerWords: String = "",
)

/** 만들기 화면의 입력값 */
data class Draft(
    val prompt: String = "",
    val negativePrompt: String = DEFAULT_NEGATIVE_PROMPT,
    val size: Size? = null,
    val planId: String? = null,
    /** 고른 판(ModelChoice.id). 고른 적이 없으면 null이고, 그때는 바로 쓸 수 있는 첫 판을 쓴다 */
    val modelId: String? = null,
    val seedFixed: Boolean = false,
    val seedText: String = "",
    /** 칸 순서대로. 빈칸은 늘 뒤에만 있다 */
    val references: List<Reference> = emptyList(),
    val twoCharacters: Boolean = false,
    /** SnapRef Fidelity (0.0~1.0, 기본 1.0) */
    val refFidelity: Float = 1.0f,
    val loras: List<LoraItem> = emptyList(),
    /** 자동완성으로 고른 `${이름}`의 와일드카드 ID. 와카아카에서 이름이 바뀌어도 고른 것을 쓴다 */
    val wildcards: Map<String, String> = emptyMap(),
    /** 한 번에 만들 장수 */
    val count: Int = 1,
    /** 샘플링 스텝 수 (기본 8스텝) */
    val steps: Int = 8,
    /** CFG 가이던스 (기본 1.6 — 고속 진짜 CFG + APG; 1.0~2.0은 0.1 단위, 2.5~7.0은 0.5 단위) */
    val cfg: Float = 1.6f,
) {
    val enabledRank get() = loras.filter { it.enabled }.sumOf { it.rank }

    companion object {
        /** Anima(Qwen3+T5)용 경량 네거티브 기본값 (score_1..3·artist name 등 화풍 획일화 유발 태그 제거) */
        const val DEFAULT_NEGATIVE_PROMPT = "worst quality, low quality, bad anatomy, bad hands"

        internal const val LEGACY_BLOATED_NEGATIVE_PROMPT =
            "worst quality, low quality, score_1, score_2, score_3, artist name, watermark, signature, username, " +
                "lowres, jpeg artifacts, bad anatomy, bad proportions, extra heads, extra arms, extra legs, " +
                "malformed limbs, disconnected limbs, bad hands, extra fingers, missing fingers, fused fingers, poorly drawn face"

        /** 비선형 CFG 단계: 1.0~2.0은 0.1 단위(11개), 2.5~7.0은 0.5 단위(10개) = 총 21단계 */
        val CFG_STOPS: List<Float> = listOf(
            1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f, 1.6f, 1.7f, 1.8f, 1.9f, 2.0f,
            2.5f, 3.0f, 3.5f, 4.0f, 4.5f, 5.0f, 5.5f, 6.0f, 6.5f, 7.0f,
        )

        fun cfgStopIndex(cfg: Float): Int {
            val c = cfg.coerceIn(CFG_STOPS.first(), CFG_STOPS.last())
            var bestIdx = 0
            var bestDist = Float.MAX_VALUE
            for (i in CFG_STOPS.indices) {
                val d = kotlin.math.abs(CFG_STOPS[i] - c)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            return bestIdx
        }

        fun snapCfg(cfg: Float): Float = CFG_STOPS[cfgStopIndex(cfg)]
    }
}

/** 앱이 메모리에서 밀려나도 입력이 남게 한다. 생성 중 램이 빠듯해 자주 일어날 수 있다. */
class DraftStore(context: Context) {
    private val prefs = context.getSharedPreferences("draft", Context.MODE_PRIVATE)

    fun save(d: Draft) = prefs.edit {
        val o = JSONObject()
            .put("prompt", d.prompt).put("negativePrompt", d.negativePrompt).put("seedFixed", d.seedFixed).put("seedText", d.seedText)
            .putOpt("size", d.size?.toString()).putOpt("planId", d.planId).putOpt("modelId", d.modelId)
            .put("references", JSONArray(d.references.map {
                JSONObject()
                    .put("image", it.image.toString())
                    .put("mode", it.mode)
                    .put("strength", it.strength.toDouble())
            }))
            .put("twoCharacters", d.twoCharacters)
            .put("refFidelity", d.refFidelity.toDouble())
            .put("wildcards", JSONObject(d.wildcards)).put("count", d.count)
            .put("steps", d.steps).put("cfg", d.cfg.toDouble())
            .put("loras", JSONArray(d.loras.map {
                JSONObject().put("file", it.file.toString()).put("name", it.name).put("rank", it.rank)
                    .put("supported", it.supported).putOpt("reason", it.reason)
                    .put("strength", it.strength.toDouble()).put("enabled", it.enabled)
                    .put("triggerWords", it.triggerWords)
            }))
        putString(KEY, o.toString())
        putBoolean(KEY_NEG_DEFAULT_APPLIED, true)
    }

    fun load(): Draft {
        val o = try {
            JSONObject(prefs.getString(KEY, null) ?: return Draft())
        } catch (_: JSONException) {
            return Draft()
        }
        fun text(key: String, from: JSONObject = o) = if (from.has(key)) from.getString(key) else null
        val loras = o.getJSONArray("loras")
        val rawNeg = o.optString("negativePrompt")
        val neg = when {
            !prefs.getBoolean(KEY_NEG_DEFAULT_APPLIED, false) && rawNeg.isBlank() -> {
                prefs.edit { putBoolean(KEY_NEG_DEFAULT_APPLIED, true) }
                Draft.DEFAULT_NEGATIVE_PROMPT
            }
            rawNeg.trim() == Draft.LEGACY_BLOATED_NEGATIVE_PROMPT -> {
                Draft.DEFAULT_NEGATIVE_PROMPT
            }
            else -> rawNeg
        }
        return Draft(
            prompt = o.getString("prompt"),
            negativePrompt = neg,
            size = text("size")?.let(Size::parseSize),
            planId = text("planId"),
            modelId = text("modelId"),
            seedFixed = o.getBoolean("seedFixed"),
            seedText = o.getString("seedText"),
            references = references(o),
            twoCharacters = o.optBoolean("twoCharacters") || text("refModeId") == OLD_TWO,
            refFidelity = o.optDouble("refFidelity", 1.0).toFloat().coerceIn(0f, 1f),
            loras = List(loras.length()) { i ->
                val l = loras.getJSONObject(i)
                LoraItem(
                    Uri.parse(l.getString("file")), l.getString("name"), l.getInt("rank"), l.getBoolean("supported"),
                    text("reason", l), l.getDouble("strength").toFloat(), l.getBoolean("enabled"),
                    l.optString("triggerWords", ""),
                )
            },
            wildcards = o.optJSONObject("wildcards")?.run { keys().asSequence().associateWith { getString(it) } }.orEmpty(),
            count = 1,
            steps = o.optInt("steps", 8).coerceIn(4, 24),
            cfg = Draft.snapCfg(o.optDouble("cfg", 1.6).toFloat()),
        )
    }

    /**
     * 전에는 그림 주소만 늘어놓고 방식은 refModeId 하나로 함께 썼다.
     * 그때 한 장짜리 방식은 첫 장만 썼으므로, 안 보이게 남아 있던 둘째 장은 옮기지 않는다.
     */
    private fun references(o: JSONObject): List<Reference> {
        val a = o.optJSONArray("references") ?: return emptyList()
        val oldMode = o.optString("refModeId")
        val all = List(a.length()) { i ->
            a.optJSONObject(i)?.let {
                Reference(
                    Uri.parse(it.getString("image")),
                    it.getString("mode"),
                    it.optDouble("strength", 1.0).toFloat().coerceIn(0f, 2f),
                )
            } ?: Reference(Uri.parse(a.getString(i)), if (oldMode == OLD_TWO || oldMode.isEmpty()) "char" else oldMode)
        }
        return if (oldMode.isEmpty() || oldMode == OLD_TWO) all else all.take(1)
    }

    private companion object {
        const val KEY = "json"
        const val KEY_NEG_DEFAULT_APPLIED = "neg_default_applied"
        const val OLD_TWO = "char_duo"
    }
}
