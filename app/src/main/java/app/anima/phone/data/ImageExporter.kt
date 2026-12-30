package app.anima.phone.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ImageExporter(private val context: Context, private val history: HistoryStore) {

    /** 갤러리의 Pictures/Anima에 png 원본을 그대로 복사한다. */
    suspend fun saveToGallery(entry: HistoryEntry): Uri = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(entry))
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("갤러리에 항목을 만들지 못함")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("갤러리 파일을 열지 못함")
            out.use { o -> history.imageFile(entry.id).inputStream().use { it.copyTo(o) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        uri
    }

    private fun fileName(entry: HistoryEntry): String {
        val time = Instant.ofEpochMilli(entry.createdAt).atZone(ZoneId.systemDefault()).format(FORMAT)
        return "anima_${time}_${entry.info.seed}.png"
    }

    companion object {
        const val ALBUM = "Anima"
        private val FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    }
}
