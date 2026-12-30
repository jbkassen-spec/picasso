package com.example.picassoeditor.editor

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.picassoeditor.model.LayerContent

private val pickImage = PickVisualMediaRequest(PickVisualMedia.ImageOnly)

/** The whole app apart from exporting: a start screen, then the editor. */
@Composable
fun EditorScreen(vm: EditorViewModel, onExport: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val messages = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            messages.showSnackbar(it)
            vm.messageShown()
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Box {
            if (state.doc == null) StartScreen(vm) else Editor(vm, state, onExport)
            if (state.loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
            SnackbarHost(messages, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
        }
    }
}

@Composable
private fun StartScreen(vm: EditorViewModel) {
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(vm::open) }
    // Saved, because Android may close this app while the camera is in front.
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(TakePicture()) { taken -> if (taken) photo?.let(vm::open) }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Picasso", style = MaterialTheme.typography.displayMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Edit photos on your phone. No ads, no account, no internet needed.",
            Modifier.widthIn(max = 360.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(40.dp))
        Button({ picker.launch(pickImage) }, Modifier.widthIn(max = 360.dp).fillMaxWidth().height(56.dp)) {
            Icon(painterResource(R.drawable.ic_gallery), null)
            Text("Choose a photo", Modifier.padding(start = 12.dp))
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            {
                try {
                    photo = vm.images.newCameraFile().also(camera::launch)
                } catch (_: android.content.ActivityNotFoundException) {
                    vm.showMessage("No camera app was found")
                }
            },
            Modifier.widthIn(max = 360.dp).fillMaxWidth().height(56.dp),
        ) {
            Icon(painterResource(R.drawable.ic_camera), null)
            Text("Take a photo", Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun Editor(vm: EditorViewModel, state: EditorState, onExport: () -> Unit) {
    val overlayPicker = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(vm::addImage) }
    val addImage = { overlayPicker.launch(pickImage) }
    var leaving by remember { mutableStateOf(false) }
    var addingText by rememberSaveable { mutableStateOf(false) }

    fun leave() {
        if (state.hasEdits) leaving = true else vm.close()
    }
    BackHandler { if (state.tool != null) vm.closeTool(apply = !state.tool.isSession) else leave() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(vm, state, ::leave, onExport)
        EditorCanvas(vm, state, Modifier.weight(1f).fillMaxWidth())
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 4.dp)) {
                when (state.tool) {
                    null -> ToolBar(vm, addImage) {
                        if (state.selected?.content is LayerContent.Text && state.selected?.locked == false) vm.openTool(Tool.Text)
                        else addingText = true
                    }
                    Tool.Layers -> LayersPanel(vm, state, addImage)
                    Tool.Text -> TextPanel(vm, state)
                    Tool.Filters -> FiltersPanel(vm, state)
                    Tool.Adjust -> AdjustPanel(vm, state)
                    Tool.Blur -> BlurPanel(vm, state)
                    Tool.Mask -> MaskPanel(vm, state)
                    Tool.Crop -> CropPanel(vm, state)
                }
            }
        }
    }
    if (addingText) TextDialog("", { addingText = false }, vm::addText)
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Close without saving?") },
        text = { Text("Your edits are not saved. Export the picture first if you want to keep them.") },
        confirmButton = { TextButton({ leaving = false; vm.close() }) { Text("Close anyway") } },
        dismissButton = { TextButton({ leaving = false }) { Text("Keep editing") } },
    )
}

@Composable
private fun TopBar(vm: EditorViewModel, state: EditorState, onClose: () -> Unit, onExport: () -> Unit) {
    val inSession = state.tool?.isSession == true
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_close, "Close project", onClose, enabled = state.tool == null)
        Spacer(Modifier.weight(1f))
        IconAction(R.drawable.ic_undo, "Undo", vm::undo, enabled = state.canUndo && !inSession)
        IconAction(R.drawable.ic_redo, "Redo", vm::redo, enabled = state.canRedo && !inSession)
        IconAction(R.drawable.ic_reset, "Reset all edits", vm::reset, enabled = state.hasEdits && !inSession)
        if (state.crop == null) CompareButton(vm::compare)
        Spacer(Modifier.weight(1f))
        Button(onExport, enabled = state.tool == null) { Text("Export") }
    }
}

/** Shows the original for as long as it is held. */
@Composable
private fun CompareButton(onCompare: (Boolean) -> Unit) {
    Box(
        Modifier.size(48.dp)
            .semantics { role = Role.Button; contentDescription = "Hold to compare with the original" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    onCompare(true)
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        onCompare(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(R.drawable.ic_compare), null) }
}

@Composable
private fun ToolBar(vm: EditorViewModel, onAddImage: () -> Unit, onText: () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
        ToolButton(R.drawable.ic_layers, "Layers") { vm.openTool(Tool.Layers) }
        ToolButton(R.drawable.ic_add_photo, "Add photo", onAddImage)
        ToolButton(R.drawable.ic_erase, "Erase") { vm.openTool(Tool.Mask) }
        ToolButton(R.drawable.ic_filter, "Filters") { vm.openTool(Tool.Filters) }
        ToolButton(R.drawable.ic_adjust, "Adjust") { vm.openTool(Tool.Adjust) }
        ToolButton(R.drawable.ic_blur, "Blur") { vm.openTool(Tool.Blur) }
        ToolButton(R.drawable.ic_text, "Text", onText)
        ToolButton(R.drawable.ic_crop, "Crop") { vm.openTool(Tool.Crop) }
    }
}
