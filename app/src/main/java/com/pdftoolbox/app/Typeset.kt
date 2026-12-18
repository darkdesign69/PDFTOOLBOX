package com.pdftoolbox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.util.Matrix

/** One embedded Unicode font. Glyphs the font lacks are shown as '?', so PDFBox never throws on odd text. */
class Face(val font: PDType0Font) {
    private val ok = HashMap<Char, Boolean>()
    private fun has(c: Char): Boolean = ok.getOrPut(c) { try { font.encode(c.toString()); true } catch (e: Exception) { false } }

    fun clean(s: String): String {
        val sb = StringBuilder(s.length)
        for (raw in s) {
            val c = if (raw == '\t' || raw == '\n' || raw == '\r' || raw == '\u00A0') ' ' else raw
            if (c.isISOControl()) continue
            sb.append(if (has(c)) c else '?')
        }
        return sb.toString()
    }

    fun width(s: String, size: Float): Float =
        try { font.getStringWidth(s) / 1000f * size } catch (e: Exception) { s.length * size * 0.55f }
}

/** The three DejaVu styles bundled in assets, loaded lazily into one document. */
class Faces(ctx: Context, private val doc: PDDocument) {
    private val assets = ctx.applicationContext.assets
    private fun load(n: String) = Face(PDType0Font.load(doc, assets.open("fonts/$n")))
    val regular: Face by lazy { load("DejaVuSans.ttf") }
    val bold: Face by lazy { load("DejaVuSans-Bold.ttf") }
    val italic: Face by lazy { load("DejaVuSans-Oblique.ttf") }
    fun pick(isBold: Boolean, isItalic: Boolean): Face = if (isBold) bold else if (isItalic) italic else regular
}

class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val size: Float = 11f, val rgb: Int = 0)
class Piece(val text: String, val face: Face, val size: Float, val rgb: Int, val width: Float)
class Line(val pieces: List<Piece>, val width: Float, val height: Float)

object Typeset {
    private val WORD = Regex("""\S+\s*|\s+""")

    /** Greedy word wrap of styled runs into lines no wider than [maxW]. '\n' forces a break. */
    fun wrap(faces: Faces, runs: List<Run>, maxW: Float, scale: Float = 1f): List<Line> {
        val lines = ArrayList<Line>()
        var cur = ArrayList<Piece>()
        var curW = 0f
        var curH = 0f
        var lastSize = 11f * scale
        fun flush(emptyH: Float) {
            lines.add(Line(cur, curW, if (cur.isEmpty()) emptyH else curH))
            cur = ArrayList(); curW = 0f; curH = 0f
        }
        val width = maxOf(maxW, 4f)
        for (r in runs) {
            val size = r.size * scale
            lastSize = size
            val face = faces.pick(r.bold, r.italic)
            val parts = r.text.split('\n')
            for ((pi, part) in parts.withIndex()) {
                if (pi > 0) flush(size * 1.25f)
                for (m in WORD.findAll(face.clean(part))) {
                    var w = m.value
                    while (w.isNotEmpty()) {
                        val ww = face.width(w, size)
                        if (ww <= width - curW) {
                            cur.add(Piece(w, face, size, r.rgb, ww)); curW += ww; curH = maxOf(curH, size * 1.25f); w = ""
                        } else if (cur.isNotEmpty()) {
                            flush(size * 1.25f)
                        } else {
                            var n = w.length
                            while (n > 1 && face.width(w.substring(0, n), size) > width) n--
                            val chunk = w.substring(0, n)
                            val cw = face.width(chunk, size)
                            cur.add(Piece(chunk, face, size, r.rgb, cw)); curW += cw; curH = maxOf(curH, size * 1.25f)
                            flush(size * 1.25f)
                            w = w.substring(n)
                        }
                    }
                }
            }
        }
        if (cur.isNotEmpty()) flush(lastSize * 1.25f)
        return lines
    }

