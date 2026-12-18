package com.pdftoolbox.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Callbacks from screens back to the app shell. */
class Nav(
    val back: () -> Unit,
    val toResult: (List<File>, String?) -> Unit,
    val toOrganize: (Picked) -> Unit,
    val toEditor: (Picked, Boolean) -> Unit,
    val toTool: (Tool, List<File>) -> Unit,
)

class Opts {
    var spec by mutableStateOf("")
    var splitMode by mutableIntStateOf(0)
    var everyN by mutableStateOf("2")
    var degrees by mutableIntStateOf(90)
    var level by mutableIntStateOf(1)
    var flatten by mutableStateOf(false)
    var cropL by mutableFloatStateOf(5f)
    var cropT by mutableFloatStateOf(5f)
    var cropR by mutableFloatStateOf(5f)
    var cropB by mutableFloatStateOf(5f)
    var wmText by mutableStateOf("CONFIDENTIAL")
    var wmUsePicture by mutableStateOf(false)
    var wmImage by mutableStateOf<Picked?>(null)
    var wmSize by mutableFloatStateOf(50f)
    var wmOpacity by mutableFloatStateOf(0.3f)
    var wmRotIdx by mutableIntStateOf(1)
    var wmColor by mutableIntStateOf(0x555555)
    var wmX by mutableIntStateOf(1)
    var wmY by mutableIntStateOf(1)
    var pnX by mutableIntStateOf(1)
    var pnY by mutableIntStateOf(0)
    var pnFormat by mutableIntStateOf(0)
    var pnStart by mutableStateOf("1")
    var pnSize by mutableFloatStateOf(11f)
    var pnSkip by mutableStateOf(false)
    var pnColor by mutableIntStateOf(0x000000)
    var pw by mutableStateOf("")
    var ownerPw by mutableStateOf("")
    var allowPrint by mutableStateOf(true)
    var allowCopy by mutableStateOf(true)
    var allowModify by mutableStateOf(false)
    var lang by mutableIntStateOf(0)
    var jpgMode by mutableIntStateOf(0)
    var jpgHigh by mutableStateOf(false)
    var pptMode by mutableIntStateOf(0)
    var imgPage by mutableIntStateOf(1)
    var imgOrient by mutableIntStateOf(0)
    var imgMargin by mutableIntStateOf(1)
    var quality by mutableFloatStateOf(Prefs.imageQuality)
    var maxSideIdx by mutableIntStateOf(0)
    var webp by mutableStateOf(false)
    var fromFmt by mutableIntStateOf(0)
    var resizeMode by mutableIntStateOf(0)
    var percent by mutableFloatStateOf(50f)
    var rw by mutableStateOf("")
    var rh by mutableStateOf("")
    var keepRatio by mutableStateOf(true)
    var text by mutableStateOf("")
    var fontIdx by mutableIntStateOf(1)
    var pageSizeIdx by mutableIntStateOf(0)
}

