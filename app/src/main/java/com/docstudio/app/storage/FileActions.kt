package com.docstudio.app.storage

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.ui.tools.EditWordActivity
import com.docstudio.app.ui.tools.PdfViewerActivity

object FileActions {
    private val EDITABLE = setOf(Mime.DOCX, Mime.DOC, Mime.TXT)
    private val OWN = setOf(Mime.PDF, Mime.DOCX)

    /**
     * Opens the file in another app. Word and text files open for editing, with permission to save
     * the changes; other apps can only show the file read-only without it.
     */
    fun open(context: Context, uri: Uri, mime: String) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val attempts = if (mime in EDITABLE) {
            listOf(Intent.ACTION_EDIT to (read or write), Intent.ACTION_VIEW to (read or write), Intent.ACTION_VIEW to read)
        } else {
            listOf(Intent.ACTION_VIEW to read)
        }
        var error = R.string.error_no_app_to_open
        for ((action, flags) in attempts) {
            try {
                val intent = Intent(action).setDataAndType(uri, mime).addFlags(flags)
                context.startActivity(if (action == Intent.ACTION_VIEW && mime in OWN) withoutOurselves(context, intent) else intent)
                return
            } catch (e: ActivityNotFoundException) {
                error = R.string.error_no_app_to_open
            } catch (e: SecurityException) {
                // Also thrown when this app may only read the file itself, so try again with less.
                error = R.string.error_file_missing
            }
        }
        Toast.makeText(context, error, Toast.LENGTH_LONG).show()
    }

    /** DocStudio opens these types too, but the user asked for another app. */
    private fun withoutOurselves(context: Context, intent: Intent): Intent =
        Intent.createChooser(intent, context.getString(R.string.open_in_other_app)).putExtra(
            Intent.EXTRA_EXCLUDE_COMPONENTS,
            arrayOf(ComponentName(context, PdfViewerActivity::class.java), ComponentName(context, EditWordActivity::class.java))
        )

    fun share(context: Context, uris: List<Uri>, mimes: List<String>) {
        if (uris.isEmpty()) return
        val mime = mimes.distinct().singleOrNull() ?: "*/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = mime
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val clip = ClipData.newRawUri(null, uris.first())
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip
        try {
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_via)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, R.string.error_no_app_to_share, Toast.LENGTH_LONG).show()
        }
    }

    fun exists(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    fun delete(context: Context, uri: Uri): Boolean = runCatching {
        if (DocumentsContract.isDocumentUri(context, uri)) {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } else {
            context.contentResolver.delete(uri, null, null) > 0
        }
    }.getOrDefault(false)
}
