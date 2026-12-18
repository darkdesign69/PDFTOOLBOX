package com.pdftoolbox.app

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs

/** A word with its place on the page (points, origin top-left). */
class Word(val x: Float, val y: Float, val w: Float, val size: Float, val bold: Boolean, val italic: Boolean, val text: String)

/** One visual line: words closer than a column gap are merged into one cell. */
class LLine(val y: Float, val size: Float, val cells: List<Word>) {
    val x0 get() = cells.first().x
    val x1 get() = cells.last().x + cells.last().w
    val bold get() = cells.all { it.bold }
    val italic get() = cells.all { it.italic }
    val text get() = cells.joinToString("\t") { it.text }
}

/** A block of consecutive lines read as one paragraph. */
class LPara(val text: String, val x0: Float, val yTop: Float, val width: Float, val height: Float, val size: Float, val bold: Boolean, val italic: Boolean, val align: Int)

class PageText(val width: Float, val height: Float, val words: List<Word>)

object PdfLayout {
    private class Stripper : PDFTextStripper() {
        val words = ArrayList<Word>()
        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            if (textPositions.isEmpty() || text.isBlank()) return
            val a = textPositions.first(); val b = textPositions.last()
            val name = try { a.font?.name ?: "" } catch (e: Exception) { "" }
            val bold = name.contains("bold", true) || name.contains("black", true) || name.contains("heavy", true)
            val italic = name.contains("italic", true) || name.contains("oblique", true)
            words.add(Word(a.xDirAdj, a.yDirAdj, (b.xDirAdj + b.widthDirAdj - a.xDirAdj), a.fontSizeInPt, bold, italic, text.trim()))
        }
    }

    fun page(doc: PDDocument, index: Int): PageText {
        val st = Stripper()
        st.sortByPosition = true
        st.startPage = index + 1
        st.endPage = index + 1
        st.getText(doc)
        val g = geoOf(doc.getPage(index))
        return PageText(g.W, g.H, st.words)
    }

    fun lines(pt: PageText): List<LLine> {
        val sorted = pt.words.filter { it.size > 0f }.sortedBy { it.y }
        val groups = ArrayList<MutableList<Word>>()
        for (w in sorted) {
            val cur = groups.lastOrNull()
            if (cur != null && abs(cur[0].y - w.y) <= 0.5f * maxOf(w.size, cur[0].size)) cur.add(w) else groups.add(mutableListOf(w))
        }
        return groups.map { g ->
            val ws = g.sortedBy { it.x }
            val cells = ArrayList<Word>()
            var cur = ws[0]
            for (i in 1 until ws.size) {
                val w = ws[i]
                val gap = w.x - (cur.x + cur.w)
                if (gap > 0.9f * cur.size) {
                    cells.add(cur); cur = w
                } else {
                    cur = Word(cur.x, cur.y, (w.x + w.w) - cur.x, maxOf(cur.size, w.size), cur.bold && w.bold, cur.italic && w.italic, cur.text + " " + w.text)
                }
            }
            cells.add(cur)
            LLine(ws.minOf { it.y }, ws.maxOf { it.size }, cells)
        }
    }

    /** The most common line size: what "body text" looks like on this document. */
    fun bodySize(all: List<LLine>): Float {
        if (all.isEmpty()) return 11f
        val counts = HashMap<Int, Int>()
        all.forEach { l -> val k = Math.round(l.size); counts[k] = (counts[k] ?: 0) + l.text.length }
        return counts.maxByOrNull { it.value }!!.key.toFloat()
    }

    private val BULLET = Regex("""^(\u2022|\u25CF|\u25AA|-|\*|\d+[.)]|[a-zA-Z][.)])\s""")

    fun paragraphs(lines: List<LLine>, pageW: Float): List<LPara> {
        val out = ArrayList<LPara>()
        var text = StringBuilder(); var x0 = 0f; var x1 = 0f; var yTop = 0f; var lastY = 0f; var size = 0f
        var bold = false; var italic = false; var n = 0; var lastX0 = 0f
        fun flush() {
            if (n == 0) return
            val w = x1 - x0
            val center = (x0 + x1) / 2
            val align = if (abs(center - pageW / 2) < pageW * 0.03f && x0 > pageW * 0.12f) 1 else 0
            out.add(LPara(text.toString().trim(), x0, yTop, w, lastY + size * 0.3f - yTop, size, bold, italic, align))
            text = StringBuilder(); n = 0
        }
        for (l in lines) {
            val multi = l.cells.size > 1
            val joinable = n > 0 && !multi && !(l.text.length > 1 && BULLET.containsMatchIn(l.text)) &&
                (l.y - lastY) <= 1.7f * size && abs(l.size - size) < 1.5f && abs(l.x0 - lastX0) < 2.5f * size && !(text.endsWith("\t"))
            if (joinable) {
                text.append(' ').append(l.text)
                x0 = minOf(x0, l.x0); x1 = maxOf(x1, l.x1); lastY = l.y; lastX0 = l.x0
            } else {
                flush()
                text.append(l.text)
                x0 = l.x0; x1 = l.x1; yTop = l.y - l.size; lastY = l.y; size = l.size
                bold = l.bold; italic = l.italic; n = 1; lastX0 = l.x0
                if (multi) { flush(); text = StringBuilder() }
            }
        }
        flush()
        return out
    }
}
