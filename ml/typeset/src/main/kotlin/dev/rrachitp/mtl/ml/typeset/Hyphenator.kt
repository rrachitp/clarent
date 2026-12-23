package dev.rrachitp.mtl.ml.typeset

import java.util.Locale

/**
 * Where an English word may be divided when there is no other way: Liang's method, as in TeX, with TeX's patterns for American
 * English (resources/hyphenation, docs/THIRD_PARTY.md). Every pattern votes on the places inside it; odd numbers allow a division.
 */
object Hyphenator {
    /** Shorter words are never divided: nothing is won. */
    private const val SHORTEST = 6

    /** Letters that stay on the line, and letters that go to the next one, at least. */
    private const val BEFORE = 2
    private const val AFTER = 3

    private class Rules(
        /** Letters (with '.' for a word's end) to one vote per place, before each letter and after the last. */
        val patterns: Map<String, IntArray>,
        val exceptions: Map<String, List<Int>>,
        val longest: Int,
    )

    private val rules: Rules by lazy {
        val text = requireNotNull(Hyphenator::class.java.getResourceAsStream("/hyphenation/en-us.txt")) { "hyphenation patterns missing" }.use { it.readBytes().decodeToString() }
        val patterns = HashMap<String, IntArray>()
        val exceptions = HashMap<String, List<Int>>()
        for (line in text.lineSequence()) {
            if (line.startsWith("#") || line.isBlank()) continue
            if (line.startsWith("=")) {
                for (word in line.drop(1).split(' ')) if (word.isNotEmpty()) exceptions[word.replace("-", "")] = places(word)
                continue
            }
            for (p in line.split(' ')) {
                val letters = p.filterNot { it.isDigit() }
                val votes = IntArray(letters.length + 1)
                var at = 0
                for (c in p) if (c.isDigit()) votes[at] = c - '0' else at++
                patterns[letters] = votes
            }
        }
        Rules(patterns, exceptions, patterns.keys.maxOf { it.length })
    }

    private fun places(hyphenated: String): List<Int> {
        var letters = 0
        return hyphenated.mapNotNull { c -> if (c == '-') letters else null.also { letters++ } }
    }

    /** [word] in the parts it may be divided into; punctuation around it stays with the first and the last one. */
    fun divide(word: String): List<String> {
        val a = word.indexOfFirst { it.isLetter() }
        val b = word.indexOfLast { it.isLetter() } + 1
        if (a < 0 || b - a < SHORTEST) return listOf(word)
        val letters = word.substring(a, b).lowercase(Locale.ENGLISH)
        if (letters.any { it !in 'a'..'z' }) return listOf(word)
        val cuts = rules.exceptions[letters] ?: vote(letters)
        val out = ArrayList<String>()
        var start = 0
        for (c in cuts) {
            if (c < BEFORE || letters.length - c < AFTER) continue
            out += word.substring(start, a + c)
            start = a + c
        }
        return out + word.substring(start)
    }

    private fun vote(letters: String): List<Int> {
        val s = ".$letters."
        val best = IntArray(s.length + 1)
        for (i in s.indices) {
            for (j in i + 1..minOf(s.length, i + rules.longest)) {
                val votes = rules.patterns[s.substring(i, j)] ?: continue
                for (k in votes.indices) best[i + k] = maxOf(best[i + k], votes[k])
            }
        }
        return (1 until letters.length).filter { best[it + 1] % 2 == 1 }
    }
}
