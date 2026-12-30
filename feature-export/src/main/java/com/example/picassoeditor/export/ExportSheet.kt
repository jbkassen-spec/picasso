package com.example.picassoeditor.export

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.render.RenderEngine
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(vm: ExportViewModel, engine: RenderEngine, doc: Document, onDismiss: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current
    val askStorage = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) vm.export(engine, doc) else vm.fail("Allow storage access to save pictures on this version of Android.")
    }
    LaunchedEffect(Unit) { vm.start(engine) }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Export", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.forEach { f ->
                    FilterChip(settings.format == f, { vm.change(settings.copy(format = f)) }, { Text(f.label) })
                }
            }
            if (settings.format == ExportFormat.Png) {
                Text("Keeps transparency and every detail.", style = MaterialTheme.typography.bodySmall)
            }
            if (settings.format.hasQuality) {
                Text("Quality ${settings.quality}")
                Slider(
                    settings.quality.toFloat(), { vm.change(settings.copy(quality = it.roundToInt())) },
                    Modifier.semantics { contentDescription = "Quality" }, valueRange = 10f..100f,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportSize.entries.forEach { s ->
                    FilterChip(settings.size == s, { vm.change(settings.copy(size = s)) }, { Text(s.label) })
                }
            }
            if (settings.size == ExportSize.Custom) {
                var typed by remember { mutableStateOf(settings.customLongSide.toString()) }
                val value = typed.toIntOrNull()
                OutlinedTextField(
                    typed,
                    { text ->
                        typed = text.filter(Char::isDigit).take(4)
                        typed.toIntOrNull()?.takeIf { it in 16..state.maxSide }?.let { vm.change(settings.copy(customLongSide = it)) }
                    },
                    Modifier.fillMaxWidth(), singleLine = true, label = { Text("Longest side in pixels") },
                    isError = value == null || value !in 16..state.maxSide,
                    supportingText = { Text("16 to ${state.maxSide}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            val (w, h) = settings.resolve(doc.width, doc.height, state.maxSide)
            Text("$w × $h pixels", color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val saved = state.saved
            if (saved != null) {
                Text("Saved to Pictures/Picasso", color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        {
                            val send = Intent(Intent.ACTION_SEND).setType(settings.format.mimeType)
                                .putExtra(Intent.EXTRA_STREAM, saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            send.clipData = android.content.ClipData.newRawUri(null, saved)
                            context.startActivity(Intent.createChooser(send, null))
                        },
                        Modifier.weight(1f).height(52.dp),
                    ) { Text("Share") }
                    OutlinedButton(onDismiss, Modifier.weight(1f).height(52.dp)) { Text("Done") }
                }
            } else {
                Button(
                    {
                        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
                        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
                        if (needsPermission) askStorage.launch(permission) else vm.export(engine, doc)
                    },
                    Modifier.fillMaxWidth().height(52.dp), enabled = !state.running,
                ) {
                    if (state.running) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Text("Save to gallery")
                }
            }
        }
    }
}
