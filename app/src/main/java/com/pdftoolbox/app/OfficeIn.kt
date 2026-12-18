package com.pdftoolbox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Xml
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.floor

/** DOCX / XLSX / PPTX -> PDF, read straight from the file's XML and laid out with the bundled fonts. */
object OfficeIn {
    private const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    private fun parser(s: InputStream): XmlPullParser = Xml.newPullParser().also { it.setInput(s, null) }
    private fun XmlPullParser.a(name: String): String? = getAttributeValue(null, name)
    private fun XmlPullParser.rid(name: String): String? = getAttributeValue(R_NS, name)
    private fun skipSubtree(xp: XmlPullParser) {
        var d = 1
        while (d > 0) { when (xp.next()) { XmlPullParser.START_TAG -> d++; XmlPullParser.END_TAG -> d--; XmlPullParser.END_DOCUMENT -> return } }
    }

    private fun entry(zf: ZipFile, name: String) = zf.getEntry(name)?.let { zf.getInputStream(it) }
    private fun bytes(zf: ZipFile, name: String): ByteArray? = entry(zf, name)?.use { it.readBytes() }

    /** "../media/a.png" seen from "ppt/slides/slide1.xml" -> "ppt/media/a.png". */
    private fun resolve(from: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val parts = ArrayList(from.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() })
        for (seg in target.split('/')) {
            if (seg == "..") { if (parts.isNotEmpty()) parts.removeAt(parts.size - 1) }
            else if (seg != "." && seg.isNotEmpty()) parts.add(seg)
        }
        return parts.joinToString("/")
    }

    /** Relationship id -> resolved part path for the file that owns [part]. */
    private fun relsOf(zf: ZipFile, part: String): Map<String, String> {
        val relName = part.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + "_rels/" + part.substringAfterLast('/') + ".rels"
        val m = HashMap<String, String>()
        val s = entry(zf, relName) ?: return m
        s.use {
            val xp = parser(it)
            while (xp.next() != XmlPullParser.END_DOCUMENT) {
                if (xp.eventType == XmlPullParser.START_TAG && xp.name == "Relationship") {
                    val id = xp.a("Id"); val t = xp.a("Target")
                    if (id != null && t != null) m[id] = resolve(part, t)
                }
            }
        }
        return m
    }

    private fun decode(data: ByteArray, maxSide: Int = 2000): Bitmap? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, b)
        if (b.outWidth <= 0) return null
        var s = 1
        while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= maxSide) s *= 2
        return BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    // ==================================================================== WORD

    private sealed class Block
    private class PBlock(val runs: List<Run>, val align: Int, val indent: Float) : Block()
    private class TBlock(val rows: List<List<String>>) : Block()
    private class IBlock(val part: String, val w: Float, val h: Float) : Block()
    private object BreakBlock : Block()

    fun wordToPdf(ctx: Context, p: Picked, out: File): List<File> {
        require(p.name.lowercase().endsWith(".docx")) { "Only .docx files are supported. Save the document as .docx first." }
        val f = File(out, "${PdfOps.base(p)}.pdf")
        ZipFile(p.file).use { zf ->
            check(zf.getEntry("word/document.xml") != null) { "This is not a valid .docx file." }
            val rels = relsOf(zf, "word/document.xml")
            var defaultSize = 11f
            entry(zf, "word/styles.xml")?.use { s ->
                val xp = parser(s); var inDef = false
                while (xp.next() != XmlPullParser.END_DOCUMENT) {
                    if (xp.eventType == XmlPullParser.START_TAG) {
                        if (xp.name == "rPrDefault") inDef = true
                        else if (inDef && xp.name == "sz") { xp.a("val")?.toFloatOrNull()?.let { defaultSize = it / 2f }; inDef = false }
                    }
                }
            }
            val blocks = ArrayList<Block>()
            var pageW = 595.28f; var pageH = 841.89f; var margin = 60f; var gotPage = false
            val xp = parser(zf.getInputStream(zf.getEntry("word/document.xml")))
            var bold = false; var italic = false; var size = defaultSize; var color = 0
            val runs = ArrayList<Run>()
            var align = 0; var style = ""; var numbered = false; var indent = 0f
            var pageBreakBefore = false; var breakAfter = false
            var imgRid: String? = null; var imgW = 0f; var imgH = 0f
            val pending = ArrayList<IBlock>()
            var tableDepth = 0
            var rows = ArrayList<List<String>>(); var curRow = ArrayList<String>(); val cell = StringBuilder()
            fun on(v: String?) = v == null || (v != "0" && v != "false")
            while (xp.next() != XmlPullParser.END_DOCUMENT) {
                if (xp.eventType == XmlPullParser.START_TAG) {
                    when (xp.name) {
                        "Fallback" -> skipSubtree(xp)
                        "p" -> { runs.clear(); align = 0; style = ""; numbered = false; indent = 0f; pageBreakBefore = false; breakAfter = false; pending.clear() }
                        "r" -> { bold = false; italic = false; size = defaultSize; color = 0 }
                        "b" -> bold = on(xp.a("val"))
                        "i" -> italic = on(xp.a("val"))
                        "sz" -> xp.a("val")?.toFloatOrNull()?.let { size = it / 2f }
                        "color" -> xp.a("val")?.let { if (it.length == 6) color = it.toIntOrNull(16) ?: 0 }
                        "pStyle" -> style = xp.a("val").orEmpty()
                        "jc" -> align = when (xp.a("val")) { "center" -> 1; "right", "end" -> 2; else -> 0 }
                        "numPr" -> numbered = true
                        "ind" -> (xp.a("left") ?: xp.a("start"))?.toFloatOrNull()?.let { indent = (it / 20f).coerceIn(0f, 200f) }
                        "pageBreakBefore" -> pageBreakBefore = true
                        "t" -> runs.add(Run(xp.nextText(), bold, italic, size, color))
                        "tab" -> runs.add(Run("    ", bold, italic, size, color))
                        "br" -> if (xp.a("type") == "page") breakAfter = true else runs.add(Run("\n", bold, italic, size, color))
                        "cr" -> runs.add(Run("\n", bold, italic, size, color))
                        "extent" -> { imgW = (xp.a("cx")?.toFloatOrNull() ?: 0f) / 12700f; imgH = (xp.a("cy")?.toFloatOrNull() ?: 0f) / 12700f }
                        "blip" -> imgRid = xp.rid("embed")
                        "pgSz" -> if (!gotPage) { xp.a("w")?.toFloatOrNull()?.let { pageW = it / 20f }; xp.a("h")?.toFloatOrNull()?.let { pageH = it / 20f } }
                        "pgMar" -> if (!gotPage) { xp.a("left")?.toFloatOrNull()?.let { margin = (it / 20f).coerceIn(18f, 120f) }; gotPage = true }
                        "tbl" -> { tableDepth++; if (tableDepth == 1) rows = ArrayList() }
                        "tr" -> if (tableDepth == 1) curRow = ArrayList()
                        "tc" -> if (tableDepth == 1) cell.setLength(0)
                    }
                } else if (xp.eventType == XmlPullParser.END_TAG) {
                    when (xp.name) {
                        "drawing" -> {
                            val part = imgRid?.let { rels[it] }
                            if (part != null) pending.add(IBlock(part, imgW, imgH))
                            imgRid = null
                        }
                        "tc" -> if (tableDepth == 1) curRow.add(cell.toString().trim()) else cell.append(' ')
                        "tr" -> if (tableDepth == 1) rows.add(curRow)
                        "tbl" -> { if (tableDepth == 1 && rows.isNotEmpty()) blocks.add(TBlock(rows)); tableDepth-- }
                        "p" -> {
                            if (tableDepth >= 1) {
                                cell.append(runs.joinToString("") { it.text }).append('\n')
                            } else {
                                if (pageBreakBefore) blocks.add(BreakBlock)
                                val head = headingSize(style)
                                var rr: List<Run> = runs.toList()
                                if (head != null) rr = rr.map { Run(it.text, true, it.italic, head, it.rgb) }
                                if (numbered && rr.isNotEmpty()) rr = listOf(Run("\u2022  ", false, false, rr[0].size, 0)) + rr
                                blocks.add(PBlock(rr, align, indent))
                                blocks.addAll(pending)
                                if (breakAfter) blocks.add(BreakBlock)
                            }
                            runs.clear(); pending.clear()
                        }
                    }
                }
            }
            mixedDoc().use { doc ->
                val w = FlowWriter(doc, Faces(ctx, doc), pageW, pageH, margin)
                for ((i, b) in blocks.withIndex()) {
                    if (i % 20 == 0) Notice.progress = "Laying out ${i + 1} of ${blocks.size}"
                    when (b) {
                        is PBlock -> if (b.runs.isEmpty()) w.space(defaultSize * 1.2f) else w.paragraph(b.runs, b.indent, 5f, b.align)
                        is TBlock -> w.table(b.rows, null, 10f)
                        is IBlock -> bytes(zf, b.part)?.let { d ->
                            decode(d)?.let { bmp ->
                                val ww = if (b.w > 0f) b.w else bmp.width * 0.75f
                                val hh = if (b.h > 0f) b.h else bmp.height * 0.75f
                                w.image(bmp, ww, hh)
                            }
                        }
                        BreakBlock -> w.pageBreak()
                    }
                }
                w.finish()
                if (doc.numberOfPages == 0) doc.addPage(PDPage(PDRectangle(pageW, pageH)))
                doc.save(f)
            }
        }
        Notice.note = "Layout is approximated: headers, footers, charts and text boxes are not drawn."
        return listOf(f)
    }

    private fun headingSize(style: String): Float? = when {
        style.equals("Title", true) -> 26f
        style.startsWith("Heading", true) -> when (style.filter { it.isDigit() }.toIntOrNull() ?: 1) { 1 -> 20f; 2 -> 16f; 3 -> 14f; else -> 12.5f }
        else -> null
    }

    // ==================================================================== EXCEL

    private class DateInfo(val formats: List<Int>, val custom: Map<Int, String>)

    private fun isDateFmt(id: Int, custom: Map<Int, String>): Boolean {
        if (id in 14..22 || id in 45..47) return true
        val code = custom[id] ?: return false
        val c = code.lowercase().replace(Regex("\"[^\"]*\""), "").replace(Regex("\\[[^\\]]*\\]"), "")
        return c.contains('y') || c.contains('d') || (c.contains('h') && c.contains(':'))
    }

    private fun number(v: String): String {
        val d = v.toDoubleOrNull() ?: return v
        if (d == Math.rint(d) && abs(d) < 1e15) return d.toLong().toString()
        return BigDecimal(d).round(MathContext(10)).stripTrailingZeros().toPlainString()
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1) else break }
        return (n - 1).coerceAtLeast(0)
    }

    fun excelToPdf(ctx: Context, p: Picked, out: File): List<File> {
        require(p.name.lowercase().endsWith(".xlsx")) { "Only .xlsx files are supported. Save the workbook as .xlsx first." }
        val f = File(out, "${PdfOps.base(p)}.pdf")
        ZipFile(p.file).use { zf ->
            check(zf.getEntry("xl/workbook.xml") != null) { "This is not a valid .xlsx file." }
            val shared = ArrayList<String>()
            entry(zf, "xl/sharedStrings.xml")?.use { s ->
                val xp = parser(s); val sb = StringBuilder(); var inPh = false
                while (xp.next() != XmlPullParser.END_DOCUMENT) {
                    if (xp.eventType == XmlPullParser.START_TAG) {
                        when (xp.name) { "si" -> sb.setLength(0); "rPh" -> inPh = true; "t" -> { val t = xp.nextText(); if (!inPh) sb.append(t) } }
                    } else if (xp.eventType == XmlPullParser.END_TAG) {
                        when (xp.name) { "rPh" -> inPh = false; "si" -> shared.add(sb.toString()) }
                    }
                }
            }
            val xfFmt = ArrayList<Int>(); val custom = HashMap<Int, String>()
            entry(zf, "xl/styles.xml")?.use { s ->
                val xp = parser(s); var inXfs = false
                while (xp.next() != XmlPullParser.END_DOCUMENT) {
                    if (xp.eventType == XmlPullParser.START_TAG) {
                        when (xp.name) {
                            "numFmt" -> { val id = xp.a("numFmtId")?.toIntOrNull(); val c = xp.a("formatCode"); if (id != null && c != null) custom[id] = c }
                            "cellXfs" -> inXfs = true
                            "xf" -> if (inXfs) xfFmt.add(xp.a("numFmtId")?.toIntOrNull() ?: 0)
                        }
                    } else if (xp.eventType == XmlPullParser.END_TAG && xp.name == "cellXfs") inXfs = false
                }
            }
            val wbRels = relsOf(zf, "xl/workbook.xml")
            val sheets = ArrayList<Pair<String, String>>()
            parser(zf.getInputStream(zf.getEntry("xl/workbook.xml"))).let { xp ->
                while (xp.next() != XmlPullParser.END_DOCUMENT) {
                    if (xp.eventType == XmlPullParser.START_TAG && xp.name == "sheet" && xp.a("state") != "hidden") {
                        val part = xp.rid("id")?.let { wbRels[it] }
                        if (part != null) sheets.add((xp.a("name") ?: "Sheet") to part)
                    }
                }
            }
            check(sheets.isNotEmpty()) { "This workbook has no sheets." }

            mixedDoc().use { doc ->
                val faces = Faces(ctx, doc)
                var wrote = 0
                for ((si, sh) in sheets.withIndex()) {
                    Notice.progress = "Sheet ${si + 1} of ${sheets.size}: ${sh.first}"
                    val grid = ArrayList<MutableList<String>>()
                    val s = entry(zf, sh.second) ?: continue
                    s.use { st ->
                        val xp = parser(st)
                        var row = 0; var t = ""; var style = 0; var col = 0; var inIs = false; var v = ""; val isText = StringBuilder()
                        while (xp.next() != XmlPullParser.END_DOCUMENT) {
                            if (xp.eventType == XmlPullParser.START_TAG) {
                                when (xp.name) {
                                    "row" -> row = (xp.a("r")?.toIntOrNull() ?: (row + 1))
                                    "c" -> { t = xp.a("t").orEmpty(); style = xp.a("s")?.toIntOrNull() ?: 0; col = colIndex(xp.a("r").orEmpty()); v = ""; isText.setLength(0) }
                                    "v" -> v = xp.nextText()
                                    "is" -> inIs = true
                                    "t" -> if (inIs) isText.append(xp.nextText())
                                }
                            } else if (xp.eventType == XmlPullParser.END_TAG) {
                                when (xp.name) {
                                    "is" -> inIs = false
                                    "c" -> {
                                        val text = when (t) {
                                            "s" -> shared.getOrElse(v.toIntOrNull() ?: -1) { "" }
                                            "inlineStr" -> isText.toString()
                                            "str", "e" -> v
                                            "b" -> if (v == "1") "TRUE" else "FALSE"
                                            else -> if (v.isEmpty()) "" else formatNumber(v, xfFmt.getOrElse(style) { 0 }, custom)
                                        }
                                        if (text.isNotEmpty() && row in 1..20000) {
                                            while (grid.size < row) grid.add(ArrayList())
                                            val r = grid[row - 1]
                                            while (r.size <= col) r.add("")
                                            r[col] = text
                                        }
                                    }
                                }
                            }
                        }
                    }
                    while (grid.isNotEmpty() && grid.last().all { it.isEmpty() }) grid.removeAt(grid.size - 1)
                    if (grid.isEmpty()) continue
                    val cols = grid.maxOf { it.size }
                    val land = cols > 6
                    val w = FlowWriter(doc, faces, if (land) 841.89f else 595.28f, if (land) 595.28f else 841.89f, 36f)
                    w.paragraph(listOf(Run(sh.first, bold = true, size = 14f)), spaceAfter = 8f)
                    val per = (w.contentW / 52f).toInt().coerceIn(1, 14)
                    val size = if (cols > 8) 8f else 10f
                    var start = 0
                    while (start < cols) {
                        val end = minOf(cols, start + per)
                        val chunk = grid.map { r -> (start until end).map { c -> r.getOrElse(c) { "" } } }
                        val lens = FloatArray(end - start) { c -> (chunk.take(300).maxOf { it[c].length }.coerceIn(3, 40) + 2).toFloat() }
                        val total = lens.sum()
                        w.table(chunk, FloatArray(lens.size) { lens[it] / total * w.contentW }, size)
                        start = end
                    }
                    w.finish()
                    wrote++
                }
                check(wrote > 0) { "The workbook has no data to print." }
                doc.save(f)
            }
        }
        Notice.note = "Each sheet is printed as a table. Charts, images and cell colours are not drawn."
        return listOf(f)
    }

    private fun formatNumber(v: String, fmt: Int, custom: Map<Int, String>): String {
        val d = v.toDoubleOrNull() ?: return v
        if (isDateFmt(fmt, custom) && d > 0) {
            val date = LocalDate.of(1899, 12, 30).plusDays(floor(d).toLong())
            val frac = d - floor(d)
            val base = date.toString()
            if (frac > 0.0001 && (custom[fmt]?.lowercase()?.contains('h') == true || fmt in 18..22)) {
                val mins = Math.round(frac * 1440).toInt()
                return "%s %02d:%02d".format(base, mins / 60 % 24, mins % 60)
            }
            return base
        }
        if (fmt == 9) return Math.round(d * 100).toString() + "%"
        if (fmt == 10) return "%.2f%%".format(d * 100)
        return number(v)
    }

    // ==================================================================== POWERPOINT

    private class SPara(val runs: List<Run>, val align: Int)
    private class Shape(
        var x: Float, var y: Float, var w: Float, var h: Float, var hasXfrm: Boolean,
        var phType: String?, var phIdx: String?, var fill: Int?, val paras: ArrayList<SPara>,
        var pic: String?, var table: ArrayList<List<String>>?,
    )
    private class SlideData(val shapes: List<Shape>, val bg: Int?)

    private fun parseShapes(zf: ZipFile, part: String, rels: Map<String, String>, emu: Float): SlideData {
        val shapes = ArrayList<Shape>()
        var bg: Int? = null
        val s = entry(zf, part) ?: return SlideData(shapes, null)
        s.use { st ->
            val xp = parser(st)
            var cur: Shape? = null
            var inXfrm = false; var inSpPr = false; var inLn = false; var inFill = false; var inRPr = false; var inBg = false
            var bold = false; var italic = false; var size = 0f; var color = -1
            var algn = 0
            var runs = ArrayList<Run>()
            var inTc = false; val cellText = StringBuilder(); var row: ArrayList<String>? = null
            while (xp.next() != XmlPullParser.END_DOCUMENT) {
                if (xp.eventType == XmlPullParser.START_TAG) {
                    when (xp.name) {
                        "bg" -> inBg = true
                        "sp", "pic", "graphicFrame" -> cur = Shape(0f, 0f, 0f, 0f, false, null, null, null, ArrayList(), null, null)
                        "ph" -> cur?.let { it.phType = xp.a("type") ?: "body"; it.phIdx = xp.a("idx") }
                        "xfrm" -> inXfrm = true
                        "off" -> if (inXfrm) cur?.let { it.x = (xp.a("x")?.toFloatOrNull() ?: 0f) / emu; it.y = (xp.a("y")?.toFloatOrNull() ?: 0f) / emu }
                        "ext" -> if (inXfrm) cur?.let { it.w = (xp.a("cx")?.toFloatOrNull() ?: 0f) / emu; it.h = (xp.a("cy")?.toFloatOrNull() ?: 0f) / emu; it.hasXfrm = true }
                        "spPr" -> inSpPr = true
                        "ln" -> inLn = true
                        "solidFill" -> inFill = true
                        "rPr", "endParaRPr" -> {
                            inRPr = true
                            bold = xp.a("b") == "1"; italic = xp.a("i") == "1"
                            size = (xp.a("sz")?.toFloatOrNull() ?: 0f) / 100f
                            color = -1
                        }
                        "srgbClr" -> {
                            val c = xp.a("val")?.toIntOrNull(16)
                            if (c != null && inFill) {
                                if (inRPr) color = c
                                else if (inBg) bg = c
                                else if (inSpPr && !inLn) cur?.fill = c
                            }
                        }
                        "pPr" -> algn = when (xp.a("algn")) { "ctr" -> 1; "r" -> 2; else -> 0 }
                        "p" -> { runs = ArrayList(); algn = 0 }
                        "t" -> {
                            val tx = xp.nextText()
                            if (inTc) cellText.append(tx) else runs.add(Run(tx, bold, italic, size, color))
                        }
                        "br" -> runs.add(Run("\n", bold, italic, size, color))
                        "blip" -> cur?.pic = xp.rid("embed")?.let { rels[it] }
                        "tbl" -> cur?.table = ArrayList()
                        "tr" -> row = ArrayList()
                        "tc" -> { inTc = true; cellText.setLength(0) }
                    }
                } else if (xp.eventType == XmlPullParser.END_TAG) {
                    when (xp.name) {
                        "bg" -> inBg = false
                        "xfrm" -> inXfrm = false
                        "spPr" -> inSpPr = false
                        "ln" -> inLn = false
                        "solidFill" -> inFill = false
                        "rPr", "endParaRPr" -> inRPr = false
                        "p" -> if (!inTc) cur?.paras?.add(SPara(runs, algn))
                        "tc" -> { inTc = false; row?.add(cellText.toString().trim()) }
                        "tr" -> row?.let { cur?.table?.add(it) }
                        "sp", "pic", "graphicFrame" -> { cur?.let { shapes.add(it) }; cur = null }
                    }
                }
            }
        }
        return SlideData(shapes, bg)
    }

    fun powerpointToPdf(ctx: Context, p: Picked, out: File): List<File> {
        require(p.name.lowercase().endsWith(".pptx")) { "Only .pptx files are supported. Save the presentation as .pptx first." }
        val f = File(out, "${PdfOps.base(p)}.pdf")
        val emu = 12700f
        ZipFile(p.file).use { zf ->
            check(zf.getEntry("ppt/presentation.xml") != null) { "This is not a valid .pptx file." }
            val pres = relsOf(zf, "ppt/presentation.xml")
            var sw = 720f; var sh = 540f
            val slideParts = ArrayList<String>()
            parser(zf.getInputStream(zf.getEntry("ppt/presentation.xml"))).let { xp ->
                while (xp.next() != XmlPullParser.END_DOCUMENT) {
                    if (xp.eventType != XmlPullParser.START_TAG) continue
                    if (xp.name == "sldSz") { sw = (xp.a("cx")?.toFloatOrNull() ?: 9144000f) / emu; sh = (xp.a("cy")?.toFloatOrNull() ?: 6858000f) / emu }
                    if (xp.name == "sldId") xp.rid("id")?.let { pres[it] }?.let { slideParts.add(it) }
                }
            }
            check(slideParts.isNotEmpty()) { "This presentation has no slides." }
            mixedDoc().use { doc ->
                val faces = Faces(ctx, doc)
                for ((si, part) in slideParts.withIndex()) {
                    Notice.progress = "Slide ${si + 1} of ${slideParts.size}"
                    val rels = relsOf(zf, part)
                    val layoutPart = rels.values.firstOrNull { it.contains("slideLayouts/") }
                    val layoutRels = layoutPart?.let { relsOf(zf, it) } ?: emptyMap()
                    val masterPart = layoutRels.values.firstOrNull { it.contains("slideMasters/") }
                    val slide = parseShapes(zf, part, rels, emu)
                    val layout = layoutPart?.let { parseShapes(zf, it, layoutRels, emu) }
                    val master = masterPart?.let { parseShapes(zf, it, relsOf(zf, it), emu) }
                    val bg = slide.bg ?: layout?.bg ?: master?.bg
                    val dark = bg != null && (((bg shr 16) and 255) * 299 + ((bg shr 8) and 255) * 587 + (bg and 255) * 114) / 1000 < 110
                    val page = PDPage(PDRectangle(sw, sh))
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { cs ->
                        if (bg != null) { cs.setNonStrokingColor((bg shr 16) and 255, (bg shr 8) and 255, bg and 255); cs.addRect(0f, 0f, sw, sh); cs.fill() }
                        for (sp in slide.shapes) {
                            if (!sp.hasXfrm && sp.phType != null) {
                                val src = listOfNotNull(layout, master).firstNotNullOfOrNull { d ->
                                    d.shapes.firstOrNull { it.hasXfrm && it.phType != null && ((sp.phIdx != null && it.phIdx == sp.phIdx) || (sp.phIdx == null && it.phType == sp.phType)) }
                                        ?: d.shapes.firstOrNull { it.hasXfrm && it.phType == sp.phType }
                                }
                                if (src != null) { sp.x = src.x; sp.y = src.y; sp.w = src.w; sp.h = src.h; sp.hasXfrm = true }
                                else if (sp.phType == "title" || sp.phType == "ctrTitle") { sp.x = sw * 0.06f; sp.y = sh * 0.05f; sp.w = sw * 0.88f; sp.h = sh * 0.2f; sp.hasXfrm = true }
                                else { sp.x = sw * 0.06f; sp.y = sh * 0.28f; sp.w = sw * 0.88f; sp.h = sh * 0.62f; sp.hasXfrm = true }
                            }
                            if (!sp.hasXfrm) continue
                            sp.fill?.let { c ->
                                cs.setNonStrokingColor((c shr 16) and 255, (c shr 8) and 255, c and 255)
                                cs.addRect(sp.x, sh - sp.y - sp.h, sp.w, sp.h); cs.fill()
                            }
                            sp.pic?.let { pp ->
                                bytes(zf, pp)?.let { d ->
                                    decode(d)?.let { bmp ->
                                        val img = if (bmp.hasAlpha()) LosslessFactory.createFromImage(doc, bmp) else JPEGFactory.createFromImage(doc, bmp, 0.85f)
                                        cs.drawImage(img, sp.x, sh - sp.y - sp.h, sp.w, sp.h)
                                        bmp.recycle()
                                    }
                                }
                            }
                            val tbl = sp.table
                            if (tbl != null && tbl.isNotEmpty()) {
                                val cols = tbl.maxOf { it.size }.coerceAtLeast(1)
                                val cw = sp.w / cols
                                var ty = sh - sp.y
                                for (r in tbl) {
                                    val cells = (0 until cols).map { c -> Typeset.wrap(faces, listOf(Run(r.getOrElse(c) { "" }, size = 11f)), cw - 8f) }
                                    val rh = cells.maxOf { l -> l.sumOf { it.height.toDouble() }.toFloat() }.coerceAtLeast(16f) + 6f
                                    cs.setStrokingColor(140, 140, 140); cs.setLineWidth(0.5f)
                                    for (c in 0 until cols) {
                                        cs.addRect(sp.x + c * cw, ty - rh, cw, rh); cs.stroke()
                                        var yy = ty - 3f
                                        for (ln in cells[c]) { Typeset.drawLine(cs, ln, sp.x + c * cw + 4f, yy - ln.height * 0.8f); yy -= ln.height }
                                    }
                                    ty -= rh
                                }
                            }
                            if (sp.paras.isNotEmpty()) {
                                val isTitle = sp.phType == "title" || sp.phType == "ctrTitle"
                                val defSize = if (isTitle) 32f else if (sp.phType == "subTitle") 20f else 18f
                                val textW = (sp.w - 14.4f).coerceAtLeast(10f)
                                fun build(scale: Float): List<Pair<List<Line>, Int>> = sp.paras.map { pa ->
                                    val rr = pa.runs.map { r -> Run(r.text, r.bold || isTitle, r.italic, if (r.size > 0f) r.size else defSize, if (r.rgb >= 0) r.rgb else if (dark) 0xFFFFFF else 0) }
                                    Typeset.wrap(faces, if (rr.isEmpty()) listOf(Run("", size = defSize)) else rr, textW, scale) to pa.align
                                }
                                var scale = 1f
                                var laid = build(scale)
                                while (scale > 0.4f && laid.sumOf { (l, _) -> l.sumOf { it.height.toDouble() } } > sp.h - 7.2f) { scale *= 0.9f; laid = build(scale) }
                                var ty = sh - sp.y - 3.6f
                                for ((lines, al) in laid) for (ln in lines) {
                                    val x = sp.x + 7.2f + when (al) { 1 -> (textW - ln.width) / 2; 2 -> textW - ln.width; else -> 0f }
                                    Typeset.drawLine(cs, ln, x, ty - ln.height * 0.8f)
                                    ty -= ln.height
                                }
                            }
                        }
                    }
                }
                doc.save(f)
            }
        }
        Notice.note = "Text, pictures, tables and filled boxes are drawn; charts, SmartArt and fancy shapes are not."
        return listOf(f)
    }
}
