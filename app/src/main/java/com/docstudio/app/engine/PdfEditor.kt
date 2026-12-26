package com.docstudio.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.tom_roush.harmony.awt.geom.AffineTransform
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.IdentityHashMap
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The PDF needs a password, or the given one is wrong. */
class PdfPasswordException : IOException()

/** The PDF opens without a password, but its owner does not allow changes. */
class PdfRestrictedException : IOException()

/** A page of the PDF being put together; [rotation] is added clockwise to the page's own. */
data class PageRef(val id: Long, val source: Int, val index: Int, val rotation: Int = 0)

enum class CompressLevel(val maxSide: Int, val quality: Int) { LIGHT(2200, 80), BALANCED(1600, 65), SMALLEST(1100, 45) }

/** Changes existing PDFs without redrawing them, so their text stays text. */
object PdfEditor {

    fun isLocked(file: File): Boolean = try {
        load(file, "").close()
        false
    } catch (e: PdfPasswordException) {
        true
    }

    /** Joins [pages], taken from any of [files], into one PDF in the given order. */
    fun assemble(files: List<File>, pages: List<PageRef>, out: File, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val sources = HashMap<Int, PDDocument>()
        try {
            PDDocument().use { target ->
                pages.forEachIndexed { i, ref ->
                    val source = sources.getOrPut(ref.source) {
                        // Form fields belong to the whole document, so their contents become part of the page.
                        openEditable(files[ref.source]).also { runCatching { it.documentCatalog.acroForm?.flatten() } }
                    }
                    copyPage(source.getPage(ref.index), target, ref.rotation)
                    onProgress(i + 1, pages.size)
                }
                target.save(out)
            }
        } finally {
            sources.values.forEach { runCatching { it.close() } }
        }
    }

    fun protect(file: File, password: String, out: File) = openEditable(file).use { document ->
        val policy = StandardProtectionPolicy(password, password, AccessPermission())
        policy.encryptionKeyLength = 256
        document.protect(policy)
        document.save(out)
    }

    fun removePassword(file: File, password: String, out: File) = load(file, password).use { document ->
        document.isAllSecurityToBeRemoved = true
        document.save(out)
    }

    /** Makes the pictures smaller. Returns false when that would not make the file smaller. */
    fun compress(file: File, level: CompressLevel, out: File, onProgress: (Int, Int) -> Unit = { _, _ -> }): Boolean {
        openEditable(file).use { document ->
            val done = IdentityHashMap<COSBase, PDImageXObject>()
            val total = document.numberOfPages
            document.pages.forEachIndexed { i, page ->
                page.resources?.let { shrinkImages(document, it, level, done, IdentityHashMap()) }
                onProgress(i + 1, total)
            }
            document.save(out)
        }
        return out.length() < file.length()
    }

    /** Writes [watermark] across every page and/or "1 / 5" at the bottom. */
    fun stamp(file: File, watermark: String?, pageNumbers: Boolean, out: File, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        openEditable(file).use { document ->
            val total = document.numberOfPages
            // Drawn as a picture, because Android shapes every script and PDFBox only simple ones.
            val image = watermark?.takeIf { it.isNotBlank() }?.let { text ->
                val bitmap = textBitmap(text.trim())
                LosslessFactory.createFromImage(document, bitmap).also { bitmap.recycle() }
            }
            document.pages.forEachIndexed { i, page ->
                draw(document, page) { stream, width, height ->
                    if (image != null) {
                        val scale = min(hypot(width, height) * 0.7f / image.width, min(width, height) * 0.22f / image.height)
                        stream.saveGraphicsState()
                        stream.transform(Matrix.getTranslateInstance(width / 2, height / 2))
                        stream.transform(Matrix(AffineTransform.getRotateInstance(atan2(height, width).toDouble())))
                        stream.drawImage(image, -image.width * scale / 2, -image.height * scale / 2, image.width * scale, image.height * scale)
                        stream.restoreGraphicsState()
                    }
                    if (pageNumbers) {
                        val label = "${i + 1} / $total"
                        stream.beginText()
                        stream.setFont(PDType1Font.HELVETICA, NUMBER_SIZE)
                        stream.setNonStrokingColor(0.35f, 0.35f, 0.35f)
                        stream.newLineAtOffset((width - PDType1Font.HELVETICA.getStringWidth(label) / 1000 * NUMBER_SIZE) / 2, 18f)
                        stream.showText(label)
                        stream.endText()
                    }
                }
                onProgress(i + 1, total)
            }
            document.save(out)
        }
    }

    /** Puts [picture] on [pages]; [area] is in fractions of the page as shown, from its top-left corner. */
    fun placePicture(file: File, picture: Bitmap, pages: Collection<Int>, area: RectF, out: File) {
        openEditable(file).use { document ->
            val image = LosslessFactory.createFromImage(document, picture)
            pages.forEach { index ->
                draw(document, document.getPage(index)) { stream, width, height ->
                    stream.drawImage(image, area.left * width, (1 - area.bottom) * height, area.width() * width, area.height() * height)
                }
            }
            document.save(out)
        }
    }

    private fun load(file: File, password: String): PDDocument = try {
        PDDocument.load(file, password, MemoryUsageSetting.setupMixed(MEMORY_LIMIT))
    } catch (e: InvalidPasswordException) {
        throw PdfPasswordException()
    }

    private fun openEditable(file: File): PDDocument {
        val document = load(file, "")
        if (document.isEncrypted) {
            if (!document.currentAccessPermission.canModify()) {
                document.close()
                throw PdfRestrictedException()
            }
            document.isAllSecurityToBeRemoved = true
        }
        return document
    }

