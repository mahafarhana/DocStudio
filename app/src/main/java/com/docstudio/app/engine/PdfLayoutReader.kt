package com.docstudio.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import com.tom_roush.pdfbox.pdmodel.font.encoding.GlyphList
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.rendering.PageDrawer
import com.tom_roush.pdfbox.rendering.PageDrawerParameters
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class TextStyle(val font: String, val size: Float, val bold: Boolean, val italic: Boolean, val color: Int)

data class TextRun(val text: String, val style: TextStyle)

/** Words that belong together on a line; a wide gap starts the next segment (left/right text, table cells). */
data class TextSegment(val left: Float, val right: Float, val runs: List<TextRun>) {
    val text: String get() = runs.joinToString("") { it.text }
}

data class TextRow(val baseline: Float, val size: Float, val segments: List<TextSegment>) {
    val text: String get() = segments.joinToString("\t") { it.text }
}

/** An icon, image, line or coloured box, encoded and ready to embed. Positions are points from the top left. */
class LayoutPicture(val x: Float, val y: Float, val width: Float, val height: Float, val data: ByteArray, val ext: String)

class LayoutPage(val width: Float, val height: Float, val rows: List<TextRow>, val pictures: List<LayoutPicture>)

class OcrLine(val text: String, val box: Rect)

/**
 * Reads PDF pages as positioned text plus pictures of everything that isn't text. The pictures come
 * from drawing the page with its normal text left out, so vector icons, symbol-font glyphs, rules and
 * backgrounds are all kept, not just embedded images.
 */
