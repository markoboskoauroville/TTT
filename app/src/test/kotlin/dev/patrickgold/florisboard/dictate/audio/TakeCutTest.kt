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

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** TO1 (24.12.2026): no word lost where a take is cut. The takes and the places of their words: tests/matrix/cut_loss.py make. */
class TakeCutTest {
    private val rate = 16000
    private val clips = listOf("../tests/matrix/clips", "tests/matrix/clips").map(::File).first { it.isDirectory }

    private fun pcm(name: String): ShortArray {
        val b = File(clips, "$name.wav").readBytes()
        val s = ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(s.remaining()).also { s.get(it) }
    }

    private fun everyWordIsKept(lang: String) {
        val x = pcm("${lang}_pauses").let { p -> FloatArray(p.size) { p[it] / 32768f } }
        val rows = File(clips, "${lang}_pauses.marks").readLines().filter { it.isNotBlank() }.map { it.split(" ", limit = 4) }
        val speech = rows.filter { it[0] == "vad" }.map { it[1].toInt() until it[2].toInt() }
        val kept = TakeCut.kept(x, speech, rate, 700 * rate / 1000, 125 * rate / 1000)
        val words = rows.filter { it[0] == "word" }
        assertEquals(14, words.size)
        val have = BooleanArray(x.size)
        for (k in kept) for (i in k[0] until k[1]) have[i] = true
        val lost = words.filter { w -> (w[1].toInt()..w[2].toInt()).any { !have[it] } }.map { it[3] }
        assertEquals(emptyList(), lost)
        for (i in 1 until kept.size) assertTrue(kept[i][0] >= kept[i - 1][1], "a sample is sent twice")
        assertTrue(kept.sumOf { it[1] - it[0] } < x.size * 3 / 4, "the pauses are still taken out")
    }

    @Test fun `every Croatian word stays when the pauses go`() = everyWordIsKept("hr")
    @Test fun `every English word stays when the pauses go`() = everyWordIsKept("en")

    @Test
    fun `plain silence is still taken out`() {
        val x = FloatArray(10 * rate) { if (it < rate) 0.3f else 0f }
        assertEquals(rate + 2 * 3200, TakeCut.kept(x, listOf(0 until rate), rate, 11200, 3200).sumOf { it[1] - it[0] })
    }

    @Test
    fun `a short take is one piece`() {
        assertEquals(listOf(0 until 1000), TakeCut.pieces(ShortArray(1000) { 500 }, 100, 50))
    }

    @Test
    fun `a long take is cut in the quiet places and each piece starts before the cut`() {
        val r100 = 100
        val pcm = ShortArray(120 * r100) { 1000 }
        for (i in 42 * r100 until 43 * r100) pcm[i] = 0
        for (i in 85 * r100 until 86 * r100) pcm[i] = 0
        val r = TakeCut.pieces(pcm, r100, 50)
        assertEquals(3, r.size)
        assertTrue(r[0].last in 42 * r100..43 * r100 && r[1].last in 85 * r100..86 * r100)
        assertEquals(0, r.first().first); assertEquals(pcm.size - 1, r.last().last)
        for (i in 1 until r.size) assertTrue(r[i - 1].last + 1 - r[i].first in r100..3 * r100)
        assertTrue(r.all { it.last - it.first + 1 <= 50 * r100 })
    }

    @Test
    fun `words heard twice at a seam are written once`() {
        assertEquals("a b c d e", TakeCut.join(listOf("a b c d", "c d e")))
        assertEquals("proba. Dragi Ivane proba je", TakeCut.join(listOf("proba. Dragi Ivane", "Dragi Ivane, proba je")))
        assertEquals("leave by 10:00. The drive", TakeCut.join(listOf("leave by 10:00.", "by 10. The drive")))
        assertEquals("to the house now", TakeCut.join(listOf("to the hou", "to the house now")))
        assertEquals("vidimo se u \u0161est", TakeCut.join(listOf("vidimo se u", "imo se u \u0160est".lowercase())))
    }

    /** Sounds of 0.3 s with [pause] between them, in a silent room. */
    private fun beeps(n: Int, pause: Double): FloatArray {
        val one = (0.3 + pause) * rate
        return FloatArray((n * one).toInt()) { if (it % one < 0.3 * rate) 0.3f else 0f }
    }

    @Test
    fun `numbers written together are noticed, a year, an amount said at once and plain words are not`() {
        assertTrue(TakeCut.glued("12467", 5))
        assertTrue(TakeCut.glued("5/12/7/30/2026.", 5))
        assertTrue(TakeCut.glued("Nazovi me na 567 sutra.", 5))
        assertTrue(TakeCut.glued("25 32 41", 6))
        for ((t, n) in listOf("1 2 3 4 5 6 7" to 7, "2026" to 1, "Bilo je to 2026." to 3, "150" to 1, "Dobar dan svima" to 5, "Leave by 10:00 please" to 3))
            assertEquals(false, TakeCut.glued(t, n), t)
    }

    @Test
    fun `the pause always means space`() {
        val x = beeps(4, 0.4)
        val end = x.size / rate.toDouble()
        assertEquals(4, TakeCut.spoken(x, rate))
        assertEquals("4 5 9 8.", TakeCut.spaced(listOf(TakeCut.Heard("4598.", 0.0, end)), x, rate))
        assertEquals("5 12 7 30", TakeCut.spaced(listOf(TakeCut.Heard("5/12/7/30", 0.0, end)), x, rate))
        assertEquals("4 5 98", TakeCut.spaced(listOf(TakeCut.Heard("4", 0.0, 0.3), TakeCut.Heard("5", 0.7, 1.0), TakeCut.Heard("98", 1.4, 1.7)), x, rate))
    }

    @Test
    fun `a number said in one breath stays whole, and a word after the end of the sound goes`() {
        val x = beeps(1, 0.0)
        assertEquals("150 ljudi", TakeCut.spaced(listOf(TakeCut.Heard("150", 0.0, 0.2), TakeCut.Heard("ljudi", 0.2, 0.3), TakeCut.Heard("A", 15.5, 15.6)), x, rate))
    }

    @Test
    fun `a word he said twice stays, and different texts are only put together`() {
        assertEquals("je da da ne", TakeCut.join(listOf("je da da", "da ne")))
        assertEquals("ne ne ne hvala", TakeCut.join(listOf("ne ne ne hvala")))
        assertEquals("one two three", TakeCut.join(listOf("one two", "", "three")))
    }
}
