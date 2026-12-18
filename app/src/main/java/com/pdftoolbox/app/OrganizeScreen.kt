package com.pdftoolbox.app

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Small page previews, one PdfRenderer per file (the renderer is not thread-safe, so access is serialised). */
class Thumbs {
    private val files = ArrayList<File>()
    private val rends = HashMap<Int, Pair<ParcelFileDescriptor, PdfRenderer>>()
    private val cache = android.util.LruCache<String, Bitmap>(80)

    @Synchronized fun add(f: File): Int { files.add(f); return files.size - 1 }

    @Synchronized fun get(src: Int, idx: Int): Bitmap? {
        val key = "$src:$idx"
        cache.get(key)?.let { return it }
        return try {
            val (_, r) = rends.getOrPut(src) {
                val pfd = ParcelFileDescriptor.open(files[src], ParcelFileDescriptor.MODE_READ_ONLY)
                pfd to PdfRenderer(pfd)
            }
            r.openPage(idx).use { pg ->
                val s = 300f / pg.width
                val bmp = Bitmap.createBitmap(300, (pg.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(AColor.WHITE)
                pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(key, bmp)
                bmp
            }
        } catch (e: Throwable) { null }
    }

    @Synchronized fun close() {
        rends.values.forEach { try { it.second.close(); it.first.close() } catch (_: Exception) {} }
        rends.clear()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizeScreen(first: Picked, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val thumbs = remember { Thumbs() }
    val sources = remember { mutableStateListOf<Picked>() }
    val pgs = remember { mutableStateListOf<PageItem>() }
    var nextId by remember { mutableLongStateOf(1L) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { thumbs.close() } }

    fun addSource(p: Picked) {
        val n = PdfOps.pageCount(p.file)
        if (n == 0) { error = "${p.name} could not be opened (is it password protected? Unlock it first)."; return }
        val idx = thumbs.add(p.file)
        sources.add(p)
        for (i in 0 until n) pgs.add(PageItem(nextId++, idx, i, 0))
    }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { addSource(first) } }

    val addPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        u?.let { scope.launch { busy = true; try { withContext(Dispatchers.IO) { addSource(Io.copyPicked(ctx, it)) } } catch (e: Throwable) { error = friendly(e) }; busy = false } }
    }

    fun save() {
        scope.launch {
            busy = true; error = null; Notice.progress = ""; Notice.note = null
            try {
                val list = pgs.toList(); val srcs = sources.toList()
                val r = withContext(Dispatchers.IO) {
                    val res = PdfOps.organize(srcs, list, Io.freshOut(ctx))
                    if (Prefs.autoSave) res.forEach { try { Library.add(ctx, it) } catch (e: Exception) {} }
                    res
                }
                nav.toResult(r, null)
            } catch (e: Throwable) { error = friendly(e) }
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Organize · ${pgs.size} pages") },
                navigationIcon = { IconButton(onClick = nav.back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { pgs.add(PageItem(nextId++, -1, 0, 0)) }) { Icon(Icons.Filled.NoteAdd, "Add blank page") }
                    IconButton(onClick = { addPdf.launch(arrayOf("application/pdf")) }) { Icon(Icons.Filled.Add, "Add pages from another PDF") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).navigationBarsPadding()) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp)) }
                    Button(onClick = { save() }, enabled = !busy && pgs.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Save PDF") }
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(pad),
        ) {
            items(pgs.toList(), key = { it.id }) { item ->
                val i = pgs.indexOfFirst { it.id == item.id }
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                    Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val bmp by produceState<Bitmap?>(null, item.src, item.index) {
                            value = if (item.src < 0) null else withContext(Dispatchers.IO) { thumbs.get(item.src, item.index) }
                        }
                        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(8.dp)).background(if (item.src < 0) Color.White else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            val b = bmp
                            if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(2.dp).graphicsLayer { rotationZ = item.rot.toFloat() })
                            else if (item.src < 0) Text("Blank", color = Color.Gray) else CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                        Row(horizontalArrangement = Arrangement.Center) {
                            val sz = Modifier.size(34.dp)
                            IconButton(onClick = { if (i > 0) { val t = pgs[i]; pgs[i] = pgs[i - 1]; pgs[i - 1] = t } }, modifier = sz) { Icon(Icons.Filled.ChevronLeft, "Move left") }
                            IconButton(onClick = { if (i < pgs.lastIndex) { val t = pgs[i]; pgs[i] = pgs[i + 1]; pgs[i + 1] = t } }, modifier = sz) { Icon(Icons.Filled.ChevronRight, "Move right") }
                            IconButton(onClick = { pgs[i] = PageItem(item.id, item.src, item.index, (item.rot + 90) % 360) }, modifier = sz) { Icon(Icons.Filled.RotateRight, "Rotate") }
                            IconButton(onClick = { pgs.add(i + 1, PageItem(nextId++, item.src, item.index, item.rot)) }, modifier = sz) { Icon(Icons.Filled.ContentCopy, "Duplicate") }
                            IconButton(onClick = { pgs.removeAt(i) }, modifier = sz) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    if (busy) BusyDialog("Working…")
}
