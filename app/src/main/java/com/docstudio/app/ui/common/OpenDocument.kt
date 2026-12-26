package com.docstudio.app.ui.common

import android.content.Context
import android.net.Uri
import com.docstudio.app.R
import com.docstudio.app.data.Mime
import com.docstudio.app.storage.FileActions
import com.docstudio.app.ui.tools.EditWordActivity
import com.docstudio.app.ui.tools.PdfViewerActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Opens PDFs in DocStudio's own viewer, and asks for Word files because many phones cannot edit them. */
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
