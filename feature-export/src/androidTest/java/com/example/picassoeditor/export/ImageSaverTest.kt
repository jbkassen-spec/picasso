package com.example.picassoeditor.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageSaverTest {
    /** Opaque red on the left, transparent on the right. */
    private fun picture() = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 32) for (x in 0 until 32) setPixel(x, y, Color.RED)
    }

    private fun roundTrip(format: ExportFormat): Bitmap {
        val out = ByteArrayOutputStream()
        assertTrue(ImageSaver.encode(picture(), ExportSettings(format, quality = 95), out))
        return BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
    }

    @Test fun pngKeepsColourAndTransparency() {
        val png = roundTrip(ExportFormat.Png)
        assertEquals(Color.RED, png.getPixel(5, 5))
        assertEquals(0, Color.alpha(png.getPixel(60, 5)))
    }

    @Test fun jpegTurnsTransparencyWhite() {
        val pixel = roundTrip(ExportFormat.Jpeg).getPixel(60, 5)
        assertTrue(Integer.toHexString(pixel), Color.red(pixel) > 245 && Color.green(pixel) > 245 && Color.blue(pixel) > 245)
    }

    @Test fun webpKeepsTransparency() = assertEquals(0, Color.alpha(roundTrip(ExportFormat.WebP).getPixel(60, 5)))

    @Test fun savesToTheGallery() {
        // Older versions need a permission that only a person can grant.
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = runBlocking { ImageSaver(context).save(picture(), ExportSettings()) }
        try {
            val saved = context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
            assertEquals(64, saved.width)
            assertEquals("image/png", context.contentResolver.getType(uri))
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }
}
