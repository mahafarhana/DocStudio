package com.docstudio.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.annotation.StringRes
import com.docstudio.app.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Scan modes applied to scanned or imported pages. */
enum class ScanFilter(@param:StringRes val label: Int) {
    /** Untouched, as captured. */
    ORIGINAL(R.string.filter_original),

    /** Shadows removed and paper whitened while keeping colour — best for most documents. */
    MAGIC(R.string.filter_magic),

    /** Shadow-free greyscale. */
    GRAYSCALE(R.string.filter_grayscale),

    /** Crisp black text on pure white — smallest files and best OCR. */
    BLACK_WHITE(R.string.filter_bw),

    /** Brightens dark or under-exposed photos without flattening colour. */
    LIGHTEN(R.string.filter_lighten);

    /**
     * Returns the filtered image. [ORIGINAL] returns [source] itself; every other mode returns a new
     * bitmap and leaves [source] untouched. Works row by row so memory stays at about two bitmaps.
     */
    fun apply(source: Bitmap): Bitmap {
        if (this == ORIGINAL) return source
        val out = opaqueCopy(source)
        val width = out.width
        val height = out.height
        val row = IntArray(width)
        if (this == LIGHTEN) {
            val lut = levelsLut(out)
            for (y in 0 until height) {
                out.getPixels(row, 0, width, 0, y, width, 1)
                for (x in 0 until width) {
                    val c = row[x]
                    row[x] = OPAQUE or (lut[(c shr 16) and 0xFF] shl 16) or
                        (lut[(c shr 8) and 0xFF] shl 8) or lut[c and 0xFF]
                }
                out.setPixels(row, 0, width, 0, y, width, 1)
            }
            return out
        }

        val background = Background(out, width)
        val bgRow = IntArray(width)
        for (y in 0 until height) {
            out.getPixels(row, 0, width, 0, y, width, 1)
            background.row(y, height, bgRow)
            for (x in 0 until width) {
                val c = row[x]
                val bg = bgRow[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                row[x] = if (this == MAGIC) {
                    var nr = whiten(r, (bg shr 16) and 0xFF)
                    var ng = whiten(g, (bg shr 8) and 0xFF)
                    var nb = whiten(b, bg and 0xFF)
                    // Saturation boost: push each channel away from luminance by 25 %.
                    val l = luma(nr, ng, nb)
                    nr = clamp(l + ((nr - l) * 5 shr 2))
                    ng = clamp(l + ((ng - l) * 5 shr 2))
                    nb = clamp(l + ((nb - l) * 5 shr 2))
                    OPAQUE or (nr shl 16) or (ng shl 8) or nb
                } else {
                    val bgLuma = luma((bg shr 16) and 0xFF, (bg shr 8) and 0xFF, bg and 0xFF)
                    var v = whiten(luma(r, g, b), bgLuma)
                    if (this == BLACK_WHITE) v = if (v < BW_THRESHOLD) 0 else 255
                    OPAQUE or (v shl 16) or (v shl 8) or v
                }
            }
            out.setPixels(row, 0, width, 0, y, width, 1)
        }
        return out
    }

    private companion object {
        const val OPAQUE = -0x1000000
        const val BW_THRESHOLD = 185

        /** Ink-deepening curve applied after background division, indexed by normalised value 0..255. */
        val WHITEN_CURVE = IntArray(256) { (255f * (it / 255f).pow(1.6f)).roundToInt() }

        /** Mutable copy with transparent areas flattened onto white, as they would look on paper. */
        fun opaqueCopy(source: Bitmap): Bitmap {
            if (!source.hasAlpha()) return source.copy(Bitmap.Config.ARGB_8888, true)
            val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                drawColor(Color.WHITE)
                drawBitmap(source, 0f, 0f, null)
            }
            return out
        }

        fun luma(r: Int, g: Int, b: Int) = (r * 77 + g * 150 + b * 29) shr 8

        fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

        /** Divides out the paper/shadow colour, then deepens ink slightly so text stays bold. */
        fun whiten(value: Int, background: Int): Int =
            WHITEN_CURVE[min(255, value * 255 / max(background, 24))]

        /** Auto-levels for [LIGHTEN]: stretches the 1st–99th luminance percentile and lifts mid-tones. */
        fun levelsLut(source: Bitmap): IntArray {
            val histogram = IntArray(256)
            val row = IntArray(source.width)
            val step = max(1, source.height / 400)
            var count = 0
            for (y in 0 until source.height step step) {
                source.getPixels(row, 0, source.width, 0, y, source.width, 1)
                for (c in row) histogram[luma((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)]++
                count += row.size
            }
            fun percentile(p: Float): Int {
                var sum = 0
                for (i in 0..255) {
                    sum += histogram[i]
                    if (sum >= count * p) return i
                }
                return 255
            }
            // On a nearly blank page both percentiles are the paper itself, so the range is widened
            // downwards: paper must stay the bright end, never become black.
            val high = max(percentile(0.99f), 32)
            val low = min(percentile(0.01f), high - 32)
            return IntArray(256) {
                val t = ((it - low).toFloat() / (high - low)).coerceIn(0f, 1f)
                (255f * t.pow(0.75f)).roundToInt()
            }
        }
    }

    /**
     * Low-resolution estimate of the page background: a max filter erases thin dark strokes (text),
     * a blur smooths the result, and full-width rows are rebuilt by bilinear interpolation.
     */
    private class Background(source: Bitmap, private val width: Int) {
        private val w: Int
        private val h: Int
        private val pixels: IntArray

        /** For each output column: left sample index and right-hand weight (0..256). */
        private val xIndex = IntArray(width)
        private val xWeight = IntArray(width)
        private val smallRow: IntArray

        init {
            val scale = BACKGROUND_SIZE.toFloat() / max(source.width, source.height)
            w = max(1, (source.width * scale).roundToInt())
            h = max(1, (source.height * scale).roundToInt())
            val small = Bitmap.createScaledBitmap(source, w, h, true)
            val raw = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
            if (small !== source) small.recycle()
            // Closing (max then min) removes text but keeps hard shadow edges where they are, so the
            // lit paper isn't smeared into the shadow (which left a dark band along the edge).
            pixels = blur(minFilter(maxFilter(raw, 2), 2), 1)
            smallRow = IntArray(w)
            for (x in 0 until width) {
                val fx = ((x + 0.5f) * w / width - 0.5f).coerceIn(0f, (w - 1).toFloat())
                xIndex[x] = fx.toInt()
                xWeight[x] = ((fx - fx.toInt()) * 256).toInt()
            }
        }

        /** Fills [out] with the background colour for image row [y] of [height]. */
        fun row(y: Int, height: Int, out: IntArray) {
            val fy = ((y + 0.5f) * h / height - 0.5f).coerceIn(0f, (h - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, h - 1)
            val wy = ((fy - y0) * 256).toInt()
            for (x in 0 until w) smallRow[x] = lerp(pixels[y0 * w + x], pixels[y1 * w + x], wy)
            for (x in 0 until width) {
                val i = xIndex[x]
                out[x] = lerp(smallRow[i], smallRow[min(i + 1, w - 1)], xWeight[x])
            }
        }

        private fun lerp(a: Int, b: Int, t: Int): Int {
            val r = (((a shr 16) and 0xFF) * (256 - t) + ((b shr 16) and 0xFF) * t) shr 8
            val g = (((a shr 8) and 0xFF) * (256 - t) + ((b shr 8) and 0xFF) * t) shr 8
            val bl = ((a and 0xFF) * (256 - t) + (b and 0xFF) * t) shr 8
            return (r shl 16) or (g shl 8) or bl
        }

        private fun maxFilter(src: IntArray, radius: Int) = filter(src, radius) { values -> values.max() }

        private fun minFilter(src: IntArray, radius: Int) = filter(src, radius) { values -> values.min() }

        private fun blur(src: IntArray, radius: Int) = filter(src, radius) { values -> values.average().roundToInt() }

        private inline fun filter(src: IntArray, radius: Int, reduce: (IntArray) -> Int): IntArray {
            val out = IntArray(src.size)
            val window = IntArray((radius * 2 + 1) * (radius * 2 + 1))
            for (y in 0 until h) for (x in 0 until w) {
                var rgb = 0
                for (shift in intArrayOf(16, 8, 0)) {
                    var n = 0
                    for (dy in -radius..radius) for (dx in -radius..radius) {
                        val sx = (x + dx).coerceIn(0, w - 1)
                        val sy = (y + dy).coerceIn(0, h - 1)
                        window[n++] = (src[sy * w + sx] shr shift) and 0xFF
                    }
                    rgb = rgb or (reduce(window) shl shift)
                }
                out[y * w + x] = rgb
            }
            return out
        }

        companion object {
            const val BACKGROUND_SIZE = 256
        }
    }
}
