package com.pdftoolbox.app

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Burns the editor's annotations into the PDF. Annotation coordinates are fractions of the upright page. */
object EditorOps {
    private fun rgb(c: Int) = Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)

    fun save(ctx: Context, p: Picked, anns: Map<Int, List<Ann>>, out: File, suffix: String): List<File> {
        check(anns.values.any { it.isNotEmpty() }) { "Nothing has been added yet." }
        return PDDocument.load(p.file).use { doc ->
            val faces = Faces(ctx, doc)
            for ((pageIdx, list) in anns) {
                if (list.isEmpty() || pageIdx >= doc.numberOfPages) continue
                val page = doc.getPage(pageIdx)
                val g = geoOf(page)
                val W = g.W; val H = g.H
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.transform(g.m)
                    for (a in list) {
                        // screen fractions (top-left origin) -> upright points (bottom-left origin)
                        fun px(fx: Float) = fx * W
                        fun py(fy: Float) = H - fy * H
                        when (a) {
                            is TextAnn -> {
                                val size = (a.size * W).coerceAtLeast(4f)
                                val (r, gg, b) = rgb(a.color)
                                cs.setNonStrokingColor(r, gg, b)
                                a.text.split('\n').forEachIndexed { i, line ->
                                    val t = faces.regular.clean(line)
                                    if (t.isBlank()) return@forEachIndexed
                                    cs.beginText()
                                    cs.setFont(faces.regular.font, size)
                                    cs.setTextMatrix(Matrix.getTranslateInstance(px(a.x), py(a.y) - size * 0.9f - i * size * 1.2f))
                                    cs.showText(t)
                                    cs.endText()
                                }
                            }
                            is StrokeAnn -> {
                                if (a.pts.size < 2) continue
                                val (r, gg, b) = rgb(a.color)
                                cs.saveGraphicsState()
                                if (a.highlight) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { setStrokingAlphaConstant(0.35f) })
                                cs.setStrokingColor(r, gg, b)
                                cs.setLineWidth((a.width * W).coerceAtLeast(0.5f))
                                cs.setLineCapStyle(if (a.highlight) 0 else 1)
                                cs.setLineJoinStyle(1)
                                cs.moveTo(px(a.pts[0].first), py(a.pts[0].second))
                                for (k in 1 until a.pts.size) cs.lineTo(px(a.pts[k].first), py(a.pts[k].second))
                                cs.stroke()
                                cs.restoreGraphicsState()
                            }
                            is ShapeAnn -> {
                                val x0 = px(a.x0); val y0 = py(a.y0); val x1 = px(a.x1); val y1 = py(a.y1)
                                val (r, gg, b) = rgb(a.color)
                                cs.setLineWidth((a.width * W).coerceAtLeast(0.5f))
                                cs.setLineCapStyle(1)
                                when (a.kind) {
                                    0 -> { cs.setStrokingColor(r, gg, b); cs.addRect(minOf(x0, x1), minOf(y0, y1), Math.abs(x1 - x0), Math.abs(y1 - y0)); cs.stroke() }
                                    4 -> { cs.setNonStrokingColor(255, 255, 255); cs.addRect(minOf(x0, x1), minOf(y0, y1), Math.abs(x1 - x0), Math.abs(y1 - y0)); cs.fill() }
                                    1 -> {
                                        cs.setStrokingColor(r, gg, b)
                                        val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
                                        val rx = Math.abs(x1 - x0) / 2; val ry = Math.abs(y1 - y0) / 2
                                        val k = 0.5522848f
                                        cs.moveTo(cx + rx, cy)
                                        cs.curveTo(cx + rx, cy + k * ry, cx + k * rx, cy + ry, cx, cy + ry)
                                        cs.curveTo(cx - k * rx, cy + ry, cx - rx, cy + k * ry, cx - rx, cy)
                                        cs.curveTo(cx - rx, cy - k * ry, cx - k * rx, cy - ry, cx, cy - ry)
                                        cs.curveTo(cx + k * rx, cy - ry, cx + rx, cy - k * ry, cx + rx, cy)
                                        cs.closePath(); cs.stroke()
                                    }
                                    else -> {
                                        cs.setStrokingColor(r, gg, b)
                                        cs.moveTo(x0, y0); cs.lineTo(x1, y1); cs.stroke()
                                        if (a.kind == 3) {
                                            val ang = atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                                            val head = (a.width * W * 4f).coerceAtLeast(8f)
                                            for (d in doubleArrayOf(2.6, -2.6)) {
                                                cs.moveTo(x1, y1)
                                                cs.lineTo(x1 + (head * cos(ang + d)).toFloat(), y1 + (head * sin(ang + d)).toFloat())
                                                cs.stroke()
                                            }
                                        }
                                    }
                                }
                            }
                            is ImgAnn -> {
                                val img = LosslessFactory.createFromImage(doc, a.bmp)
                                val w = a.w * W
                                val h = w * a.bmp.height / a.bmp.width
                                cs.drawImage(img, px(a.x), py(a.y) - h, w, h)
                            }
                        }
                    }
                }
            }
            val f = File(out, "${PdfOps.base(p)}_$suffix.pdf")
            doc.save(f)
            listOf(f)
        }
    }
}
