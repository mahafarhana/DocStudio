package com.docstudio.app.data

object Mime {
    const val PDF = "application/pdf"
    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val DOC = "application/msword"
    const val TXT = "text/plain"
    const val JPG = "image/jpeg"
    const val PNG = "image/png"
}

enum class FileKind {
    PDF, DOC, IMAGE, OTHER;

    companion object {
        fun of(mime: String): FileKind = when {
            mime == Mime.PDF -> PDF
            mime.startsWith("image/") -> IMAGE
            mime == Mime.DOCX || mime == Mime.DOC || mime.startsWith("text/") -> DOC
            else -> OTHER
        }
    }
}
