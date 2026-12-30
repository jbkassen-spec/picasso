package com.example.picassoeditor.model

/** One undoable edit. */
interface EditCommand {
    /** Memory that only this command keeps alive. */
    val sizeBytes: Long
    fun undo(current: Document): Document
    fun redo(current: Document): Document
}

/**
 * Any edit other than painting. Documents are immutable and share their unchanged parts, so two
 * references cost almost nothing apart from images that exist on one side only.
 */
class DocumentCommand(private val before: Document, private val after: Document) : EditCommand {
    override val sizeBytes: Long = run {
        val old = resources(before)
        val new = resources(after)
        ((old.keys - new.keys).sumOf { old.getValue(it) }) + ((new.keys - old.keys).sumOf { new.getValue(it) }) + 1024
    }

    override fun undo(current: Document) = before
    override fun redo(current: Document) = after

    private fun resources(doc: Document): Map<Any, Long> = buildMap {
        for (layer in doc.layers) {
            (layer.content as? LayerContent.Image)?.source?.let { put(it, it.byteCount) }
            layer.mask?.let { put(it, it.pixels.size * 4L) }
        }
    }
}

/**
 * An edit of mask pixels, which are changed in place. The first edit also gives the layer its mask:
 * [created] is true then, and undoing it takes the mask away again.
 */
class MaskCommand(
    private val layerId: Long,
    private val mask: Mask,
    private val created: Boolean,
    /** Null for an inversion, which is its own opposite. */
    private val patch: MaskPatch?,
) : EditCommand {
    override val sizeBytes get() = (patch?.sizeBytes ?: 0L) + 64L + if (created) mask.pixels.size * 4L else 0L

    override fun undo(current: Document): Document {
        if (patch != null) patch.undo() else mask.invert()
        return if (created) current.update(layerId) { it.copy(mask = null) } else current
    }

    override fun redo(current: Document): Document {
        if (patch != null) patch.redo() else mask.invert()
        return if (created) current.update(layerId) { it.copy(mask = mask) } else current
    }
}

/** Undo and redo stacks that forget the oldest edits when they use too much memory. */
class History(private val maxBytes: Long, private val maxCommands: Int = 200) {
    private val done = ArrayDeque<EditCommand>()
    private val undone = ArrayDeque<EditCommand>()

    val canUndo get() = done.isNotEmpty()
    val canRedo get() = undone.isNotEmpty()
    val sizeBytes get() = done.sumOf { it.sizeBytes } + undone.sumOf { it.sizeBytes }

    /** Records an edit that has already been applied. */
    fun push(command: EditCommand) {
        undone.clear()
        done.addLast(command)
        // The newest edit always stays undoable, even when it is over the limit by itself.
        while (done.size > 1 && (done.size > maxCommands || sizeBytes > maxBytes)) done.removeFirst()
    }

    fun undo(doc: Document): Document {
        val command = done.removeLastOrNull() ?: return doc
        undone.addLast(command)
        return command.undo(doc)
    }

    fun redo(doc: Document): Document {
        val command = undone.removeLastOrNull() ?: return doc
        done.addLast(command)
        return command.redo(doc)
    }

    fun clear() {
        done.clear()
        undone.clear()
    }
}
