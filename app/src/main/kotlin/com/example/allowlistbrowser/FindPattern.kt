package com.example.allowlistbrowser

/**
 * "Pattern" in Find across tabs: a regular expression, matched by a small engine whose time
 * grows only with the length of the page (a Pike machine), so no pattern can hang the phone.
 * Android's own regular expressions can take minutes on some patterns and can't be stopped.
 * Plain Kotlin, unit-tested.
 *
 * Supported: letters and escaped symbols (\. \( …), . (any character but a line break),
 * classes [abc] [a-z] [^0-9] with \d \w \s inside, \d \w \s and \D \W \S, \b \B, ^ and $ at the
 * start and end of a line, \n \t \r, \xHH and \uHHHH, groups ( ) and (?: ), |, and * + ? {n}
 * {n,} {n,m}, each with a lazy form (*? …). \w means letters and digits in any language, and _.
 * Not supported, with an error that says so: back-references, look-ahead and look-behind,
 * named groups and flags.
 */
internal class FindPattern private constructor(private val program: Array<Inst>, private val ignoreCase: Boolean) {

    class Invalid(message: String) : Exception(message)

    /** Non-overlapping matches, first to last, at most [limit]; null when [deadline] (System.nanoTime) passes. Empty matches are skipped. */
    fun findAll(text: CharSequence, limit: Int, deadline: Long): List<IntRange>? {
        val found = ArrayList<IntRange>()
        var from = 0
        while (from <= text.length && found.size < limit) {
            if (System.nanoTime() > deadline) return null
            val m = first(text, from, deadline) ?: return null
            if (m.first < 0) break
            if (m.last < m.first) { from = m.first + 1; continue }   // empty: look again one further on
            found += m
            from = m.last + 1
        }
        return found
    }

    // ---- the machine --------------------------------------------------------------------------

    private class Threads(size: Int) {
        val pc = IntArray(size)
        val start = IntArray(size)
        var count = 0
    }

    private val marks = IntArray(program.size)
    private var generation = 0
    private val stack = IntArray(program.size * 2 + 2)
    private var current = Threads(program.size)
    private var next = Threads(program.size)

    /**
     * The leftmost match starting at [from] or later (its end exclusive, as last + 1); first = -1
     * when there's none; null on timeout.
     */
    private fun first(text: CharSequence, from: Int, deadline: Long): IntRange? {
        var matchStart = -1
        var matchEnd = -1
        generation++
        current.count = 0
        add(current, 0, from, text, from)
        var i = from
        var steps = 0
        while (true) {
            if (++steps and 1023 == 0 && System.nanoTime() > deadline) return null
            generation++
            next.count = 0
            var k = 0
            while (k < current.count) {
                val pc = current.pc[k]
                val inst = program[pc]
                when (inst.op) {
                    CHAR -> if (i < text.length && matches(inst, text[i])) add(next, pc + 1, current.start[k], text, i + 1)
                    MATCH -> {
                        // Leftmost first: this match wins over every thread after it in the list.
                        matchStart = current.start[k]
                        matchEnd = i
                        break
                    }
                }
                k++
            }
            if (i >= text.length) break
            i++
            if (matchStart < 0) add(next, 0, i, text, i)
            val t = current; current = next; next = t
            if (current.count == 0 && matchStart >= 0) break
        }
        return if (matchStart < 0) NONE else matchStart until matchEnd
    }

    /** Add [pc] and what it leads to without reading a character, at position [at], in priority order. */
    private fun add(list: Threads, pc0: Int, start: Int, text: CharSequence, at: Int) {
        var top = 0
        stack[top++] = pc0
        while (top > 0) {
            val pc = stack[--top]
            if (marks[pc] == generation) continue
            marks[pc] = generation
            val inst = program[pc]
            when (inst.op) {
                JMP -> stack[top++] = inst.x
                SPLIT -> { stack[top++] = inst.y; stack[top++] = inst.x }   // x is tried first
                ASSERT -> if (holds(inst.x, text, at)) stack[top++] = pc + 1
                else -> { list.pc[list.count] = pc; list.start[list.count] = start; list.count++ }
            }
        }
    }

