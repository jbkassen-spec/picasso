package com.example.picassoeditor.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskAndHistoryTest {
    private val hard = Brush(BrushMode.Erase, hardness = 1f)

    private fun stroke(mask: Mask, brush: Brush, radius: Float, vararg points: Vec2): MaskPatch? {
        val s = MaskStroke(mask, brush, radius)
        points.forEach { s.moveTo(it.x, it.y) }
        return s.finish()
    }

    @Test fun eraseLowersAlphaAndRestoreRaisesIt() {
        val mask = Mask(600, 600)
        stroke(mask, hard, 40f, Vec2(100f, 300f), Vec2(500f, 300f))
        assertEquals(0, mask.alphaAt(100, 300))
        assertEquals(0, mask.alphaAt(300, 300))
        assertEquals(255, mask.alphaAt(300, 345))
        stroke(mask, hard.copy(mode = BrushMode.Restore), 20f, Vec2(300f, 300f))
        assertEquals(255, mask.alphaAt(300, 300))
        assertEquals(0, mask.alphaAt(200, 300))
    }

    @Test fun pixelsAreArgbWithMatchingChannels() {
        val mask = Mask(64, 64)
        stroke(mask, hard.copy(opacity = 0.5f), 10f, Vec2(32f, 32f))
        assertEquals(0x80808080.toInt(), mask.pixels[32 * 64 + 32])
    }

    @Test fun opacityLimitsOneStrokeHoweverOftenItCrosses() {
        val mask = Mask(200, 200)
        stroke(mask, hard.copy(opacity = 0.4f), 30f, Vec2(50f, 100f), Vec2(150f, 100f), Vec2(50f, 100f), Vec2(150f, 100f))
        assertEquals(153, mask.alphaAt(100, 100))
    }

    @Test fun lowFlowBuildsUp() {
        val mask = Mask(200, 200)
        val brush = hard.copy(flow = 0.2f)
        stroke(mask, brush, 30f, Vec2(100f, 100f))
        assertEquals(204, mask.alphaAt(100, 100))
        stroke(mask, brush, 30f, Vec2(60f, 100f), Vec2(140f, 100f))
        assertTrue(mask.alphaAt(100, 100) < 60)
    }

    @Test fun softBrushFadesTowardsItsEdge() {
        val mask = Mask(200, 200)
        stroke(mask, hard.copy(hardness = 0f), 50f, Vec2(100f, 100f))
        val row = listOf(100, 115, 130, 145, 155).map { mask.alphaAt(it, 100) }
        assertEquals(row.sorted(), row)
        assertTrue(row[2] in 40..215)
        assertEquals(255, row.last())
    }

    @Test fun strokesOffTheMaskAreHarmless() {
        val mask = Mask(100, 100)
        assertNull(stroke(mask, hard, 20f, Vec2(-200f, -200f), Vec2(-150f, 400f)))
        assertTrue(mask.pixels.all { it == -1 })
    }

    @Test fun historyRestoresMaskPixelsExactly() {
        val mask = Mask(700, 300)
        val doc = Document(700, 300, emptyList())
        val history = History(maxBytes = 1_000_000)
        val states = mutableListOf(mask.pixels.copyOf())
        fun record(command: EditCommand) {
            history.push(command)
            states += mask.pixels.copyOf()
        }
        record(MaskCommand(1, mask, false, stroke(mask, hard.copy(hardness = 0.3f, flow = 0.4f), 60f, Vec2(10f, 10f), Vec2(690f, 290f))))
        mask.invert()
        record(MaskCommand(1, mask, false, null))
        record(MaskCommand(1, mask, false, MaskRecorder.fill(mask, 0)))
        for (i in 2 downTo 0) {
            history.undo(doc)
            assertArrayEquals(states[i], mask.pixels)
        }
        assertFalse(history.canUndo)
        for (i in 1..3) {
            history.redo(doc)
            assertArrayEquals(states[i], mask.pixels)
        }
    }

    @Test fun undoingTheFirstStrokeRemovesTheMaskAndRedoBringsItBack() {
        val plain = Document.fromImage(FakeImage(100, 100))
        val id = plain.layers[0].id
        val mask = plain.layers[0].newMask()
        val masked = plain.update(id) { it.copy(mask = mask) }
        val history = History(1_000_000)
        history.push(MaskCommand(id, mask, created = true, stroke(mask, hard, 10f, Vec2(50f, 50f))))
        assertEquals(plain, history.undo(masked))
        assertEquals(masked, history.redo(plain))
        assertEquals(0, mask.alphaAt(50, 50))
    }

    @Test fun dirtyAreaIsReportedOnce() {
        val mask = Mask(100, 100)
        assertNull(mask.takeDirty())
        stroke(mask, hard, 5f, Vec2(20f, 20f), Vec2(40f, 20f))
        val area = mask.takeDirty()!!
        assertTrue(area.left <= 15 && area.right >= 44 && area.bottom <= 26)
        assertNull(mask.takeDirty())
    }

    @Test fun largeMasksAreStoredSmaller() {
        val mask = Mask.forContent(5000f, 2500f)
        assertEquals(2048, mask.width)
        assertEquals(1024, mask.height)
    }

    @Test fun documentEditsUndoAndRedo() {
        val a = Document.fromImage(FakeImage(10, 10))
        val b = a.update(a.layers[0].id) { it.copy(opacity = 0.5f) }
        val c = b.update(b.layers[0].id) { it.copy(effects = Effects(filterId = "noir")) }
        val history = History(1000_000)
        history.push(DocumentCommand(a, b))
        history.push(DocumentCommand(b, c))
        assertEquals(b, history.undo(c))
        assertEquals(a, history.undo(b))
        assertEquals(b, history.redo(a))
        history.push(DocumentCommand(b, a))
        assertFalse("a new edit drops the redo steps", history.canRedo)
    }

    @Test fun memoryLimitDropsTheOldestButKeepsTheNewest() {
        val doc = Document(10, 10, emptyList())
        fun removing(bytes: Long) =
            DocumentCommand(doc.add(Layer("x", LayerContent.Image(FakeImage(1, 1, bytes)), Transform(0f, 0f))), doc)
        val history = History(maxBytes = 25_000)
        repeat(4) { history.push(removing(10_000)) }
        assertTrue(history.sizeBytes <= 25_000)
        history.push(removing(90_000))
        assertTrue(history.canUndo)
        history.undo(doc)
        assertFalse(history.canUndo)
    }
}
