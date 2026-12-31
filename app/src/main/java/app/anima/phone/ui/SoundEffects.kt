package app.anima.phone.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import app.anima.phone.R

/**
 * Project Tagging Workbench의 UI 효과음(select / cancel / action / warning)을 지연 없이 재생한다.
 * 테스트(Robolectric)나 오디오 장치가 없는 환경에서는 조용히 무시한다.
 */
enum class UiSound { SELECT, CANCEL, ACTION, WARNING }

class UiSoundPlayer(context: Context) {
    @Volatile var enabled: Boolean = true
    @Volatile var volume: Float = 1.0f
    private val pool: SoundPool?
    private val ids = HashMap<UiSound, Int>(4)
    private val lastAt = HashMap<UiSound, Long>(4)

    init {
        pool = runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build()
                .also { sp ->
                    ids[UiSound.SELECT] = sp.load(context, R.raw.se_select, 1)
                    ids[UiSound.CANCEL] = sp.load(context, R.raw.se_cancel, 1)
                    ids[UiSound.ACTION] = sp.load(context, R.raw.se_action, 1)
                    ids[UiSound.WARNING] = sp.load(context, R.raw.se_warning, 1)
                }
        }.getOrNull()
    }

    fun play(sound: UiSound) {
        if (!enabled) return
        val master = volume.coerceIn(0f, 1f)
        if (master <= 0.001f) return
        val sp = pool ?: return
        val id = ids[sound] ?: return
        val now = SystemClock.elapsedRealtime()
        val gap = if (sound == UiSound.WARNING) 300L else 45L
        val prev = lastAt[sound] ?: 0L
        if (now - prev < gap) return
        lastAt[sound] = now
        val base = when (sound) {
            UiSound.SELECT -> 0.85f
            UiSound.CANCEL -> 0.85f
            UiSound.ACTION -> 0.95f
            UiSound.WARNING -> 0.90f
        }
        val vol = (base * master).coerceIn(0f, 1f)
        runCatching { sp.play(id, vol, vol, 1, 0, 1f) }
    }

    fun release() {
        runCatching { pool?.release() }
    }
}
