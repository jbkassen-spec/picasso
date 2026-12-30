package com.example.picassoeditor.editor

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.example.picassoeditor.model.MAX_IMAGE_SIDE
import com.example.picassoeditor.render.BitmapSource
import com.example.picassoeditor.render.fitWithin
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Opens pictures as upright sRGB bitmaps no larger than the app's limit. */
class ImageLoader(private val context: Context) {

    /** @throws IOException if the picture cannot be read. */
    suspend fun load(uri: Uri, maxSide: Int = MAX_IMAGE_SIDE): BitmapSource = withContext(Dispatchers.IO) {
        // Other apps can send links. Only content links are accepted, so none can point at our private files.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException("Unsupported link")
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(uri) { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not a picture")

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            }
            val decoded = open(uri) { BitmapFactory.decodeStream(it, null, options) }
                ?: throw IOException("The picture is damaged")
            val fitted = decoded.fitWithin(maxSide)
            if (fitted !== decoded) decoded.recycle()
            BitmapSource(fitted.upright(orientation(uri)))
        } catch (e: SecurityException) {
            throw IOException("No permission to read the picture", e)
        } catch (e: OutOfMemoryError) {
            throw IOException("Not enough memory for this picture", e)
        }
    }

    private fun <T> open(uri: Uri, read: (InputStream) -> T): T {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("The picture could not be opened")
        // [read] may return null: decoding only the size always does.
        return stream.use(read)
    }

    private fun orientation(uri: Uri): Int = try {
        open(uri) { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL // Formats without EXIF data, such as GIF, are already upright.
    }

    private fun Bitmap.upright(orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
            else -> return this
        }
        return Bitmap.createBitmap(this, 0, 0, width, height, m, true).also { if (it !== this) recycle() }
    }

    /** A new empty file for the camera app to write to. Earlier photos are already imported, so they go. */
    fun newCameraFile(): Uri {
        val folder = File(context.cacheDir, "camera")
        folder.deleteRecursively()
        folder.mkdirs()
        return FileProvider.getUriForFile(context, "${context.packageName}.files", File(folder, "photo_${System.nanoTime()}.jpg"))
    }

    private companion object {
        const val MAX_DECODED_PIXELS = 50_000_000L

        /** Decodes at the smallest power-of-two reduction that keeps full quality and a sane memory peak. */
        fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
            var sample = 1
            while (max(width, height) / (sample * 2) >= maxSide ||
                (width.toLong() / sample) * (height / sample) > MAX_DECODED_PIXELS
            ) sample *= 2
            return sample
        }
    }
}
