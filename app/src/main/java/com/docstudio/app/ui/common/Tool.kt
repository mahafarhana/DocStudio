package com.docstudio.app.ui.common

import android.content.Context
import android.content.Intent
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.docstudio.app.R
import com.docstudio.app.ui.tools.ConvertActivity
import com.docstudio.app.ui.tools.ConvertMode
import com.docstudio.app.ui.tools.DocMakerActivity
import com.docstudio.app.ui.tools.EditWordActivity
import com.docstudio.app.ui.tools.ImageMakerActivity
import com.docstudio.app.ui.tools.OrganizePdfActivity
import com.docstudio.app.ui.tools.PdfMakerActivity
import com.docstudio.app.ui.tools.PdfToolActivity
import com.docstudio.app.ui.tools.PdfToolMode
import com.docstudio.app.ui.tools.ScanMode
import com.docstudio.app.ui.tools.ScannerActivity
import com.docstudio.app.ui.tools.SignPdfActivity

enum class Tool(
    @param:StringRes val title: Int,
    @param:StringRes val subtitle: Int,
    @param:DrawableRes val icon: Int,
    @param:ColorRes val background: Int,
    @param:ColorRes val foreground: Int
) {
    PDF_MAKER(R.string.tool_pdf_maker, R.string.tool_pdf_maker_sub, R.drawable.ic_pdf, R.color.tool_pdf_bg, R.color.tool_pdf_fg),
    DOC_MAKER(R.string.tool_doc_maker, R.string.tool_doc_maker_sub, R.drawable.ic_doc, R.color.tool_doc_bg, R.color.tool_doc_fg),
    IMAGE_MAKER(R.string.tool_image_maker, R.string.tool_image_maker_sub, R.drawable.ic_image, R.color.tool_img_bg, R.color.tool_img_fg),
    PDF_TO_DOC(R.string.tool_pdf_to_doc, R.string.tool_pdf_to_doc_sub, R.drawable.ic_swap, R.color.tool_conv_bg, R.color.tool_conv_fg),
    DOC_TO_PDF(R.string.tool_doc_to_pdf, R.string.tool_doc_to_pdf_sub, R.drawable.ic_swap, R.color.tool_conv2_bg, R.color.tool_conv2_fg),
    IMAGE_SCANNER(R.string.tool_image_scanner, R.string.tool_image_scanner_sub, R.drawable.ic_camera, R.color.tool_scan_bg, R.color.tool_scan_fg),
    PDF_SCANNER(R.string.tool_pdf_scanner, R.string.tool_pdf_scanner_sub, R.drawable.ic_scan, R.color.tool_scan2_bg, R.color.tool_scan2_fg),
    EDIT_WORD(R.string.tool_edit_word, R.string.tool_edit_word_sub, R.drawable.ic_edit, R.color.tool_doc_bg, R.color.tool_doc_fg),
    ORGANIZE_PDF(R.string.tool_organize_pdf, R.string.tool_organize_pdf_sub, R.drawable.ic_pages, R.color.tool_pdf_bg, R.color.tool_pdf_fg),
    SIGN_PDF(R.string.tool_sign_pdf, R.string.tool_sign_pdf_sub, R.drawable.ic_sign, R.color.tool_conv2_bg, R.color.tool_conv2_fg),
    COMPRESS_PDF(R.string.tool_compress_pdf, R.string.tool_compress_pdf_sub, R.drawable.ic_compress, R.color.tool_img_bg, R.color.tool_img_fg),
    PROTECT_PDF(R.string.tool_protect_pdf, R.string.tool_protect_pdf_sub, R.drawable.ic_lock, R.color.tool_conv_bg, R.color.tool_conv_fg),
    WATERMARK_PDF(R.string.tool_watermark_pdf, R.string.tool_watermark_pdf_sub, R.drawable.ic_watermark, R.color.tool_scan_bg, R.color.tool_scan_fg);

    fun intent(context: Context): Intent = when (this) {
        PDF_MAKER -> Intent(context, PdfMakerActivity::class.java)
        DOC_MAKER -> Intent(context, DocMakerActivity::class.java)
        IMAGE_MAKER -> Intent(context, ImageMakerActivity::class.java)
        PDF_TO_DOC -> ConvertActivity.intent(context, ConvertMode.PDF_TO_DOC)
        DOC_TO_PDF -> ConvertActivity.intent(context, ConvertMode.DOC_TO_PDF)
        IMAGE_SCANNER -> ScannerActivity.intent(context, ScanMode.IMAGE)
        PDF_SCANNER -> ScannerActivity.intent(context, ScanMode.PDF)
        EDIT_WORD -> EditWordActivity.intent(context)
        ORGANIZE_PDF -> Intent(context, OrganizePdfActivity::class.java)
        SIGN_PDF -> Intent(context, SignPdfActivity::class.java)
        COMPRESS_PDF -> PdfToolActivity.intent(context, PdfToolMode.COMPRESS)
        PROTECT_PDF -> PdfToolActivity.intent(context, PdfToolMode.PROTECT)
        WATERMARK_PDF -> PdfToolActivity.intent(context, PdfToolMode.WATERMARK)
    }
}
