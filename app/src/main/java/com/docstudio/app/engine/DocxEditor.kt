package com.docstudio.app.engine

import android.content.Context
import com.docstudio.app.R
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Changes the text of a Word file and leaves everything else in it untouched: pictures, fonts,
 * tables and positions. Text before and after a tab or line break is offered as separate fields.
 */
class DocxEditor private constructor(private val file: File, private val parts: Map<String, String>) {

    /** One piece of text in the XML. Bold or coloured words split a sentence into several. */
    private class Node(val start: Int, val end: Int, val text: String)

    private class Field(val part: String, val nodes: List<Node>) {
        val text = nodes.joinToString("") { it.text }
    }

    private val fields: List<Field> = parts.flatMap { (name, xml) -> read(name, xml) }

    val texts: List<String> get() = fields.map { it.text }

    /** Writes the document with [texts], which must have as many entries as [DocxEditor.texts]. */
    fun save(texts: List<String>, out: OutputStream) {
        require(texts.size == fields.size)
        val changed = fields.zip(texts).filter { (field, text) -> field.text != text }.groupBy { it.first.part }
        ZipFile(file).use { source ->
            ZipOutputStream(out).use { zip ->
                for (entry in source.entries()) {
                    zip.putNextEntry(ZipEntry(entry.name))
                    val edits = changed[entry.name]
                    if (edits == null) source.getInputStream(entry).use { it.copyTo(zip) }
                    else zip.write(replace(parts.getValue(entry.name), edits).toByteArray())
                    zip.closeEntry()
                }
            }
        }
    }

    private fun replace(xml: String, edits: List<Pair<Field, String>>): String {
        val pieces = edits.flatMap { (field, text) -> splice(field, text) }.sortedBy { it.first.start }
        val result = StringBuilder(xml.length + 256)
        var position = 0
        for ((node, text) in pieces) {
            result.append(xml, position, node.start).append(OPEN).append(encode(text)).append(CLOSE)
            position = node.end
        }
        return result.append(xml, position, xml.length).toString()
    }

    /** Puts the change into the piece of text where it was made, so the rest keeps its formatting. */
    private fun splice(field: Field, text: String): List<Pair<Node, String>> {
        val old = field.text
        val shortest = minOf(old.length, text.length)
        var from = 0
        while (from < shortest && old[from] == text[from]) from++
        if (from > 0 && old[from - 1].isHighSurrogate()) from--
        var same = 0
        while (same < shortest - from && old[old.length - 1 - same] == text[text.length - 1 - same]) same++
        if (same > 0 && old[old.length - same].isLowSurrogate()) same--
        val to = old.length - same
        val added = text.substring(from, text.length - same)

        var position = 0
        var inserted = false
        return field.nodes.map { node ->
            val begin = position
            val end = begin + node.text.length
            position = end
            val head = node.text.take((from - begin).coerceIn(0, node.text.length))
            val tail = node.text.drop((to - begin).coerceIn(0, node.text.length))
            val here = !inserted && (from < end || (from == end && to == end) || node === field.nodes.last())
            if (here) inserted = true
            node to head + (if (here) added else "") + tail
        }.filter { (node, value) -> node.text != value }
    }

    private fun read(part: String, xml: String): List<Field> {
        val found = ArrayList<Field>()
        val paragraphs = ArrayDeque<MutableList<Node>>()
        var fallback = 0
        fun flush() {
            val nodes = paragraphs.lastOrNull() ?: return
            if (nodes.any { it.text.isNotBlank() }) found += Field(part, nodes.toList())
            nodes.clear()
        }
        for (tag in TAG.findAll(xml)) {
            val closing = tag.groupValues[1].isNotEmpty()
            val empty = tag.value.endsWith("/>")
            val name = tag.groupValues[2]
            // Old copies of text boxes, kept for programs from before Word 2010.
            if (name == "mc:Fallback") {
                if (closing) fallback-- else if (!empty) fallback++
                continue
            }
            if (fallback > 0) continue
            when (name) {
                "w:p" -> if (closing) { flush(); paragraphs.removeLastOrNull() } else if (!empty) paragraphs.addLast(mutableListOf())
                "w:t" -> if (!closing && !empty) {
                    val start = tag.range.last + 1
                    val end = xml.indexOf(CLOSE, start)
                    if (end >= 0) paragraphs.lastOrNull()?.add(Node(tag.range.first, end + CLOSE.length, decode(xml.substring(start, end))))
                }
                else -> flush()
            }
        }
        return found.sortedBy { it.nodes.first().start }
    }

    companion object {
        private const val OPEN = "<w:t xml:space=\"preserve\">"
        private const val CLOSE = "</w:t>"
        private const val MAX_XML = 60L * 1024 * 1024
        private val TAG = Regex("<(/?)(w:p|w:t|w:tab|w:br|w:cr|mc:Fallback)(?:\\s[^<>]*)?/?>")
        private val PART = Regex("word/(document|header\\d*|footer\\d*|footnotes)\\.xml")
        private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos);")

        fun open(context: Context, file: File): DocxEditor {
            val invalid = { IOException(context.getString(R.string.error_invalid_docx)) }
            val parts = LinkedHashMap<String, String>()
            try {
                ZipFile(file).use { zip ->
                    val names = zip.entries().asSequence().filter { PART.matches(it.name) }.toList()
                    // The main text first, then headers and footers.
                    names.sortedBy { if (it.name == "word/document.xml") 0 else 1 }.forEach { entry ->
                        if (entry.size > MAX_XML) throw IOException(context.getString(R.string.error_out_of_memory))
                        parts[entry.name] = zip.getInputStream(entry).use { it.readBytes().decodeToString() }
                    }
                }
            } catch (e: ZipException) {
                throw invalid()
            }
            if ("word/document.xml" !in parts) throw invalid()
            return DocxEditor(file, parts)
        }

        private fun decode(text: String): String = ENTITY.replace(text) { match ->
            when (val name = match.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> {
                    val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
                }
            }
        }

        private fun encode(text: String): String = text.replace("\r\n", "\n").split('\n').joinToString("$CLOSE<w:br/>$OPEN") { line ->
            // XML allows no control characters.
            line.filter { it >= ' ' || it == '\t' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        }
    }
}
