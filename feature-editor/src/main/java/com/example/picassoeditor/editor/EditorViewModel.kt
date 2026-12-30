package com.example.picassoeditor.editor

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.picassoeditor.model.Affine
import com.example.picassoeditor.model.BlendMode
import com.example.picassoeditor.model.Blur
import com.example.picassoeditor.model.Brush
import com.example.picassoeditor.model.BrushMode
import com.example.picassoeditor.model.CanvasOps
import com.example.picassoeditor.model.CropBounds
import com.example.picassoeditor.model.CropHandle
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.DocumentCommand
import com.example.picassoeditor.model.EditCommand
import com.example.picassoeditor.model.Effects
import com.example.picassoeditor.model.Filters
import com.example.picassoeditor.model.History
import com.example.picassoeditor.model.Layer
import com.example.picassoeditor.model.LayerContent
import com.example.picassoeditor.model.Mask
import com.example.picassoeditor.model.MaskCommand
import com.example.picassoeditor.model.MaskPatch
import com.example.picassoeditor.model.MaskRecorder
import com.example.picassoeditor.model.MaskStroke
import com.example.picassoeditor.model.Rect
import com.example.picassoeditor.model.TextSpec
import com.example.picassoeditor.model.Transform
import com.example.picassoeditor.model.Vec2
import com.example.picassoeditor.render.BitmapSource
import com.example.picassoeditor.render.RenderEngine
import com.example.picassoeditor.render.RenderException
import com.example.picassoeditor.render.TextRasterizer
import com.example.picassoeditor.render.fitWithin
import java.io.IOException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Holds the open project. Public functions are called on the main thread. Mask pixels are written
 * on [maskThread] only, one job at a time and in order.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val engine = RenderEngine(app)
    val images = ImageLoader(app)

    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()
    private val now get() = _state.value

    private val _thumbnails = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<String, Bitmap>> = _thumbnails.asStateFlow()

    private val settings = app.getSharedPreferences("editor", Context.MODE_PRIVATE)
    private val _favorites = MutableStateFlow(settings.getStringSet(FAVORITES, emptySet()).orEmpty().toSet())
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val history = History(maxBytes = historyLimit(app))
    private val maskThread = Dispatchers.Default.limitedParallelism(1)

    /** The document as first opened, for Reset. */
    private var original: Document? = null

    /** The document when the current tool session or drag began. */
    private var before: Document? = null
    private var selectedBefore: Long? = null

    private var viewport = Vec2(0f, 0f)
    private var fitScale = 1f

    private var stroke: MaskStroke? = null
    private var toMask = Affine.Identity
    private var strokesPending = 0
    private var historyRunning = false
    private var thumbnailJob: Job? = null

    init {
        viewModelScope.launch {
            state.map { s -> s.displayed?.let { it to s.view.matrix(it.width.toFloat(), it.height.toFloat()) } }
                .distinctUntilChanged()
                .collect { shown -> if (shown != null) engine.show(shown.first, shown.second) }
        }
    }

    // ---- Opening pictures ----

    fun open(uri: Uri) = load(uri) { source ->
        val doc = Document.fromImage(source)
        history.clear()
        original = doc
        before = null
        _state.update { EditorState(doc = doc, brush = it.brush) }
        fitView()
    }

    fun addImage(uri: Uri) {
        val doc = now.doc ?: return open(uri)
        // Pixels beyond the canvas size would cost memory without showing up in the result.
        load(uri, max(doc.width, doc.height)) { source ->
            val current = now.doc ?: return@load
            val scale = min(current.width * 0.6f / source.width, current.height * 0.6f / source.height)
            val layer = Layer(
                name = "Photo ${current.layers.count { it.content is LayerContent.Image }}",
                content = LayerContent.Image(source),
                transform = Transform(current.width / 2f, current.height / 2f, scale),
            )
            edit { it.add(layer) }
            _state.update { it.copy(selectedId = layer.id) }
        }
    }

    private fun load(uri: Uri, maxSide: Int? = null, use: (BitmapSource) -> Unit) {
        if (now.loading) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            try {
                use(if (maxSide == null) images.load(uri) else images.load(uri, maxSide))
            } catch (e: IOException) {
                showMessage(e.message ?: "The picture could not be opened")
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun close() {
        history.clear()
        original = null
        before = null
        _state.update { EditorState(brush = it.brush) }
    }

    fun showMessage(text: String) = _state.update { it.copy(message = text) }
    fun messageShown() = _state.update { it.copy(message = null) }

    // ---- Edits and history ----

    private fun setDoc(doc: Document) {
        val old = now.displayed
        _state.update { s ->
            s.copy(doc = doc, selectedId = s.selectedId.takeIf { doc.layer(it) != null })
        }
        refitIfResized(old)
    }

    private fun push(command: EditCommand) {
        history.push(command)
        syncHistory()
    }

    private fun syncHistory() =
        _state.update { it.copy(canUndo = history.canUndo, canRedo = history.canRedo, hasEdits = it.doc != original) }

    /** Makes a change that is one undo step by itself. */
    private fun edit(change: (Document) -> Document) {
        val old = now.doc ?: return
        if (historyRunning) return
        val new = change(old)
        if (new == old) return
        setDoc(new)
        push(DocumentCommand(old, new))
    }

    /** Remembers the document so that everything until [endChange] becomes one undo step. */
    private fun beginChange() {
        if (before == null) before = now.doc
    }

    private fun endChange() {
        val old = before ?: return
        before = null
        val new = now.doc ?: return
        if (new != old) push(DocumentCommand(old, new))
    }

    private fun canUseHistory() = !historyRunning && strokesPending == 0 && stroke == null && now.tool?.isSession != true

    /** False while a stroke is still being written or a tool session is open. */
    val undoReady get() = canUseHistory()

    fun undo() = step { history.undo(it) }
    fun redo() = step { history.redo(it) }

    private fun step(move: (Document) -> Document) {
        val doc = now.doc ?: return
        if (!canUseHistory()) return
        endChange()
        historyRunning = true
        viewModelScope.launch {
            val result = withContext(maskThread) { move(doc) }
            historyRunning = false
            setDoc(result)
            syncHistory()
            engine.requestDraw()
        }
    }

    /** Goes back to the picture as it was opened. Reset can itself be undone. */
    fun reset() {
        val start = original ?: return
        if (!canUseHistory()) return
        edit { start }
        _state.update { it.copy(tool = null, selectedId = null) }
    }

    fun compare(on: Boolean) {
        val old = now.displayed
        _state.update { it.copy(comparing = on) }
        refitIfResized(old)
    }

    // ---- Tools ----

    fun openTool(tool: Tool) {
        if (now.doc == null || historyRunning || strokesPending > 0) return
        closeTool(apply = true)
        val locked = when (tool) {
            Tool.Filters, Tool.Adjust, Tool.Blur -> now.effectsTarget
            Tool.Mask -> now.maskTarget
            else -> null
        }?.locked == true
        if (locked) return showMessage("This layer is locked. Unlock it in Layers.")
        if (tool == Tool.Crop) return openCrop(null)
        selectedBefore = now.selectedId
        if (tool.isSession) before = now.doc
        _state.update { s ->
            s.copy(
                tool = tool,
                selectedId = when (tool) {
                    Tool.Filters, Tool.Adjust, Tool.Blur -> s.effectsTarget?.id
                    Tool.Mask -> s.maskTarget?.id
                    else -> s.selectedId
                },
            )
        }
        if (tool == Tool.Filters) makeThumbnails()
    }

    fun closeTool(apply: Boolean) {
        val tool = now.tool ?: return
        val crop = now.crop
        if (tool == Tool.Crop && crop != null) {
            _state.update { it.copy(tool = null, crop = null) }
            if (apply) applyCrop(crop)
            fitView()
            return
        }
        if (tool.isSession) {
            if (apply) endChange()
            else {
                before?.let(::setDoc)
                before = null
                _state.update { s -> s.copy(selectedId = selectedBefore.takeIf { s.doc?.layer(it) != null }) }
            }
        }
        thumbnailJob?.cancel()
        _state.update { it.copy(tool = null) }
    }

    // ---- Layers ----

    fun select(id: Long?) = _state.update { it.copy(selectedId = id) }

    /** Changes a layer unless it is locked. */
    private fun editLayer(id: Long, change: (Layer) -> Layer) {
        if (now.doc?.layer(id)?.locked == false) edit { it.update(id, change) }
    }

    fun toggleVisible(id: Long) = edit { d -> d.update(id) { it.copy(visible = !it.visible) } }
    fun toggleLocked(id: Long) = edit { d -> d.update(id) { it.copy(locked = !it.locked) } }
    fun toggleBackground(id: Long) = editLayer(id) { it.copy(isBackground = !it.isBackground) }
    fun flip(id: Long, horizontal: Boolean) = editLayer(id) {
        val t = it.transform
        it.copy(transform = if (horizontal) t.copy(flipH = !t.flipH) else t.copy(flipV = !t.flipV))
    }

    fun moveLayer(id: Long, by: Int) = edit { it.move(id, by) }
    fun setBlendMode(id: Long, mode: BlendMode) = editLayer(id) { it.copy(blendMode = mode) }

    fun duplicate(id: Long) {
        val newId = Layer.nextId()
        edit { it.duplicate(id, newId) }
        _state.update { it.copy(selectedId = newId) }
    }

    fun delete(id: Long) {
        val doc = now.doc ?: return
        when {
            doc.layer(id)?.locked == true -> showMessage("This layer is locked")
            doc.layers.size == 1 -> showMessage("A project needs at least one layer")
            else -> edit { it.remove(id) }
        }
    }

    /** Live while the slider moves; [endOpacity] makes it one undo step. */
    fun setOpacity(id: Long, value: Float) {
        val doc = now.doc ?: return
        if (doc.layer(id)?.locked != false) return
        beginChange()
        setDoc(doc.update(id) { it.copy(opacity = value) })
    }

    fun endOpacity() = endDrag()

    fun addAdjustmentLayer() {
        val layer = adjustmentLayer("Adjustment") ?: return
        edit { it.add(layer) }
        _state.update { it.copy(selectedId = layer.id) }
    }

    private fun adjustmentLayer(name: String): Layer? {
        val doc = now.doc ?: return null
        return Layer(
            name = name,
            content = LayerContent.Adjustment(doc.width.toFloat(), doc.height.toFloat()),
            transform = Transform(doc.width / 2f, doc.height / 2f),
        )
    }

    // ---- Filters, adjustments and blur ----

    fun setEffects(change: (Effects) -> Effects) {
        val target = now.effectsTarget ?: return
        val doc = now.doc ?: return
        if (!target.locked) setDoc(doc.update(target.id) { it.copy(effects = change(it.effects)) })
    }

    /** Adds a blur that is hidden everywhere and opens the brush to paint it in. */
    fun startBlurBrush() {
        val chosen = now.effectsTarget?.effects?.blur
        closeTool(apply = false)
        val layer = adjustmentLayer("Blur brush") ?: return
        val mask = layer.newMask()
        mask.pixels.fill(Mask.pixel(0))
        val blur = chosen?.takeIf { it.isActive } ?: Blur(radius = 0.5f)
        edit { it.add(layer.copy(mask = mask, effects = Effects(blur = blur))) }
        _state.update {
            it.copy(selectedId = layer.id, tool = Tool.Mask, brush = it.brush.copy(mode = BrushMode.Restore))
        }
    }

    fun toggleFavorite(id: String) {
        val changed = _favorites.value.let { if (id in it) it - id else it + id }
        _favorites.value = changed
        settings.edit { putStringSet(FAVORITES, changed) }
    }

    private fun makeThumbnails() {
        val target = now.effectsTarget?.content as? LayerContent.Image
            ?: now.doc?.layers?.firstNotNullOfOrNull { it.content as? LayerContent.Image } ?: return
        thumbnailJob?.cancel()
        _thumbnails.value = emptyMap()
        thumbnailJob = viewModelScope.launch {
            val small = withContext(Dispatchers.Default) { (target.source as BitmapSource).bitmap.fitWithin(THUMBNAIL_SIDE) }
            try {
                for (filter in Filters.all) {
                    val image = engine.renderThumbnail(small, Effects(filterId = filter.id))
                    _thumbnails.update { it + (filter.id to image) }
                }
            } catch (_: RenderException) {
                // The list still works with names only.
            }
        }
    }

    // ---- Text ----

    fun addText(text: String) {
        val doc = now.doc ?: return
        if (text.isBlank()) return
        val spec = TextSpec(text = text, size = min(doc.width, doc.height) / 8f)
        openTool(Tool.Text)
        if (now.tool != Tool.Text) return
        val layer = textLayer(spec, Transform(doc.width / 2f, doc.height / 2f))
        setDoc((now.doc ?: return).add(layer))
        select(layer.id)
    }

    fun setText(change: (TextSpec) -> TextSpec) {
        val layer = now.selected ?: return
        val content = layer.content as? LayerContent.Text ?: return
        if (layer.locked) return
        val spec = change(content.spec)
        val (w, h) = TextRasterizer.measure(spec)
        setDoc(now.doc!!.update(layer.id) { it.copy(name = nameFor(spec), content = LayerContent.Text(spec, w, h)) })
    }

    private fun textLayer(spec: TextSpec, transform: Transform): Layer {
        val (w, h) = TextRasterizer.measure(spec)
        return Layer(nameFor(spec), LayerContent.Text(spec, w, h), transform)
    }

    private fun nameFor(spec: TextSpec) = spec.text.lineSequence().first().take(24).ifBlank { "Text" }

    // ---- Mask ----

    fun setBrush(brush: Brush) = _state.update { it.copy(brush = brush) }

    /** Brush radius on screen, in pixels. */
    fun brushRadius(brush: Brush = now.brush) = brush.size * min(viewport.x, viewport.y) / 2f

    fun beginStroke(at: Vec2) {
        val doc = now.doc ?: return
        val layer = now.maskTarget ?: return
        if (historyRunning || stroke != null) return
        if (layer.locked) return showMessage("This layer is locked. Unlock it in Layers.")
        val created = layer.mask == null
        val mask = layer.mask ?: layer.newMask()
        if (created) setDoc(doc.update(layer.id) { it.copy(mask = mask) })
        toMask = viewMatrix(doc).inverse().then(layer.canvasToMask(mask.width, mask.height))
        val brush = now.brush
        val new = MaskStroke(mask, brush, brushRadius(brush) * hypot(toMask.a, toMask.b))
        stroke = new
        strokeEnd = { patch ->
            if (patch != null) push(MaskCommand(layer.id, mask, created, patch))
            else if (created) setDoc(now.doc!!.update(layer.id) { it.copy(mask = null) })
        }
        continueStroke(at)
    }

    private var strokeEnd: (MaskPatch?) -> Unit = {}

    fun continueStroke(at: Vec2) {
        val current = stroke ?: return
        val p = toMask.map(at)
        viewModelScope.launch(maskThread) {
            current.moveTo(p.x, p.y)
            engine.requestDraw()
        }
    }

    fun endStroke() {
        val current = stroke ?: return
        val finish = strokeEnd
        stroke = null
        strokesPending++
        viewModelScope.launch {
            val patch = withContext(maskThread) { current.finish() }
            strokesPending--
            finish(patch)
        }
    }

    fun invertMask() = editMask { mask ->
        mask.invert()
        true to null
    }

    /** Hides the whole layer. */
    fun clearMask() = editMask { mask -> MaskRecorder.fill(mask, 0).let { (it != null) to it } }

    /** Shows the whole layer again. */
    fun resetMask() = editMask { mask -> MaskRecorder.fill(mask, 255).let { (it != null) to it } }

    /** [change] returns whether anything changed, and the patch that undoes it (none for an inversion). */
    private fun editMask(change: (Mask) -> Pair<Boolean, MaskPatch?>) {
        val doc = now.doc ?: return
        val layer = now.maskTarget ?: return
        if (layer.locked || historyRunning || strokesPending > 0 || stroke != null) return
        val created = layer.mask == null
        val mask = layer.mask ?: layer.newMask()
        strokesPending++
        viewModelScope.launch {
            val (changed, patch) = withContext(maskThread) { change(mask) }
            strokesPending--
            if (!changed) return@launch
            if (created) setDoc((now.doc ?: return@launch).update(layer.id) { it.copy(mask = mask) })
            push(MaskCommand(layer.id, mask, created, patch))
            engine.requestDraw()
        }
    }

    // ---- Crop ----

    /** Opens the crop tool for the canvas, or for one image layer. */
    fun openCrop(layerId: Long?) {
        if (historyRunning || strokesPending > 0) return
        closeTool(apply = true)
        val doc = now.doc ?: return
        val session = if (layerId == null) {
            CropSession(null, doc, rect = CropBounds(doc.width.toFloat(), doc.height.toFloat()).largest(null))
        } else {
            val layer = doc.layer(layerId) ?: return
            val image = layer.content as? LayerContent.Image ?: return
            if (layer.locked) return showMessage("This layer is locked")
            val w = image.source.width
            val h = image.source.height
            val whole = layer.copy(
                content = image.copy(crop = Rect.Unit),
                transform = Transform(w / 2f, h / 2f), opacity = 1f,
                blendMode = BlendMode.Normal, visible = true,
            )
            val c = image.crop
            CropSession(
                layerId, Document(w, h, listOf(whole)),
                rect = Rect(c.left * w, c.top * h, c.right * w, c.bottom * h),
            )
        }
        _state.update { it.copy(tool = Tool.Crop, crop = session) }
        fitView()
    }

    private fun applyCrop(crop: CropSession) = edit { doc ->
        if (crop.layerId == null) CanvasOps.crop(crop.preview, crop.rect)
        else doc.update(crop.layerId) { CanvasOps.cropLayer(it, crop.rect) }
    }

    private fun changeCrop(change: (CropSession) -> CropSession) {
        val old = now.displayed
        _state.update { s -> s.copy(crop = s.crop?.let(change)) }
        refitIfResized(old)
    }

    fun setCropAspect(aspect: Float?) = changeCrop { it.copy(aspect = aspect, rect = bounds(it.base).largest(aspect)) }
    fun setCropAngle(angle: Float) = changeCrop { it.copy(angle = angle) }
    fun dragCrop(handle: CropHandle, dx: Float, dy: Float) =
        changeCrop { it.copy(rect = bounds(it.base).drag(it.rect, handle, dx, dy, it.aspect)) }

    fun rotateCanvas() = changeCrop { transformed(it, CanvasOps.rotateClockwise(it.base)) }
    fun flipCanvas(horizontal: Boolean) = changeCrop {
        transformed(it, if (horizontal) CanvasOps.flipHorizontal(it.base) else CanvasOps.flipVertical(it.base))
    }

    private fun transformed(crop: CropSession, base: Document) =
        crop.copy(base = base, rect = bounds(base).largest(crop.aspect))

    private fun bounds(doc: Document) = CropBounds(doc.width.toFloat(), doc.height.toFloat())

    // ---- View and gestures ----

    private fun viewMatrix(doc: Document) = now.view.matrix(doc.width.toFloat(), doc.height.toFloat())

    fun setViewport(width: Float, height: Float) {
        if (viewport == Vec2(width, height)) return
        viewport = Vec2(width, height)
        fitView()
    }

    fun fitView() {
        val doc = now.displayed ?: return
        if (viewport.x <= 0f || viewport.y <= 0f) return
        val margin = min(viewport.x, viewport.y) * 0.05f
        fitScale = min((viewport.x - margin * 2) / doc.width, (viewport.y - margin * 2) / doc.height).coerceAtLeast(Transform.MIN_SCALE)
        _state.update { it.copy(view = Transform(viewport.x / 2f, viewport.y / 2f, fitScale)) }
    }

    private fun refitIfResized(old: Document?) {
        val new = now.displayed ?: return
        if (old == null || old.width != new.width || old.height != new.height) fitView()
    }

    fun toCanvas(screen: Vec2): Vec2 = now.displayed?.let { viewMatrix(it).inverse().map(screen) } ?: screen

    /** Selects the layer under the finger, or nothing. */
    fun tap(screen: Vec2) {
        if (now.tool != null && now.tool != Tool.Layers) return
        select(now.doc?.hitTest(toCanvas(screen))?.id)
    }

    /** Whether a drag that starts here should move the selected layer. */
    fun isOnMovableLayer(screen: Vec2): Boolean {
        val layer = now.selected ?: return false
        val toolAllows = now.tool == null || now.tool == Tool.Layers || now.tool == Tool.Text
        return toolAllows && layer.isMovable && layer.visible && layer.contains(toCanvas(screen))
    }

    fun beginLayerGesture() = beginChange()

    fun gestureLayer(pivot: Vec2, pan: Vec2, zoom: Float, rotation: Float) {
        val doc = now.doc ?: return
        val layer = now.selected?.takeIf { it.isMovable } ?: return
        val inverse = viewMatrix(doc).inverse()
        val from = inverse.map(pivot)
        val to = inverse.map(pivot.x + pan.x, pivot.y + pan.y)
        val moved = layer.transform.gesture(from, Vec2(to.x - from.x, to.y - from.y), zoom, rotation)
        // Keeping the centre on the canvas means a layer can never be lost out of sight.
        val kept = moved.copy(cx = moved.cx.coerceIn(0f, doc.width.toFloat()), cy = moved.cy.coerceIn(0f, doc.height.toFloat()))
        setDoc(doc.update(layer.id) { it.copy(transform = kept) })
    }

    fun endLayerGesture() = endDrag()

    /** Inside a tool session a drag belongs to that session's single undo step. */
    private fun endDrag() {
        if (now.tool?.isSession != true) endChange()
    }

    fun gestureView(pivot: Vec2, pan: Vec2, zoom: Float, rotation: Float) {
        val old = now.view
        val limited = (old.scale * zoom).coerceIn(fitScale * 0.5f, max(fitScale, 1f) * 12f) / old.scale
        _state.update { it.copy(view = old.gesture(pivot, pan, limited, rotation)) }
    }

    /** Straightens a view that was turned only slightly, which is nearly always by accident. */
    fun endViewGesture() {
        val view = now.view
        if (view.rotation != 0f && abs(view.rotation) < 8f) _state.update { it.copy(view = view.copy(rotation = 0f)) }
    }

    override fun onCleared() = engine.release()

    private companion object {
        const val FAVORITES = "favorite_filters"
        const val THUMBNAIL_SIDE = 160

        fun historyLimit(app: Application): Long {
            val info = ActivityManager.MemoryInfo()
            (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
            return min(512L * 1024 * 1024, info.totalMem / 10)
        }
    }
}
