package com.pdftoolbox.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Live status line shown while a tool is running (safe to set from any thread). */
object Notice {
    var progress by mutableStateOf("")
    var note by mutableStateOf<String?>(null)
}

object Prefs {
    private lateinit var sp: SharedPreferences
    var theme by mutableIntStateOf(0)            // 0 system, 1 light, 2 dark
    var autoSave by mutableStateOf(true)         // keep every result in "My files"
    var imageQuality by mutableFloatStateOf(0.85f)
    var listView by mutableStateOf(false)

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        theme = sp.getInt("theme", 0)
        autoSave = sp.getBoolean("autoSave", true)
        imageQuality = sp.getFloat("imageQuality", 0.85f)
        listView = sp.getBoolean("listView", false)
    }

    fun save() {
        sp.edit().putInt("theme", theme).putBoolean("autoSave", autoSave)
            .putFloat("imageQuality", imageQuality).putBoolean("listView", listView).apply()
    }
}

object Library {
    fun dir(ctx: Context): File = File(ctx.filesDir, "library").apply { mkdirs() }

    fun add(ctx: Context, f: File): File {
        val dest = uniqueFile(dir(ctx), f.name)
        f.copyTo(dest, overwrite = false)
        return dest
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
}

fun uniqueFile(dir: File, name: String): File {
    var f = File(dir, name)
    val base = name.substringBeforeLast('.')
    val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
    var i = 1
    while (f.exists()) { f = File(dir, "$base ($i)$ext"); i++ }
    return f
}

fun sizeText(bytes: Long): String {
    val kb = bytes / 1024.0
    return if (kb < 1024) "%.0f KB".format(kb) else "%.1f MB".format(kb / 1024)
}

fun mimeOf(f: File): String = when (f.extension.lowercase()) {
    "pdf" -> "application/pdf"
    "zip" -> "application/zip"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "txt" -> "text/plain"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    else -> "application/octet-stream"
}

private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

fun isImageName(n: String): Boolean {
    val base = n.substringAfterLast('/').substringAfterLast('\\')
    if (n.startsWith("__MACOSX/") || base.startsWith("._") || base == ".DS_Store") return false
    return base.substringAfterLast('.', "").lowercase() in IMAGE_EXT
}

fun isZipName(n: String) = n.lowercase().endsWith(".zip")

/** "img2" sorts before "img10". */
fun compareNatural(x: String, y: String): Int {
    val a = x.lowercase(); val b = y.lowercase()
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]; val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var ei = i; while (ei < a.length && a[ei].isDigit()) ei++
            var ej = j; while (ej < b.length && b[ej].isDigit()) ej++
            val na = a.substring(i, ei).trimStart('0'); val nb = b.substring(j, ej).trimStart('0')
            if (na.length != nb.length) return na.length - nb.length
            val c = na.compareTo(nb)
            if (c != 0) return c
            i = ei; j = ej
        } else {
            if (ca != cb) return ca.compareTo(cb)
            i++; j++
        }
    }
    return (a.length - i) - (b.length - j)
}

object Io {
    fun freshOut(ctx: Context): File = File(ctx.cacheDir, "out").apply { deleteRecursively(); mkdirs() }

    fun displayName(ctx: Context, uri: Uri): String =
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    /** Copies a picked content:// file into the app cache so PDFBox and PdfRenderer can read it. */
    fun copyPicked(ctx: Context, uri: Uri): Picked {
        val name = displayName(ctx, uri)
        val dir = File(ctx.cacheDir, "in/${System.nanoTime()}").apply { mkdirs() }
        val f = File(dir, safeName(name))
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Could not open $name")
        input.use { i -> f.outputStream().use { i.copyTo(it) } }
        return Picked(name, f)
    }

    fun safeName(n: String): String {
        val s = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (s.isEmpty()) "file" else if (s.length > 100) s.takeLast(100) else s
    }

    /**
     * Turns the picked items into a flat list of image files: ZIPs are opened and every picture inside
     * (in natural name order) is written to the cache, one at a time, so big archives stay cheap.
     */
    fun expandImages(ctx: Context, inputs: List<Picked>): List<Picked> {
        val out = ArrayList<Picked>()
        val dir = File(ctx.cacheDir, "unz/${System.nanoTime()}").apply { mkdirs() }
        for (p in inputs) {
            if (!isZipName(p.name)) { out.add(p); continue }
            val found = ArrayList<Pair<String, File>>()
            var n = 0
            fun write(entryName: String, copy: (File) -> Unit) {
                val f = File(dir, "${n++}_${safeName(entryName)}")
                copy(f)
                found.add(entryName to f)
                Notice.progress = "Unpacking ${p.name}: ${found.size} images"
            }
            try {
                ZipFile(p.file).use { zf ->
                    for (e in zf.entries().toList()) {
                        if (e.isDirectory || !isImageName(e.name)) continue
                        write(e.name) { f -> zf.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } } }
                    }
                }
            } catch (e: java.util.zip.ZipException) {
                // odd archive without a usable index: read it as a stream instead
                found.clear()
                ZipInputStream(p.file.inputStream().buffered()).use { zin ->
                    while (true) {
                        val e = zin.nextEntry ?: break
                        if (e.isDirectory || !isImageName(e.name)) continue
                        write(e.name) { f -> f.outputStream().use { zin.copyTo(it) } }
                    }
                }
            }
            check(found.isNotEmpty()) { "No pictures found inside ${p.name}" }
            found.sortWith { a, b -> compareNatural(a.first, b.first) }
            found.forEach { out.add(Picked(it.first.substringAfterLast('/'), it.second)) }
        }
        return out
    }

    fun zip(files: List<File>, dest: File): File {
        ZipOutputStream(dest.outputStream().buffered()).use { zo ->
            val used = HashSet<String>()
            files.forEach { f ->
                var name = f.name; var k = 1
                while (!used.add(name)) { name = "${f.nameWithoutExtension} (${k++}).${f.extension}" }
                zo.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(zo) }
                zo.closeEntry()
            }
        }
        return dest
    }
}
