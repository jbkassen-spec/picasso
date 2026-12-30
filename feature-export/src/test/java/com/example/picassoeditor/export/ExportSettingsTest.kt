package com.example.picassoeditor.export

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportSettingsTest {
    @Test fun originalSizeIsExact() =
        assertEquals(4999 to 3001, ExportSettings().resolve(4999, 3001))

    @Test fun presetsSetTheLongSideInEitherOrientation() {
        assertEquals(1920 to 1080, ExportSettings(size = ExportSize.FullHd).resolve(4000, 2250))
        assertEquals(2160 to 3840, ExportSettings(size = ExportSize.UltraHd).resolve(1080, 1920))
    }

    @Test fun nothingExceedsTheLimit() {
        assertEquals(5000 to 2500, ExportSettings(size = ExportSize.Custom, customLongSide = 9000).resolve(2000, 1000))
        assertEquals(4096 to 4096, ExportSettings().resolve(5000, 5000, maxSide = 4096))
    }

    @Test fun thinPicturesKeepAtLeastOnePixel() =
        assertEquals(16 to 1, ExportSettings(size = ExportSize.Custom, customLongSide = 16).resolve(5000, 2))
}
