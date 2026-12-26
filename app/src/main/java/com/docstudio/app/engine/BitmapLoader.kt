package com.docstudio.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.docstudio.app.R
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

object BitmapLoader {

    /** Decodes an image downsampled to [maxDim] on its longest side, honouring EXIF rotation. */
    fun load(context: Context, uri: Uri, maxDim: Int): Bitmap {
        val resolver = context.contentResolver
        val bounds = readBounds(context, uri)

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException(context.getString(R.string.error_decode_image))

        val rotation = readRotation(context, uri)
        val largest = max(decoded.width, decoded.height)
        val scale = if (largest > maxDim) maxDim.toFloat() / largest else 1f
        if (rotation == 0 && scale == 1f) return decoded

        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation.toFloat())
        }
        val result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (result !== decoded) decoded.recycle()
        return result
    }

    data class ImageInfo(val width: Int, val height: Int, val rotation: Int)

    /** Reads dimensions and EXIF rotation without decoding pixels. */
    fun probe(context: Context, uri: Uri): ImageInfo {
        val bounds = readBounds(context, uri)
        return ImageInfo(bounds.outWidth, bounds.outHeight, readRotation(context, uri))
    }

    private fun readBounds(context: Context, uri: Uri): BitmapFactory.Options {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // A bounds-only decode always returns null, so success is judged by the stream opening
        // and the dimensions being filled in, never by decodeStream's return value.
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.error_read_file))
        input.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException(context.getString(R.string.error_decode_image))
        }
        return bounds
    }

    /**
     * Decodes an unrotated image as consecutive horizontal bands of [bandHeight] source pixels,
     * downsampled so each band is at most [maxWidth] wide. Returns false if the format can't be
     * region-decoded, in which case no band was delivered.
     */
    fun loadBands(context: Context, uri: Uri, bandHeight: Int, maxWidth: Int, onBand: (Bitmap) -> Unit): Boolean {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.error_read_file))
        val decoder = input.use {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(it)
                } else {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(it, false)
                }
            }.getOrNull()
        } ?: return false
        try {
            var sample = 1
            while (decoder.width / (sample * 2) >= maxWidth) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var top = 0
            while (top < decoder.height) {
                val bottom = min(top + bandHeight, decoder.height)
                val band = decoder.decodeRegion(Rect(0, top, decoder.width, bottom), options)
                    ?: throw IOException(context.getString(R.string.error_decode_image))
                onBand(band)
                top = bottom
            }
        } finally {
            decoder.recycle()
        }
        return true
    }

    private fun readRotation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
    } catch (e: Exception) {
        0
    }
}
