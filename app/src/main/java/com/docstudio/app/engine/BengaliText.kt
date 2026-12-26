package com.docstudio.app.engine

/**
 * Repairs Bengali text extracted from PDFs. The vowel signs ি ে ৈ are drawn to the left of their
 * consonant, and most PDFs store them in that visual order ("িপতার" instead of "পিতার"). This moves
 * them back after their consonant cluster and re-joins the split vowels ো and ৌ.
 */
object BengaliText {

    private val WORD = Regex("\\S+")
    private const val SIGN_I = 'ি'      // ি
    private const val SIGN_E = 'ে'      // ে
    private const val SIGN_AI = 'ৈ'     // ৈ
    private const val SIGN_AA = 'া'     // া
    private const val AU_LENGTH = 'ৗ'   // ৗ
    private const val SIGN_O = 'ো'      // ো
    private const val SIGN_AU = 'ৌ'     // ৌ
    private const val HASANTA = '্'     // ্
    private const val NUKTA = '়'       // ়

    private fun isPreBase(c: Char) = c == SIGN_I || c == SIGN_E || c == SIGN_AI

    /** Vowel signs written after, below or around their consonant. */
    private fun isPostBase(c: Char) = c in SIGN_AA..'ৄ' && c != SIGN_I || c == SIGN_O || c == SIGN_AU || c == AU_LENGTH

    private fun isConsonant(c: Char) = c in 'ক'..'হ' || c in 'ড়'..'য়' || c == 'ৎ'

    fun isConsonant(text: String?) = text != null && text.isNotEmpty() && isConsonant(text[0])

    /**
     * Returns [text] in logical order. Each word is judged by its own spelling, so a page mixing both
     * orders keeps its correct words; words that could be either follow the rest of the page.
     */
    fun toLogicalOrder(text: String): String {
        val pageIsVisual = visualScore(text) > 0
        return WORD.replace(text) { match ->
            val score = visualScore(match.value)
            if (score > 0 || (score == 0 && pageIsVisual)) reorder(match.value) else match.value
        }
    }

    private fun reorder(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val clusterEnd = if (isPreBase(c)) clusterEnd(text, i + 1) else -1
            if (clusterEnd < 0) {
                out.append(c)
                i++
                continue
            }
            out.append(text, i + 1, clusterEnd)
            val next = text.getOrNull(clusterEnd)
            when {
                c == SIGN_E && next == SIGN_AA -> { out.append(SIGN_O); i = clusterEnd + 1 }
                c == SIGN_E && next == AU_LENGTH -> { out.append(SIGN_AU); i = clusterEnd + 1 }
                else -> { out.append(c); i = clusterEnd }
            }
        }
        return out.toString()
    }

    /** End (exclusive) of the consonant cluster starting at [start], or -1 if none starts there. */
    private fun clusterEnd(text: String, start: Int): Int {
        if (start >= text.length || !isConsonant(text[start])) return -1
        var end = start + 1
        while (true) {
            if (end < text.length && text[end] == NUKTA) end++
            if (end + 1 < text.length && text[end] == HASANTA && isConsonant(text[end + 1])) end += 2 else break
        }
        return end
    }

    /**
     * Positive if [text] shows more signs of visual order than of logical order. A pre-base sign not
     * preceded by a consonant can only be visual. One not followed by a consonant, or whose following
     * cluster already carries its own vowel sign, can only be logical.
     */
    private fun visualScore(text: String): Int {
        var score = 0
        for (i in text.indices) {
            if (!isPreBase(text[i])) continue
            val previous = text.getOrNull(i - 1)
            if (previous == null || !(isConsonant(previous) || previous == NUKTA)) score++
            val end = clusterEnd(text, i + 1)
            val next = if (end < 0) null else text.getOrNull(end)
            val joinsE = text[i] == SIGN_E && (next == SIGN_AA || next == AU_LENGTH)
            if (end < 0 || (next != null && isPostBase(next) && !joinsE)) score--
        }
        return score
    }
}