    private fun copyPage(page: PDPage, target: PDDocument, rotation: Int) {
        val copy = target.importPage(page)
        page.resources?.let { copy.resources = it }
        copy.rotation = Math.floorMod(page.rotation + rotation, 360)
        val dictionary = copy.cosObject
        listOf("StructParents", "B", "AA").forEach { dictionary.removeItem(COSName.getPDFName(it)) }

        // Anything that points at another page would carry that page, even a deleted one, into the new file.
        val kept = COSArray()
        (dictionary.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.let { annotations ->
            for (i in 0 until annotations.size()) {
                val original = annotations.getObject(i) as? COSDictionary ?: continue
                val type = original.getNameAsString(COSName.SUBTYPE)
                val action = original.getDictionaryObject(COSName.A) as? COSDictionary
                if (type == "Widget" || type == "Popup") continue
                if (type == "Link" && action?.getNameAsString(COSName.S) != "URI") continue
                val annotation = COSDictionary(original)
                listOf("Popup", "IRT", "Parent", "StructParent", "AA", "Dest").forEach { annotation.removeItem(COSName.getPDFName(it)) }
                if (type != "Link") annotation.removeItem(COSName.A)
                annotation.setItem(COSName.P, copy)
                kept.add(annotation)
            }
        }
        if (kept.size() > 0) dictionary.setItem(COSName.ANNOTS, kept) else dictionary.removeItem(COSName.ANNOTS)
    }

    private fun shrinkImages(
        document: PDDocument,
        resources: PDResources,
        level: CompressLevel,
        done: IdentityHashMap<COSBase, PDImageXObject>,
        visited: IdentityHashMap<COSBase, Boolean>
    ) {
        if (visited.put(resources.cosObject, true) != null) return
        for (name in resources.xObjectNames.toList()) {
            val item = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
            if (item is PDFormXObject) item.resources?.let { shrinkImages(document, it, level, done, visited) }
            if (item !is PDImageXObject) continue
            val smaller = done.getOrPut(item.cosObject) { shrink(document, item, level) ?: item }
            if (smaller !== item) resources.put(name, smaller)
        }
    }

    private fun shrink(document: PDDocument, image: PDImageXObject, level: CompressLevel): PDImageXObject? {
        val source = image.cosObject
        val before = source.length
        val mask = source.getDictionaryObject(COSName.MASK)
        val softMask = source.getDictionaryObject(COSName.SMASK) as? COSStream
        if (image.isStencil || image.bitsPerComponent == 1 || before < MIN_IMAGE_BYTES) return null
        if (image.width.toLong() * image.height > MAX_IMAGE_PIXELS || mask is COSArray) return null
        if (softMask?.containsKey(COSName.getPDFName("Matte")) == true) return null
        val jpeg = try {
            val full = image.opaqueImage ?: return null
            val scale = min(1f, level.maxSide.toFloat() / max(full.width, full.height))
            val bitmap = if (scale == 1f) full else Bitmap.createScaledBitmap(
                full, (full.width * scale).roundToInt().coerceAtLeast(1), (full.height * scale).roundToInt().coerceAtLeast(1), true
            )
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, level.quality, it) }.toByteArray()
        } catch (e: IOException) {
            return null // An image format PDFBox cannot read stays as it is.
        } catch (e: OutOfMemoryError) {
            return null
        }
        if (jpeg.size > before * 0.9) return null
        return JPEGFactory.createFromStream(document, ByteArrayInputStream(jpeg)).also { result ->
            softMask?.let { result.cosObject.setItem(COSName.SMASK, it) }
            (mask as? COSStream)?.let { result.cosObject.setItem(COSName.MASK, it) }
        }
    }

    /** Runs [block] with coordinates that start at the bottom-left of the page as people see it. */
    private fun draw(document: PDDocument, page: PDPage, block: (PDPageContentStream, Float, Float) -> Unit) {
        val box = page.cropBox
        val x = box.lowerLeftX
        val y = box.lowerLeftY
        val rotation = Math.floorMod(page.rotation, 360)
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            stream.transform(
                when (rotation) {
                    90 -> Matrix(0f, 1f, -1f, 0f, x + box.width, y)
                    180 -> Matrix(-1f, 0f, 0f, -1f, x + box.width, y + box.height)
                    270 -> Matrix(0f, -1f, 1f, 0f, x, y + box.height)
                    else -> Matrix(1f, 0f, 0f, 1f, x, y)
                }
            )
            if (rotation % 180 == 0) block(stream, box.width, box.height) else block(stream, box.height, box.width)
        }
    }

    private fun textBitmap(text: String): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(70, 90, 90, 90)
            typeface = Typeface.DEFAULT_BOLD
            textSize = 160f
        }
        val wide = paint.measureText(text)
        if (wide > MAX_TEXT_PIXELS) paint.textSize *= MAX_TEXT_PIXELS / wide
        val metrics = paint.fontMetrics
        val width = (paint.measureText(text) + 8).roundToInt()
        val height = (metrics.bottom - metrics.top + 8).roundToInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, 4f, 4 - metrics.top, paint)
        return bitmap
    }

    private const val MEMORY_LIMIT = 48L * 1024 * 1024
    private const val MIN_IMAGE_BYTES = 12 * 1024L
    private const val MAX_IMAGE_PIXELS = 40_000_000L
    private const val MAX_TEXT_PIXELS = 2400f
    private const val NUMBER_SIZE = 10f
}