private fun mimesFor(input: Input): Array<String> = when (input) {
    Input.PDFS, Input.PDF -> arrayOf("application/pdf")
    Input.IMAGES -> arrayOf("image/*", "application/zip", "application/x-zip-compressed")
    else -> arrayOf("*/*")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolScreen(tool: Tool, preset: List<File>, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = remember { mutableStateListOf<Picked>() }
    val extraImages = remember { mutableStateListOf<Picked>() }
    val o = remember { Opts() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ocrLangs = OcrLang.values()

    LaunchedEffect(Unit) { if (preset.isNotEmpty() && files.isEmpty()) files.addAll(preset.map { Picked(it.name, it) }) }

    fun runJob(block: () -> List<File>) {
        scope.launch {
            busy = true; error = null; Notice.progress = ""; Notice.note = null
            try {
                val r = withContext(Dispatchers.IO) {
                    val res = block()
                    if (Prefs.autoSave) res.forEach { try { Library.add(ctx, it) } catch (e: Exception) { } }
                    res
                }
                nav.toResult(r, Notice.note)
            } catch (e: Throwable) { error = friendly(e) }
            busy = false
        }
    }

    fun addUris(uris: List<Uri>, into: MutableList<Picked>, single: Boolean) {
        scope.launch {
            busy = true; error = null; Notice.progress = "Reading files…"
            try {
                val p = withContext(Dispatchers.IO) { uris.map { Io.copyPicked(ctx, it) } }
                if (single) into.clear()
                into.addAll(p)
            } catch (e: Throwable) { error = friendly(e) }
            busy = false
        }
    }

    val single = tool.input != Input.PDFS && tool.input != Input.IMAGES
    val multi = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addUris(it, files, false) }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { addUris(listOf(it), files, true) } }
    val wmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        u?.let { scope.launch { try { o.wmImage = withContext(Dispatchers.IO) { Io.copyPicked(ctx, it) } } catch (e: Throwable) { error = friendly(e) } } }
    }
    val createImgs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addUris(it, extraImages, false) }

    fun pick() { if (single) one.launch(mimesFor(tool.input)) else multi.launch(mimesFor(tool.input)) }

    fun execute() {
        val f = files.toList()
        val lang = ocrLangs[o.lang]
        when (tool) {
            Tool.ORGANIZE -> { nav.toOrganize(f[0]); return }
            Tool.EDIT -> { nav.toEditor(f[0], false); return }
            Tool.SIGN -> { nav.toEditor(f[0], true); return }
            else -> Unit
        }
        runJob {
            val out = Io.freshOut(ctx)
            when (tool) {
                Tool.MERGE -> PdfOps.merge(f, out)
                Tool.SPLIT -> PdfOps.split(f[0], o.splitMode, o.spec, o.everyN.toIntOrNull() ?: 0, out)
                Tool.COMPRESS -> PdfOps.compress(f[0], o.level, o.flatten, out)
                Tool.CROP -> PdfOps.crop(f[0], o.cropL, o.cropT, o.cropR, o.cropB, o.spec, out)
                Tool.ROTATE -> PdfOps.rotate(f[0], o.degrees, o.spec, out)
                Tool.WATERMARK -> PdfOps.watermark(
                    ctx, f[0],
                    WmOptions(
                        text = if (o.wmUsePicture) "" else o.wmText, image = if (o.wmUsePicture) o.wmImage else null,
                        fontPt = o.wmSize * 1.6f, imgPct = o.wmSize, opacity = o.wmOpacity,
                        rotation = intArrayOf(0, 45, 90, 315)[o.wmRotIdx], color = o.wmColor, posX = o.wmX, posY = o.wmY, pages = o.spec,
                    ),
                    out,
                )
                Tool.PAGENUM -> PdfOps.pageNumbers(
                    ctx, f[0],
                    PnOptions(o.pnX, o.pnY, o.pnFormat, o.pnStart.toIntOrNull() ?: 1, o.pnSize, o.pnSkip, o.pnColor, o.spec),
                    out,
                )
                Tool.PROTECT -> PdfOps.protect(f[0], ProtectOptions(o.pw, o.ownerPw, o.allowPrint, o.allowCopy, o.allowModify), out)
                Tool.UNLOCK -> PdfOps.unlock(f[0], o.pw, out)
                Tool.REPAIR -> PdfOps.repair(f[0], out)
                Tool.PDF2JPG -> PdfOps.toJpg(f[0], o.jpgMode, o.jpgHigh, o.spec, Prefs.imageQuality, out)
                Tool.EXTRACT -> OcrOps.extractText(f[0], lang, out)
                Tool.OCR -> OcrOps.ocrPdf(ctx, f[0], lang, out)
                Tool.PDFA -> OcrOps.toPdfA(ctx, f[0], out)
                Tool.PDF2WORD -> OfficeOut.pdfToDocx(f[0], lang, out)
                Tool.PDF2EXCEL -> OfficeOut.pdfToXlsx(f[0], lang, out)
                Tool.PDF2PPT -> OfficeOut.pdfToPptx(ctx, f[0], o.pptMode, out)
                Tool.WORD2PDF -> OfficeIn.wordToPdf(ctx, f[0], out)
                Tool.EXCEL2PDF -> OfficeIn.excelToPdf(ctx, f[0], out)
                Tool.PPT2PDF -> OfficeIn.powerpointToPdf(ctx, f[0], out)
                Tool.IMG2PDF -> ImageOps.imagesToPdf(ctx, f, ImgPdfOptions(o.imgPage, o.imgOrient, o.imgMargin, o.quality), out)
                Tool.IMG_COMPRESS -> ImageOps.compress(ctx, f, o.quality, intArrayOf(0, 2048, 1280, 800)[o.maxSideIdx], o.webp, out)
                Tool.IMG_TO_JPG -> ImageOps.toJpg(ctx, f, o.quality, out)
                Tool.IMG_FROM_JPG -> ImageOps.fromJpg(ctx, f, o.fromFmt, out)
                Tool.IMG_RESIZE -> ImageOps.resize(ctx, f, o.resizeMode, o.percent, o.rw.toIntOrNull() ?: 0, o.rh.toIntOrNull() ?: 0, o.keepRatio, o.quality, out)
                Tool.CREATE -> PdfOps.create(ctx, o.text, intArrayOf(10, 12, 14, 18)[o.fontIdx].toFloat(), o.pageSizeIdx, extraImages.toList(), out)
                else -> emptyList()
            }
        }
    }

    val ready = when {
        tool == Tool.CREATE -> o.text.isNotBlank() || extraImages.isNotEmpty()
        else -> files.isNotEmpty()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tool.title) },
                navigationIcon = { IconButton(onClick = nav.back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).navigationBarsPadding()) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp)) }
                    Button(onClick = { execute() }, enabled = !busy && ready, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text(tool.runLabel) }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(tool, 40)
                Text(tool.desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (tool.input != Input.NONE) {
                val what = when (tool.input) {
                    Input.PDFS -> "PDF files"; Input.PDF -> "a PDF file"; Input.IMAGES -> "pictures or a ZIP of pictures"
                    Input.WORD -> "a Word (.docx) file"; Input.EXCEL -> "an Excel (.xlsx) file"; else -> "a PowerPoint (.pptx) file"
                }
                if (files.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(enabled = !busy) { pick() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.height(6.dp))
                            Text("Select $what", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        }
                    }
                } else {
                    files.forEachIndexed { i, p ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
                            Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sizeText(p.file.length()) + if (isZipName(p.name)) " · every picture inside is used" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (files.size > 1) {
                                    IconButton(onClick = { if (i > 0) files.add(i - 1, files.removeAt(i)) }) { Icon(Icons.Filled.ArrowUpward, "Up") }
                                    IconButton(onClick = { if (i < files.lastIndex) files.add(i + 1, files.removeAt(i)) }) { Icon(Icons.Filled.ArrowDownward, "Down") }
                                }
                                IconButton(onClick = { files.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove") }
                            }
                        }
                    }
                    TextButton(onClick = { pick() }, enabled = !busy) { Text(if (single) "Choose another file" else "Add more files") }
                }
            }

            // ---------------- options ----------------
            when (tool) {
                Tool.SPLIT -> Section("Split mode") {
                    Chips(listOf("By ranges", "Every page", "Every N pages"), o.splitMode) { o.splitMode = it }
                    when (o.splitMode) {
                        0 -> Field(o.spec, { o.spec = it }, "Ranges, e.g. 1-3,4-6", "Each comma-separated part becomes its own PDF.")
                        2 -> Field(o.everyN, { o.everyN = it }, "Pages per file", number = true)
                        else -> Text("Every page becomes its own PDF.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Tool.ROTATE -> Section("Rotation") {
                    Chips(listOf("90° right", "180°", "90° left"), when (o.degrees) { 90 -> 0; 180 -> 1; else -> 2 }) { o.degrees = intArrayOf(90, 180, 270)[it] }
                    Field(o.spec, { o.spec = it }, "Pages (blank = all)", "For example 1,3-5")
                }
                Tool.CROP -> Section("Margins to cut (% of the page)") {
                    SliderRow("Left", o.cropL, 0f..40f, "${o.cropL.toInt()} %") { o.cropL = it }
                    SliderRow("Top", o.cropT, 0f..40f, "${o.cropT.toInt()} %") { o.cropT = it }
                    SliderRow("Right", o.cropR, 0f..40f, "${o.cropR.toInt()} %") { o.cropR = it }
                    SliderRow("Bottom", o.cropB, 0f..40f, "${o.cropB.toInt()} %") { o.cropB = it }
                    Field(o.spec, { o.spec = it }, "Pages (blank = all)")
                }
                Tool.COMPRESS -> Section("Compression level") {
                    Chips(listOf("Less", "Recommended", "Extreme"), o.level) { o.level = it }
                    Text(
                        listOf("High quality pictures, smaller file.", "Good balance of quality and size.", "Smallest pictures, visible quality loss.")[o.level],
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SwitchRow("Flatten pages", "Smallest result for any PDF, but the text can no longer be selected.", o.flatten) { o.flatten = it }
                }
                Tool.WATERMARK -> Section("Watermark") {
                    Chips(listOf("Text", "Picture"), if (o.wmUsePicture) 1 else 0) { o.wmUsePicture = it == 1 }
                    if (o.wmUsePicture) {
                        OutlinedButton(onClick = { wmPicker.launch(arrayOf("image/*")) }) { Text(o.wmImage?.name ?: "Choose a picture") }
                    } else {
                        Field(o.wmText, { o.wmText = it }, "Watermark text")
                        ColorRow(o.wmColor) { o.wmColor = it }
                    }
                    SliderRow("Size", o.wmSize, 10f..100f, "${o.wmSize.toInt()}") { o.wmSize = it }
                    SliderRow("Opacity", o.wmOpacity, 0.05f..1f, "${(o.wmOpacity * 100).toInt()} %") { o.wmOpacity = it }
                    Text("Rotation", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("0°", "45°", "90°", "-45°"), o.wmRotIdx) { o.wmRotIdx = it }
                    Text("Position", style = MaterialTheme.typography.bodyMedium)
                    PositionGrid(o.wmX, o.wmY) { x, y -> o.wmX = x; o.wmY = y }
                    Field(o.spec, { o.spec = it }, "Pages (blank = all)")
                }
                Tool.PAGENUM -> Section("Page numbers") {
                    Text("Horizontal position", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("Left", "Center", "Right"), o.pnX) { o.pnX = it }
                    Text("Vertical position", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("Bottom", "Top"), o.pnY) { o.pnY = it }
                    Text("Format", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("1", "Page 1", "1 / 10", "Page 1 of 10"), o.pnFormat) { o.pnFormat = it }
                    Field(o.pnStart, { o.pnStart = it }, "First number", number = true)
                    SliderRow("Text size", o.pnSize, 8f..24f, "${o.pnSize.toInt()} pt") { o.pnSize = it }
                    ColorRow(o.pnColor) { o.pnColor = it }
                    SwitchRow("Skip the first page", "Useful for a cover page.", o.pnSkip) { o.pnSkip = it }
                    Field(o.spec, { o.spec = it }, "Pages (blank = all)")
                }
                Tool.PROTECT -> Section("Password") {
                    OutlinedTextField(o.pw, { o.pw = it }, label = { Text("Password to open") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(o.ownerPw, { o.ownerPw = it }, label = { Text("Owner password (optional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("Needed to change the restrictions below.") })
                    SwitchRow("Allow printing", null, o.allowPrint) { o.allowPrint = it }
                    SwitchRow("Allow copying text", null, o.allowCopy) { o.allowCopy = it }
                    SwitchRow("Allow editing", null, o.allowModify) { o.allowModify = it }
                }
                Tool.UNLOCK -> Section("Password") {
                    OutlinedTextField(o.pw, { o.pw = it }, label = { Text("Password (leave blank if it only has restrictions)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }
                Tool.PDF2JPG -> Section("Convert") {
                    Chips(listOf("Every page", "Pictures inside"), o.jpgMode) { o.jpgMode = it }
                    if (o.jpgMode == 0) {
                        Chips(listOf("Normal quality", "High quality"), if (o.jpgHigh) 1 else 0) { o.jpgHigh = it == 1 }
                        Field(o.spec, { o.spec = it }, "Pages (blank = all)")
                    }
                }
                Tool.PDF2PPT -> Section("Slides") {
                    Chips(listOf("Pictures (looks identical)", "Text boxes (editable)"), o.pptMode) { o.pptMode = it }
                }
                Tool.EXTRACT, Tool.OCR, Tool.PDF2WORD, Tool.PDF2EXCEL -> Section("Language of scanned pages") {
                    Chips(ocrLangs.map { it.label }, o.lang) { o.lang = it }
                    Text("Only used for pages that are pictures. Text pages are read directly.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Tool.IMG2PDF -> Section("PDF settings") {
                    Text("Page size", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("Fit to picture", "A4", "US Letter"), o.imgPage) { o.imgPage = it }
                    if (o.imgPage != 0) {
                        Text("Orientation", style = MaterialTheme.typography.bodyMedium)
                        Chips(listOf("Automatic", "Portrait", "Landscape"), o.imgOrient) { o.imgOrient = it }
                    }
                    Text("Margin", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("None", "Small", "Big"), o.imgMargin) { o.imgMargin = it }
                    SliderRow("Picture quality", o.quality, 0.4f..1f, "${(o.quality * 100).toInt()} %") { o.quality = it }
                    Text("A ZIP file is opened and all pictures inside are added in name order.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Tool.IMG_COMPRESS -> Section("Compression") {
                    SliderRow("Quality", o.quality, 0.2f..1f, "${(o.quality * 100).toInt()} %") { o.quality = it }
                    Text("Largest side", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("Original", "2048 px", "1280 px", "800 px"), o.maxSideIdx) { o.maxSideIdx = it }
                    Chips(listOf("JPG", "WebP"), if (o.webp) 1 else 0) { o.webp = it == 1 }
                }
                Tool.IMG_TO_JPG -> Section("Quality") { SliderRow("JPG quality", o.quality, 0.4f..1f, "${(o.quality * 100).toInt()} %") { o.quality = it } }
                Tool.IMG_FROM_JPG -> Section("Convert to") { Chips(listOf("PNG", "WebP"), o.fromFmt) { o.fromFmt = it } }
                Tool.IMG_RESIZE -> Section("New size") {
                    Chips(listOf("By percentage", "By pixels"), o.resizeMode) { o.resizeMode = it }
                    if (o.resizeMode == 0) SliderRow("Scale", o.percent, 10f..200f, "${o.percent.toInt()} %") { o.percent = it }
                    else {
                        Field(o.rw, { o.rw = it }, "Width (px)", number = true)
                        if (!o.keepRatio) Field(o.rh, { o.rh = it }, "Height (px)", number = true)
                        SwitchRow("Keep proportions", null, o.keepRatio) { o.keepRatio = it }
                    }
                }
                Tool.CREATE -> Section("Content") {
                    Field(o.text, { o.text = it }, "Write your text here", "A blank line starts a new paragraph.", singleLine = false, minLines = 8)
                    Text("Text size", style = MaterialTheme.typography.bodyMedium)
                    Chips(listOf("10", "12", "14", "18"), o.fontIdx) { o.fontIdx = it }
                    Chips(listOf("A4", "US Letter"), o.pageSizeIdx) { o.pageSizeIdx = it }
                    OutlinedButton(onClick = { createImgs.launch(arrayOf("image/*")) }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add pictures (after the text)") }
                    extraImages.forEachIndexed { i, p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { extraImages.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove") }
                        }
                    }
                }
                Tool.EDIT -> Text("Add text, freehand drawing, highlights, shapes, arrows, pictures and white-out boxes. Pages are edited as a whole; existing text can be covered but not changed.", style = MaterialTheme.typography.bodySmall)
                Tool.SIGN -> Text("Draw your signature with your finger, then drag it where it belongs. Signatures you save are kept for next time.", style = MaterialTheme.typography.bodySmall)
                Tool.ORGANIZE -> Text("See every page as a thumbnail, then move, rotate, duplicate or delete pages, and add blank pages or pages from another PDF.", style = MaterialTheme.typography.bodySmall)
                Tool.PDFA -> Text("Creates an archive copy with embedded colour profile and metadata. Pages become pictures with a hidden text layer.", style = MaterialTheme.typography.bodySmall)
                Tool.REPAIR -> Text("Rebuilds the internal structure of the PDF and saves whatever pages can be read.", style = MaterialTheme.typography.bodySmall)
                Tool.MERGE -> if (files.size < 2) Text("Pick at least two PDFs. Use the arrows to set their order.", style = MaterialTheme.typography.bodySmall)
                else -> Unit
            }
        }
    }
    if (busy) BusyDialog(tool.title)
}
