package com.docstudio.app.engine

import java.io.Closeable
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Writes [LayoutPage]s as a Word document that looks like the source. Text rows are ordinary editable
 * paragraphs with exact spacing, indents and tab stops; pictures float behind them. Rows that would
 * collide with the one above (side-by-side blocks of different sizes) become text boxes.
 *
 * With [keepPages] each source page is one Word page; otherwise everything flows continuously.
 */
class LayoutDocxWriter(out: OutputStream, private val keepPages: Boolean) : Closeable {

    private val zip = ZipOutputStream(out)
    private val body = StringBuilder()
    private val relations = StringBuilder()
    private var pictureCount = 0
    private var drawingId = 0
    private var section: String? = null

    init {
        put("[Content_Types].xml", CONTENT_TYPES.toByteArray())
        put("_rels/.rels", ROOT_RELS.toByteArray())
        put("word/settings.xml", SETTINGS.toByteArray())
    }

    private class Line(val row: TextRow, val top: Float, val height: Float, val before: Float) {
        val floats = StringBuilder()
    }

    fun addPage(page: LayoutPage) {
        if (keepPages) {
            // A section's properties sit in its last paragraph, which is only known to be last now.
            section?.let { body.append(emptyParagraph(0f, 1f, "", it)) }
            section = sectionProperties(page)
        } else if (section == null) {
            section = sectionProperties(page)
        }

        val start = if (keepPages) TOP_MARGIN else contentTop(page)
        val lines = ArrayList<Line>()
        val boxed = ArrayList<TextRow>()
        var cursor = start + ANCHOR_HEIGHT
        for (row in page.rows) {
            val top = row.baseline - row.size * ASCENT
            if (top < cursor - row.size * 0.3f) {
                boxed += row
            } else {
                val at = max(top, cursor)
                lines += Line(row, at, row.size * LINE_HEIGHT, at - cursor)
                cursor = at + row.size * LINE_HEIGHT
            }
        }

        // Kept pages position everything on the page. Flowing text can't, so there each float hangs
        // on the paragraph it sits next to and travels with it.
        val pageFloats = StringBuilder()
        fun place(x: Float, y: Float, xml: (Float, String) -> String) {
            val host = if (keepPages) null else lines.lastOrNull { it.top <= y + 2 } ?: lines.firstOrNull()
            if (host == null) pageFloats.append(xml(if (keepPages) y else y - start, if (keepPages) "page" else "paragraph"))
            // Word measures from above the paragraph's "space before".
            else host.floats.append(xml(y - (host.top - host.before), "paragraph"))
        }
        page.pictures.forEach { p -> place(p.x, p.y) { y, from -> picture(p, y, from) } }
        val textRight = page.rows.flatMap { it.segments }.maxOfOrNull { it.right } ?: 0f
        val textLeft = page.rows.flatMap { it.segments }.minOfOrNull { it.left } ?: 0f
        boxed.forEach { row ->
            row.segments.forEach { s ->
                val y = row.baseline - row.size * ASCENT
                place(s.left, y) { top, from -> textBox(s, row.size, page.width, top, from) }
            }
        }

        body.append(emptyParagraph(0f, ANCHOR_HEIGHT, pageFloats.toString(), null))
        var bottom = start + ANCHOR_HEIGHT
        lines.forEach { line ->
            body.append(textParagraph(line, page.width, textLeft, textRight))
            bottom = line.top + line.height
        }
        if (!keepPages) {
            val end = page.pictures.maxOfOrNull { it.y + it.height } ?: 0f
            val space = min(end, page.height - TOP_MARGIN * 2) - bottom
            if (space > 1f) body.append(emptyParagraph(space, ANCHOR_HEIGHT, "", null))
        }
    }

    override fun close() {
        val xml = StringBuilder(DOCUMENT_START).append(body)
        if (body.isEmpty()) xml.append("<w:p/>")
        section?.let(xml::append)
        xml.append("</w:body></w:document>")
        put("word/document.xml", xml.toString().toByteArray())
        put("word/_rels/document.xml.rels", ("$RELS_START$relations</Relationships>").toByteArray())
        zip.finish()
        zip.flush()
    }

    private fun put(name: String, data: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
    }

    private fun contentTop(page: LayoutPage): Float {
        val text = page.rows.minOfOrNull { it.baseline - it.size * ASCENT }
        val top = listOfNotNull(text, page.pictures.minOfOrNull { it.y }).minOrNull() ?: 0f
        return max(0f, top - ANCHOR_HEIGHT)
    }

