package com.docstudio.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/** On-device OCR (ML Kit, bundled Latin model — works offline). */
object OcrEngine {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun fromBitmap(bitmap: Bitmap): String =
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().text

    /** Recognised lines with their position in [bitmap]. */
    suspend fun linesFromBitmap(bitmap: Bitmap): List<OcrLine> =
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).await().textBlocks.flatMap { it.lines }
            .mapNotNull { line -> line.boundingBox?.let { OcrLine(line.text, it) } }

    suspend fun fromUri(context: Context, uri: Uri): String =
        recognizer.process(InputImage.fromFilePath(context, uri)).await().text
}
