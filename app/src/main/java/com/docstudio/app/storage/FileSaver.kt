package com.docstudio.app.storage

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.docstudio.app.R
import java.io.File
import java.io.IOException
import java.io.OutputStream

data class OutputFile(val file: File, val displayName: String, val mime: String)

data class SavedItem(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val location: String
)

object FileSaver {
    const val FOLDER = "DocStudio"

    fun deviceLocationLabel(mime: String): String {
        val root = if (mime.startsWith("image/")) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOCUMENTS
        return "$root/$FOLDER"
    }

    fun saveToDevice(context: Context, output: OutputFile): SavedItem =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveScoped(context, output) else saveLegacy(context, output)

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveScoped(context: Context, output: OutputFile): SavedItem {
        val resolver = context.contentResolver
        val collection = if (output.mime.startsWith("image/")) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, output.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, output.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, deviceLocationLabel(output.mime))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IOException(context.getString(R.string.error_create_file))
        try {
            val stream = resolver.openOutputStream(uri)
                ?: throw IOException(context.getString(R.string.error_create_file))
            stream.use { copy(output.file, it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return SavedItem(
            uri = uri,
            name = FileUtils.displayName(context, uri),
            mime = output.mime,
            size = output.file.length(),
            location = deviceLocationLabel(output.mime)
        )
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, output: OutputFile): SavedItem {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) throw SecurityException(context.getString(R.string.error_storage_permission))

        val rootType = if (output.mime.startsWith("image/")) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOCUMENTS
        val dir = File(Environment.getExternalStoragePublicDirectory(rootType), FOLDER)
        if (!dir.exists() && !dir.mkdirs()) throw IOException(context.getString(R.string.error_create_file))
        val target = uniqueFile(dir, output.displayName)
        output.file.copyTo(target, overwrite = false)
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(output.mime), null)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        return SavedItem(uri, target.name, output.mime, target.length(), deviceLocationLabel(output.mime))
    }

    fun saveToUri(context: Context, output: OutputFile, target: Uri): SavedItem {
        val resolver = context.contentResolver
        val stream = runCatching { resolver.openOutputStream(target, "wt") }.getOrNull()
            ?: resolver.openOutputStream(target, "w")
            ?: throw IOException(context.getString(R.string.error_create_file))
        stream.use { copy(output.file, it) }
        runCatching {
            resolver.takePersistableUriPermission(
                target,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        return SavedItem(
            uri = target,
            name = FileUtils.displayName(context, target),
            mime = output.mime,
            size = output.file.length(),
            location = context.getString(R.string.location_custom)
        )
    }

    fun saveToTree(context: Context, output: OutputFile, treeUri: Uri): SavedItem {
        val tree = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IOException(context.getString(R.string.error_create_file))
        val created = tree.createFile(output.mime, FileUtils.baseName(output.displayName))
            ?: throw IOException(context.getString(R.string.error_create_file))
        val stream = context.contentResolver.openOutputStream(created.uri)
            ?: throw IOException(context.getString(R.string.error_create_file))
        stream.use { copy(output.file, it) }
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        return SavedItem(
            uri = created.uri,
            name = created.name ?: output.displayName,
            mime = output.mime,
            size = output.file.length(),
            location = tree.name ?: context.getString(R.string.location_custom)
        )
    }

    private fun copy(source: File, out: OutputStream) {
        source.inputStream().use { it.copyTo(out) }
        out.flush()
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = FileUtils.baseName(name)
        val ext = FileUtils.extension(name)
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, if (ext.isEmpty()) "$base ($index)" else "$base ($index).$ext")
            index++
        }
        return candidate
    }
}
