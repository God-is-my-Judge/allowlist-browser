package com.example.allowlistbrowser

/**
 * Reader view's text as the page script read it (assets/guard/page.js): blocks of runs, each
 * run in the page's own size and style. Plain Kotlin, unit-tested.
 *
 * Every size keeps its proportion to the page's body text, so headings stay larger and verse
 * numbers and footnote letters stay small and raised. Smaller and Larger move them all together:
 * the body text from 12 to 30 (remembered), no run under 8, and headings at most 1½ times the body
 * text (and 40), so they don't fill the screen.
 */
internal object ReaderText {
    const val BOLD = 1
    const val ITALIC = 2
    const val SUP = 4
    const val SUB = 8
    const val MONO = 16

    const val DEFAULT_SP = 18
    const val MIN_SP = 12
    const val MAX_SP = 30
    const val STEP_SP = 2
    const val SMALLEST_SP = 8f
    private const val LARGEST_SP = 40f

    /** [px] in the page's pixels. */
    data class Run(val text: String, val px: Float, val flags: Int)

    /** [kind]: "h" heading, "li" list item, "q" quotation, "pre" code, "p" the rest; [spaced]: the page leaves space above it. */
    data class Block(val kind: String, val runs: List<Run>, val spaced: Boolean = true)

    /** A run's size in sp, the body text being [basePx] on the page and [textSp] here. */
    fun sp(px: Float, basePx: Float, textSp: Int): Float {
        val proportion = if (basePx > 0f && px > 0f) px / basePx else 1f
        val largest = maxOf(textSp.toFloat(), minOf(textSp * 1.5f, LARGEST_SP))
        return (proportion * textSp).coerceIn(SMALLEST_SP, largest)
    }

    /** Before [block]: a blank line where the page leaves space (paragraphs, headings), else a line break (lines of a poem). */
    fun separator(block: Block) = if (block.spaced) "\n\n" else "\n"

    /** The text size to remember after Smaller (-1) or Larger (+1). */
    fun step(textSp: Int, direction: Int) = (textSp + direction * STEP_SP).coerceIn(MIN_SP, MAX_SP)

    /** All the blocks' words, as the reader shows them (for checking and for Copy). */
    fun plain(blocks: List<Block>): String = buildString {
        blocks.forEachIndexed { i, b ->
            if (i > 0) append(separator(b))
            b.runs.forEach { append(it.text) }
        }
    }
}
