package com.docstudio.app.engine

import android.content.Context
import android.util.Xml
import com.docstudio.app.R
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.max

/** Reads paragraphs, headings, bullets, bold text and page breaks from a .docx file. */
object DocxReader {

    fun read(context: Context, input: InputStream): List<DocBlock> {
        val xml = ZipInputStream(input.buffered()).use { zip ->
            var found: ByteArray? = null
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    found = zip.readBytes()
                    break
                }
                entry = zip.nextEntry
            }
            found
        } ?: throw IOException(context.getString(R.string.error_invalid_docx))
        return parse(xml)
    }

    private fun parse(xml: ByteArray): List<DocBlock> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xml), "UTF-8")

        val blocks = mutableListOf<DocBlock>()
        val text = StringBuilder()
        var style: String? = null
        var isList: Boolean? = null // null = not stated, so the style decides
        var inParaProps = false
        var runBold = false
        var inRunProps = false
        var boldChars = 0
        var totalChars = 0
        var maxSize = 0
        var brokePage = false
        var depth = 0

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "w:p" -> {
                        depth++
                        if (depth == 1) {
                            text.setLength(0)
                            style = null
                            isList = null
                            boldChars = 0
                            totalChars = 0
                            maxSize = 0
                            brokePage = false
                        }
                    }
                    "w:pStyle" -> style = parser.getAttributeValue(null, "w:val")
                    "w:pPr" -> inParaProps = true
                    "w:numPr" -> isList = true
                    "w:numId" -> if (parser.getAttributeValue(null, "w:val") == "0") isList = false
                    "w:r" -> runBold = false
                    "w:rPr" -> inRunProps = !inParaProps // inside w:pPr it styles the invisible paragraph mark
                    "w:b" -> if (inRunProps) runBold = isOn(parser.getAttributeValue(null, "w:val"))
                    "w:sz" -> if (inRunProps) {
                        maxSize = max(maxSize, parser.getAttributeValue(null, "w:val")?.toIntOrNull() ?: 0)
                    }
                    "w:t" -> {
                        val value = parser.nextText()
                        text.append(value)
                        totalChars += value.length
                        if (runBold) boldChars += value.length
                    }
                    "w:tab" -> if (!inParaProps) text.append('\t')
                    "w:br" -> {
                        if (parser.getAttributeValue(null, "w:type") == "page") {
                            if (text.isNotEmpty()) {
                                blocks += toBlock(text.toString(), style, isList, maxSize, boldChars, totalChars)
                            }
                            blocks += DocBlock.PageBreak
                            text.setLength(0)
                            boldChars = 0
                            totalChars = 0
                            maxSize = 0
                            brokePage = true
                        } else {
                            text.append('\n')
                        }
                    }
                    // Older-Word copy of the content in mc:Choice; reading both would duplicate it.
                    "mc:Fallback" -> skipElement(parser)
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "w:pPr" -> inParaProps = false
                    "w:rPr" -> inRunProps = false
                    "w:p" -> {
                        if (depth == 1) {
                            val value = text.toString()
                            if (value.isNotEmpty() || !brokePage) {
                                blocks += toBlock(value, style, isList, maxSize, boldChars, totalChars)
                            }
                        }
                        depth = (depth - 1).coerceAtLeast(0)
                    }
                }
            }
            event = parser.next()
        }
        return blocks
    }

    /** Moves [parser] from an element's start tag to its matching end tag. */
    private fun skipElement(parser: XmlPullParser) {
        var open = 1
        while (open > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> open++
                XmlPullParser.END_TAG -> open--
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    private fun toBlock(
        value: String,
        style: String?,
        isList: Boolean?,
        maxSize: Int,
        boldChars: Int,
        totalChars: Int
    ): DocBlock {
        val s = style?.lowercase(Locale.US).orEmpty()
        val fullyBold = totalChars > 0 && boldChars == totalChars
        return when {
            s == "title" -> DocBlock.Heading(value, 0)
            s == "heading1" || s == "heading 1" -> DocBlock.Heading(value, 1)
            s.startsWith("heading") -> DocBlock.Heading(value, 2)
            isList ?: s.contains("list") -> DocBlock.Bullet(value.removePrefix("• "))
            value.startsWith("• ") -> DocBlock.Bullet(value.removePrefix("• "))
            value.isNotBlank() && maxSize >= 40 -> DocBlock.Heading(value, 0)
            value.isNotBlank() && maxSize >= 32 -> DocBlock.Heading(value, 1)
            value.isNotBlank() && maxSize >= 26 && fullyBold -> DocBlock.Heading(value, 2)
            else -> DocBlock.Paragraph(value, bold = fullyBold)
        }
    }

    private fun isOn(value: String?): Boolean =
        value == null || !(value == "0" || value.equals("false", true) || value.equals("off", true))
}