    private fun matches(inst: Inst, c: Char): Boolean {
        val set = inst.set!!
        val inside = set.contains(c) || (ignoreCase &&
            (set.contains(c.lowercaseChar()) || set.contains(c.uppercaseChar()) || set.contains(Character.toTitleCase(c))))
        return inside != set.negated
    }

    private fun holds(kind: Int, text: CharSequence, at: Int): Boolean {
        val before = at > 0 && isWord(text[at - 1])
        val after = at < text.length && isWord(text[at])
        return when (kind) {
            LINE_START -> at == 0 || text[at - 1] == '\n'
            LINE_END -> at == text.length || text[at] == '\n' || text[at] == '\r'
            WORD_EDGE -> before != after
            NOT_WORD_EDGE -> before == after
            NO_WORD_BEFORE -> !before
            NO_WORD_AFTER -> !after
            else -> false
        }
    }

    // ---- the program --------------------------------------------------------------------------

    private class Inst(val op: Int, var x: Int = 0, var y: Int = 0, val set: CharSet? = null)

    /** A set of characters: single ones, ranges and named classes, perhaps negated. */
    private class CharSet(
        val chars: String = "", val ranges: List<CharRange> = emptyList(),
        val classes: List<Char> = emptyList(), val negated: Boolean = false,
    ) {
        /** Whether [c] is one of these, before [negated] turns the set around. */
        fun contains(c: Char) = c in chars || ranges.any { c in it } || classes.any { inClass(it, c) }
    }

    private sealed class Node {
        class Chars(val set: CharSet) : Node()
        class Seq(val items: List<Node>) : Node()
        class Alt(val items: List<Node>) : Node()
        class Repeat(val node: Node, val min: Int, val max: Int, val greedy: Boolean) : Node()
        class Assert(val kind: Int) : Node()
    }

    private class Parser(val p: String) {
        var i = 0

        fun fail(why: String): Nothing = throw Invalid(why)

        fun parse(): Node {
            val n = alternation()
            if (i < p.length) fail(if (p[i] == ')') tr("There’s a ) without its (.") else tr("Unexpected {0}.", p[i]))
            return n
        }

        fun alternation(): Node {
            val items = mutableListOf(sequence())
            while (i < p.length && p[i] == '|') { i++; items += sequence() }
            return if (items.size == 1) items[0] else Node.Alt(items)
        }

        fun sequence(): Node {
            val items = mutableListOf<Node>()
            while (i < p.length && p[i] != '|' && p[i] != ')') {
                val atom = atom()
                items += quantified(atom)
            }
            return if (items.size == 1) items[0] else Node.Seq(items)
        }

        fun quantified(atom: Node): Node {
            if (i >= p.length) return atom
            var min: Int
            var max: Int
            when (p[i]) {
                '*' -> { min = 0; max = -1; i++ }
                '+' -> { min = 1; max = -1; i++ }
                '?' -> { min = 0; max = 1; i++ }
                '{' -> {
                    val (low, high, length) = braces(i) ?: return atom   // a plain {
                    min = low
                    max = high
                    if (max in 0 until min) fail(tr("In {{0},{1}} the second number must be at least the first.", min, max))
                    if (min > MAX_REPEAT || max > MAX_REPEAT) fail(tr("Repeats of more than {0} aren’t supported.", MAX_REPEAT))
                    i += length
                }
                else -> return atom
            }
            if (atom is Node.Assert) fail(tr("Nothing to repeat before {0}.", p[i - 1]))
            var greedy = true
            if (i < p.length && p[i] == '?') { greedy = false; i++ }
            if (i < p.length && (p[i] in "*+?" || (p[i] == '{' && braces(i) != null)))
                fail(tr("Two repeats in a row (like a** or a{2}+) aren’t supported."))
            return Node.Repeat(atom, min, max, greedy)
        }