    private fun sectionProperties(page: LayoutPage): String {
        val landscape = if (page.width > page.height) " w:orient=\"landscape\"" else ""
        val top = twips(TOP_MARGIN)
        val side = twips(SIDE_MARGIN)
        return "<w:sectPr><w:type w:val=\"nextPage\"/><w:pgSz w:w=\"${twips(page.width)}\" w:h=\"${twips(page.height)}\"$landscape/>" +
            "<w:pgMar w:top=\"$top\" w:right=\"$side\" w:bottom=\"$BOTTOM_MARGIN_TWIPS\" w:left=\"$side\" w:header=\"0\" w:footer=\"0\" w:gutter=\"0\"/></w:sectPr>"
    }

    private fun emptyParagraph(before: Float, height: Float, floats: String, sectPr: String?): String =
        "<w:p><w:pPr>${spacing(before, height)}${sectPr.orEmpty()}</w:pPr>$floats</w:p>"

    private fun spacing(before: Float, height: Float) =
        "<w:spacing w:before=\"${twips(max(0f, before))}\" w:after=\"0\" w:line=\"${max(20, twips(height))}\" w:lineRule=\"exact\"/>"

    private fun textParagraph(line: Line, pageWidth: Float, textLeft: Float, textRight: Float): String {
        val segments = line.row.segments
        val first = segments.first()
        val centered = segments.size == 1 && first.right - first.left < pageWidth * 0.8f &&
            abs((first.left + first.right) - pageWidth) < 8 && first.left - textLeft > 10
        val sb = StringBuilder("<w:p><w:pPr>")
        val stops = segments.drop(1).mapIndexed { i, s ->
            // Text ending at the right edge stays flush there even if Word's font is a little wider.
            val flushRight = i == segments.size - 2 && s.right > textRight - 3
            s to flushRight
        }
        if (stops.isNotEmpty()) {
            sb.append("<w:tabs>")
            stops.forEach { (s, flushRight) ->
                val at = twips((if (flushRight) s.right else s.left) - SIDE_MARGIN)
                sb.append("<w:tab w:val=\"${if (flushRight) "right" else "left"}\" w:pos=\"$at\"/>")
            }
            sb.append("</w:tabs>")
        }
        sb.append(spacing(line.before, line.height))
        if (centered) sb.append("<w:jc w:val=\"center\"/>")
        // The right indent reaches the page edge, so a slightly wider font doesn't wrap the line.
        else sb.append("<w:ind w:left=\"${twips(first.left - SIDE_MARGIN)}\" w:right=\"-${twips(SIDE_MARGIN)}\"/>")
        sb.append("</w:pPr>").append(line.floats)
        segments.forEachIndexed { i, s ->
            if (i > 0) sb.append("<w:r><w:tab/></w:r>")
            s.runs.forEach { sb.append(run(it)) }
        }
        return sb.append("</w:p>").toString()
    }

    private fun run(run: TextRun): String {
        val s = run.style
        val font = DocxWriter.escape(s.font)
        val complex = if (run.text.any { it in '\u0980'..'\u09FF' }) "Nirmala UI" else font
        val size = (s.size * 2).roundToInt().coerceAtLeast(2)
        val sb = StringBuilder("<w:r><w:rPr><w:rFonts w:ascii=\"$font\" w:hAnsi=\"$font\" w:eastAsia=\"$font\" w:cs=\"$complex\"/>")
        if (s.bold) sb.append("<w:b/><w:bCs/>")
        if (s.italic) sb.append("<w:i/><w:iCs/>")
        if (s.color != 0) sb.append(String.format(Locale.US, "<w:color w:val=\"%06X\"/>", s.color))
        sb.append("<w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/></w:rPr>")
        return sb.append("<w:t xml:space=\"preserve\">${DocxWriter.escape(run.text)}</w:t></w:r>").toString()
    }

    private fun anchor(x: Float, y: Float, w: Float, h: Float, from: String, behind: Boolean, content: String): String {
        val id = ++drawingId
        return "<wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\" relativeHeight=\"$id\" " +
            "behindDoc=\"${if (behind) 1 else 0}\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/>" +
            "<wp:positionH relativeFrom=\"page\"><wp:posOffset>${emu(x)}</wp:posOffset></wp:positionH>" +
            "<wp:positionV relativeFrom=\"$from\"><wp:posOffset>${emu(y)}</wp:posOffset></wp:positionV>" +
            "<wp:extent cx=\"${emu(w)}\" cy=\"${emu(h)}\"/><wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/><wp:wrapNone/>" +
            "<wp:docPr id=\"$id\" name=\"Item $id\"/><wp:cNvGraphicFramePr/>$content</wp:anchor>"
    }

    private fun geometry(w: Float, h: Float) =
        "<a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>"