    fun drawLine(cs: PDPageContentStream, line: Line, x: Float, baselineY: Float) {
        var cx = x
        for (p in line.pieces) {
            val t = p.text.trimEnd()
            if (t.isNotEmpty()) {
                cs.beginText()
                cs.setFont(p.face.font, p.size)
                cs.setNonStrokingColor((p.rgb shr 16) and 255, (p.rgb shr 8) and 255, p.rgb and 255)
                cs.setTextMatrix(Matrix.getTranslateInstance(cx, baselineY))
                cs.showText(t)
                cs.endText()
            }
            cx += p.width
        }
    }

    /** JPEG has no transparency, so paint pictures onto white first. */
    fun flatten(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(src, 0f, 0f, null) }
        src.recycle()
        return out
    }
}

/** Flowing document writer used by Word-to-PDF, Excel-to-PDF and Create PDF. */
class FlowWriter(val doc: PDDocument, val faces: Faces, val pageW: Float, val pageH: Float, val margin: Float) {
    private var cs: PDPageContentStream? = null
    private var y = 0f
    val contentW get() = pageW - 2 * margin

    private fun newPage() {
        cs?.close()
        val page = PDPage(PDRectangle(pageW, pageH))
        doc.addPage(page)
        cs = PDPageContentStream(doc, page)
        y = pageH - margin
    }

    private fun need(h: Float) { if (cs == null || y - h < margin) newPage() }

    fun pageBreak() { cs?.close(); cs = null }

    fun space(h: Float) { y -= h }

    /** align: 0 left, 1 center, 2 right */
    fun paragraph(runs: List<Run>, indent: Float = 0f, spaceAfter: Float = 6f, align: Int = 0) {
        val lines = Typeset.wrap(faces, runs, contentW - indent)
        for (ln in lines) {
            need(ln.height)
            val x = margin + indent + when (align) { 1 -> (contentW - indent - ln.width) / 2; 2 -> contentW - indent - ln.width; else -> 0f }
            Typeset.drawLine(cs!!, ln, x, y - ln.height * 0.8f)
            y -= ln.height
        }
        y -= spaceAfter
    }

    fun image(bmp0: Bitmap, wPt: Float, hPt: Float) {
        val k = minOf(1f, contentW / wPt, (pageH - 2 * margin) / hPt)
        val w = wPt * k
        val h = hPt * k
        need(h)
        val bmp = Typeset.flatten(bmp0)
        val img = JPEGFactory.createFromImage(doc, bmp, 0.85f)
        cs!!.drawImage(img, margin, y - h, w, h)
        y -= h + 6f
        bmp.recycle()
    }

    /** Draws a grid of cells. [widths] must add up to contentW (or null for equal columns). */
    fun table(rows: List<List<String>>, widths: FloatArray? = null, size: Float = 10f) {
        if (rows.isEmpty()) return
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val cw = widths ?: FloatArray(cols) { contentW / cols }
        val pad = 3f
        for (row in rows) {
            val cells = (0 until cols).map { c ->
                Typeset.wrap(faces, listOf(Run(row.getOrElse(c) { "" }, size = size)), cw[c] - 2 * pad)
            }
            val h = cells.maxOf { l -> l.sumOf { it.height.toDouble() }.toFloat() }.coerceAtLeast(size * 1.25f) + 2 * pad
            val hh = minOf(h, pageH - 2 * margin)
            need(hh)
            val c = cs!!
            c.setStrokingColor(130, 130, 130)
            c.setLineWidth(0.5f)
            var x = margin
            for (i in 0 until cols) {
                c.addRect(x, y - hh, cw[i], hh)
                c.stroke()
                var ty = y - pad
                for (ln in cells[i]) {
                    if (ty - ln.height < y - hh) break
                    Typeset.drawLine(c, ln, x + pad, ty - ln.height * 0.8f)
                    ty -= ln.height
                }
                x += cw[i]
            }
            y -= hh
        }
        y -= 8f
    }

    fun finish() { cs?.close(); cs = null }
}
