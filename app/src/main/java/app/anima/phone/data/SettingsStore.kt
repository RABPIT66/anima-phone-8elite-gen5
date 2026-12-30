package app.anima.phone.data

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.edit
import kotlin.math.roundToInt

/** 그림마다 달라지지 않는 설정. 그림의 입력값은 [DraftStore]에 있다 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 기기 전체 물리 RAM(MB). 12GB 기기(S26U/Fold 8)는 커널 제외 약 10,800~11,400MB로 보고된다. */
    val totalRamMb: Int = run {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        if (am != null) {
            am.getMemoryInfo(info)
            (info.totalMem / (1024L * 1024L)).toInt()
        } else {
            0
        }
    }

    /** 12GB 이상(S26 Ultra / Fold 8 등) 고용량 RAM 기기 여부 */
    val isHighRamDevice: Boolean get() = totalRamMb >= HIGH_RAM_THRESHOLD_MB

    /** 표시용 RAM 용량(예: 11084MB → 12GB) */
    val displayRamGb: Int
        get() = when {
            totalRamMb <= 0 -> 0
            totalRamMb >= 14_000 -> 16
            totalRamMb >= 10_000 -> 12
            totalRamMb >= 7_000 -> 8
            else -> (totalRamMb / 1024.0).roundToInt().coerceAtLeast(1)
        }

    /** 12GB+ 무오프로드 상주 모드: 512/1024 그래프 스왑 제거 + 연속 생성 시 NPU/텍스트/VAE 상주 (12GB+ 기기 기본 ON) */
    var keepModelResident: Boolean
        get() = prefs.getBoolean("keepModelResident", isHighRamDevice)
        set(value) = prefs.edit { putBoolean("keepModelResident", value) }

    /** CFG 1.0(단일 패스)에서 NegPiP 부정 프롬프트 사용 여부 (기본 OFF — 진짜 CFG 권장) */
    var useNegPip: Boolean
        get() = prefs.getBoolean("useNegPip", false)
        set(value) = prefs.edit { putBoolean("useNegPip", value) }

    /** `${이름}`을 찾을 와카아카 유저 아이디. 안 넣었으면 "" */
    var wakaakaUser: String
        get() = prefs.getString("wakaakaUser", "")!!
        set(value) = prefs.edit { putString("wakaakaUser", value) }

    /** 프롬프트 공분산/리프트 추천 표시 여부 */
    var showCovarianceRecommendations: Boolean
        get() = prefs.getBoolean("showCovarianceRecommendations", true)
        set(value) = prefs.edit { putBoolean("showCovarianceRecommendations", value) }

    /** Workbench 고급(전용 LoRA 필요 등) 태그 표시 여부 */
    var showAdvancedTags: Boolean
        get() = prefs.getBoolean("showAdvancedTags", false)
        set(value) = prefs.edit { putBoolean("showAdvancedTags", value) }

    /** 태그 한/영 번역 표시 여부 (기본 ON: 한글 번역 표시, OFF: 원문 영어 태그 표시) */
    var translateTags: Boolean
        get() = prefs.getBoolean("translateTags", true)
        set(value) = prefs.edit { putBoolean("translateTags", value) }

    /** 태그 카드 검색 결과가 이 개수 미만일 때 확장 태그(730+ Danbooru 전체 인덱스)를 추가로 검색한다 (기본 4개 미만, 0이면 끄기) */
    var searchExpandThreshold: Int
        get() = prefs.getInt("searchExpandThreshold", DEFAULT_SEARCH_EXPAND_THRESHOLD).coerceIn(0, 20)
        set(value) = prefs.edit { putInt("searchExpandThreshold", value.coerceIn(0, 20)) }

    /** 특정 성기(genitals) 태그가 포함되면 생성 시 uncensored 태그를 자동으로 함께 포함한다 (Workbench 규칙, 기본 ON) */
    var autoUncensored: Boolean
        get() = prefs.getBoolean("autoUncensored", true)
        set(value) = prefs.edit { putBoolean("autoUncensored", value) }

    /** 자동 표정 추정/적용 토글: ON이면 인물·자세·행위 태그의 Lift로 부족한 표정 태그를 자동 보완한다 (기본 OFF) */
    var autoExpressionEnabled: Boolean
        get() = prefs.getBoolean("autoExpressionEnabled", false)
        set(value) = prefs.edit { putBoolean("autoExpressionEnabled", value) }

    /** 자동 표정 효과에서 기본 홍조(blush) 자동 보완 여부 (기본 ON) */
    var autoExpressionDefaultBlush: Boolean
        get() = prefs.getBoolean("autoExpressionDefaultBlush", true)
        set(value) = prefs.edit { putBoolean("autoExpressionDefaultBlush", value) }

    /** 고정밀 1-Pass 모드: 1스텝부터 끝까지 고해상도(768/1024) 레이턴트로 직접 생성해 프롬프트 이해력 극대화 (기본 OFF) */
    var onePassHighRes: Boolean
        get() = prefs.getBoolean("onePassHighRes", false)
        set(value) = prefs.edit { putBoolean("onePassHighRes", value) }

    /** 워크벤치 버튼/태그 효과음 출력 여부 (기본 ON) */
    var soundEnabled: Boolean
        get() = prefs.getBoolean("soundEnabled", true)
        set(value) = prefs.edit { putBoolean("soundEnabled", value) }

    /** 즐겨찾기한 캐릭터 태그 이름 목록 (소문자 정규화) */
    var favoriteCharacters: Set<String>
        get() = prefs.getStringSet("favoriteCharacters", emptySet())?.toSet().orEmpty()
        set(value) = prefs.edit { putStringSet("favoriteCharacters", value.toSet()) }

    /** 이전 결과(히스토리) 사용자 정의 이미지 분류(카테고리) 목록 */
    var historyCategories: Set<String>
        get() = prefs.getStringSet("historyCategories", emptySet())?.toSet().orEmpty()
        set(value) = prefs.edit { putStringSet("historyCategories", value.toSet()) }

    /** 선택 항목: Kagami-24k 온디바이스 이미지 태그 분석 기능 활성화 여부 (기본 OFF) */
    var kagamiEnabled: Boolean
        get() = prefs.getBoolean("kagamiEnabled", false)
        set(value) = prefs.edit { putBoolean("kagamiEnabled", value) }

    /** Kagami-24k 기본 임계값 (Workbench 1.1.0 기본값 0.22) */
    var kagamiThreshold: Float
        get() = prefs.getFloat("kagamiThreshold", KagamiTagger.DEFAULT_THRESHOLD).coerceIn(KagamiTagger.MIN_THRESHOLD, 0.95f)
        set(value) = prefs.edit { putFloat("kagamiThreshold", value.coerceIn(KagamiTagger.MIN_THRESHOLD, 0.95f)) }

    companion object {
        const val HIGH_RAM_THRESHOLD_MB = 10_000
        const val DEFAULT_SEARCH_EXPAND_THRESHOLD = 4
    }
}
