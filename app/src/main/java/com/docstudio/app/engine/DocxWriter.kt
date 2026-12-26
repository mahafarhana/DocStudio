package com.docstudio.app.engine

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes a standards-compliant .docx (Office Open XML) package without external libraries. */
object DocxWriter {

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""

    private const val ROOT_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""

    fun write(blocks: List<DocBlock>, out: OutputStream) {
        val zip = ZipOutputStream(out)
        zip.putText("[Content_Types].xml", CONTENT_TYPES)
        zip.putText("_rels/.rels", ROOT_RELS)
        zip.putText("word/document.xml", document(blocks))
        zip.finish()
        zip.flush()
    }

    private fun ZipOutputStream.putText(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun document(blocks: List<DocBlock>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
        blocks.forEach { block ->
            when (block) {
                is DocBlock.Heading -> {
                    val size = when (block.level) { 0 -> 48; 1 -> 36; else -> 28 }
                    sb.append(paragraph(block.text, size, bold = true, spacingAfter = 160, spacingBefore = 200))
                }
                is DocBlock.Paragraph -> sb.append(
                    paragraph(
                        block.text, 22, block.bold,
                        spacingAfter = if (block.compact) 0 else 120,
                        spacingBefore = 0
                    )
                )
                is DocBlock.Bullet -> sb.append(paragraph("• " + block.text, 22, false, 60, 0, indentLeft = 360))
                DocBlock.PageBreak -> sb.append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")
            }
        }
        sb.append(
            """<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr>"""
        )
        sb.append("</w:body></w:document>")
        return sb.toString()
    }

    private fun paragraph(
        text: String,
        sizeHalfPoints: Int,
        bold: Boolean,
        spacingAfter: Int,
        spacingBefore: Int,
        indentLeft: Int = 0
    ): String {
        val sb = StringBuilder("<w:p><w:pPr>")
        sb.append("""<w:spacing w:before="$spacingBefore" w:after="$spacingAfter"/>""")
        if (indentLeft > 0) sb.append("""<w:ind w:left="$indentLeft"/>""")
        sb.append("</w:pPr>")
        if (text.isNotEmpty()) {
            sb.append("<w:r><w:rPr>")
            sb.append("""<w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/>""")
            if (bold) sb.append("<w:b/>")
            sb.append("""<w:sz w:val="$sizeHalfPoints"/><w:szCs w:val="$sizeHalfPoints"/>""")
            sb.append("</w:rPr>")
            sb.append("""<w:t xml:space="preserve">""")
            sb.append(
                escape(text)
                    .replace("\t", """</w:t><w:tab/><w:t xml:space="preserve">""")
                    .replace("\n", """</w:t><w:br/><w:t xml:space="preserve">""")
            )
            sb.append("</w:t></w:r>")
        }
        sb.append("</w:p>")
        return sb.toString()
    }

    internal fun escape(value: String): String {
        val sb = StringBuilder(value.length + 16)
        value.forEach { c ->
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\t' || c == '\n' -> sb.append(c)
                c == '\r' -> Unit
                c.code < 0x20 || c == '\uFFFE' || c == '\uFFFF' -> Unit
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}
