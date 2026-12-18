package com.pdftoolbox.app

import android.graphics.Bitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import java.io.File

class Picked(val name: String, val file: File)

enum class Cat(val label: String, val tint: Color) {
    ORGANIZE("Organize", Color(0xFFFF9E6D)),
    OPTIMIZE("Optimize", Color(0xFF8FD16B)),
    TO_PDF("To PDF", Color(0xFF6FB6FF)),
    FROM_PDF("From PDF", Color(0xFFB69CFF)),
    EDIT("Edit", Color(0xFFFF8FB7)),
    SECURITY("Security", Color(0xFFFFD060)),
    IMAGE("Images", Color(0xFF4FD6D0)),
}

/** What a tool needs the person to pick first. */
enum class Input { PDFS, PDF, IMAGES, WORD, EXCEL, POWERPOINT, NONE }

enum class Tool(
    val title: String,
    val desc: String,
    val cat: Cat,
    val icon: ImageVector,
    val input: Input,
    val runLabel: String,
) {
    MERGE("Merge PDF", "Combine several PDF files into one, in the order you want.", Cat.ORGANIZE, Icons.Filled.CallMerge, Input.PDFS, "Merge PDF"),
    SPLIT("Split PDF", "Separate one page or a set of pages into independent PDF files.", Cat.ORGANIZE, Icons.Filled.CallSplit, Input.PDF, "Split PDF"),
    COMPRESS("Compress PDF", "Reduce the file size while keeping the best possible quality.", Cat.OPTIMIZE, Icons.Filled.Compress, Input.PDF, "Compress PDF"),
    CROP("Crop PDF", "Trim the margins of every page, or only the pages you choose.", Cat.EDIT, Icons.Filled.Crop, Input.PDF, "Crop PDF"),
    PDF2WORD("PDF to Word", "Turn a PDF into an editable DOCX document.", Cat.FROM_PDF, Icons.Filled.Description, Input.PDF, "Convert to Word"),
    PDF2PPT("PDF to PowerPoint", "Turn a PDF into PPTX slides, one slide per page.", Cat.FROM_PDF, Icons.Filled.Slideshow, Input.PDF, "Convert to PowerPoint"),
    PDF2EXCEL("PDF to Excel", "Pull the text and tables of a PDF into an XLSX spreadsheet.", Cat.FROM_PDF, Icons.Filled.TableChart, Input.PDF, "Convert to Excel"),
    WORD2PDF("Word to PDF", "Convert DOCX files to PDF for easy reading and sharing.", Cat.TO_PDF, Icons.Filled.Description, Input.WORD, "Convert to PDF"),
    PPT2PDF("PowerPoint to PDF", "Convert PPTX slideshows to PDF for easy viewing and sharing.", Cat.TO_PDF, Icons.Filled.Slideshow, Input.POWERPOINT, "Convert to PDF"),
    EXCEL2PDF("Excel to PDF", "Convert XLSX spreadsheets to PDF for easy reading and sharing.", Cat.TO_PDF, Icons.Filled.TableChart, Input.EXCEL, "Convert to PDF"),
    EDIT("Edit PDF", "Add text, drawings, shapes, images and highlights to a PDF.", Cat.EDIT, Icons.Filled.Edit, Input.PDF, "Open editor"),
    IMG2PDF("Image to PDF", "Turn photos or a ZIP full of images into one PDF.", Cat.TO_PDF, Icons.Filled.Image, Input.IMAGES, "Create PDF"),
    PDF2JPG("PDF to JPG", "Convert each PDF page to a JPG image or extract all images inside.", Cat.FROM_PDF, Icons.Filled.Photo, Input.PDF, "Convert to JPG"),
    SIGN("Sign PDF", "Draw your signature and place it anywhere on the document.", Cat.SECURITY, Icons.Filled.Gesture, Input.PDF, "Open signer"),
    WATERMARK("Watermark", "Stamp text or an image over your PDF and set its position and style.", Cat.EDIT, Icons.Filled.Opacity, Input.PDF, "Add watermark"),
    ROTATE("Rotate PDF", "Rotate the pages in a PDF, all at once or only some.", Cat.EDIT, Icons.Filled.RotateRight, Input.PDF, "Rotate PDF"),
    UNLOCK("Unlock PDF", "Remove the password and restrictions from a PDF.", Cat.SECURITY, Icons.Filled.LockOpen, Input.PDF, "Unlock PDF"),
    PROTECT("Protect PDF", "Lock a PDF with a password and choose what others may do.", Cat.SECURITY, Icons.Filled.Lock, Input.PDF, "Protect PDF"),
    ORGANIZE("Organize PDF", "Reorder, rotate, delete, duplicate or add pages.", Cat.ORGANIZE, Icons.Filled.ViewModule, Input.PDF, "Open pages"),
    PDFA("PDF to PDF/A", "Convert a PDF to PDF/A for archiving and long-term preservation.", Cat.TO_PDF, Icons.Filled.Archive, Input.PDF, "Convert to PDF/A"),
    OCR("OCR PDF", "Turn scanned PDF pages into searchable, selectable text.", Cat.OPTIMIZE, Icons.Filled.DocumentScanner, Input.PDF, "Run OCR"),
    CREATE("Create PDF", "Write a new PDF from scratch, with text and pictures.", Cat.ORGANIZE, Icons.Filled.NoteAdd, Input.NONE, "Create PDF"),
    REPAIR("Repair PDF", "Repair corrupted PDF files and recover the data from damaged ones.", Cat.OPTIMIZE, Icons.Filled.Build, Input.PDF, "Repair PDF"),
    PAGENUM("Page Numbers", "Add page numbers to your PDF and set their position and style.", Cat.EDIT, Icons.Filled.FormatListNumbered, Input.PDF, "Add page numbers"),
    EXTRACT("Extract TXT", "Save the text of a PDF as a plain text file. Scanned pages are read with OCR.", Cat.ORGANIZE, Icons.Filled.TextFields, Input.PDF, "Extract text"),
    IMG_COMPRESS("Compress image", "Make photos smaller while keeping them sharp.", Cat.IMAGE, Icons.Filled.Compress, Input.IMAGES, "Compress images"),
    IMG_TO_JPG("Convert to JPG", "Convert PNG, WebP, BMP, GIF and other pictures to JPG.", Cat.IMAGE, Icons.Filled.Image, Input.IMAGES, "Convert to JPG"),
    IMG_FROM_JPG("Convert from JPG", "Convert JPG pictures to PNG or WebP.", Cat.IMAGE, Icons.Filled.Photo, Input.IMAGES, "Convert images"),
    IMG_RESIZE("Resize image", "Change the size of pictures by percentage or exact pixels.", Cat.IMAGE, Icons.Filled.PhotoSizeSelectLarge, Input.IMAGES, "Resize images"),
}

