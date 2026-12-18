package com.pdftoolbox.app

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** PDF -> DOCX / XLSX / PPTX. The files are written by hand (they are just zipped XML). */
object OfficeOut {
    private fun esc(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) when {
            c == '&' -> sb.append("&amp;")
            c == '<' -> sb.append("&lt;")
            c == '>' -> sb.append("&gt;")
            c == '"' -> sb.append("&quot;")
            c == '\t' || c == '\n' || c == '\r' -> sb.append(c)
            c < ' ' || c == '\uFFFE' || c == '\uFFFF' -> {}
            else -> sb.append(c)
        }
        return sb.toString()
    }

    private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT = "http://schemas.openxmlformats.org/package/2006/content-types"

    private class Zipper(dest: File) : AutoCloseable {
        private val z = ZipOutputStream(dest.outputStream().buffered())
        fun text(name: String, content: String) = bytes(name, content.toByteArray(Charsets.UTF_8))
        fun bytes(name: String, data: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
        override fun close() = z.close()
    }

    private fun rels(vararg items: Triple<String, String, String>): String =
        XML + "<Relationships xmlns=\"$PKG_REL\">" +
            items.joinToString("") { "<Relationship Id=\"${it.first}\" Type=\"$REL/${it.second}\" Target=\"${it.third}\"/>" } +
            "</Relationships>"

    /** Page text for every page; pages with no text layer are read with OCR (same order as the PDF). */
    private class Read(val pages: List<PageText>, val ocr: Map<Int, String>)

    private fun readAll(doc: PDDocument, file: File, lang: OcrLang, useOcr: Boolean): Read {
        val n = doc.numberOfPages
        val pages = ArrayList<PageText>()
        for (i in 0 until n) {
            Notice.progress = "Reading page ${i + 1} of $n"
            pages.add(PdfLayout.page(doc, i))
        }
        val ocr = HashMap<Int, String>()
        val blank = pages.indices.filter { pages[it].words.isEmpty() }
        if (useOcr && blank.isNotEmpty()) {
            val rec = OcrOps.recognizer(lang)
            try {
                PdfOps.withRenderer(file) { r ->
                    for (i in blank) {
                        Notice.progress = "Reading scanned page ${i + 1} with OCR"
                        ocr[i] = OcrOps.readPage(rec, r, i)
                    }
                }
            } finally { rec.close() }
        }
        return Read(pages, ocr)
    }

    // ------------------------------------------------------------------ DOCX

    fun pdfToDocx(p: Picked, lang: OcrLang, out: File): List<File> {
        val f = File(out, "${PdfOps.base(p)}.docx")
        PDDocument.load(p.file).use { doc ->
            check(doc.numberOfPages > 0) { "This PDF has no pages" }
            val rd = readAll(doc, p.file, lang, true)
            val allLines = rd.pages.map { PdfLayout.lines(it) }
            val body = PdfLayout.bodySize(allLines.flatten())
            val sb = StringBuilder()
            var textPages = 0; var scanned = 0
            for ((i, pt) in rd.pages.withIndex()) {
                var first = i > 0
                fun para(text: String, size: Float, bold: Boolean, italic: Boolean, align: Int, indent: Float, before: Int) {
                    sb.append(pXml(text, size, bold, italic, align, indent, first, before)); first = false
                }
                if (pt.words.isEmpty()) {
                    val txt = rd.ocr[i].orEmpty()
                    if (txt.isNotBlank()) {
                        scanned++
                        txt.split(Regex("\n\\s*\n")).forEach { block -> para(block.replace('\n', ' ').trim(), body, false, false, 0, 0f, 0) }
                    }
                } else {
                    textPages++
                    val paras = PdfLayout.paragraphs(allLines[i], pt.width)
                    val baseX = paras.minOfOrNull { it.x0 } ?: 0f
                    for (q in paras) {
                        val heading = q.size >= body * 1.15f
                        val size = ((if (heading) q.size else body.coerceAtLeast(q.size.coerceAtMost(body + 2f))) * 2).roundToInt() / 2f
                        para(q.text, size.coerceIn(6f, 48f), q.bold || heading, q.italic, q.align, if (q.x0 - baseX > 12f) (q.x0 - baseX).coerceAtMost(200f) else 0f, if (heading) 160 else 0)
                    }
                }
                if (first && i > 0) sb.append(pXml("", body, false, false, 0, 0f, true, 0))
            }
            val w = (rd.pages[0].width * 20).roundToInt(); val h = (rd.pages[0].height * 20).roundToInt()
            Zipper(f).use { z ->
                z.text("[Content_Types].xml", XML + "<Types xmlns=\"$CT\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>")
                z.text("_rels/.rels", rels(Triple("rId1", "officeDocument", "word/document.xml")))
                z.text(
                    "word/document.xml",
                    XML + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + sb +
                        "<w:sectPr><w:pgSz w:w=\"$w\" w:h=\"$h\"/><w:pgMar w:top=\"1080\" w:right=\"1080\" w:bottom=\"1080\" w:left=\"1080\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>",
                )
            }
            Notice.note = "Text was kept, but the exact page layout is approximated and pictures are not copied." +
                if (scanned > 0) " $scanned scanned page(s) were read with OCR." else ""
            check(textPages + scanned > 0) { "No text could be found in this PDF." }
        }
        return listOf(f)
    }

    private fun pXml(text: String, size: Float, bold: Boolean, italic: Boolean, align: Int, indentPt: Float, pageBreak: Boolean, beforeTw: Int): String {
        val sz = (size * 2).roundToInt()
        val rpr = "<w:rPr>${if (bold) "<w:b/>" else ""}${if (italic) "<w:i/>" else ""}<w:sz w:val=\"$sz\"/><w:szCs w:val=\"$sz\"/></w:rPr>"
        val ppr = "<w:pPr>${if (pageBreak) "<w:pageBreakBefore/>" else ""}<w:spacing w:before=\"$beforeTw\" w:after=\"120\"/>" +
            (if (indentPt > 0f) "<w:ind w:left=\"${(indentPt * 20).roundToInt()}\"/>" else "") +
            (if (align == 1) "<w:jc w:val=\"center\"/>" else "") + "</w:pPr>"
        val runs = text.split('\t').joinToString("<w:r><w:tab/></w:r>") { "<w:r>$rpr<w:t xml:space=\"preserve\">${esc(it)}</w:t></w:r>" }
        return "<w:p>$ppr$runs</w:p>"
    }

    // ------------------------------------------------------------------ XLSX

    fun pdfToXlsx(p: Picked, lang: OcrLang, out: File): List<File> {
        val f = File(out, "${PdfOps.base(p)}.xlsx")
        PDDocument.load(p.file).use { doc ->
            check(doc.numberOfPages > 0) { "This PDF has no pages" }
            val rd = readAll(doc, p.file, lang, true)
            val sheets = ArrayList<String>()
            var cellsTotal = 0
            for ((i, pt) in rd.pages.withIndex()) {
                val rows = ArrayList<Pair<Int, List<Pair<Int, String>>>>() // sheet row number -> (col, text)
                if (pt.words.isEmpty()) {
                    var r = 1
                    rd.ocr[i].orEmpty().lines().forEach { ln -> if (ln.isNotBlank()) rows.add(r to listOf(0 to ln.trim())); r++ }
                } else {
                    val lines = PdfLayout.lines(pt)
                    val xs = lines.filter { it.cells.size > 1 }.flatMap { l -> l.cells.map { it.x } }.sorted()
                    val anchors = ArrayList<Float>()
                    for (x in xs) if (anchors.isEmpty() || x - anchors.last() > 12f) anchors.add(x)
                    fun colOf(x: Float): Int { var c = 0; for ((k, a) in anchors.withIndex()) if (a <= x + 6f) c = k; return c }
                    var r = 0; var lastY = -1f; var lastSize = 10f
                    for (l in lines) {
                        r += if (lastY >= 0 && (l.y - lastY) > 1.8f * lastSize) 2 else 1
                        lastY = l.y; lastSize = l.size
                        val byCol = java.util.TreeMap<Int, String>()
                        for (c in l.cells) { val k = colOf(c.x); byCol[k] = if (byCol.containsKey(k)) byCol[k] + " " + c.text else c.text }
                        rows.add(r to byCol.entries.map { it.key to it.value })
                    }
                }
                val sx = StringBuilder()
                for ((rn, cells) in rows) {
                    sx.append("<row r=\"$rn\">")
                    for ((c, t) in cells) {
                        val ref = colName(c) + rn
                        val num = asNumber(t)
                        if (num != null) sx.append("<c r=\"$ref\"><v>$num</v></c>")
                        else sx.append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(t)}</t></is></c>")
                        cellsTotal++
                    }
                    sx.append("</row>")
                }
                sheets.add(XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>$sx</sheetData></worksheet>")
            }
            check(cellsTotal > 0) { "No text could be found in this PDF." }
            Zipper(f).use { z ->
                z.text(
                    "[Content_Types].xml",
                    XML + "<Types xmlns=\"$CT\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                        "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                        sheets.indices.joinToString("") { "<Override PartName=\"/xl/worksheets/sheet${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" } + "</Types>",
                )
                z.text("_rels/.rels", rels(Triple("rId1", "officeDocument", "xl/workbook.xml")))
                z.text(
                    "xl/workbook.xml",
                    XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$REL\"><sheets>" +
                        sheets.indices.joinToString("") { "<sheet name=\"Page ${it + 1}\" sheetId=\"${it + 1}\" r:id=\"rId${it + 1}\"/>" } + "</sheets></workbook>",
                )
                z.text("xl/_rels/workbook.xml.rels", rels(*sheets.indices.map { Triple("rId${it + 1}", "worksheet", "worksheets/sheet${it + 1}.xml") }.toTypedArray()))
                sheets.forEachIndexed { i, s -> z.text("xl/worksheets/sheet${i + 1}.xml", s) }
            }
            Notice.note = "Each PDF page is one sheet. Columns are found from the text positions, so complex tables may need a little tidying."
        }
        return listOf(f)
    }

    private fun colName(i: Int): String {
        var n = i + 1
        val sb = StringBuilder()
        while (n > 0) { val r = (n - 1) % 26; sb.insert(0, 'A' + r); n = (n - 1) / 26 }
        return sb.toString()
    }

    private val NUMBER = Regex("""^-?(\d{1,3}(,\d{3})+|\d+)(\.\d+)?$""")
    private fun asNumber(t: String): String? {
        if (!NUMBER.matches(t)) return null
        val plain = t.replace(",", "")
        if (plain.length > 15) return null
        val digits = plain.removePrefix("-")
        if (digits.length > 1 && digits.startsWith("0") && !digits.startsWith("0.")) return null
        return plain
    }

    // ------------------------------------------------------------------ PPTX

    /** mode 0 = one picture per slide (looks identical); mode 1 = text boxes (editable, layout approximated). */
    fun pdfToPptx(ctx: Context, p: Picked, mode: Int, out: File): List<File> {
        val f = File(out, "${PdfOps.base(p)}.pptx")
        val assets = ctx.applicationContext.assets
        fun asset(n: String) = assets.open("pptx/$n").use { it.readBytes() }.toString(Charsets.UTF_8)
        PDDocument.load(p.file).use { doc ->
            val n = doc.numberOfPages
            check(n > 0) { "This PDF has no pages" }
            val g0 = geoOf(doc.getPage(0))
            val emu = 12700f
            val cx = (g0.W * emu).toInt().coerceAtMost(51206400); val cy = (g0.H * emu).toInt().coerceAtMost(51206400)
            val slideXml = ArrayList<String>()
            val images = HashMap<Int, ByteArray>()
            val pageTexts = ArrayList<PageText>()
            var lines: List<List<LLine>> = emptyList()
            if (mode == 1) {
                for (i in 0 until n) { Notice.progress = "Reading page ${i + 1} of $n"; pageTexts.add(PdfLayout.page(doc, i)) }
                lines = pageTexts.map { PdfLayout.lines(it) }
            }
            val renderer = if (mode == 0 || pageTexts.any { it.words.isEmpty() }) true else false
            val needImage = BooleanArray(n) { mode == 0 || pageTexts[it].words.isEmpty() }
            if (renderer) {
                PdfOps.withRenderer(p.file) { r ->
                    for (i in 0 until n) {
                        if (!needImage[i]) continue
                        Notice.progress = "Rendering page ${i + 1} of $n"
                        val bmp = PdfOps.renderPage(r, i, 2.2f)
                        val bo = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bo)
                        bmp.recycle()
                        images[i] = bo.toByteArray()
                    }
                }
            }
            for (i in 0 until n) {
                val sx = StringBuilder()
                var id = 2
                val g = geoOf(doc.getPage(i))
                val sw = (g.W * emu).toInt(); val sh = (g.H * emu).toInt()
                if (needImage[i]) {
                    sx.append("<p:pic><p:nvPicPr><p:cNvPr id=\"${id++}\" name=\"Page\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"rId2\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
                } else {
                    val body = PdfLayout.bodySize(lines[i])
                    for (q in PdfLayout.paragraphs(lines[i], pageTexts[i].width)) {
                        val x = (q.x0 * emu).toLong().coerceAtLeast(0); val y = (q.yTop.coerceAtLeast(0f) * emu).toLong()
                        val w = ((q.width + q.size * 2) * emu).toLong().coerceAtLeast(emu.toLong()); val h = (q.height.coerceAtLeast(q.size * 1.3f) * emu).toLong()
                        val sz = (q.size * 100).roundToInt().coerceIn(600, 7200)
                        val algn = if (q.align == 1) "ctr" else "l"
                        val runs = q.text.split('\t').joinToString("<a:r><a:rPr lang=\"en-US\" sz=\"$sz\"/><a:t>    </a:t></a:r>") {
                            "<a:r><a:rPr lang=\"en-US\" sz=\"$sz\"${if (q.bold || q.size >= body * 1.15f) " b=\"1\"" else ""}${if (q.italic) " i=\"1\"" else ""} dirty=\"0\"><a:solidFill><a:srgbClr val=\"000000\"/></a:solidFill></a:rPr><a:t>${esc(it)}</a:t></a:r>"
                        }
                        sx.append("<p:sp><p:nvSpPr><p:cNvPr id=\"${id++}\" name=\"Text ${id}\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap=\"square\" lIns=\"0\" tIns=\"0\" rIns=\"0\" bIns=\"0\"><a:noAutofit/></a:bodyPr><a:lstStyle/><a:p><a:pPr algn=\"$algn\"/>$runs</a:p></p:txBody></p:sp>")
                    }
                }
                slideXml.add(
                    XML + "<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$REL\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>$sx</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>",
                )
            }
            Zipper(f).use { z ->
                z.text(
                    "[Content_Types].xml",
                    XML + "<Types xmlns=\"$CT\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>" +
                        "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>" +
                        "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>" +
                        "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>" +
                        "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>" +
                        slideXml.indices.joinToString("") { "<Override PartName=\"/ppt/slides/slide${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>" } + "</Types>",
                )
                z.text("_rels/.rels", rels(Triple("rId1", "officeDocument", "ppt/presentation.xml")))
                z.text(
                    "ppt/presentation.xml",
                    XML + "<p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$REL\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>" +
                        slideXml.indices.joinToString("") { "<p:sldId id=\"${256 + it}\" r:id=\"rId${3 + it}\"/>" } +
                        "</p:sldIdLst><p:sldSz cx=\"$cx\" cy=\"$cy\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>",
                )
                z.text(
                    "ppt/_rels/presentation.xml.rels",
                    rels(*(listOf(Triple("rId1", "slideMaster", "slideMasters/slideMaster1.xml"), Triple("rId2", "theme", "theme/theme1.xml")) +
                        slideXml.indices.map { Triple("rId${3 + it}", "slide", "slides/slide${it + 1}.xml") }).toTypedArray()),
                )
                z.text("ppt/slideMasters/slideMaster1.xml", asset("master.xml"))
                z.text("ppt/slideMasters/_rels/slideMaster1.xml.rels", rels(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"), Triple("rId2", "theme", "../theme/theme1.xml")))
                z.text("ppt/slideLayouts/slideLayout1.xml", asset("layout.xml"))
                z.text("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels(Triple("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")))
                z.text("ppt/theme/theme1.xml", asset("theme.xml"))
                slideXml.forEachIndexed { i, s ->
                    z.text("ppt/slides/slide${i + 1}.xml", s)
                    val items = arrayListOf(Triple("rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"))
                    images[i]?.let { z.bytes("ppt/media/image${i + 1}.jpg", it); items.add(Triple("rId2", "image", "../media/image${i + 1}.jpg")) }
                    z.text("ppt/slides/_rels/slide${i + 1}.xml.rels", rels(*items.toTypedArray()))
                }
            }
            if (mode == 1) Notice.note = "Text boxes follow the PDF layout; pictures and graphics are not copied. Scanned pages became pictures."
        }
        return listOf(f)
    }
}
