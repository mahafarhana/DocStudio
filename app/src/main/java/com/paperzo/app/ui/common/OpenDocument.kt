package com.paperzo.app.ui.common

import android.content.Context
import android.net.Uri
import com.paperzo.app.R
import com.paperzo.app.data.Mime
import com.paperzo.app.storage.FileActions
import com.paperzo.app.ui.tools.EditWordActivity
import com.paperzo.app.ui.tools.PdfViewerActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Opens PDFs in Paperzo's own viewer, and asks for Word files because many phones cannot edit them. */
fun Context.openDocument(uri: Uri, mime: String) {
    when (mime) {
        Mime.PDF -> startActivity(PdfViewerActivity.intent(this, uri))
        Mime.DOCX -> MaterialAlertDialogBuilder(this)
            .setTitle(R.string.open_word_title)
            .setItems(arrayOf(getString(R.string.open_word_edit), getString(R.string.open_in_other_app))) { _, choice ->
                if (choice == 0) startActivity(EditWordActivity.intent(this, uri)) else FileActions.open(this, uri, mime)
            }
            .show()
        else -> FileActions.open(this, uri, mime)
    }
}
