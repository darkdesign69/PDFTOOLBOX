package com.pdftoolbox.app

import android.content.Context
import android.graphics.pdf.PdfRenderer
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDOutputIntent
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Everything that reads text out of pictures. The models ship inside the app, so it works offline. */
object OcrOps {
    private const val OCR_SCALE = 2.2f

    fun recognizer(lang: OcrLang): TextRecognizer = when (lang) {
        OcrLang.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        OcrLang.DEVANAGARI -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        OcrLang.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        OcrLang.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        OcrLang.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    fun readPage(rec: TextRecognizer, r: PdfRenderer, index: Int): String {
        val (bmp, _) = PdfOps.renderScaled(r, index, OCR_SCALE)
        try {
            return Tasks.await(rec.process(InputImage.fromBitmap(bmp, 0))).text.trim()
        } finally { bmp.recycle() }
    }

    /** Text of every page; pages without a text layer are read with OCR. */
    fun pageTexts(p: Picked, lang: OcrLang): List<String> {
        val texts: Array<String>
        val blank = ArrayList<Int>()
        PDDocument.load(p.file).use { doc ->
            texts = Array(doc.numberOfPages) { "" }
            val st = PDFTextStripper()
            st.sortByPosition = true
            for (i in texts.indices) {
                st.startPage = i + 1; st.endPage = i + 1
                texts[i] = st.getText(doc).trim()
                if (texts[i].isEmpty()) blank.add(i)
            }
        }
        if (blank.isNotEmpty()) {
            val rec = recognizer(lang)
            try {
                PdfOps.withRenderer(p.file) { r ->
                    for (i in blank) {
                        Notice.progress = "Reading page ${i + 1} with OCR"
                        texts[i] = readPage(rec, r, i)
                    }
                }
            } finally { rec.close() }
        }
        return texts.toList()
    }

    fun extractText(p: Picked, lang: OcrLang, out: File): List<File> {
        val all = pageTexts(p, lang).joinToString("\n\n")
        check(all.isNotBlank()) { "No text could be found in this PDF." }
        return listOf(File(out, "${PdfOps.base(p)}.txt").also { it.writeText(all) })
    }

    /**
     * Scanned pages keep their look and get an invisible, selectable text layer.
     * Pages that already contain text are copied untouched.
     */
    fun ocrPdf(ctx: Context, p: Picked, lang: OcrLang, out: File): List<File> {
        val f = File(out, "${PdfOps.base(p)}_ocr.pdf")
        val rec = recognizer(lang)
        var found = 0; var scannedPages = 0
        try {
            PDDocument.load(p.file).use { src ->
                val st = PDFTextStripper()
                val hasText = BooleanArray(src.numberOfPages) { i ->
                    st.startPage = i + 1; st.endPage = i + 1
                    st.getText(src).isNotBlank()
                }
                PdfOps.withRenderer(p.file) { r ->
                    mixedDoc().use { dst ->
                        val faces = Faces(ctx, dst)
                        for (i in 0 until r.pageCount) {
                            Notice.progress = "Page ${i + 1} of ${r.pageCount}"
                            if (hasText[i]) { dst.importPage(src.getPage(i)); continue }
                            scannedPages++
                            val (bmp, k) = PdfOps.renderScaled(r, i, OCR_SCALE)
                            val (pw, ph) = r.openPage(i).use { it.width.toFloat() to it.height.toFloat() }
                            val text = Tasks.await(rec.process(InputImage.fromBitmap(bmp, 0)))
                            val page = PDPage(PDRectangle(pw, ph))
                            dst.addPage(page)
                            val img = JPEGFactory.createFromImage(dst, bmp, 0.8f)
                            PDPageContentStream(dst, page).use { cs ->
                                cs.drawImage(img, 0f, 0f, pw, ph)
                                for (block in text.textBlocks) for (line in block.lines) {
                                    val box = line.boundingBox ?: continue
                                    val txt = faces.regular.clean(line.text).trim()
                                    if (txt.isEmpty()) continue
                                    val hPt = box.height() / k
                                    val size = (hPt * 0.85f).coerceAtLeast(2f)
                                    val natural = faces.regular.width(txt, size)
                                    if (natural <= 0f) continue
                                    val tz = ((box.width() / k) / natural * 100f).coerceIn(10f, 500f)
                                    cs.beginText()
                                    cs.setFont(faces.regular.font, size)
                                    cs.appendRawCommands(String.format(Locale.US, "3 Tr\n%.2f Tz\n", tz))
                                    cs.setTextMatrix(Matrix.getTranslateInstance(box.left / k, ph - box.bottom / k + hPt * 0.2f))
                                    cs.showText(txt)
                                    cs.endText()
                                    found++
                                }
                            }
                            bmp.recycle()
                        }
                        dst.save(f)
                    }
                }
            }
        } finally { rec.close() }
        check(scannedPages > 0) { "Every page of this PDF already has selectable text, so OCR is not needed." }
        check(found > 0) { "No text was recognised. Is the scan sharp, and is the language right?" }
        Notice.note = "$found lines of text added to $scannedPages scanned page(s)."
        return listOf(f)
    }

    /**
     * PDF/A-1b style archive copy: every page is stored as a colour-managed picture with an invisible text
     * layer (so it stays searchable), plus an sRGB output intent and XMP metadata.
     * It has not been checked with an external validator such as veraPDF.
     */
    fun toPdfA(ctx: Context, p: Picked, out: File): List<File> {
        val f = File(out, "${PdfOps.base(p)}_pdfa.pdf")
        val now = Calendar.getInstance()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(now.time)
        val title = PdfOps.base(p).replace("&", "and").replace("<", "").replace(">", "")
        PDDocument.load(p.file).use { src ->
            PdfOps.withRenderer(p.file) { r ->
                mixedDoc().use { dst ->
                    val faces = Faces(ctx, dst)
                    for (i in 0 until r.pageCount) {
                        Notice.progress = "Page ${i + 1} of ${r.pageCount}"
                        val bmp = PdfOps.renderPage(r, i, 2f)
                        val (pw, ph) = r.openPage(i).use { it.width.toFloat() to it.height.toFloat() }
                        val words = try { PdfLayout.page(src, i).words } catch (e: Exception) { emptyList() }
                        val page = PDPage(PDRectangle(pw, ph))
                        dst.addPage(page)
                        val img = JPEGFactory.createFromImage(dst, bmp, 0.85f)
                        PDPageContentStream(dst, page).use { cs ->
                            cs.drawImage(img, 0f, 0f, pw, ph)
                            for (w in words) {
                                val txt = faces.regular.clean(w.text)
                                val size = w.size.coerceAtLeast(2f)
                                val nat = faces.regular.width(txt, size)
                                if (txt.isBlank() || nat <= 0f) continue
                                cs.beginText()
                                cs.setFont(faces.regular.font, size)
                                cs.appendRawCommands(String.format(Locale.US, "3 Tr\n%.2f Tz\n", (w.w / nat * 100f).coerceIn(10f, 500f)))
                                cs.setTextMatrix(Matrix.getTranslateInstance(w.x, ph - w.y))
                                cs.showText(txt)
                                cs.endText()
                            }
                        }
                        bmp.recycle()
                    }
                    dst.version = 1.4f
                    dst.documentInformation = PDDocumentInformation().apply {
                        this.title = title; producer = "PDF Toolbox"; creationDate = now; modificationDate = now
                    }
                    val xmp = """<?xpacket begin="${'\uFEFF'}" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
<rdf:Description rdf:about="" xmlns:pdfaid="http://www.aiim.org/pdfa/ns/id/" pdfaid:part="1" pdfaid:conformance="B"/>
<rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title><rdf:Alt><rdf:li xml:lang="x-default">$title</rdf:li></rdf:Alt></dc:title></rdf:Description>
<rdf:Description rdf:about="" xmlns:pdf="http://ns.adobe.com/pdf/1.3/" pdf:Producer="PDF Toolbox"/>
<rdf:Description rdf:about="" xmlns:xmp="http://ns.adobe.com/xap/1.0/" xmp:CreateDate="$iso" xmp:ModifyDate="$iso"/>
</rdf:RDF></x:xmpmeta>
<?xpacket end="w"?>"""
                    dst.documentCatalog.metadata = PDMetadata(dst, xmp.byteInputStream(Charsets.UTF_8))
                    ctx.applicationContext.assets.open("srgb.icc").use { icc ->
                        val oi = PDOutputIntent(dst, icc)
                        oi.info = "sRGB IEC61966-2.1"
                        oi.outputCondition = "sRGB IEC61966-2.1"
                        oi.outputConditionIdentifier = "sRGB IEC61966-2.1"
                        oi.registryName = "http://www.color.org"
                        dst.documentCatalog.addOutputIntent(oi)
                    }
                    dst.save(f)
                }
            }
        }
        Notice.note = "Pages are stored as pictures with a hidden text layer. For strict compliance, check the file with a PDF/A validator."
        return listOf(f)
    }
}
