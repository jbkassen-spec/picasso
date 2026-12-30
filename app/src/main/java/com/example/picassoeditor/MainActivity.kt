package com.example.picassoeditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.picassoeditor.editor.EditorScreen
import com.example.picassoeditor.editor.EditorViewModel
import com.example.picassoeditor.export.ExportSheet
import com.example.picassoeditor.export.ExportViewModel

class MainActivity : ComponentActivity() {
    private val editor: EditorViewModel by viewModels()
    private val export: ExportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(transparent), SystemBarStyle.dark(transparent))
        if (savedInstanceState == null) openShared(intent)
        setContent {
            PicassoTheme {
                var exporting by rememberSaveable { mutableStateOf(false) }
                EditorScreen(editor) { exporting = true }
                val state by editor.state.collectAsStateWithLifecycle()
                val doc = state.doc
                if (exporting && doc != null) ExportSheet(export, editor.engine, doc) { exporting = false }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openShared(intent)
    }

    /** A shared picture opens as a new project, or joins the open project as a layer. */
    private fun openShared(intent: Intent) {
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            Intent.ACTION_EDIT -> intent.data
            else -> null
        } ?: return
        editor.addImage(uri)
    }
}