        /** {n}, {n,} or {n,m} at [at]: min, max (-1 for no limit) and its length; null for a plain {. */
        fun braces(at: Int): Triple<Int, Int, Int>? {
            var j = at + 1
            fun number(): Int? {
                val begin = j
                while (j < p.length && p[j] in '0'..'9' && j - begin < 5) j++
                return if (j == begin) null else p.substring(begin, j).toInt()
            }
            val low = number() ?: return null
            if (j < p.length && p[j] == '}') return Triple(low, low, j + 1 - at)
            if (j >= p.length || p[j] != ',') return null
            j++
            val high = number() ?: -1
            if (j >= p.length || p[j] != '}') return null
            return Triple(low, high, j + 1 - at)
        }

        fun atom(): Node {
            val c = p[i++]
            return when (c) {
                '(' -> {
                    if (p.startsWith("?:", i)) i += 2
                    else if (i < p.length && p[i] == '?') fail(
                        if (p.startsWith("?=", i) || p.startsWith("?!", i) || p.startsWith("?<=", i) || p.startsWith("?<!", i))
                            tr("Look-ahead and look-behind aren’t supported.") else tr("Named groups and (?…) flags aren’t supported.")
                    )
                    val inner = if (i < p.length && p[i] == ')') Node.Seq(emptyList()) else alternation()
                    if (i >= p.length || p[i] != ')') fail(tr("A ( is missing its )."))
                    i++
                    inner
                }
                '[' -> Node.Chars(charClass())
                '.' -> Node.Chars(CharSet(chars = "\n\r", negated = true))
                '^' -> Node.Assert(LINE_START)
                '$' -> Node.Assert(LINE_END)
                '\\' -> escape(inClass = false)
                '*', '+', '?' -> fail(tr("Nothing to repeat before {0}.", c))
                else -> Node.Chars(CharSet(chars = c.toString()))
            }
        }

        /** After a backslash: a character, a class or an assertion. */
        fun escape(inClass: Boolean): Node {
            if (i >= p.length) fail("A \\ at the end has nothing to escape.")
            val c = p[i++]
            return when (c) {
                'd', 'w', 's' -> Node.Chars(CharSet(classes = listOf(c)))
                'D', 'W', 'S' -> Node.Chars(CharSet(classes = listOf(c.lowercaseChar()), negated = true))
                'b' -> if (inClass) Node.Chars(CharSet(chars = "\b")) else Node.Assert(WORD_EDGE)
                'B' -> if (inClass) fail("\\B can’t be in [ ].") else Node.Assert(NOT_WORD_EDGE)
                'n' -> Node.Chars(CharSet(chars = "\n"))
                't' -> Node.Chars(CharSet(chars = "\t"))
                'r' -> Node.Chars(CharSet(chars = "\r"))
                'f' -> Node.Chars(CharSet(chars = "\u000C"))
                'v' -> Node.Chars(CharSet(chars = "\u000B"))
                'x' -> Node.Chars(CharSet(chars = hex(2).toString()))
                'u' -> Node.Chars(CharSet(chars = hex(4).toString()))
                in '1'..'9' -> fail("Back-references (\\$c) aren’t supported.")
                'k' -> fail("Back-references (\\k) aren’t supported.")
                else -> if (c.isLetterOrDigit()) fail("\\$c isn’t a supported escape.") else Node.Chars(CharSet(chars = c.toString()))
            }
        }

        fun hex(digits: Int): Char {
            val h = p.substring(i, minOf(p.length, i + digits))
            if (h.length < digits || h.any { Character.digit(it, 16) < 0 }) fail("\\${p[i - 1]} needs $digits hex digits.")
            i += digits
            return h.toInt(16).toChar()
        }

