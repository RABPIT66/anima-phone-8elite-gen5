package app.anima.phone.data

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Project Tagging Workbench의 `TGPAK\x00\x01\x00` 에셋 팩(`tag_cards.pak`, `pose_depth.pak`) 리더.
 * APK에 무압축 저장된 .pak에서 AssetFileDescriptor + FileChannel로 O(1) 랜덤 액세스 읽기를 수행하고,
 * Robolectric 등 FD가 없는 환경에서는 스트림 폴백으로 안전하게 읽는다.
 */
class AssetPakReader(
    private val assets: AssetManager,
    private val assetName: String,
    cacheMaxEntries: Int = 72,
) {
    private data class PakEntry(val offset: Long, val stored: Int, val codec: String)

    private val lock = Mutex()
    private var index: Map<String, PakEntry>? = null
    private var fallbackBytes: ByteArray? = null
    private val bitmapCache = LruCache<String, Bitmap>(cacheMaxEntries)

    private fun readSlice(offset: Long, length: Int): ByteArray? {
        // 1) 실기기: APK 안의 무압축 asset FD로 필요한 바이트만 즉시 seek 읽기
        try {
            assets.openFd(assetName).use { afd ->
                FileInputStream(afd.fileDescriptor).channel.use { ch ->
                    val buf = ByteBuffer.allocate(length)
                    var pos = afd.startOffset + offset
                    while (buf.hasRemaining()) {
                        val n = ch.read(buf, pos)
                        if (n <= 0) break
                        pos += n
                    }
                    return buf.array()
                }
            }
        } catch (_: Exception) {
            // 2) Robolectric / 압축 asset 폴백
            val all = fallbackBytes ?: runCatching { assets.open(assetName).use { it.readBytes() } }
                .onFailure { Log.w(TAG, "PAK 읽기 실패: $assetName", it) }
                .getOrNull()?.also { fallbackBytes = it }
                ?: return null
            val start = offset.toInt()
            if (start < 0 || start + length > all.size) return null
            return all.copyOfRange(start, start + length)
        }
    }

    private suspend fun ensureIndex(): Map<String, PakEntry> = lock.withLock {
        index?.let { return it }
        val header = readSlice(0L, HEADER_SIZE) ?: return emptyMap()
        if (header.size < HEADER_SIZE || !header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            Log.w(TAG, "잘못된 PAK 매직: $assetName")
            return emptyMap()
        }
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(MAGIC.size)
        val indexOffset = bb.long
        val indexSize = bb.long.toInt()
        if (indexOffset < HEADER_SIZE || indexSize <= 0 || indexSize > MAX_INDEX_BYTES) return emptyMap()
        val jsonBytes = readSlice(indexOffset, indexSize) ?: return emptyMap()
        val obj = JSONObject(String(jsonBytes, Charsets.US_ASCII))
        val map = HashMap<String, PakEntry>(obj.length() * 2)
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val arr = obj.optJSONArray(k) ?: continue
            if (arr.length() < 5) continue
            map[k] = PakEntry(arr.getLong(0), arr.getInt(1), arr.getString(4))
        }
        index = map
        return map
    }

    suspend fun readBytes(key: String): ByteArray? = withContext(Dispatchers.IO) {
        val map = ensureIndex()
        val entry = map[sha256Hex(key)] ?: return@withContext null
        val raw = readSlice(entry.offset, entry.stored) ?: return@withContext null
        if (entry.codec == "png") {
            val unmaskLen = minOf(raw.size, PNG_MASK.size)
            for (i in 0 until unmaskLen) raw[i] = (raw[i].toInt() xor PNG_MASK[i].toInt()).toByte()
        }
        raw
    }

    suspend fun hasKey(key: String): Boolean = withContext(Dispatchers.IO) {
        sha256Hex(key) in ensureIndex()
    }

    suspend fun loadBitmap(key: String, maxSide: Int = 512): Bitmap? {
        val cacheKey = "$key@$maxSide"
        synchronized(bitmapCache) { bitmapCache.get(cacheKey) }?.let { return it }
        val bytes = readBytes(key) ?: return null
        return withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bmp != null) synchronized(bitmapCache) { bitmapCache.put(cacheKey, bmp) }
            bmp
        }
    }

    /** Workbench의 tag_img 파일명 규칙(콜론/꺾쇠 치환 포함)으로 카드 이미지를 찾는다. */
    suspend fun loadTagCard(tag: String, maxSide: Int = 360): Bitmap? {
        for (key in tagCardKeyCandidates(tag)) {
            if (hasKey(key)) return loadBitmap(key, maxSide)
        }
        return null
    }

    fun clearCache() {
        synchronized(bitmapCache) { bitmapCache.evictAll() }
        fallbackBytes = null
    }

    companion object {
        private const val TAG = "AnimaPak"
        private val MAGIC = byteArrayOf('T'.code.toByte(), 'G'.code.toByte(), 'P'.code.toByte(), 'A'.code.toByte(), 'K'.code.toByte(), 0, 1, 0)
        private const val HEADER_SIZE = 24
        private const val MAX_INDEX_BYTES = 16 * 1024 * 1024
        private val PNG_MASK = "TagingPNGHeader!".toByteArray(Charsets.US_ASCII)

        fun sha256Hex(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun safeTagFilename(name: String): String =
            name.replace(":", "：").replace("<", "gt+").replace(">", "gt-")

        fun tagCardKeyCandidates(rawTag: String): List<String> {
            val raw = rawTag.trim()
            if (raw.isEmpty()) return emptyList()
            val spaced = raw.replace('_', ' ')
            val underscored = spaced.replace(Regex("\\s+"), "_")
            val safeRaw = safeTagFilename(spaced)
            val safeUnder = safeTagFilename(underscored)
            return linkedSetOf(safeRaw, safeUnder, spaced, underscored, safeRaw.lowercase(), safeUnder.lowercase())
                .filter { it.isNotEmpty() }
                .map { "tag_img/$it.png" }
        }
    }
}
