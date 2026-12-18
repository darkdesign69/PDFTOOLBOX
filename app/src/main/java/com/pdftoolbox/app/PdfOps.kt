package com.pdftoolbox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Maps the upright on-screen page (origin bottom-left, y up) to PDF user space, whatever the page's /Rotate is. */
class Geo(val W: Float, val H: Float, val m: Matrix)

fun geoOf(page: PDPage): Geo {
    val b = page.cropBox
    val w = b.width; val h = b.height; val x = b.lowerLeftX; val y = b.lowerLeftY
    return when (((page.rotation % 360) + 360) % 360) {
        90 -> Geo(h, w, Matrix(0f, 1f, -1f, 0f, x + w, y))
        180 -> Geo(w, h, Matrix(-1f, 0f, 0f, -1f, x + w, y + h))
        270 -> Geo(h, w, Matrix(0f, -1f, 1f, 0f, x, y + h))
        else -> Geo(w, h, Matrix(1f, 0f, 0f, 1f, x, y))
    }
}

fun mixedDoc(): PDDocument = PDDocument(MemoryUsageSetting.setupMixed(32L * 1024 * 1024))

object PdfOps {

    fun base(p: Picked) = p.name.substringBeforeLast('.')

    // ---------------------------------------------------------------- organise

    fun merge(inputs: List<Picked>, out: File): List<File> {
        require(inputs.size >= 2) { "Pick at least two PDFs" }
        val dest = File(out, "merged.pdf")
        PDFMergerUtility().apply {
            inputs.forEach { addSource(it.file) }
            destinationFileName = dest.path
            mergeDocuments(MemoryUsageSetting.setupMixed(32L * 1024 * 1024))
        }
        return listOf(dest)
    }

    /** mode 0 = ranges (each comma part is a file), 1 = every page, 2 = every [everyN] pages. */
    fun split(p: Picked, mode: Int, spec: String, everyN: Int, out: File): List<File> =
        PDDocument.load(p.file).use { src ->
            val n = src.numberOfPages
            val groups: List<List<Int>> = when (mode) {
                1 -> (1..n).map { listOf(it) }
                2 -> {
                    require(everyN >= 1) { "Pages per file must be at least 1" }
                    (1..n).chunked(everyN)
                }
                else -> {
                    require(spec.isNotBlank()) { "Type the ranges, for example 1-3,4-6" }
                    parseGroups(spec, n)
                }
            }
            require(groups.isNotEmpty()) { "Nothing to split" }
            groups.mapIndexed { i, pages ->
                Notice.progress = "File ${i + 1} of ${groups.size}"
                File(out, "${base(p)}_part${i + 1}.pdf").also { f ->
                    PDDocument().use { dst ->
                        pages.forEach { dst.importPage(src.getPage(it - 1)) }
                        dst.save(f)
                    }
                }
            }
        }

    /** The new document is exactly [items], in order; sources are opened once each. */
    fun organize(sources: List<Picked>, items: List<PageItem>, out: File): List<File> {
        require(items.isNotEmpty()) { "There are no pages left" }
        val docs = sources.map { PDDocument.load(it.file) }
        try {
            val f = File(out, "${base(sources[0])}_organized.pdf")
            PDDocument().use { dst ->
                val ref = docs.firstOrNull()?.takeIf { it.numberOfPages > 0 }?.getPage(0)?.mediaBox
                for (item in items) {
                    if (item.src < 0) {
                        dst.addPage(PDPage(PDRectangle(ref?.width ?: 595f, ref?.height ?: 842f)))
                    } else {
                        val pg = dst.importPage(docs[item.src].getPage(item.index))
                        if (item.rot != 0) pg.rotation = (((pg.rotation + item.rot) % 360) + 360) % 360
                    }
                }
                dst.save(f)
            }
            return listOf(f)
        } finally {
            docs.forEach { try { it.close() } catch (_: Exception) {} }
        }
    }

