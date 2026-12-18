package com.pdftoolbox.app

import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.atan2

private enum class EMode(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    SELECT("Move", Icons.Filled.OpenWith),
    TEXT("Text", Icons.Filled.TextFields),
    DRAW("Draw", Icons.Filled.Gesture),
    HIGHLIGHT("Highlight", Icons.Filled.Create),
    RECT("Box", Icons.Filled.CropSquare),
    ELLIPSE("Circle", Icons.Filled.RadioButtonUnchecked),
    ARROW("Arrow", Icons.Filled.ArrowForward),
    WHITEOUT("White-out", Icons.Filled.Check),
}

private fun color(c: Int) = Color(0xFF000000 or c.toLong())

/** Draws one annotation into a canvas of [w] x [h] pixels. */
private fun DrawScope.drawAnn(a: Ann, w: Float, h: Float, face: Typeface) {
    when (a) {
        is StrokeAnn -> if (a.pts.size > 1) {
            val path = Path().apply {
                moveTo(a.pts[0].first * w, a.pts[0].second * h)
                for (k in 1 until a.pts.size) lineTo(a.pts[k].first * w, a.pts[k].second * h)
            }
            drawPath(path, color(a.color).copy(alpha = if (a.highlight) 0.35f else 1f),
                style = Stroke(width = a.width * w, cap = if (a.highlight) StrokeCap.Butt else StrokeCap.Round, join = StrokeJoin.Round))
        }
        is ShapeAnn -> {
            val x0 = a.x0 * w; val y0 = a.y0 * h; val x1 = a.x1 * w; val y1 = a.y1 * h
            val tl = Offset(minOf(x0, x1), minOf(y0, y1)); val sz = Size(abs(x1 - x0), abs(y1 - y0))
            val st = Stroke(width = (a.width * w).coerceAtLeast(1f), cap = StrokeCap.Round)
            when (a.kind) {
                0 -> drawRect(color(a.color), tl, sz, style = st)
                1 -> drawOval(color(a.color), tl, sz, style = st)
                4 -> drawRect(Color.White, tl, sz)
                else -> {
                    drawLine(color(a.color), Offset(x0, y0), Offset(x1, y1), strokeWidth = st.width, cap = StrokeCap.Round)
                    if (a.kind == 3) {
                        val ang = atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                        val head = (a.width * w * 4f).coerceAtLeast(8f)
                        for (d in doubleArrayOf(2.6, -2.6)) {
                            drawLine(color(a.color), Offset(x1, y1), Offset(x1 + (head * cos(ang + d)).toFloat(), y1 + (head * sin(ang + d)).toFloat()), strokeWidth = st.width, cap = StrokeCap.Round)
                        }
                    }
                }
            }
        }
        is TextAnn -> drawIntoCanvas { c ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = a.size * w; this.color = (0xFF000000 or a.color.toLong()).toInt() }
            a.text.split('\n').forEachIndexed { i, line -> c.nativeCanvas.drawText(line, a.x * w, a.y * h + a.size * w * 0.9f + i * a.size * w * 1.2f, paint) }
        }
        is ImgAnn -> {
            val ww = (a.w * w).toInt().coerceAtLeast(1)
            val hh = (ww.toFloat() * a.bmp.height / a.bmp.width).toInt().coerceAtLeast(1)
            drawImage(a.bmp.asImageBitmap(), dstOffset = IntOffset((a.x * w).toInt(), (a.y * h).toInt()), dstSize = IntSize(ww, hh))
        }
    }
}

/** Box of an annotation in fractions of the page: (x0, y0, x1, y1). [aspect] = page width / page height. */
private fun boundsOf(a: Ann, aspect: Float): List<Float> = when (a) {
    is TextAnn -> {
        val lines = a.text.split('\n')
        val wFrac = a.size * 0.6f * (lines.maxOfOrNull { it.length } ?: 1)
        listOf(a.x, a.y, a.x + wFrac, a.y + a.size * 1.2f * lines.size * aspect)
    }
    is ImgAnn -> listOf(a.x, a.y, a.x + a.w, a.y + a.w * a.bmp.height / a.bmp.width * aspect)
    is ShapeAnn -> listOf(minOf(a.x0, a.x1), minOf(a.y0, a.y1), maxOf(a.x0, a.x1), maxOf(a.y0, a.y1))
    is StrokeAnn -> listOf(a.pts.minOf { it.first }, a.pts.minOf { it.second }, a.pts.maxOf { it.first }, a.pts.maxOf { it.second })
}

