package com.pdftoolbox.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun intentFor(ctx: Context, action: String, f: File): Intent {
    val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    return Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).also {
        if (action == Intent.ACTION_SEND) it.setType(mimeOf(f)).putExtra(Intent.EXTRA_STREAM, u)
        else it.setDataAndType(u, mimeOf(f))
    }
}

fun openFile(ctx: Context, f: File) {
    try { ctx.startActivity(intentFor(ctx, Intent.ACTION_VIEW, f)) }
    catch (e: ActivityNotFoundException) { Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show() }
}

fun shareFile(ctx: Context, f: File) {
    ctx.startActivity(Intent.createChooser(intentFor(ctx, Intent.ACTION_SEND, f), "Share"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultScreen(files: List<File>, note: String?, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var payload by remember { mutableStateOf<File?>(if (files.size == 1) files[0] else null) }
    var busy by remember { mutableStateOf(false) }

    // Several files (split, PDF to pictures) are zipped once, in the background.
    LaunchedEffect(files) {
        if (files.size > 1 && payload == null) {
            busy = true
            payload = withContext(Dispatchers.IO) { Io.zip(files, File(files[0].parentFile, "pdf-toolbox-files.zip")) }
            busy = false
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(payload?.let { mimeOf(it) } ?: "application/octet-stream")) { uri ->
        val src = payload
        if (uri != null && src != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try { ctx.contentResolver.openOutputStream(uri)?.use { o -> src.inputStream().use { it.copyTo(o) } }; true } catch (e: Exception) { false }
            }
            Toast.makeText(ctx, if (ok) "Saved" else "Could not save the file", Toast.LENGTH_SHORT).show()
        }
    }

    val preview by produceState<Bitmap?>(null, files) {
        val f = files.firstOrNull { it.extension.equals("pdf", true) } ?: files.firstOrNull { it.extension.lowercase() in setOf("jpg", "png", "webp") }
        value = if (f == null) null else withContext(Dispatchers.IO) {
            try {
                if (f.extension.equals("pdf", true)) PdfOps.withRenderer(f) { r -> PdfOps.renderScaled(r, 0, 1f, 700f).first }
                else ImageOps.decodeUpright(f, 700)
            } catch (e: Throwable) { null }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Done") }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            Text(if (files.size == 1) "Your file is ready" else "${files.size} files are ready", style = MaterialTheme.typography.titleLarge)
            preview?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp))) }
            if (note != null) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(note, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            files.take(6).forEach {
                Text("${it.name}  ·  ${sizeText(it.length())}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            if (files.size > 6) Text("… and ${files.size - 6} more", style = MaterialTheme.typography.bodySmall)
            if (files.size > 1) Text("Save and Share give you one ZIP with all files.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (Prefs.autoSave) Text("A copy is in My files.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Button(onClick = { payload?.let { save.launch(it.name) } }, enabled = payload != null, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Icon(Icons.Filled.Save, null); Spacer(Modifier.width(8.dp)); Text("Save to phone")
            }
            OutlinedButton(onClick = { payload?.let { shareFile(ctx, it) } }, enabled = payload != null, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Icon(Icons.Filled.Share, null); Spacer(Modifier.width(8.dp)); Text("Share")
            }
            OutlinedButton(onClick = { openFile(ctx, files[0]) }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Icon(Icons.Filled.OpenInNew, null); Spacer(Modifier.width(8.dp)); Text("Open")
            }
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Back to tools") }
        }
    }
    if (busy) BusyDialog("Packing files…")
}
