package com.pdftoolbox.app

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun iconFor(f: File): ImageVector = when (f.extension.lowercase()) {
    "pdf" -> Icons.Filled.PictureAsPdf
    "jpg", "jpeg", "png", "webp" -> Icons.Filled.Image
    "docx" -> Icons.Filled.Description
    "xlsx" -> Icons.Filled.TableChart
    "pptx" -> Icons.Filled.Slideshow
    "zip" -> Icons.Filled.Archive
    else -> Icons.Filled.Description
}

fun toolsFor(f: File): List<Tool> = when (f.extension.lowercase()) {
    "pdf" -> Tool.values().filter { it.input == Input.PDF }
    "jpg", "jpeg", "png", "webp", "bmp", "gif", "zip" -> Tool.values().filter { it.input == Input.IMAGES }
    "docx" -> listOf(Tool.WORD2PDF)
    "xlsx" -> listOf(Tool.EXCEL2PDF)
    "pptx" -> listOf(Tool.PPT2PDF)
    else -> emptyList()
}

// ------------------------------------------------------------------ Home

@Composable
fun HomeTab(nav: Nav, goTab: (Int) -> Unit) {
    val ctx = LocalContext.current
    val recent = remember { Library.list(ctx).take(5) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Column {
            Text("PDF Toolbox", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("Everything runs on your phone. Your files never leave it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("Quick tools", style = MaterialTheme.typography.titleMedium)
        val quick = listOf(Tool.MERGE, Tool.SPLIT, Tool.COMPRESS, Tool.IMG2PDF, Tool.PDF2WORD, Tool.EDIT)
        quick.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { t -> ToolCard(t, false, Modifier.weight(1f)) { nav.toTool(t, emptyList()) } }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { goTab(3) },
            color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(18.dp),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Filled.DocumentScanner, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(36.dp))
                Column(Modifier.weight(1f)) {
                    Text("Scan a document", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("Use the camera to make a PDF", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent files", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (recent.isNotEmpty()) TextButton(onClick = { goTab(1) }) { Text("See all") }
        }
        if (recent.isEmpty()) Text("Files you create show up here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        recent.forEach { f ->
            Surface(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { openFile(ctx, f) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(iconFor(f), null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(sizeText(f.length()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Tools

@Composable
fun ToolsTab(nav: Nav) {
    var cat by remember { mutableIntStateOf(0) } // 0 = All
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val all = Tool.values().toList()
    val shown = when {
        searching && query.isNotBlank() -> all.filter { it.title.contains(query, true) || it.desc.contains(query, true) }
        cat == 0 -> all
        else -> all.filter { it.cat == Cat.values()[cat - 1] }
    }
    val compact = cat == 0 && !Prefs.listView && !(searching && query.isNotBlank())
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tools", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, "Search") }
            IconButton(onClick = { Prefs.listView = !Prefs.listView; Prefs.save() }) { Icon(if (Prefs.listView) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList, "Change layout") }
        }
        if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search tools") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { Chips(listOf("All") + Cat.values().map { it.label }, cat) { cat = it } }
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (Prefs.listView) 1 else if (compact) 3 else 2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shown) { t -> ToolCard(t, !compact) { nav.toTool(t, emptyList()) } }
        }
    }
}

// ------------------------------------------------------------------ Files

@Composable
fun FilesTab(nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val files = remember(refresh) { Library.list(ctx) }
    val shown = files.filter { it.name.contains(query, true) }
    var menuFor by remember { mutableStateOf<File?>(null) }
    var renameFor by remember { mutableStateOf<File?>(null) }
    var deleteFor by remember { mutableStateOf<File?>(null) }
    var useFor by remember { mutableStateOf<File?>(null) }
    var saveFor by remember { mutableStateOf<File?>(null) }
    var newName by remember { mutableStateOf("") }

    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            withContext(Dispatchers.IO) { uris.forEach { try { val p = Io.copyPicked(ctx, it); Library.add(ctx, p.file) } catch (e: Exception) {} } }
            refresh++
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val src = saveFor
        if (uri != null && src != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { try { ctx.contentResolver.openOutputStream(uri)?.use { o -> src.inputStream().use { it.copyTo(o) } }; true } catch (e: Exception) { false } }
            Toast.makeText(ctx, if (ok) "Saved" else "Could not save the file", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("My files", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            FilledTonalButton(onClick = { import.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Import") }
        }
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search files") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp))
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (files.isEmpty()) "Nothing here yet. Results from every tool are kept here." else "No files match.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(shown, key = { it.path }) { f ->
                Surface(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { openFile(ctx, f) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
                    Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(iconFor(f), null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sizeText(f.length()) + " · " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(f.lastModified())), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box {
                            IconButton(onClick = { menuFor = f }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menuFor == f, onDismissRequest = { menuFor = null }) {
                                DropdownMenuItem(text = { Text("Open") }, onClick = { menuFor = null; openFile(ctx, f) })
                                DropdownMenuItem(text = { Text("Share") }, onClick = { menuFor = null; shareFile(ctx, f) })
                                DropdownMenuItem(text = { Text("Save to phone") }, onClick = { menuFor = null; saveFor = f; saver.launch(f.name) })
                                if (toolsFor(f).isNotEmpty()) DropdownMenuItem(text = { Text("Use in tool…") }, onClick = { menuFor = null; useFor = f })
                                DropdownMenuItem(text = { Text("Rename") }, onClick = { menuFor = null; newName = f.nameWithoutExtension; renameFor = f })
                                DropdownMenuItem(text = { Text("Delete") }, onClick = { menuFor = null; deleteFor = f })
                            }
                        }
                    }
                }
            }
        }
    }

    useFor?.let { f ->
        AlertDialog(
            onDismissRequest = { useFor = null }, title = { Text("Use ${f.name} in…") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { toolsFor(f).forEach { t -> TextButton(onClick = { useFor = null; nav.toTool(t, listOf(f)) }) { Text(t.title) } } } },
            confirmButton = { TextButton(onClick = { useFor = null }) { Text("Close") } },
        )
    }
    renameFor?.let { f ->
        AlertDialog(
            onDismissRequest = { renameFor = null }, title = { Text("Rename") },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val n = Io.safeName(newName)
                    if (n.isNotBlank()) { f.renameTo(uniqueFile(f.parentFile!!, if (f.extension.isEmpty()) n else "$n.${f.extension}")); refresh++ }
                    renameFor = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text("Cancel") } },
        )
    }
    deleteFor?.let { f ->
        AlertDialog(
            onDismissRequest = { deleteFor = null }, title = { Text("Delete file?") }, text = { Text("${f.name} will be removed from My files.") },
            confirmButton = { TextButton(onClick = { f.delete(); deleteFor = null; refresh++ }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text("Cancel") } },
        )
    }
}

// ------------------------------------------------------------------ Scanner

@Composable
fun ScannerTab(activity: ComponentActivity, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ocr by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val uri = if (r.resultCode == Activity.RESULT_OK) GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pdf?.uri else null
        if (uri != null) scope.launch {
            busy = true; error = null; Notice.progress = ""; Notice.note = null
            try {
                val res = withContext(Dispatchers.IO) {
                    val out = Io.freshOut(ctx)
                    val name = "scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".pdf"
                    val f = File(out, name)
                    (ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Could not read the scan")).use { i -> f.outputStream().use { i.copyTo(it) } }
                    var result = listOf(f)
                    if (ocr) {
                        try { result = OcrOps.ocrPdf(ctx, Picked(name, f), OcrLang.LATIN, out) } catch (e: Throwable) { Notice.note = "The scan was saved, but OCR failed: ${friendly(e)}" }
                    }
                    if (Prefs.autoSave) result.forEach { try { Library.add(ctx, it) } catch (e: Exception) {} }
                    result
                }
                nav.toResult(res, Notice.note)
            } catch (e: Throwable) { error = friendly(e) }
            busy = false
        }
    }

    fun start() {
        error = null
        val opts = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(opts).getStartScanIntent(activity)
            .addOnSuccessListener { launcher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { error = "The scanner is not available on this phone (it needs Google Play services): ${it.message}" }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Scanner", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.DocumentScanner, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
                Text("Scan paper into a PDF", style = MaterialTheme.typography.titleMedium)
                Text("Finds the page edges, removes shadows and lets you scan several pages. You can also import pictures from your gallery.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwitchRow("Make the text searchable (OCR)", "Reads the scan on your phone and adds a hidden text layer.", ocr) { ocr = it }
                Button(onClick = { start() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Start scanner") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    if (busy) BusyDialog("Saving scan…")
}

// ------------------------------------------------------------------ Settings

@Composable
fun SettingsTab() {
    val ctx = LocalContext.current
    var cleared by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Settings", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Section("Appearance") {
            Chips(listOf("System", "Light", "Dark"), Prefs.theme) { Prefs.theme = it; Prefs.save() }
        }
        Section("Files") {
            SwitchRow("Keep results in My files", "Every file a tool makes is also copied into the Files tab.", Prefs.autoSave) { Prefs.autoSave = it; Prefs.save() }
        }
        Section("Pictures") {
            SliderRow("Quality for PDF to JPG and similar", Prefs.imageQuality, 0.4f..1f, "${(Prefs.imageQuality * 100).toInt()} %") { Prefs.imageQuality = it }
            LaunchedEffect(Prefs.imageQuality) { Prefs.save() }
        }
        Section("Storage") {
            OutlinedButton(onClick = {
                File(ctx.cacheDir, "in").deleteRecursively(); File(ctx.cacheDir, "out").deleteRecursively(); File(ctx.cacheDir, "unz").deleteRecursively()
                cleared = true
            }) { Text(if (cleared) "Temporary files cleared" else "Clear temporary files") }
        }
        Section("About") {
            Text("PDF Toolbox 2.0.0", fontWeight = FontWeight.SemiBold)
            Text(
                "All tools run on your phone, no account and no upload. Built with PDFBox-Android (Apache 2.0), Google ML Kit for OCR and scanning, and the DejaVu fonts (free licence).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