private fun move(a: Ann, dx: Float, dy: Float) {
    when (a) {
        is TextAnn -> { a.x += dx; a.y += dy }
        is ImgAnn -> { a.x += dx; a.y += dy }
        is ShapeAnn -> { a.x0 += dx; a.x1 += dx; a.y0 += dy; a.y1 += dy }
        is StrokeAnn -> for (k in a.pts.indices) a.pts[k] = (a.pts[k].first + dx) to (a.pts[k].second + dy)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(file: Picked, sign: Boolean, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pageCount by remember { mutableIntStateOf(1) }
    var page by remember { mutableIntStateOf(0) }
    val anns = remember { mutableStateMapOf<Int, SnapshotStateList<Ann>>() }
    var mode by remember { mutableStateOf(if (sign) EMode.SELECT else EMode.TEXT) }
    var col by remember { mutableIntStateOf(if (sign) 0x000000 else 0xD32F2F) }
    var sizeIdx by remember { mutableIntStateOf(1) }
    var selected by remember { mutableStateOf<Ann?>(null) }
    var draft by remember { mutableStateOf<Ann?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var textAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var textValue by remember { mutableStateOf("") }
    var showSign by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmExit by remember { mutableStateOf(false) }
    val face = remember { Typeface.createFromAsset(ctx.assets, "fonts/DejaVuSans.ttf") }

    val strokeW = floatArrayOf(0.002f, 0.004f, 0.008f)[sizeIdx]
    val textSize = floatArrayOf(0.022f, 0.032f, 0.05f)[sizeIdx]
    fun list(p: Int = page): SnapshotStateList<Ann> = anns.getOrPut(p) { mutableStateListOf() }
    val dirty = anns.values.any { it.isNotEmpty() }

    LaunchedEffect(page) {
        selected = null; draft = null; bmp = null
        bmp = withContext(Dispatchers.IO) {
            try { PdfOps.withRenderer(file.file) { r -> pageCount = r.pageCount; PdfOps.renderScaled(r, page, 2f, 2400f).first } }
            catch (e: Throwable) { error = friendly(e); null }
        }
    }

    BackHandler { if (dirty) confirmExit = true else nav.back() }

    val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        u?.let {
            scope.launch {
                try {
                    val b = withContext(Dispatchers.IO) { ImageOps.decodeUpright(Io.copyPicked(ctx, it).file, 1200) }
                    val a = ImgAnn(b, 0.25f, 0.25f, 0.4f)
                    list().add(a); selected = a; mode = EMode.SELECT
                } catch (e: Throwable) { error = friendly(e) }
            }
        }
    }

    fun save() {
        scope.launch {
            busy = true; error = null; Notice.progress = ""
            try {
                val snapshot = anns.mapValues { it.value.toList() }
                val r = withContext(Dispatchers.IO) {
                    val res = EditorOps.save(ctx, file, snapshot, Io.freshOut(ctx), if (sign) "signed" else "edited")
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
                title = { Text(if (sign) "Sign PDF" else "Edit PDF") },
                navigationIcon = { IconButton(onClick = { if (dirty) confirmExit = true else nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { list().removeLastOrNull(); selected = null }) { Icon(Icons.Filled.Undo, "Undo") }
                    TextButton(onClick = { save() }, enabled = dirty && !busy) { Text("Save") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // tools
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EMode.values().forEach { m ->
                    FilterChip(selected = mode == m, onClick = { mode = m; selected = null }, label = { Text(m.label) }, leadingIcon = { Icon(m.icon, null, Modifier.size(18.dp)) })
                }
                AssistChip(onClick = { imgPicker.launch(arrayOf("image/*")) }, label = { Text("Picture") }, leadingIcon = { Icon(Icons.Filled.Image, null, Modifier.size(18.dp)) })
                AssistChip(onClick = { showSign = true }, label = { Text("Signature") }, leadingIcon = { Icon(Icons.Filled.Draw, null, Modifier.size(18.dp)) })
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) { ColorRow(col) { col = it } }
                listOf("S", "M", "L").forEachIndexed { i, t -> FilterChip(selected = sizeIdx == i, onClick = { sizeIdx = i }, label = { Text(t) }) }
            }
            selected?.let { sel ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Selected:", style = MaterialTheme.typography.labelMedium)
                    if (sel is TextAnn || sel is ImgAnn) {
                        OutlinedButton(onClick = { if (sel is TextAnn) sel.size *= 0.9f else if (sel is ImgAnn) sel.w *= 0.9f; tick++ }) { Text("Smaller") }
                        OutlinedButton(onClick = { if (sel is TextAnn) sel.size *= 1.1f else if (sel is ImgAnn) sel.w *= 1.1f; tick++ }) { Text("Larger") }
                    }
                    OutlinedButton(onClick = { list().remove(sel); selected = null }) { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Text(" Delete") }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall) }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                val b = bmp
                if (b == null) CircularProgressIndicator()
                else {
                    val aspect = b.width.toFloat() / b.height
                    val wDp = minOf(maxWidth, maxHeight * aspect)
                    val hDp = wDp / aspect
                    Box(Modifier.size(wDp, hDp).background(Color.White)) {
                        Image(b.asImageBitmap(), null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        Canvas(
                            Modifier.fillMaxSize()
                                .pointerInput(mode, page) {
                                    val W = size.width.toFloat(); val H = size.height.toFloat()
                                    if (mode == EMode.TEXT) {
                                        detectTapGestures { o -> textAt = (o.x / W) to (o.y / H); textValue = "" }
                                    } else if (mode == EMode.SELECT) {
                                        detectTapGestures { o ->
                                            val fx = o.x / W; val fy = o.y / H
                                            selected = list().lastOrNull { a ->
                                                val bb = boundsOf(a, W / H); val pad = 0.02f
                                                fx in (bb[0] - pad)..(bb[2] + pad) && fy in (bb[1] - pad * W / H)..(bb[3] + pad * W / H)
                                            }
                                            tick++
                                        }
                                    }
                                }
                                .pointerInput(mode, page, col, sizeIdx) {
                                    val W = size.width.toFloat(); val H = size.height.toFloat()
                                    when (mode) {
                                        EMode.DRAW, EMode.HIGHLIGHT -> detectDragGestures(
                                            onDragStart = { o -> draft = StrokeAnn(mutableListOf((o.x / W) to (o.y / H)), col, if (mode == EMode.HIGHLIGHT) strokeW * 6 else strokeW, mode == EMode.HIGHLIGHT); tick++ },
                                            onDrag = { ch, _ -> ch.consume(); (draft as? StrokeAnn)?.pts?.add((ch.position.x / W) to (ch.position.y / H)); tick++ },
                                            onDragEnd = { draft?.let { list().add(it) }; draft = null; tick++ },
                                            onDragCancel = { draft = null; tick++ },
                                        )
                                        EMode.RECT, EMode.ELLIPSE, EMode.ARROW, EMode.WHITEOUT -> {
                                            val kind = when (mode) { EMode.RECT -> 0; EMode.ELLIPSE -> 1; EMode.ARROW -> 3; else -> 4 }
                                            detectDragGestures(
                                                onDragStart = { o -> draft = ShapeAnn(kind, o.x / W, o.y / H, o.x / W, o.y / H, col, strokeW); tick++ },
                                                onDrag = { ch, _ -> ch.consume(); (draft as? ShapeAnn)?.let { it.x1 = ch.position.x / W; it.y1 = ch.position.y / H }; tick++ },
                                                onDragEnd = {
                                                    (draft as? ShapeAnn)?.let { if (abs(it.x1 - it.x0) > 0.005f || abs(it.y1 - it.y0) > 0.005f) list().add(it) }
                                                    draft = null; tick++
                                                },
                                                onDragCancel = { draft = null; tick++ },
                                            )
                                        }
                                        EMode.SELECT -> detectDragGestures { ch, d ->
                                            val s = selected
                                            if (s != null) { ch.consume(); move(s, d.x / W, d.y / H); tick++ }
                                        }
                                        else -> Unit
                                    }
                                },
                        ) {
                            tick.let { }
                            val w = size.width; val h = size.height
                            for (a in (anns[page] ?: emptyList<Ann>())) drawAnn(a, w, h, face)
                            draft?.let { drawAnn(it, w, h, face) }
                            selected?.let { s ->
                                val bb = boundsOf(s, w / h)
                                drawRect(Color(0xFF1FB89A), Offset(bb[0] * w - 4f, bb[1] * h - 4f), Size((bb[2] - bb[0]) * w + 8f, (bb[3] - bb[1]) * h + 8f),
                                    style = Stroke(width = 2f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (page > 0) page-- }, enabled = page > 0) { Icon(Icons.Filled.ChevronLeft, "Previous page") }
                Text("Page ${page + 1} / $pageCount")
                IconButton(onClick = { if (page < pageCount - 1) page++ }, enabled = page < pageCount - 1) { Icon(Icons.Filled.ChevronRight, "Next page") }
            }
        }
    }

    textAt?.let { at ->
        AlertDialog(
            onDismissRequest = { textAt = null },
            title = { Text("Add text") },
            text = { OutlinedTextField(textValue, { textValue = it }, minLines = 2, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = {
                    if (textValue.isNotBlank()) { val a = TextAnn(textValue, at.first, at.second, textSize, col); list().add(a); selected = a; tick++ }
                    textAt = null
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { textAt = null }) { Text("Cancel") } },
        )
    }

    if (showSign) SignatureDialog(
        onDismiss = { showSign = false },
        onUse = { b ->
            showSign = false
            val a = ImgAnn(b, 0.3f, 0.4f, 0.3f)
            list().add(a); selected = a; mode = EMode.SELECT; tick++
        },
    )

    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("Discard changes?") },
        text = { Text("What you added to this PDF has not been saved.") },
        confirmButton = { TextButton(onClick = { confirmExit = false; nav.back() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Keep editing") } },
    )
    if (busy) BusyDialog("Saving PDF…")
}

/** Draw a signature with a finger; saved signatures are kept in app storage for reuse. */
@Composable
private fun SignatureDialog(onDismiss: () -> Unit, onUse: (Bitmap) -> Unit) {
    val ctx = LocalContext.current
    val dir = remember { File(ctx.filesDir, "signatures").apply { mkdirs() } }
    val strokes = remember { mutableStateListOf<MutableList<Offset>>() }
    var tick by remember { mutableIntStateOf(0) }
    var ink by remember { mutableIntStateOf(0x000000) }
    var saveIt by remember { mutableStateOf(true) }
    var padW by remember { mutableFloatStateOf(1f) }
    var padH by remember { mutableFloatStateOf(1f) }
    var saved by remember { mutableStateOf(dir.listFiles()?.filter { it.extension == "png" }?.sortedByDescending { it.lastModified() } ?: emptyList()) }

    fun build(): Bitmap? {
        val pts = strokes.flatten()
        if (pts.isEmpty()) return null
        val pad = 6f
        val minX = pts.minOf { it.x } - pad; val minY = pts.minOf { it.y } - pad
        val bw = (pts.maxOf { it.x } - minX + pad).toInt().coerceAtLeast(8); val bh = (pts.maxOf { it.y } - minY + pad).toInt().coerceAtLeast(8)
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = ACanvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            this.color = (0xFF000000 or ink.toLong()).toInt()
        }
        for (s in strokes) {
            if (s.size == 1) { c.drawPoint(s[0].x - minX, s[0].y - minY, p); continue }
            val path = android.graphics.Path()
            path.moveTo(s[0].x - minX, s[0].y - minY)
            for (k in 1 until s.size) path.lineTo(s[k].x - minX, s[k].y - minY)
            c.drawPath(path, p)
        }
        return b
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your signature", style = MaterialTheme.typography.titleMedium)
                Box(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))) {
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            padW = size.width.toFloat(); padH = size.height.toFloat()
                            detectDragGestures(
                                onDragStart = { o -> strokes.add(mutableListOf(o)); tick++ },
                                onDrag = { ch, _ -> ch.consume(); strokes.lastOrNull()?.add(ch.position); tick++ },
                            )
                        },
                    ) {
                        tick.let { }
                        for (s in strokes) {
                            if (s.size < 2) continue
                            val path = Path().apply { moveTo(s[0].x, s[0].y); for (k in 1 until s.size) lineTo(s[k].x, s[k].y) }
                            drawPath(path, color(ink), style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    if (strokes.isEmpty()) Text("Draw here", color = Color.LightGray, modifier = Modifier.align(Alignment.Center))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(0x000000, 0x1976D2, 0x1B1B8F).forEach { c ->
                        Box(Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color(c)).border(2.dp, if (ink == c) MaterialTheme.colorScheme.primary else Color.Transparent, androidx.compose.foundation.shape.CircleShape).clickable { ink = c })
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { strokes.clear(); tick++ }) { Text("Clear") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = saveIt, onCheckedChange = { saveIt = it })
                    Text("Keep this signature for next time")
                }
                if (saved.isNotEmpty()) {
                    Text("Saved signatures", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(saved) { f ->
                            val b = remember(f) { android.graphics.BitmapFactory.decodeFile(f.path) }
                            if (b != null) Box(Modifier.height(54.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).clickable { onUse(b) }.padding(6.dp)) {
                                Image(b.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.height(42.dp))
                                Icon(Icons.Filled.Close, "Delete", tint = Color.Gray, modifier = Modifier.size(16.dp).align(Alignment.TopEnd).clickable { f.delete(); saved = saved - f })
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = {
                        val b = build()
                        if (b != null) {
                            if (saveIt) File(dir, "sig_${System.currentTimeMillis()}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            onUse(b)
                        }
                    }, enabled = strokes.isNotEmpty()) { Text("Use") }
                }
            }
        }
    }
}
