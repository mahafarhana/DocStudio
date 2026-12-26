package com.docstudio.app.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.docstudio.app.R
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object FileUtils {
    private const val WORK_DIR = "work"
    private const val MAX_NAME_CHARS = 120

    /** File systems allow 255 bytes per name; Bengali and similar scripts use 3 bytes per character. */
    private const val MAX_NAME_BYTES = 220
    private const val STALE_AFTER_MS = 24L * 60 * 60 * 1000

    fun workDir(context: Context): File = File(context.cacheDir, WORK_DIR).apply { mkdirs() }

    fun workFile(context: Context, ext: String): File = File(workDir(context), "${UUID.randomUUID()}.$ext")

    fun copyToWork(context: Context, uri: Uri, ext: String): File {
        val target = workFile(context, ext)
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.getString(R.string.error_read_file))
        input.use { source -> target.outputStream().use { source.copyTo(it) } }
        return target
    }

    fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index)?.let { return it }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    fun size(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) return cursor.getLong(index)
                }
            }
        }
        return -1L
    }

    /** True for text files, judged by MIME type first since many providers omit the .txt extension. */
    fun isPlainText(context: Context, uri: Uri, name: String): Boolean {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return mime?.startsWith("text/") == true || name.endsWith(".txt", ignoreCase = true)
    }

    fun timestampName(prefix: String): String =
        "${prefix}_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun baseName(name: String): String = name.substringBeforeLast('.', name)

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.US)

    /** Makes [name] safe as a file name, leaving room for a page number, " (1)" and extension. */
    fun sanitize(name: String): String {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim()
        val out = StringBuilder()
        var bytes = 0
        var index = 0
        while (index < clean.length) {
            val codePoint = clean.codePointAt(index)
            val chars = Character.charCount(codePoint)
            index += chars
            if (codePoint in 0xD800..0xDFFF) continue // half of a cut-off emoji
            bytes += when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            if (bytes > MAX_NAME_BYTES || out.length + chars > MAX_NAME_CHARS) break
            out.appendCodePoint(codePoint)
        }
        return out.trim().toString().ifBlank { "DocStudio" }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB")
        var value = bytes / 1024.0
        var unit = 0
        // 1023.95 and up would be rounded to "1024.0", so it moves to the next unit.
        while (value >= 1023.95 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unit])
    }

    fun workDirSize(context: Context): Long =
        workDir(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clearWorkDir(context: Context) {
        workDir(context).listFiles()?.forEach { it.deleteRecursively() }
    }

    fun deleteStaleWorkFiles(context: Context) {
        val cutoff = System.currentTimeMillis() - STALE_AFTER_MS
        workDir(context).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    }
}