        fun charClass(): CharSet {
            val negated = i < p.length && p[i] == '^'
            if (negated) i++
            val chars = StringBuilder()
            val ranges = mutableListOf<CharRange>()
            val classes = mutableListOf<Char>()
            var first = true
            while (true) {
                if (i >= p.length) fail(tr("A [ is missing its ]."))
                val c = p[i]
                if (c == ']' && !first) { i++; break }
                first = false
                // One member: a character, or a class (\d …) that can't start a range.
                fun member(): Char? {
                    val ch = p[i++]
                    if (ch != '\\') return ch
                    val e = escape(inClass = true) as Node.Chars
                    if (e.set.classes.isNotEmpty()) {
                        if (e.set.negated) fail("\\D, \\W and \\S can’t be in [ ]; use [^…] instead.")
                        classes += e.set.classes
                        return null
                    }
                    return e.set.chars[0]
                }
                val low = member() ?: continue
                if (i + 1 < p.length && p[i] == '-' && p[i + 1] != ']') {
                    i++
                    val high = member() ?: fail("A range can’t end in a class like \\d.")
                    if (high < low) fail(tr("The range {0}-{1} is backwards.", low, high))
                    ranges += low..high
                } else chars.append(low)
            }
            return CharSet(chars.toString(), ranges, classes, negated)
        }
    }

    private class Compiler {
        val out = ArrayList<Inst>()

        fun add(inst: Inst): Int {
            if (out.size >= MAX_PROGRAM) throw Invalid(tr("That pattern is too long."))
            out += inst
            return out.size - 1
        }

        fun emit(n: Node) {
            when (n) {
                is Node.Chars -> add(Inst(CHAR, set = n.set))
                is Node.Assert -> add(Inst(ASSERT, x = n.kind))
                is Node.Seq -> n.items.forEach(::emit)
                is Node.Alt -> {
                    val jumps = mutableListOf<Int>()
                    for (k in 0 until n.items.size - 1) {
                        val split = add(Inst(SPLIT))
                        out[split].x = split + 1
                        emit(n.items[k])
                        jumps += add(Inst(JMP))
                        out[split].y = out.size
                    }
                    emit(n.items.last())
                    jumps.forEach { out[it].x = out.size }
                }
                is Node.Repeat -> {
                    repeat(n.min) { emit(n.node) }
                    if (n.max < 0) {
                        val split = add(Inst(SPLIT))
                        emit(n.node)
                        add(Inst(JMP, x = split))
                        choose(split, split + 1, out.size, n.greedy)
                    } else {
                        // Each further one is optional, and once one is skipped the rest are too.
                        val splits = (n.min until n.max).map {
                            add(Inst(SPLIT)).also { emit(n.node) }
                        }
                        splits.forEach { choose(it, it + 1, out.size, n.greedy) }
                    }
                }
            }
        }

        private fun choose(split: Int, more: Int, done: Int, greedy: Boolean) {
            out[split].x = if (greedy) more else done
            out[split].y = if (greedy) done else more
        }
    }

    companion object {
        private const val CHAR = 0
        private const val SPLIT = 1
        private const val JMP = 2
        private const val ASSERT = 3
        private const val MATCH = 4

        private const val LINE_START = 0
        private const val LINE_END = 1
        private const val WORD_EDGE = 2
        private const val NOT_WORD_EDGE = 3
        private const val NO_WORD_BEFORE = 4
        private const val NO_WORD_AFTER = 5

        private const val MAX_REPEAT = 1000
        private const val MAX_PROGRAM = 20_000
        private val NONE = -1..-1

        fun isWord(c: Char) = c.isLetterOrDigit() || c == '_'

        private fun inClass(name: Char, c: Char) = when (name) {
            'd' -> c.isDigit()
            'w' -> isWord(c)
            's' -> c.isWhitespace()
            else -> false
        }

        /**
         * [pattern] ready to search; [wholeWord]: matches only where no letter, digit or _ is
         * right before or after. Throws [Invalid] with a reason a person can act on.
         */
        fun compile(pattern: String, matchCase: Boolean, wholeWord: Boolean): FindPattern {
            if (pattern.isEmpty()) throw Invalid(tr("Enter a pattern."))
            var node = Parser(pattern).parse()
            if (wholeWord) node = Node.Seq(listOf(Node.Assert(NO_WORD_BEFORE), node, Node.Assert(NO_WORD_AFTER)))
            val c = Compiler()
            c.emit(node)
            c.add(Inst(MATCH))
            return FindPattern(c.out.toTypedArray(), ignoreCase = !matchCase)
        }
    }
}
