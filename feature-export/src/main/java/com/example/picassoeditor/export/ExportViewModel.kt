package com.example.picassoeditor.export

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.MAX_IMAGE_SIDE
import com.example.picassoeditor.render.RenderEngine
import com.example.picassoeditor.render.RenderException
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExportState(
    val settings: ExportSettings = ExportSettings(),
    val maxSide: Int = MAX_IMAGE_SIDE,
    val running: Boolean = false,
    val saved: Uri? = null,
    val error: String? = null,
)

class ExportViewModel(app: Application) : AndroidViewModel(app) {
    private val saver = ImageSaver(app)
    private val _state = MutableStateFlow(ExportState())
    val state: StateFlow<ExportState> = _state.asStateFlow()

    /** Call when the export sheet opens. Keeps the last used settings. */
    fun start(engine: RenderEngine) {
        if (_state.value.running) return
        _state.update { ExportState(settings = it.settings, maxSide = it.maxSide) }
        viewModelScope.launch {
            try {
                val side = engine.maxExportSide()
                _state.update { it.copy(maxSide = side) }
            } catch (_: RenderException) {
                // Exporting will report the problem.
            }
        }
    }

    fun change(settings: ExportSettings) = _state.update { it.copy(settings = settings, saved = null, error = null) }

    fun fail(message: String) = _state.update { it.copy(error = message) }

    fun export(engine: RenderEngine, doc: Document) {
        val current = _state.value
        if (current.running) return
        _state.update { it.copy(running = true, saved = null, error = null) }
        viewModelScope.launch {
            val (width, height) = current.settings.resolve(doc.width, doc.height, current.maxSide)
            val result = try {
                val bitmap = engine.renderBitmap(doc, width, height)
                try {
                    Result.success(saver.save(bitmap, current.settings))
                } finally {
                    bitmap.recycle()
                }
            } catch (_: RenderException) {
                Result.failure(IOException("This phone could not render $width × $height. Try a smaller size."))
            } catch (e: IOException) {
                Result.failure(e)
            }
            _state.update {
                it.copy(running = false, saved = result.getOrNull(), error = result.exceptionOrNull()?.let { e -> e.message ?: "Export failed" })
            }
        }
    }
}
