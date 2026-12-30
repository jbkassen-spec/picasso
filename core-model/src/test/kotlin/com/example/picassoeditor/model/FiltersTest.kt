package com.example.picassoeditor.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiltersTest {
    @Test fun everyCategoryHasFiltersAndIdsAreUnique() {
        assertTrue(FilterCategory.entries.all { c -> Filters.all.count { it.category == c } >= 4 })
        assertEquals(Filters.all.size, Filters.all.map { it.id }.toSet().size)
    }

    @Test fun matricesKeepGreyNeutral() {
        val rows = ColorMatrices.saturation(1.4f).toList().chunked(3)
        rows.forEach { assertEquals(1f, it.sum(), 1e-4f) }
        val chained = ColorMatrices.chain(ColorMatrices.gain(2f, 1f, 1f), ColorMatrices.mono(1f, 0f, 0f))
        assertEquals("gain runs before mono", 2f, chained[3], 1e-6f)
    }

    @Test fun neutralEffectsAreSkipped() {
        assertTrue(Effects().isNeutral)
        assertTrue(Effects(filterId = "noir", filterIntensity = 0f).isNeutral)
        assertFalse(Effects(blur = Blur(radius = 0.1f)).isNeutral)
        assertFalse(Effects(Adjustments(grain = 0.1f)).isNeutral)
    }

    @Test fun adjustmentKindsReadBackWhatTheyWrite() {
        for (kind in AdjustmentKind.entries) {
            val changed = kind.set(Adjustments(), 0.5f)
            assertEquals(kind.name, 0.5f, kind.get(changed), 0f)
            assertEquals(Adjustments(), kind.set(changed, 0f))
        }
    }
}
