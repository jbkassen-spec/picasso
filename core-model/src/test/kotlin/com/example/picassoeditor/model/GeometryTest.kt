package com.example.picassoeditor.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeImage(override val width: Int, override val height: Int, override val byteCount: Long = 100) : ImageSource

private fun assertPoint(x: Float, y: Float, actual: Vec2) {
    assertEquals("x", x, actual.x, 0.02f)
    assertEquals("y", y, actual.y, 0.02f)
}

class GeometryTest {
    private val layer = Layer(
        "photo", LayerContent.Image(FakeImage(100, 50)), Transform(200f, 150f, scale = 2f, rotation = 30f, flipH = true),
    )
    private val doc = Document(400, 300, listOf(layer))

    /** Where a pixel of the layer lands on the canvas. */
    private fun Document.locate(x: Float, y: Float) = layers[0].matrix().map(x, y)

    @Test fun transformPlacesCentreAndTurnsClockwise() {
        val m = Transform(10f, 20f, rotation = 90f).matrix(100f, 50f)
        assertPoint(10f, 20f, m.map(50f, 25f))
        // The right-hand edge ends up at the bottom.
        assertPoint(10f, 70f, m.map(100f, 25f))
    }

    @Test fun inverseUndoesTheMatrix() {
        val m = layer.matrix()
        assertPoint(12f, 34f, m.inverse().map(m.map(12f, 34f)))
    }

    @Test fun flipsMirrorEveryPointEvenWhenRotated() {
        val p = doc.locate(80f, 10f)
        assertPoint(400f - p.x, p.y, CanvasOps.flipHorizontal(doc).locate(80f, 10f))
        assertPoint(p.x, 300f - p.y, CanvasOps.flipVertical(doc).locate(80f, 10f))
    }

    @Test fun rotateSwapsCanvasSidesAndFourTurnsRestoreIt() {
        val p = doc.locate(80f, 10f)
        val turned = CanvasOps.rotateClockwise(doc)
        assertEquals(300, turned.width)
        assertEquals(400, turned.height)
        assertPoint(300f - p.y, p.x, turned.locate(80f, 10f))
        val full = (1..4).fold(doc) { d, _ -> CanvasOps.rotateClockwise(d) }
        assertPoint(p.x, p.y, full.locate(80f, 10f))
    }

    @Test fun straightenLeavesNoEmptyCorners() {
        val base = Document.fromImage(FakeImage(400, 300))
        for (angle in listOf(-45f, -10f, 3f, 45f)) {
            val toImage = CanvasOps.straighten(base, angle).layers[0].matrix().inverse()
            for (corner in listOf(Vec2(0f, 0f), Vec2(400f, 0f), Vec2(400f, 300f), Vec2(0f, 300f))) {
                val p = toImage.map(corner)
                assertTrue("$angle $corner $p", p.x in -0.1f..400.1f && p.y in -0.1f..300.1f)
            }
        }
    }

    @Test fun cropMovesTheLayersWithTheCanvas() {
        val p = doc.locate(80f, 10f)
        val cropped = CanvasOps.crop(doc, Rect(50f, 40f, 250f, 240f))
        assertEquals(200, cropped.width)
        assertEquals(200, cropped.height)
        assertPoint(p.x - 50f, p.y - 40f, cropped.locate(80f, 10f))
    }

    @Test fun layerCropKeepsTheRemainingPixelsInPlace() {
        val before = layer.matrix().map(60f, 30f)
        val once = CanvasOps.cropLayer(layer, Rect(20f, 10f, 90f, 50f))
        assertPoint(before.x, before.y, once.matrix().map(60f - 20f, 30f - 10f))
        // Cropping again uses full-image coordinates, so the first crop can be widened.
        val twice = CanvasOps.cropLayer(once, Rect(0f, 0f, 70f, 40f))
        assertPoint(before.x, before.y, twice.matrix().map(60f, 30f))
    }

    @Test fun maskCoordinatesCoverTheUncroppedImage() {
        val cropped = CanvasOps.cropLayer(layer, Rect(20f, 10f, 90f, 50f))
        val onCanvas = layer.matrix().map(60f, 30f)
        assertPoint(60f, 30f, layer.canvasToMask(100, 50).map(onCanvas))
        assertPoint(60f, 30f, cropped.canvasToMask(100, 50).map(onCanvas))
    }

    @Test fun gestureKeepsThePivotStill() {
        val t = Transform(200f, 150f, 1f, 10f)
        val local = t.matrix(100f, 100f).inverse().map(230f, 170f)
        val moved = t.gesture(Vec2(230f, 170f), Vec2(5f, -3f), 1.5f, 25f)
        assertPoint(235f, 167f, moved.matrix(100f, 100f).map(local))
    }

    @Test fun cropDragStaysInBoundsAndKeepsAspect() {
        val bounds = CropBounds(400f, 300f)
        assertEquals(Rect(50f, 0f, 350f, 300f), bounds.largest(1f))
        val free = bounds.drag(Rect(0f, 0f, 400f, 300f), CropHandle.TopLeft, 500f, 40f, null)
        assertEquals(Rect(384f, 40f, 400f, 300f), free)
        for (handle in CropHandle.entries) for (d in listOf(-900f, -30f, 30f, 900f)) {
            val r = bounds.drag(Rect(100f, 100f, 260f, 190f), handle, d, d, 16f / 9f)
            assertEquals("$handle $d", 16f / 9f, r.width / r.height, 0.01f)
            assertTrue("$handle $d $r", r.left >= -0.01f && r.top >= -0.01f && r.right <= 400.01f && r.bottom <= 300.01f)
        }
    }

    @Test fun layersReorderDuplicateAndHitTest() {
        val base = Document.fromImage(FakeImage(400, 300))
        val doc = base.add(layer)
        assertEquals(layer.id, doc.hitTest(Vec2(200f, 150f))?.id)
        assertNull(doc.hitTest(Vec2(5f, 5f)))
        assertEquals(layer.id, doc.move(layer.id, -1).layers[0].id)
        assertEquals(doc, doc.move(layer.id, 1))
        val masked = doc.update(layer.id) { it.copy(mask = it.newMask()) }
        val copy = masked.duplicate(layer.id).layers[2]
        assertTrue(copy.mask != null && copy.mask !== masked.layers[1].mask)
        val background = doc.duplicate(doc.layers[0].id).layers[1]
        assertTrue(!background.isBackground)
    }
}