    fun create(ctx: Context, text: String, fontPt: Float, pageSize: Int, images: List<Picked>, out: File): List<File> {
        require(text.isNotBlank() || images.isNotEmpty()) { "Type some text or add a picture" }
        val (pw, ph) = if (pageSize == 1) 612f to 792f else 595.28f to 841.89f
        val f = File(out, "document.pdf")
        mixedDoc().use { doc ->
            val w = FlowWriter(doc, Faces(ctx, doc), pw, ph, 54f)
            if (text.isNotBlank()) {
                text.split(Regex("\n\\s*\n")).forEach { para ->
                    w.paragraph(listOf(Run(para.trim('\n'), size = fontPt)), spaceAfter = fontPt * 0.6f)
                }
            }
            for ((i, img) in images.withIndex()) {
                Notice.progress = "Picture ${i + 1} of ${images.size}"
                val bmp = ImageOps.decodeUpright(img.file, 2200)
                w.image(bmp, bmp.width * 0.5f, bmp.height * 0.5f)
            }
            w.finish()
            if (doc.numberOfPages == 0) doc.addPage(PDPage(PDRectangle(pw, ph)))
            doc.save(f)
        }
        return listOf(f)
    }

    // ---------------------------------------------------------------- edit-like

    fun rotate(p: Picked, degrees: Int, spec: String, out: File): List<File> =
        PDDocument.load(p.file).use { doc ->
            parsePages(spec, doc.numberOfPages).distinct().forEach {
                val page = doc.getPage(it - 1)
                page.rotation = (((page.rotation + degrees) % 360) + 360) % 360
            }
            val f = File(out, "${base(p)}_rotated.pdf")
            doc.save(f)
            listOf(f)
        }

    /** Margins are percentages of the page as it looks on screen. */
    fun crop(p: Picked, l: Float, t: Float, r: Float, b: Float, spec: String, out: File): List<File> {
        require(l > 0f || t > 0f || r > 0f || b > 0f) { "Set at least one margin" }
        require(l + r < 90f && t + b < 90f) { "Those margins would cut away the whole page" }
        return PDDocument.load(p.file).use { doc ->
            for (n in parsePages(spec, doc.numberOfPages).distinct()) {
                val page = doc.getPage(n - 1)
                val bx = page.cropBox
                val rot = ((page.rotation % 360) + 360) % 360
                // visual sides -> sides of the unrotated box: left, top, right, bottom
                val (bl, bt, br, bb) = when (rot) {
                    90 -> listOf(t, r, b, l)
                    180 -> listOf(r, b, l, t)
                    270 -> listOf(b, l, t, r)
                    else -> listOf(l, t, r, b)
                }
                val w = bx.width; val h = bx.height
                val nb = PDRectangle(
                    bx.lowerLeftX + w * bl / 100f, bx.lowerLeftY + h * bb / 100f,
                    w * (1f - (bl + br) / 100f), h * (1f - (bt + bb) / 100f),
                )
                page.cropBox = nb
                page.mediaBox = nb
            }
            val f = File(out, "${base(p)}_cropped.pdf")
            doc.save(f)
            listOf(f)
        }
    }

