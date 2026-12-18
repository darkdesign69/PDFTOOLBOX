package com.pdftoolbox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix as GMatrix
import android.media.ExifInterface
import android.os.Build
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File

object ImageOps {

    /** Decodes a picture at no more than ~[maxSide] px on its long side and applies its EXIF rotation. */
    fun decodeUpright(file: File, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "${file.name} is not a readable picture" }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxSide) sample *= 2
        var bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("${file.name} is not a readable picture")
        val big = maxOf(bmp.width, bmp.height)
        if (big > maxSide) {
            val k = maxSide.toFloat() / big
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val orientation = try { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } catch (e: Exception) { 1 }
        val m = GMatrix()
        when (orientation) {
            2 -> m.postScale(-1f, 1f)
            3 -> m.postRotate(180f)
            4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.postRotate(90f)
            7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            8 -> m.postRotate(270f)
            else -> return bmp
        }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated !== bmp) bmp.recycle()
        return rotated
    }

    private fun webpFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP

    private fun write(bmp: Bitmap, fmt: Bitmap.CompressFormat, quality: Int, f: File) {
        f.outputStream().buffered().use { check(bmp.compress(fmt, quality, it)) { "Could not save ${f.name}" } }
    }

    /** pageSize: 0 fit to picture, 1 A4, 2 Letter. orientation: 0 auto, 1 portrait, 2 landscape. margin: 0 none, 1 small, 2 big. */
    fun imagesToPdf(ctx: Context, inputs: List<Picked>, o: ImgPdfOptions, out: File): List<File> {
        require(inputs.isNotEmpty()) { "Pick at least one picture or ZIP" }
        val imgs = Io.expandImages(ctx, inputs)
        val name = if (inputs.size == 1) inputs[0].name.substringBeforeLast('.') else "images"
        val f = File(out, "$name.pdf")
        val skipped = ArrayList<String>()
        var pages = 0
        val margin = floatArrayOf(0f, 18f, 36f)[o.margin]
        mixedDoc().use { doc ->
            for ((i, img) in imgs.withIndex()) {
                Notice.progress = "Picture ${i + 1} of ${imgs.size}"
                val bmp: Bitmap = try {
                    Typeset.flatten(decodeUpright(img.file, 2500))
                } catch (e: Throwable) { skipped.add(img.name); continue }
                var pw: Float; var ph: Float
                val dx: Float; val dy: Float; val dw: Float; val dh: Float
                if (o.pageSize == 0) {
                    val k = 842f / maxOf(bmp.width, bmp.height)
                    dw = bmp.width * k; dh = bmp.height * k
                    pw = dw + 2 * margin; ph = dh + 2 * margin
                    dx = margin; dy = margin
                } else {
                    val (a, b) = if (o.pageSize == 1) 595.28f to 841.89f else 612f to 792f
                    val land = when (o.orientation) { 1 -> false; 2 -> true; else -> bmp.width > bmp.height }
                    pw = if (land) b else a; ph = if (land) a else b
                    val k = minOf((pw - 2 * margin) / bmp.width, (ph - 2 * margin) / bmp.height)
                    dw = bmp.width * k; dh = bmp.height * k
                    dx = (pw - dw) / 2; dy = (ph - dh) / 2
                }
                val page = PDPage(PDRectangle(pw, ph))
                doc.addPage(page)
                val pd = JPEGFactory.createFromImage(doc, bmp, o.quality)
                PDPageContentStream(doc, page).use { it.drawImage(pd, dx, dy, dw, dh) }
                bmp.recycle()
                pages++
            }
            check(pages > 0) { "None of the pictures could be read" }
            doc.save(f)
        }
        if (skipped.isNotEmpty()) Notice.note = "${skipped.size} file(s) could not be read and were skipped: ${skipped.take(3).joinToString()}"
        return listOf(f)
    }

    fun compress(ctx: Context, inputs: List<Picked>, quality: Float, maxSide: Int, webp: Boolean, out: File): List<File> {
        val imgs = Io.expandImages(ctx, inputs)
        require(imgs.isNotEmpty()) { "Pick at least one picture" }
        val outs = ArrayList<File>()
        var before = 0L; var after = 0L
        for ((i, img) in imgs.withIndex()) {
            Notice.progress = "Picture ${i + 1} of ${imgs.size}"
            val bmp = Typeset.flatten(decodeUpright(img.file, if (maxSide > 0) maxSide else 9000))
            val f = uniqueFile(out, "${img.name.substringBeforeLast('.')}_compressed.${if (webp) "webp" else "jpg"}")
            write(bmp, if (webp) webpFormat() else Bitmap.CompressFormat.JPEG, (quality * 100).toInt(), f)
            bmp.recycle()
            before += img.file.length(); after += f.length()
            outs.add(f)
        }
        Notice.note = "${sizeText(before)} → ${sizeText(after)}"
        return outs
    }

    fun toJpg(ctx: Context, inputs: List<Picked>, quality: Float, out: File): List<File> {
        val imgs = Io.expandImages(ctx, inputs)
        require(imgs.isNotEmpty()) { "Pick at least one picture" }
        return imgs.mapIndexed { i, img ->
            Notice.progress = "Picture ${i + 1} of ${imgs.size}"
            val bmp = Typeset.flatten(decodeUpright(img.file, 12000))
            val f = uniqueFile(out, "${img.name.substringBeforeLast('.')}.jpg")
            write(bmp, Bitmap.CompressFormat.JPEG, (quality * 100).toInt(), f)
            bmp.recycle()
            f
        }
    }

    /** format 0 = PNG, 1 = WebP (lossless-looking, high quality). */
    fun fromJpg(ctx: Context, inputs: List<Picked>, format: Int, out: File): List<File> {
        val imgs = Io.expandImages(ctx, inputs)
        require(imgs.isNotEmpty()) { "Pick at least one picture" }
        return imgs.mapIndexed { i, img ->
            Notice.progress = "Picture ${i + 1} of ${imgs.size}"
            val bmp = decodeUpright(img.file, 12000)
            val f = uniqueFile(out, "${img.name.substringBeforeLast('.')}.${if (format == 0) "png" else "webp"}")
            if (format == 0) write(bmp, Bitmap.CompressFormat.PNG, 100, f) else write(bmp, webpFormat(), 95, f)
            bmp.recycle()
            f
        }
    }

    /** mode 0 = percent, mode 1 = exact pixels (keepRatio uses the width and works out the height). */
    fun resize(ctx: Context, inputs: List<Picked>, mode: Int, percent: Float, w: Int, h: Int, keepRatio: Boolean, quality: Float, out: File): List<File> {
        val imgs = Io.expandImages(ctx, inputs)
        require(imgs.isNotEmpty()) { "Pick at least one picture" }
        if (mode == 0) require(percent in 5f..400f) { "Percentage must be between 5 and 400" }
        else require(w > 0 && (keepRatio || h > 0)) { "Enter the new width${if (keepRatio) "" else " and height"}" }
        return imgs.mapIndexed { i, img ->
            Notice.progress = "Picture ${i + 1} of ${imgs.size}"
            val src = decodeUpright(img.file, 12000)
            var nw: Int; var nh: Int
            if (mode == 0) { nw = (src.width * percent / 100f).toInt(); nh = (src.height * percent / 100f).toInt() }
            else if (keepRatio) { nw = w; nh = (src.height.toFloat() * w / src.width).toInt() }
            else { nw = w; nh = h }
            nw = nw.coerceAtLeast(1); nh = nh.coerceAtLeast(1)
            require(nw <= 12000 && nh <= 12000) { "The new size is too large (limit 12000 px)" }
            val bmp = Bitmap.createScaledBitmap(src, nw, nh, true)
            if (bmp !== src) src.recycle()
            val ext = img.name.substringAfterLast('.', "").lowercase()
            val f: File
            if (ext == "png") { f = uniqueFile(out, "${img.name.substringBeforeLast('.')}_resized.png"); write(bmp, Bitmap.CompressFormat.PNG, 100, f) }
            else if (ext == "webp") { f = uniqueFile(out, "${img.name.substringBeforeLast('.')}_resized.webp"); write(bmp, webpFormat(), 92, f) }
            else { f = uniqueFile(out, "${img.name.substringBeforeLast('.')}_resized.jpg"); write(Typeset.flatten(bmp), Bitmap.CompressFormat.JPEG, (quality * 100).toInt(), f) }
            f
        }
    }
}
