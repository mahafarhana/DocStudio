package com.docstudio.app.engine

sealed class DocBlock {
    /** level 0 = document title, 1 = heading, 2 = sub-heading */
    data class Heading(val text: String, val level: Int) : DocBlock()
    data class Paragraph(val text: String, val bold: Boolean = false, val compact: Boolean = false) : DocBlock()
    data class Bullet(val text: String) : DocBlock()
    object PageBreak : DocBlock()
}

/**
 * Lightweight markup used by the Doc Maker editor:
 *   # Heading      ## Sub-heading      - bullet      **bold line**      --- page break
 */
object DocMarkup {

    fun parse(title: String, body: String): List<DocBlock> {
        val blocks = mutableListOf<DocBlock>()
        if (title.isNotBlank()) blocks += DocBlock.Heading(title.trim(), 0)
        body.replace("\r\n", "\n").split('\n').forEach { raw ->
            val line = raw.trimEnd()
            blocks += when {
                line.trim() == "---" -> DocBlock.PageBreak
                line.startsWith("## ") -> DocBlock.Heading(line.removePrefix("## ").trim(), 2)
                line.startsWith("# ") -> DocBlock.Heading(line.removePrefix("# ").trim(), 1)
                line.startsWith("- ") || line.startsWith("* ") -> DocBlock.Bullet(line.substring(2).trim())
                isBoldLine(line) -> DocBlock.Paragraph(line.trim().removeSurrounding("**"), bold = true)
                else -> DocBlock.Paragraph(line)
            }
        }
        while (blocks.lastOrNull().let { it is DocBlock.Paragraph && it.text.isBlank() }) blocks.removeAt(blocks.lastIndex)
        return blocks
    }

    fun toEditor(blocks: List<DocBlock>): Pair<String, String> {
        val first = blocks.firstOrNull()
        val title = if (first is DocBlock.Heading && first.level == 0) first.text else ""
        val rest = if (title.isNotEmpty()) blocks.drop(1) else blocks
        val body = rest.joinToString("\n") { block ->
            when (block) {
                is DocBlock.Heading -> if (block.level <= 1) "# ${block.text}" else "## ${block.text}"
                is DocBlock.Bullet -> "- ${block.text}"
                is DocBlock.Paragraph -> if (block.bold) boldLines(block.text) else block.text
                DocBlock.PageBreak -> "---"
            }
        }
        return title to body
    }

    fun toPlainText(blocks: List<DocBlock>): String = blocks.joinToString("\n") { block ->
        when (block) {
            is DocBlock.Heading -> block.text
            is DocBlock.Bullet -> "• ${block.text}"
            is DocBlock.Paragraph -> block.text
            DocBlock.PageBreak -> ""
        }
    }

    fun hasContent(blocks: List<DocBlock>): Boolean = blocks.any { block ->
        when (block) {
            is DocBlock.Heading -> block.text.isNotBlank()
            is DocBlock.Bullet -> block.text.isNotBlank()
            is DocBlock.Paragraph -> block.text.isNotBlank()
            DocBlock.PageBreak -> false
        }
    }

    /** Markup is per line, so each line of a bold paragraph gets its own markers. */
    private fun boldLines(text: String): String =
        text.split('\n').joinToString("\n") { if (it.isBlank()) it else "**$it**" }

    private fun isBoldLine(line: String): Boolean {
        val t = line.trim()
        return t.length > 4 && t.startsWith("**") && t.endsWith("**") && "**" !in t.substring(2, t.length - 2)
    }
}
