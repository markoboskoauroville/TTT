/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Where a take may be cut, and how its pieces are joined, so that no word is lost (TO1, Marko, 24.12.2026: "it cuts out my
 * words ... you cut little bit before and then if words are repeating you remove them"). Pure: no Android, no files.
 * The Mac twin for measuring against Chirp itself is tests/matrix/cut_loss.py: change one, change both.
 */
object TakeCut {
    /** Two frames of 20 ms at twice the room's level are a sound; 1/4000 of full scale is the least a room is taken for. */
    private const val LOUDER = 2.0
    private const val FLOOR = 8.0 / 32768

    /** The next piece of a long take starts again up to this long before the cut, and at least a third of it. */
    const val OVERLAP_SECONDS = 3

    /**
     * The stretches of [x] in [a, b) louder than the room. The voice detector reports nothing shorter than a quarter of a
     * second, so "da", "ne", "and" between two pauses were thrown away as silence.
     */
    fun sounds(x: FloatArray, a: Int, b: Int, rate: Int): List<IntArray> {
        val step = rate / 50
        val n = if (step > 0) (b - a) / step else 0
        if (n <= 0) return emptyList()
        val level = DoubleArray(n) { f ->
            var sum = 0.0
            for (i in a + f * step until a + (f + 1) * step) sum += x[i].toDouble() * x[i]
            sqrt(sum / step)
        }
        val floor = max(level.sortedArray()[n / 5], FLOOR)
        val runs = ArrayList<IntArray>()
        for (f in 0 until n) {
            if (level[f] <= floor * LOUDER) continue
            val last = runs.lastOrNull()
            if (last != null && f - last[1] <= 5) last[1] = f + 1 else runs += intArrayOf(f, f + 1)
        }
        return runs.filter { it[1] - it[0] >= 2 }.map { intArrayOf(a + it[0] * step, a + it[1] * step) }
    }

    /**
     * What stays of [x] when its long pauses are taken out: [speech] (the voice detector's ranges) and every other sound, each
     * with [pad] samples on both sides; only a pause over [maxPause] loses its middle. Ranges as [start, end), in order.
     */
    fun kept(x: FloatArray, speech: List<IntRange>, rate: Int, maxPause: Int, pad: Int): List<IntArray> {
        val n = x.size
        val loud = ArrayList<IntArray>()
        var cur = 0
        for (s in speech) {
            val a = s.first.coerceIn(0, n)
            val b = (s.last + 1).coerceIn(a, n)
            if (a > cur) loud += sounds(x, cur, a, rate)
            if (b > a) loud += intArrayOf(a, b)
            cur = max(cur, b)
        }
        if (n > cur) loud += sounds(x, cur, n, rate)
        loud += intArrayOf(n, n)
        val out = ArrayList<IntArray>()
        fun keep(a: Int, b: Int) { if (b > a) out += intArrayOf(a, b) }
        cur = 0
        for ((a, b) in loud.map { it[0] to it[1] }) {
            if (a - cur > maxPause) {
                keep(cur, min(cur + pad, a))
                keep(max(a - pad, cur + pad), a)
            } else {
                keep(cur, a)
            }
            keep(max(a, cur), b)
            cur = max(cur, b)
        }
        return out
    }

    /** The middle of the quietest tenth of a second of [pcm] in [a, b); the last one when several are equal. */
    private fun quietest(pcm: ShortArray, a: Int, b: Int, rate: Int): Int {
        val step = rate / 10
        var best = a
        var quiet = Long.MAX_VALUE
        var at = a
        while (at + step <= b) {
            var sum = 0L
            for (i in at until at + step) sum += abs(pcm[i].toInt())
            if (sum <= quiet) { quiet = sum; best = at }
            at += step
        }
        return best + step / 2
    }

    /**
     * 16-bit mono [pcm] in pieces of [maxSeconds] at most, each cut at the quietest place of its last 15 s; the next one starts
     * again a little before the cut, also at a quiet place, so a word at the cut is whole in one of the two. [join] puts the
     * words together.
     */
    fun pieces(pcm: ShortArray, rate: Int, maxSeconds: Int): List<IntRange> {
        val most = maxSeconds * rate
        val overlap = min(OVERLAP_SECONDS * rate, most / 6)
        val out = ArrayList<IntRange>()
        var from = 0
        while (pcm.size - from > most) {
            val cut = quietest(pcm, from + most - min(15 * rate, most / 2), from + most, rate)
            out += from until cut
            from = quietest(pcm, cut - overlap, cut - overlap / 3, rate)
        }
        if (from < pcm.size) out += from until pcm.size
        return out
    }

    /** One word of Chirp's answer with the seconds it starts and ends at. */
    data class Heard(val word: String, val start: Double, val end: Double)

    /** 16-bit mono [wav] (44-byte header) as samples of -1..1. */
    fun samples(wav: ByteArray): FloatArray =
        FloatArray(max(0, (wav.size - 44) / 2)) { ((wav[45 + it * 2].toInt() shl 8) or (wav[44 + it * 2].toInt() and 0xff)) / 32768f }

    /** How many sounds with a pause of a quarter of a second or more between them [x] has between [a] and [b]. */
    fun spoken(x: FloatArray, rate: Int, a: Int = 0, b: Int = x.size): Int {
        var n = 0
        var last = 0
        for (s in sounds(x, 0, x.size, rate)) {
            if (s[1] <= a || s[0] >= b) continue
            if (n == 0 || s[0] - last >= rate / 4) n++
            last = s[1]
        }
        return n
    }

    private val EDGE = Regex("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$")
    private val SLASHED = Regex("\\d/\\d")
    private val YEAR = Regex("(19|20)\\d\\d")

    /**
     * Does [text] look like numbers read one by one and written together ("12467", "5/12/7/30/2026")? [spoken] is [spoken] of
     * the take. Then the answer is asked for again with the words' times, which takes Chirp about a second longer.
     */
    fun glued(text: String, spoken: Int): Boolean {
        val w = text.split(Regex("\\s+")).map { it.replace(EDGE, "") }.filter { it.isNotEmpty() }
        if (w.any { SLASHED.containsMatchIn(it) || (it.length >= 3 && it.all(Char::isDigit) && !YEAR.matches(it)) }) return spoken > 1
        val numbers = w.count { it[0].isDigit() }
        return numbers > 0 && numbers * 2 >= w.size && spoken > w.size
    }

    /**
     * The text of an answer from its words (Marko, 24.12.2026: "the pause always means space"). A number still written together
     * is taken apart when the sound under it has as many parts, with pauses between, as it has digits (or numbers between
     * slashes and colons). A word that starts after the end of the sound was never spoken and is dropped.
     */
    fun spaced(words: List<Heard>, x: FloatArray, rate: Int): String =
        words.filter { it.word.isNotBlank() && it.start * rate < x.size }.joinToString(" ") { h ->
            val core = h.word.trim().trim('.', ',', ';', ':', '!', '?')
            val parts = when {
                core.length < 2 || !core.all { it.isDigit() || it == '/' || it == ':' } -> emptyList()
                core.all(Char::isDigit) -> core.map { it.toString() }
                else -> core.split('/', ':')
            }
            val apart = parts.size > 1 && spoken(x, rate, (h.start * rate).toInt(), (h.end * rate).toInt()) == parts.size
            if (apart) h.word.trim().replace(core, parts.joinToString(" ")) else h.word.trim()
        }

    /** A word as it is compared: no capitals, no punctuation; Chirp writes the same hour as "10:00" and as "10". */
    private fun key(w: String) = w.replace(":00", "").lowercase().filter { it.isLetterOrDigit() }

    /**
     * The texts of overlapping [pieces], the words heard twice at a seam written once: the longest run that ends one text and
     * starts the next. One half heard word at either edge may stand in the way when two words or more agree. Nothing agrees =
     * nothing is removed. A repeat inside one piece is never touched.
     */
    fun join(texts: List<String>, most: Int = 25): String {
        val out = ArrayList<String>()
        for (t in texts) {
            val b = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (b.isEmpty()) continue
            val ka = out.takeLast(most).map(::key)
            val kb = b.take(most).map(::key)
            var run = 0
            var skipA = 0
            var skipB = 0
            for (sa in 0..1) for (sb in 0..1) {
                var k = min(ka.size - sa, kb.size - sb)
                val least = if (sa + sb > 0) 2 else 1
                while (k >= least) {
                    if (ka.subList(ka.size - sa - k, ka.size - sa) == kb.subList(sb, sb + k)) {
                        if (k > run) { run = k; skipA = sa; skipB = sb }
                        break
                    }
                    k--
                }
            }
            if (run > 0 && skipA > 0) out.removeAt(out.size - 1)
            out += if (run > 0) b.drop(skipB + run) else b
        }
        return out.joinToString(" ")
    }
}