    private fun picture(p: LayoutPicture, y: Float, from: String): String {
        val n = ++pictureCount
        put("word/media/image$n.${p.ext}", p.data)
        relations.append("<Relationship Id=\"img$n\" Type=\"$OFFICE_REL/image\" Target=\"media/image$n.${p.ext}\"/>")
        val content = "<a:graphic><a:graphicData uri=\"$PICTURE_NS\"><pic:pic>" +
            "<pic:nvPicPr><pic:cNvPr id=\"$n\" name=\"image$n.${p.ext}\"/><pic:cNvPicPr/></pic:nvPicPr>" +
            "<pic:blipFill><a:blip r:embed=\"img$n\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
            "<pic:spPr>${geometry(p.width, p.height)}</pic:spPr></pic:pic></a:graphicData></a:graphic>"
        return "<w:r><w:drawing>${anchor(p.x, y, p.width, p.height, from, true, content)}</w:drawing></w:r>"
    }

    private fun textBox(s: TextSegment, size: Float, pageWidth: Float, y: Float, from: String): String {
        val height = size * LINE_HEIGHT
        val width = min((s.right - s.left) * 1.15f + 6, max(20f, pageWidth - s.left))
        val text = "<w:txbxContent><w:p><w:pPr>${spacing(0f, height)}</w:pPr>${s.runs.joinToString("") { run(it) }}</w:p></w:txbxContent>"
        val content = "<a:graphic><a:graphicData uri=\"$SHAPE_NS\"><wps:wsp><wps:cNvSpPr txBox=\"1\"/>" +
            "<wps:spPr>${geometry(width, height)}<a:noFill/><a:ln><a:noFill/></a:ln></wps:spPr><wps:txbx>$text</wps:txbx>" +
            "<wps:bodyPr wrap=\"square\" lIns=\"0\" tIns=\"0\" rIns=\"0\" bIns=\"0\" anchor=\"t\"><a:noAutofit/></wps:bodyPr></wps:wsp></a:graphicData></a:graphic>"
        val vertical = if (from == "page") "page" else "text"
        val style = String.format(
            Locale.US, "position:absolute;margin-left:%.1fpt;margin-top:%.1fpt;width:%.1fpt;height:%.1fpt;" +
                "mso-position-horizontal-relative:page;mso-position-vertical-relative:%s", s.left, y, width, height, vertical
        )
        return "<w:r><mc:AlternateContent><mc:Choice Requires=\"wps\"><w:drawing>" +
            anchor(s.left, y, width, height, from, false, content) + "</w:drawing></mc:Choice><mc:Fallback><w:pict>" +
            "<v:rect style=\"$style\" filled=\"f\" stroked=\"f\"><v:textbox inset=\"0,0,0,0\">$text</v:textbox></v:rect>" +
            "</w:pict></mc:Fallback></mc:AlternateContent></w:r>"
    }

    private fun twips(pt: Float) = (pt * 20).roundToInt()
    private fun emu(pt: Float) = (pt * 12700).roundToLong()

    private companion object {
        /** Where Word puts the baseline inside an exact-height line, in font sizes from its top. */
        const val ASCENT = 0.96f
        const val LINE_HEIGHT = 1.2f
        const val ANCHOR_HEIGHT = 1f
        const val TOP_MARGIN = 6f
        const val SIDE_MARGIN = 18f
        const val BOTTOM_MARGIN_TWIPS = 0

        const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        const val OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val PACKAGE = "http://schemas.openxmlformats.org/package/2006"
        const val PICTURE_NS = "http://schemas.openxmlformats.org/drawingml/2006/picture"
        const val SHAPE_NS = "http://schemas.microsoft.com/office/word/2010/wordprocessingShape"
        const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val WORD_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml"

        const val CONTENT_TYPES = "$XML<Types xmlns=\"$PACKAGE/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/>" +
            "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"$WORD_TYPE.document.main+xml\"/>" +
            "<Override PartName=\"/word/settings.xml\" ContentType=\"$WORD_TYPE.settings+xml\"/></Types>"
        const val RELS_START = "$XML<Relationships xmlns=\"$PACKAGE/relationships\">" +
            "<Relationship Id=\"settings\" Type=\"$OFFICE_REL/settings\" Target=\"settings.xml\"/>"
        const val ROOT_RELS = "$XML<Relationships xmlns=\"$PACKAGE/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/officeDocument\" Target=\"word/document.xml\"/></Relationships>"
        const val SETTINGS = "$XML<w:settings xmlns:w=\"$W_NS\"><w:compat><w:compatSetting w:name=\"compatibilityMode\" " +
            "w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"15\"/></w:compat></w:settings>"
        const val DOCUMENT_START = "$XML<w:document xmlns:w=\"$W_NS\" xmlns:r=\"$OFFICE_REL\" " +
            "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
            "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:pic=\"$PICTURE_NS\" xmlns:wps=\"$SHAPE_NS\" " +
            "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" xmlns:v=\"urn:schemas-microsoft-com:vml\"><w:body>"
    }
}
