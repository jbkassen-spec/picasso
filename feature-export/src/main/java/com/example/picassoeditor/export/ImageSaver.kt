package com.example.picassoeditor.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Writes finished pictures to Pictures/Picasso in the gallery. */
class ImageSaver(private val context: Context) {

    /** @throws IOException if the picture could not be written. Nothing half-written stays behind. */
    suspend fun save(bitmap: Bitmap, settings: ExportSettings): Uri = withContext(Dispatchers.IO) {
        val name = "Picasso_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + "." + settings.format.extension
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, settings.format.mimeType)
        }
        val scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val collection = if (scoped) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            values.put(MediaStore.Images.Media.IS_PENDING, 1)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("The Pictures folder is not writable")
            @Suppress("DEPRECATION")
            values.put(MediaStore.Images.Media.DATA, File(folder, name).path)
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("The gallery refused the picture")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("The gallery refused the picture")
            stream.use { if (!encode(bitmap, settings, it)) throw IOException("The picture could not be written") }
            if (scoped) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } else {
                @Suppress("DEPRECATION")
                MediaScannerConnection.scanFile(context, arrayOf(values.getAsString(MediaStore.Images.Media.DATA)), null, null)
            }
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw if (e is SecurityException) IOException("Storage permission is missing", e) else e
        }
    }

    companion object {
        private const val FOLDER = "Picasso"

        /** JPEG has no transparency, so transparent areas become white. [bitmap] must be mutable for that. */
        internal fun encode(bitmap: Bitmap, settings: ExportSettings, out: OutputStream): Boolean {
            if (settings.format == ExportFormat.Jpeg && bitmap.hasAlpha()) {
                Canvas(bitmap).drawPaint(
                    Paint().apply {
                        color = Color.WHITE
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER)
                    },
                )
            }
            val format = when (settings.format) {
                ExportFormat.Png -> Bitmap.CompressFormat.PNG
                ExportFormat.Jpeg -> Bitmap.CompressFormat.JPEG
                ExportFormat.WebP ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
                    else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            }
            return bitmap.compress(format, settings.quality, out)
        }
    }
}
