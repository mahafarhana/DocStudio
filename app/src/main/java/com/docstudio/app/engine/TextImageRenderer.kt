package com.docstudio.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.roundToInt

enum class CardSize(val width: Int, val height: Int) {
    SQUARE(1080, 1080),
    STORY(1080, 1920),
    WIDE(1920, 1080)
}

enum class CardPalette(val start: Int, val end: Int, val text: Int) {
    SUNSET(0xFFFF7E5F.toInt(), 0xFFFEB47B.toInt(), Color.WHITE),
    OCEAN(0xFF2193B0.toInt(), 0xFF6DD5ED.toInt(), Color.WHITE),
    FOREST(0xFF134E5E.toInt(), 0xFF71B280.toInt(), Color.WHITE),
    MIDNIGHT(0xFF232526.toInt(), 0xFF414345.toInt(), Color.WHITE),
    PAPER(0xFFFDFBF7.toInt(), 0xFFEDE7DC.toInt(), 0xFF2B2B2B.toInt())
}

/** Point 3: creates a styled image from text. */
object TextImageRenderer {

    fun render(
        text: String,
        size: CardSize,
        palette: CardPalette,
        textSizePx: Float,
        centered: Boolean,
        scale: Float = 1f
    ): Bitmap {
        val width = (size.width * scale).roundToInt().coerceAtLeast(1)
        val height = (size.height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), palette.start, palette.end, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), background)

        val padding = width * 0.09f
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.text
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = textSizePx * scale
        }
        val content = text.ifBlank { " " }
        val layoutWidth = (width - padding * 2).toInt().coerceAtLeast(1)
        val alignment = if (centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL

        var layout = build(content, textPaint, layoutWidth, alignment)
        while (layout.height > height - padding * 2 && textPaint.textSize > 12f * scale) {
            textPaint.textSize = textPaint.textSize * 0.9f
            layout = build(content, textPaint, layoutWidth, alignment)
        }

        canvas.save()
        canvas.translate(padding, (height - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
        return bitmap
    }

    private fun build(text: String, paint: TextPaint, width: Int, alignment: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setLineSpacing(0f, 1.2f)
            .setIncludePad(false)
            .build()
}