class PdfLayoutReader(
    private val document: PDDocument,
    private val pdfium: PdfPages?,
    private val ocr: (suspend (Bitmap) -> List<OcrLine>)?
) {
    private class Word(
        val text: String, val left: Float, val right: Float, val baseline: Float, val style: TextStyle, val hidden: Boolean
    )

    /** One shape in one font of the file. */
    private data class GlyphKey(val font: COSBase, val code: Int)

    private val renderer = GraphicsRenderer(document, skipMissingFonts = pdfium != null)

    suspend fun read(index: Int): LayoutPage {
        val page = document.getPage(index)
        val box = page.cropBox
        val sideways = page.rotation % 180 != 0
        val width = if (sideways) box.height else box.width
        val height = if (sideways) box.width else box.height

        var collector = collect(index, page.rotation, emptyMap())
        // Some Bengali letter shapes carry no text in the file; read again once they are worked out.
        val letters = collector.inferLetters()
        if (letters.isNotEmpty()) collector = collect(index, page.rotation, letters)
        renderer.letters = letters
        val words = collector.result()

        if (words.isEmpty() && ocr != null) {
            pdfium?.takeIf { index < it.pageCount }?.render(index, OCR_SCALE, OCR_MAX_DIM)?.let { bitmap ->
                try {
                    return readScan(bitmap, width, height, ocr)
                } finally {
                    bitmap.recycle()
                }
            }
        }

        val hasGraphics = collector.hasGraphics ||
            page.annotations.any { it !is PDAnnotationLink }
        val pictures = if (hasGraphics) graphics(index, width, height, words, collector.missingFontIcons) else emptyList()
        return fitToWord(LayoutPage(width, height, toRows(words), pictures))
    }

    /** Widens a recognised [box] whose edge runs through a letter until that whole letter is inside. */
    private fun includeCutLetters(bitmap: Bitmap, box: Rect): Rect {
        val r = Rect(box)
        if (!r.intersect(0, 0, bitmap.width, bitmap.height)) return box
        val limit = (r.height() * 0.6f).toInt()
        val column = IntArray(r.height())
        val row = IntArray(r.width())
        fun inkAt(x: Int): Boolean {
            if (x !in 0 until bitmap.width) return false
            bitmap.getPixels(column, 0, 1, x, r.top, 1, column.size)
            return column.any { isInk(it, SCAN_INK) }
        }
        fun inkOn(y: Int): Boolean {
            if (y !in 0 until bitmap.height) return false
            bitmap.getPixels(row, 0, row.size, r.left, y, row.size, 1)
            return row.any { isInk(it, SCAN_INK) }
        }
        // Ink that goes on past the limit is a drawing or a rule, not a letter, and is left alone.
        fun reach(hasInk: (Int) -> Boolean): Int = (0..limit).firstOrNull { !hasInk(it) } ?: 0
        val top = reach { inkOn(r.top - it) }
        val bottom = reach { inkOn(r.bottom - 1 + it) }
        val left = reach { inkAt(r.left - it) }
        val right = reach { inkAt(r.right - 1 + it) }
        return Rect(r.left - left, r.top - top, r.right + right, r.bottom + bottom)
    }

    private fun collect(index: Int, rotation: Int, letters: Map<GlyphKey, String>) =
        WordCollector(((rotation % 360) + 360) % 360, letters).apply {
            startPage = index + 1
            endPage = index + 1
            getText(document)
        }

    internal suspend fun readScan(
        bitmap: Bitmap, width: Float, height: Float, recognise: suspend (Bitmap) -> List<OcrLine>
    ): LayoutPage {
        val scale = bitmap.width / width
        val paint = Paint().apply { textSize = 100f }
        val words = recognise(bitmap).filter { it.text.isNotBlank() && !it.box.isEmpty }.map { line ->
            val box = includeCutLetters(bitmap, line.box)
            val boxWidth = box.width() / scale
            val boxHeight = line.box.height() / scale
            val measured = paint.measureText(line.text).coerceAtLeast(1f)
            // The width is what must match; the height only guards against misread lines.
            val size = (boxWidth / measured * 100f).coerceIn(boxHeight * 0.7f, boxHeight * 1.6f).coerceIn(5f, 96f)
            Word(
                line.text.replace('\n', ' '), box.left / scale, box.right / scale,
                line.box.bottom / scale - boxHeight * 0.2f,
                TextStyle("Arial", (size * 2).roundToInt() / 2f, bold = false, italic = false, color = 0), hidden = true
            ) to box
        }
        val layer = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        try {
            // Recognised boxes hug the letters, so clear a little more to leave no edges behind.
            words.forEach { (_, box) ->
                val pad = max(4, (box.height() * 0.15f).roundToInt())
                erase(layer, Rect(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad))
            }
            return fitToWord(
                LayoutPage(width, height, toRows(words.map { it.first }), cutPictures(layer, scale, SCAN_INK))
            )
        } finally {
            layer.recycle()
        }
    }

    // ---------- graphics ----------

    private fun graphics(index: Int, width: Float, height: Float, words: List<Word>, icons: List<RectF>): List<LayoutPicture> {
        val scale = min(GRAPHICS_SCALE, GRAPHICS_MAX_DIM / max(width, height))
        var eraseAll = false
        val drawn = try {
            renderer.renderImage(index, scale, ImageType.RGB)
        } catch (e: Exception) {
            // PDFBox can't draw a few exotic files; fall back to the system renderer and blank the text.
            eraseAll = true
            pdfium?.takeIf { index < it.pageCount }?.render(index, scale, GRAPHICS_MAX_DIM.toInt()) ?: return emptyList()
        }
        val layer = if (drawn.isMutable) drawn else drawn.copy(Bitmap.Config.ARGB_8888, true).also { drawn.recycle() }
        try {
            val actual = layer.width / width
            // Hidden text is the searchable layer of a scan: its visible twin is part of the image.
            words.filter { eraseAll || it.hidden }.forEach {
                erase(
                    layer, Rect(
                        (it.left * actual).toInt(), ((it.baseline - it.style.size * 0.95f) * actual).toInt(),
                        (it.right * actual).toInt() + 1, ((it.baseline + it.style.size * 0.3f) * actual).toInt() + 1
                    )
                )
            }
            if (!eraseAll && icons.isNotEmpty()) copyIcons(index, scale, actual, icons, layer)
            return cutPictures(layer, actual, if (words.any { it.hidden }) SCAN_INK else INK)
        } finally {
            layer.recycle()
        }
    }

    /** Symbols whose font isn't in the file are copied from the system renderer, which has its own. */
    private fun copyIcons(index: Int, scale: Float, actual: Float, icons: List<RectF>, layer: Bitmap) {
        val page = pdfium?.takeIf { index < it.pageCount }?.render(index, scale, GRAPHICS_MAX_DIM.toInt()) ?: return
        try {
            for (icon in icons) {
                val r = Rect((icon.left * actual).toInt(), (icon.top * actual).toInt(), (icon.right * actual).toInt() + 1, (icon.bottom * actual).toInt() + 1)
                if (!r.intersect(0, 0, min(page.width, layer.width), min(page.height, layer.height))) continue
                val pixels = IntArray(r.width() * r.height())
                page.getPixels(pixels, 0, r.width(), r.left, r.top, r.width(), r.height())
                layer.setPixels(pixels, 0, r.width(), r.left, r.top, r.width(), r.height())
            }
        } finally {
            page.recycle()
        }
    }

    /** Paints over [area] with the typical colour found along its edge. */
    private fun erase(bitmap: Bitmap, area: Rect) {
        val r = Rect(area)
        if (!r.intersect(0, 0, bitmap.width, bitmap.height)) return
        val edge = ArrayList<Int>()
        for (x in r.left until r.right step 2) { edge += bitmap.getPixel(x, r.top); edge += bitmap.getPixel(x, r.bottom - 1) }
        for (y in r.top until r.bottom step 2) { edge += bitmap.getPixel(r.left, y); edge += bitmap.getPixel(r.right - 1, y) }
        edge.sortBy { luma(it) }
        val fill = IntArray(r.width() * r.height()).apply { fill(edge[edge.size / 2]) }
        bitmap.setPixels(fill, 0, r.width(), r.left, r.top, r.width(), r.height())
    }

    /** Finds everything darker than [ink] and cuts it out as separate, non-overlapping pictures. */
    private fun cutPictures(layer: Bitmap, scale: Float, ink: Int): List<LayoutPicture> {
        val columns = (layer.width + CELL - 1) / CELL
        val lines = (layer.height + CELL - 1) / CELL
        val used = BooleanArray(columns * lines)
        val row = IntArray(layer.width)
        for (y in 0 until layer.height) {
            layer.getPixels(row, 0, layer.width, 0, y, layer.width, 1)
            val base = y / CELL * columns
            for (x in row.indices) if (!used[base + x / CELL] && isInk(row[x], ink)) used[base + x / CELL] = true
        }
        var boxes = connected(used, columns, lines)
        if (boxes.size > MAX_PICTURES) boxes = listOf(boxes.reduce { a, b -> Rect(a).apply { union(b) } })
        return boxes.map { cells ->
            val area = Rect(cells.left * CELL, cells.top * CELL, cells.right * CELL, cells.bottom * CELL)
            area.intersect(0, 0, layer.width, layer.height)
            val cut = Bitmap.createBitmap(layer, area.left, area.top, area.width(), area.height())
            val photo = area.width().toLong() * area.height() > PHOTO_PIXELS
            val out = ByteArrayOutputStream()
            cut.compress(if (photo) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 90, out)
            if (cut !== layer) cut.recycle()
            LayoutPicture(
                area.left / scale, area.top / scale, area.width() / scale, area.height() / scale,
                out.toByteArray(), if (photo) "jpeg" else "png"
            )
        }
    }

    private fun isInk(color: Int, ink: Int) = Color.red(color) < ink || Color.green(color) < ink || Color.blue(color) < ink

    /** Bounding boxes of touching cells; boxes that overlap are joined so no picture hides another. */
    private fun connected(used: BooleanArray, columns: Int, lines: Int): List<Rect> {
        val boxes = ArrayList<Rect>()
        val queue = ArrayDeque<Int>()
        for (start in used.indices) {
            if (!used[start]) continue
            used[start] = false
            queue += start
            val box = Rect(start % columns, start / columns, start % columns + 1, start / columns + 1)
            while (queue.isNotEmpty()) {
                val cell = queue.removeFirst()
                val cx = cell % columns
                val cy = cell / columns
                box.union(Rect(cx, cy, cx + 1, cy + 1))
                for (ny in max(0, cy - 1)..min(lines - 1, cy + 1)) for (nx in max(0, cx - 1)..min(columns - 1, cx + 1)) {
                    val next = ny * columns + nx
                    if (used[next]) { used[next] = false; queue += next }
                }
            }
            var merged = box
            while (true) {
                val hit = boxes.indexOfFirst { Rect.intersects(it, merged) }
                if (hit < 0) break
                merged = Rect(merged).apply { union(boxes.removeAt(hit)) }
            }
            boxes += merged
        }
        return boxes.sortedWith(compareBy({ it.top }, { it.left }))
    }

    // ---------- text ----------

    private fun toRows(words: List<Word>): List<TextRow> {
        val groups = ArrayList<MutableList<Word>>()
        for (word in words.sortedBy { it.baseline }) {
            val group = groups.takeLast(4).lastOrNull { fits(word, it) }
            if (group != null) group += word else groups += mutableListOf(word)
        }
        return groups.map { group ->
            val main = group.maxBy { it.style.size }
            TextRow(main.baseline, main.style.size, segments(group.sortedBy { it.left }))
        }.sortedBy { it.baseline }
    }

    private fun fits(word: Word, group: List<Word>): Boolean {
        val main = group.maxBy { it.style.size }
        val distance = abs(word.baseline - main.baseline)
        val small = min(word.style.size, main.style.size)
        val large = max(word.style.size, main.style.size)
        val sameLine = distance < small * 0.4f || (small > large * 0.5f && distance < large * 0.45f) // super/subscript
        return sameLine && (distance < 1.5f || group.none { it.left < word.right - 1 && word.left < it.right - 1 })
    }

    private fun segments(words: List<Word>): List<TextSegment> {
        val result = ArrayList<TextSegment>()
        var runs = ArrayList<TextRun>()
        var left = 0f
        var right = 0f
        words.forEachIndexed { i, word ->
            if (i > 0 && word.left - right > max(word.style.size, words[i - 1].style.size) * SEGMENT_GAP) {
                result += TextSegment(left, right, runs)
                runs = ArrayList()
            }
            val last = runs.lastOrNull()
            when {
                last == null -> { left = word.left; right = word.right; runs += TextRun(word.text, word.style) }
                last.style == word.style -> runs[runs.lastIndex] = TextRun(last.text + " " + word.text, word.style)
                else -> {
                    if (word.left - right > word.style.size * 0.1f) runs[runs.lastIndex] = last.copy(text = last.text + " ")
                    runs += TextRun(word.text, word.style)
                }
            }
            right = max(right, word.right)
        }
        if (runs.isNotEmpty()) result += TextSegment(left, right, runs)
        return result
    }

    /** Word pages can't exceed 22 inches, so larger pages are scaled down as a whole. */
    private fun fitToWord(page: LayoutPage): LayoutPage {
        val f = MAX_PAGE_PT / max(page.width, page.height)
        if (f >= 1f) return page
        return LayoutPage(
            page.width * f, page.height * f,
            page.rows.map { row ->
                TextRow(row.baseline * f, row.size * f, row.segments.map { s ->
                    TextSegment(s.left * f, s.right * f, s.runs.map { it.copy(style = it.style.copy(size = it.style.size * f)) })
                })
            },
            page.pictures.map { LayoutPicture(it.x * f, it.y * f, it.width * f, it.height * f, it.data, it.ext) }
        )
    }

    /** Collects positioned words, and notes whether the page draws anything that isn't text. */
    private class WordCollector(private val pageRotation: Int, private val letters: Map<GlyphKey, String>) : PDFTextStripper() {
        private class Glyph(val key: GlyphKey, val text: String?, val x: Float, val y: Float, val width: Float, val size: Float)

        private val glyphs = ArrayList<Glyph>()
        private class Look(val color: Int, val hidden: Boolean)

        private val looks = IdentityHashMap<TextPosition, Look>()
        private val words = ArrayList<Word>()
        val missingFontIcons = ArrayList<RectF>()
        var hasGraphics = false
            private set

        init {
            sortByPosition = true
            setShouldSeparateByBeads(false)
            addOperator(SetNonStrokingColorSpace())
            addOperator(SetNonStrokingColor())
            addOperator(SetNonStrokingColorN())
            addOperator(SetNonStrokingDeviceGrayColor())
            addOperator(SetNonStrokingDeviceRGBColor())
            addOperator(SetNonStrokingDeviceCMYKColor())
        }

        fun result(): List<Word> {
            // Bengali is repaired with the whole page in view, exactly as for plain extraction.
            val fixed = BengaliText.toLogicalOrder(words.joinToString("\n") { it.text }).split('\n')
            return words.mapIndexed { i, w -> Word(fixed[i], w.left, w.right, w.baseline, w.style, w.hidden) }
        }

        /**
         * Letters for shapes the file leaves unnamed, judged by where they stand: before a consonant at
         * the start of a word it is the vowel sign ে, a narrow one right after a consonant is ্য. A shape
         * that doesn't always stand in the same place stays a picture.
         */
        fun inferLetters(): Map<GlyphKey, String> {
            fun touches(a: Glyph?, b: Glyph?) = a != null && b != null && abs(a.y - b.y) < 1 &&
                b.x - (a.x + a.width) in -a.size * 0.5f..a.size * 0.15f && a.text?.isBlank() != true && b.text?.isBlank() != true
            val guesses = HashMap<GlyphKey, String?>()
            glyphs.forEachIndexed { i, glyph ->
                if (glyph.text != null) return@forEachIndexed
                val before = glyphs.getOrNull(i - 1).takeIf { touches(it, glyph) }
                val after = glyphs.getOrNull(i + 1).takeIf { touches(glyph, it) }
                val guess = when {
                    before == null && after != null && BengaliText.isConsonant(after.text) -> "ে"
                    before != null && BengaliText.isConsonant(before.text) &&
                        glyph.width in glyph.size * 0.15f..glyph.size * 0.4f -> "্য"
                    else -> null
                }
                guesses[glyph.key] = if (glyph.key in guesses && guesses[glyph.key] != guess) null else guess
            }
            return guesses.mapNotNull { (key, guess) -> guess?.let { key to it } }.toMap()
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>?) {
            if (operator.name in DRAWING) hasGraphics = true
            super.processOperator(operator, operands)
        }

        override fun processTextPosition(position: TextPosition) {
            val key = GlyphKey(position.font.cosObject, position.characterCodes?.firstOrNull() ?: 0)
            val named = position.unicode?.takeIf { it.any { c -> c.code != 0 } }
            if (letters.isEmpty()) {
                glyphs += Glyph(key, named, position.xDirAdj, position.yDirAdj, position.widthDirAdj, abs(position.yScale))
            }
            val letter = letters[key]
            val text = if (letter == null) position else with(position) {
                TextPosition(
                    rotation, pageWidth, pageHeight, textMatrix, endX, endY, height, individualWidths[0], widthOfSpace,
                    letter, characterCodes, font, fontSize, fontSizeInPt.toInt()
                )
            }
            if (letter == null && isPicture(text.font, text.characterCodes?.firstOrNull() ?: 0, text.textMatrix, pageRotation)) {
                hasGraphics = true
                if (isMissingFontIcon(text.font, text.textMatrix, pageRotation)) {
                    val size = abs(text.yScale)
                    missingFontIcons += RectF(
                        text.xDirAdj, text.yDirAdj - size, text.xDirAdj + text.widthDirAdj, text.yDirAdj + size * 0.25f
                    )
                }
                return
            }
            val state = graphicsState
            val color = runCatching { state.nonStrokingColor.toRGB() }.getOrDefault(0) and 0xFFFFFF
            looks[text] = Look(color, state.textState.renderingMode == RenderingMode.NEITHER)
            super.processTextPosition(text)
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            val clean = text.replace(LINE_BREAKS, " ").trim()
            if (clean.isEmpty() || textPositions.isEmpty()) return
            val first = textPositions.first()
            val look = textPositions.firstNotNullOfOrNull { looks[it] } ?: Look(0, false)
            words += Word(
                clean, textPositions.minOf { it.xDirAdj }, textPositions.maxOf { it.xDirAdj + it.widthDirAdj },
                first.yDirAdj, styleOf(first, look.color), look.hidden
            )
        }

        private fun styleOf(position: TextPosition, color: Int): TextStyle {
            val font = position.font
            val name = runCatching { font.name }.getOrNull().orEmpty()
            val descriptor = runCatching { font.fontDescriptor }.getOrNull()
            val lower = name.lowercase()
            // Bitmap-style fonts may hide their size in the font itself; then the glyph height has to do.
            val size = abs(position.yScale).takeIf { it >= 3f } ?: (position.heightDir * 2).coerceAtLeast(4f)
            return TextStyle(
                FontNames.toWord(name), (size * 2).roundToInt() / 2f,
                bold = BOLD.containsMatchIn(lower) || (descriptor?.fontWeight ?: 0f) >= 600f,
                italic = "italic" in lower || "oblique" in lower || descriptor?.isItalic == true,
                color = color
            )
        }
    }

    /** Draws a page without the text that [WordCollector] picks up. */
    private class GraphicsRenderer(document: PDDocument, private val skipMissingFonts: Boolean) : PDFRenderer(document) {
        var letters: Map<GlyphKey, String> = emptyMap()

        override fun createPageDrawer(parameters: PageDrawerParameters): PageDrawer = GraphicsDrawer(parameters, skipMissingFonts, letters)
    }

    private class GraphicsDrawer(
        parameters: PageDrawerParameters,
        private val skipMissingFonts: Boolean,
        private val letters: Map<GlyphKey, String>
    ) : PageDrawer(parameters) {
        private val rotation = ((parameters.page.rotation % 360) + 360) % 360
        private var inAnnotation = false

        /** Form fields and stamps aren't part of the extracted text, so all of their text is drawn. */
        override fun showAnnotation(annotation: PDAnnotation) {
            inAnnotation = true
            try {
                super.showAnnotation(annotation)
            } finally {
                inAnnotation = false
            }
        }

        override fun showFontGlyph(matrix: Matrix, font: PDFont, code: Int, displacement: Vector) {
            if (!inAnnotation && skipMissingFonts && isMissingFontIcon(font, matrix, rotation)) return
            if (inAnnotation || isDrawn(font, code, matrix)) super.showFontGlyph(matrix, font, code, displacement)
        }

        override fun showType3Glyph(matrix: Matrix, font: PDType3Font, code: Int, displacement: Vector) {
            if (inAnnotation || isDrawn(font, code, matrix)) super.showType3Glyph(matrix, font, code, displacement)
        }

        private fun isDrawn(font: PDFont, code: Int, matrix: Matrix) =
            GlyphKey(font.cosObject, code) !in letters && isPicture(font, code, matrix, rotation)
    }

    private companion object {
        const val GRAPHICS_SCALE = 3f
        const val GRAPHICS_MAX_DIM = 2600f
        const val OCR_SCALE = 2.5f
        const val OCR_MAX_DIM = 3000
        const val MAX_PAGE_PT = 1584f

        /** Any channel below this counts as drawn; scans need a lower limit because paper isn't pure white. */
        const val INK = 250
        const val SCAN_INK = 190
        const val CELL = 6
        const val MAX_PICTURES = 80
        const val PHOTO_PIXELS = 400_000L

        /** Gap, in font sizes, that separates two pieces of text on one line. */
        const val SEGMENT_GAP = 1.2f

        val DRAWING = setOf("Do", "BI", "sh", "f", "F", "f*", "B", "B*", "b", "b*", "S", "s")
        val LINE_BREAKS = Regex("[\\r\\n\\t]+")
        val BOLD = Regex("bold|black|heavy|semibold|demi")
        val SYMBOL_FONT = Regex("wingding|webding|dingbat|awesome|icon|emoji|glyphs")

        fun luma(c: Int) = Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)

        fun isTurned(matrix: Matrix, pageRotation: Int): Boolean {
            val angle = atan2(matrix.getValue(0, 1), matrix.getValue(0, 0)) * 180 / PI
            return abs(((angle - pageRotation) % 360 + 540) % 360 - 180) > 5
        }

        fun isMissingFontIcon(font: PDFont, matrix: Matrix, pageRotation: Int) =
            !font.isEmbedded && font !is PDType3Font && !isTurned(matrix, pageRotation)

        /** True for glyphs that can't become Word text: icons, unmapped symbols and rotated writing. */
        fun isPicture(font: PDFont, code: Int, matrix: Matrix, pageRotation: Int): Boolean {
            if (isTurned(matrix, pageRotation)) return true
            if (SYMBOL_FONT.containsMatchIn(font.name.orEmpty().lowercase())) return true
            val text = runCatching { font.toUnicode(code, GlyphList.getAdobeGlyphList()) }.getOrNull() ?: return true
            return text.codePoints().anyMatch {
                it in 0xE000..0xF8FF || it == 0xFFFD || it in 0x2600..0x27BF || it >= 0x1F000 || (it < 0x20 && it !in 9..13)
            }
        }
    }
}

/** Maps PDF font names such as "ABCDEF+TimesNewRomanPS-BoldMT" to names Word knows. */
internal object FontNames {
    private val KNOWN = mapOf(
        "helvetica" to "Arial", "arial" to "Arial", "roboto" to "Arial", "sansserif" to "Arial",
        "times" to "Times New Roman", "timesnewroman" to "Times New Roman",
        "courier" to "Courier New", "couriernew" to "Courier New"
    )

    fun toWord(pdfName: String): String {
        val base = pdfName.substringAfter('+').substringBefore(',').substringBefore('-')
            .replace(Regex("(PSMT|PS|MT)$"), "").filter { it.isLetterOrDigit() || it == ' ' }
        if (base.isBlank()) return "Arial"
        return KNOWN[base.lowercase().replace(" ", "")] ?: base.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
    }
}