    fun watermark(ctx: Context, p: Picked, o: WmOptions, out: File): List<File> {
        require(o.text.isNotBlank() || o.image != null) { "Type the watermark text or choose a picture" }
        return PDDocument.load(p.file).use { doc ->
            val face = Faces(ctx, doc).bold
            val clean = face.clean(o.text.trim())
            val img: PDImageXObject? = o.image?.let {
                LosslessFactory.createFromImage(doc, ImageOps.decodeUpright(it.file, 1600))
            }
            val gs = PDExtendedGraphicsState().apply {
                setNonStrokingAlphaConstant(o.opacity)
                setStrokingAlphaConstant(o.opacity)
            }
            val theta = Math.toRadians(o.rotation.toDouble())
            val c = abs(cos(theta)).toFloat(); val s = abs(sin(theta)).toFloat()
            for (n in parsePages(o.pages, doc.numberOfPages).distinct()) {
                val page = doc.getPage(n - 1)
                val g = geoOf(page)
                val cx = g.W * (0.15f + 0.35f * o.posX)
                val cy = g.H * (0.85f - 0.35f * o.posY)
                // longest length along the rotated direction that still fits on the page
                val room = 0.88f * minOf(if (c > 0.01f) g.W / c else Float.MAX_VALUE, if (s > 0.01f) g.H / s else Float.MAX_VALUE)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.transform(g.m)
                    cs.setGraphicsStateParameters(gs)
                    cs.saveGraphicsState()
                    cs.transform(Matrix.getTranslateInstance(cx, cy))
                    cs.transform(Matrix.getRotateInstance(theta, 0f, 0f))
                    if (img != null) {
                        val w = minOf(g.W * o.imgPct / 100f, room)
                        val h = w * img.height / img.width
                        cs.drawImage(img, -w / 2, -h / 2, w, h)
                    } else {
                        val unit = face.width(clean, 1f)
                        val size = minOf(o.fontPt, room / unit)
                        cs.beginText()
                        cs.setFont(face.font, size)
                        cs.setNonStrokingColor((o.color shr 16) and 255, (o.color shr 8) and 255, o.color and 255)
                        cs.setTextMatrix(Matrix.getTranslateInstance(-unit * size / 2, -size * 0.35f))
                        cs.showText(clean)
                        cs.endText()
                    }
                    cs.restoreGraphicsState()
                }
            }
            val f = File(out, "${base(p)}_watermarked.pdf")
            doc.save(f)
            listOf(f)
        }
    }

    fun pageNumbers(ctx: Context, p: Picked, o: PnOptions, out: File): List<File> =
        PDDocument.load(p.file).use { doc ->
            val face = Faces(ctx, doc).regular
            val total = doc.numberOfPages
            val last = total + o.start - 1
            val chosen = parsePages(o.pages, total).toSet()
            for (i in 0 until total) {
                if ((i + 1) !in chosen || (o.skipFirst && i == 0)) continue
                val n = i + o.start
                val label = face.clean(
                    when (o.format) { 0 -> "$n"; 1 -> "Page $n"; 2 -> "$n / $last"; else -> "Page $n of $last" },
                )
                val page = doc.getPage(i)
                val g = geoOf(page)
                val w = face.width(label, o.size)
                val x = when (o.posX) { 0 -> 28f; 1 -> (g.W - w) / 2; else -> g.W - 28f - w }
                val y = if (o.posY == 0) 24f else g.H - 24f - o.size
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.transform(g.m)
                    cs.beginText()
                    cs.setFont(face.font, o.size)
                    cs.setNonStrokingColor((o.color shr 16) and 255, (o.color shr 8) and 255, o.color and 255)
                    cs.setTextMatrix(Matrix.getTranslateInstance(x, y))
                    cs.showText(label)
                    cs.endText()
                }
            }
            val f = File(out, "${base(p)}_numbered.pdf")
            doc.save(f)
            listOf(f)
        }

    // ---------------------------------------------------------------- optimise

    /**
     * level 0 = light, 1 = recommended, 2 = extreme.
     * Normal mode shrinks the pictures inside the PDF and keeps text selectable.
     * [flatten] rebuilds every page as a picture: smallest result, but the text can no longer be selected.
     */
    fun compress(p: Picked, level: Int, flatten: Boolean, out: File): List<File> {
        val f = File(out, "${base(p)}_compressed.pdf")
        if (flatten) {
            val scale = floatArrayOf(2.0f, 1.4f, 1.0f)[level]
            val quality = floatArrayOf(0.8f, 0.6f, 0.4f)[level]
            withRenderer(p.file) { r ->
                mixedDoc().use { doc ->
                    for (i in 0 until r.pageCount) {
                        Notice.progress = "Page ${i + 1} of ${r.pageCount}"
                        val bmp = renderPage(r, i, scale)
                        val (pw, ph) = r.openPage(i).use { it.width.toFloat() to it.height.toFloat() }
                        val page = PDPage(PDRectangle(pw, ph))
                        doc.addPage(page)
                        val img = JPEGFactory.createFromImage(doc, bmp, quality)
                        PDPageContentStream(doc, page).use { it.drawImage(img, 0f, 0f, pw, ph) }
                        bmp.recycle()
                    }
                    doc.save(f)
                }
            }
        } else {
            val maxSide = intArrayOf(2400, 1600, 1100)[level]
            val quality = floatArrayOf(0.80f, 0.60f, 0.40f)[level]
            PDDocument.load(p.file).use { doc ->
                val cache = IdentityHashMap<Any, PDImageXObject>()
                var done = 0
                for ((i, page) in doc.pages.withIndex()) {
                    Notice.progress = "Page ${i + 1} of ${doc.numberOfPages}"
                    val res = page.resources ?: continue
                    done += recompress(doc, res, maxSide, quality, cache, 0)
                }
                doc.save(f)
            }
        }
        if (f.length() >= p.file.length()) {
            f.delete()
            throw IllegalStateException(
                if (flatten) "This PDF is already small, so compressing it would not help."
                else "This PDF has nothing large to shrink (no big pictures). Try \"Flatten pages\" for a smaller file, though its text will no longer be selectable.",
            )
        }
        Notice.note = "${sizeText(p.file.length())} → ${sizeText(f.length())}"
        return listOf(f)
    }

    private fun recompress(
        doc: PDDocument, res: PDResources, maxSide: Int, quality: Float,
        cache: IdentityHashMap<Any, PDImageXObject>, depth: Int,
    ): Int {
        var n = 0
        for (name in res.xObjectNames.toList()) {
            val xo = try { res.getXObject(name) } catch (e: Exception) { continue }
            if (xo is PDImageXObject) {
                val key = xo.cosObject
                val known = cache[key]
                if (known != null) { res.put(name, known); continue }
                val dict = xo.cosObject
                if (xo.isStencil || dict.containsKey(COSName.SMASK) || dict.containsKey(COSName.MASK)) continue
                if (dict.getInt(COSName.LENGTH, 0) < 60_000 || xo.width * xo.height < 90_000) continue
                try {
                    var bmp = xo.image
                    val longest = maxOf(bmp.width, bmp.height)
                    if (longest > maxSide) {
                        val k = maxSide.toFloat() / longest
                        val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
                        bmp.recycle(); bmp = scaled
                    }
                    bmp = Typeset.flatten(bmp)
                    val repl = JPEGFactory.createFromImage(doc, bmp, quality)
                    bmp.recycle()
                    cache[key] = repl
                    res.put(name, repl)
                    n++
                } catch (e: Exception) { /* leave this picture as it was */ }
            } else if (xo is PDFormXObject && depth < 3) {
                xo.resources?.let { n += recompress(doc, it, maxSide, quality, cache, depth + 1) }
            }
        }
        return n
    }

    fun repair(p: Picked, out: File): List<File> {
        val f = File(out, "${base(p)}_repaired.pdf")
        fun tryLoad(file: File): PDDocument? = try { PDDocument.load(file) } catch (e: InvalidPasswordException) { throw e } catch (e: Throwable) { null }
        var doc = tryLoad(p.file)
        if (doc == null) {
            // cut junk in front of the header and after the last end-of-file marker
            val b = p.file.readBytes()
            val start = indexOf(b, "%PDF-".toByteArray(), 0, false)
            if (start >= 0) {
                val endMark = indexOf(b, "%%EOF".toByteArray(), 0, true)
                val end = if (endMark > start) endMark + 5 else b.size
                val tmp = File(p.file.parentFile, "trimmed.pdf")
                tmp.writeBytes(b.copyOfRange(start, end))
                doc = tryLoad(tmp)
            }
        }
        checkNotNull(doc) { "This file is too damaged to read. No PDF structure could be found." }
        doc.use { src ->
            var rebuilt = false
            try {
                src.save(f)
                rebuilt = PDDocument.load(f).use { it.numberOfPages > 0 }
            } catch (e: Throwable) { rebuilt = false }
            if (rebuilt) {
                Notice.note = "The file structure was rebuilt."
            } else {
                f.delete()
                var ok = 0; var bad = 0
                mixedDoc().use { dst ->
                    val total = try { src.numberOfPages } catch (e: Throwable) { 0 }
                    for (i in 0 until total) {
                        try { dst.importPage(src.getPage(i)); ok++ } catch (e: Throwable) { bad++ }
                    }
                    check(ok > 0) { "No readable pages were found in this file." }
                    dst.save(f)
                }
                Notice.note = if (bad == 0) "All $ok pages were recovered." else "$ok pages recovered, $bad could not be read."
            }
        }
        return listOf(f)
    }

    private fun indexOf(b: ByteArray, pat: ByteArray, from: Int, last: Boolean): Int {
        fun at(i: Int): Boolean { for (k in pat.indices) if (b[i + k] != pat[k]) return false; return true }
        if (b.size < pat.size) return -1
        return if (last) { var i = b.size - pat.size; while (i >= from) { if (at(i)) return i; i-- }; -1 }
        else { var i = from; while (i <= b.size - pat.size) { if (at(i)) return i; i++ }; -1 }
    }

    // ---------------------------------------------------------------- security

    fun protect(p: Picked, o: ProtectOptions, out: File): List<File> {
        require(o.userPw.isNotEmpty() || o.ownerPw.isNotEmpty()) { "Choose a password" }
        return PDDocument.load(p.file).use { doc ->
            val ap = AccessPermission().apply {
                setCanPrint(o.allowPrint)
                setCanExtractContent(o.allowCopy)
                setCanModify(o.allowModify)
            }
            val owner = o.ownerPw.ifEmpty { UUID.randomUUID().toString() }
            val policy = StandardProtectionPolicy(owner, o.userPw, ap)
            policy.setEncryptionKeyLength(128)
            doc.protect(policy)
            val f = File(out, "${base(p)}_protected.pdf")
            doc.save(f)
            listOf(f)
        }
    }

    fun unlock(p: Picked, password: String, out: File): List<File> =
        PDDocument.load(p.file, password).use { doc ->
            check(doc.isEncrypted) { "This PDF has no password or restrictions." }
            doc.setAllSecurityToBeRemoved(true)
            val f = File(out, "${base(p)}_unlocked.pdf")
            doc.save(f)
            listOf(f)
        }

    // ---------------------------------------------------------------- convert from PDF

    /** mode 0: every page as a picture; mode 1: the pictures embedded in the PDF. */
    fun toJpg(p: Picked, mode: Int, high: Boolean, spec: String, quality: Float, out: File): List<File> {
        val files = ArrayList<File>()
        if (mode == 0) {
            withRenderer(p.file) { r ->
                val pages = parsePages(spec, r.pageCount).distinct()
                for ((k, n) in pages.withIndex()) {
                    Notice.progress = "Page ${k + 1} of ${pages.size}"
                    val bmp = renderPage(r, n - 1, if (high) 3f else 2f)
                    val f = File(out, "${base(p)}_page$n.jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, (quality * 100).toInt(), it) }
                    bmp.recycle()
                    files.add(f)
                }
            }
        } else {
            PDDocument.load(p.file).use { doc ->
                val seen = IdentityHashMap<Any, Boolean>()
                var k = 0
                for ((i, page) in doc.pages.withIndex()) {
                    Notice.progress = "Page ${i + 1} of ${doc.numberOfPages}"
                    val res = page.resources ?: continue
                    collectImages(res, 0) { xo ->
                        if (seen.put(xo.cosObject, true) == null && xo.width >= 16 && xo.height >= 16) {
                            try {
                                val bmp = xo.image
                                val png = bmp.hasAlpha()
                                val f = File(out, "${base(p)}_p${i + 1}_img${++k}.${if (png) "png" else "jpg"}")
                                f.outputStream().use {
                                    if (png) bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                                    else bmp.compress(Bitmap.CompressFormat.JPEG, (quality * 100).toInt(), it)
                                }
                                bmp.recycle()
                                files.add(f)
                            } catch (e: Exception) { /* undecodable picture: skip it */ }
                        }
                    }
                }
            }
            check(files.isNotEmpty()) { "No pictures were found inside this PDF." }
        }
        return files
    }

    private fun collectImages(res: PDResources, depth: Int, onImage: (PDImageXObject) -> Unit) {
        for (name in res.xObjectNames.toList()) {
            val xo = try { res.getXObject(name) } catch (e: Exception) { continue }
            if (xo is PDImageXObject) onImage(xo)
            else if (xo is PDFormXObject && depth < 3) xo.resources?.let { collectImages(it, depth + 1, onImage) }
        }
    }

    // ---------------------------------------------------------------- rendering helpers

    fun <T> withRenderer(file: File, block: (PdfRenderer) -> T): T =
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd -> PdfRenderer(pfd).use(block) }
        } catch (e: SecurityException) {
            throw IllegalStateException("This PDF is password protected. Unlock it first.")
        }

    /** Returns the picture and the scale that was really used (big pages are capped to keep memory sane). */
    fun renderScaled(r: PdfRenderer, index: Int, scale: Float, maxSide: Float = 3000f): Pair<Bitmap, Float> =
        r.openPage(index).use { pg ->
            var s = scale
            val longest = maxOf(pg.width, pg.height) * s
            if (longest > maxSide) s *= maxSide / longest
            val bmp = Bitmap.createBitmap((pg.width * s).toInt().coerceAtLeast(1), (pg.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp to s
        }

    fun renderPage(r: PdfRenderer, index: Int, scale: Float): Bitmap = renderScaled(r, index, scale).first

    fun pageCount(file: File): Int = try { withRenderer(file) { it.pageCount } } catch (e: Throwable) { 0 }
}