// ---------------- page editor model ----------------
// Coordinates are fractions (0..1) of the page as it looks on screen (upright, origin top-left).
// Sizes are fractions of the page width.
sealed class Ann
class TextAnn(var text: String, var x: Float, var y: Float, var size: Float, var color: Int) : Ann()
class StrokeAnn(val pts: MutableList<Pair<Float, Float>>, val color: Int, val width: Float, val highlight: Boolean) : Ann()
/** kind: 0 rectangle, 1 ellipse, 2 line, 3 arrow, 4 whiteout (filled white box) */
class ShapeAnn(val kind: Int, var x0: Float, var y0: Float, var x1: Float, var y1: Float, val color: Int, val width: Float) : Ann()
class ImgAnn(val bmp: Bitmap, var x: Float, var y: Float, var w: Float) : Ann()

/** One page in the Organize screen. src < 0 means a blank page. */
class PageItem(val id: Long, val src: Int, val index: Int, val rot: Int)

class WmOptions(
    val text: String,
    val image: Picked?,
    val fontPt: Float,
    val imgPct: Float,
    val opacity: Float,
    val rotation: Int,
    val color: Int,
    val posX: Int,
    val posY: Int,
    val pages: String,
)

class PnOptions(
    val posX: Int,
    val posY: Int,
    val format: Int,
    val start: Int,
    val size: Float,
    val skipFirst: Boolean,
    val color: Int,
    val pages: String,
)

class ImgPdfOptions(val pageSize: Int, val orientation: Int, val margin: Int, val quality: Float)

class ProtectOptions(val userPw: String, val ownerPw: String, val allowPrint: Boolean, val allowCopy: Boolean, val allowModify: Boolean)

enum class OcrLang(val label: String) {
    LATIN("Latin (English, Spanish, French…)"),
    DEVANAGARI("Devanagari (Hindi, Marathi…)"),
    CHINESE("Chinese"),
    JAPANESE("Japanese"),
    KOREAN("Korean"),
}
