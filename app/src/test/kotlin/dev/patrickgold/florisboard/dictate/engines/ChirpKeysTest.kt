/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.engines

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** TT2 (22.12.2026): which Google accounts Chirp 3 uses (the cutting: TakeCutTest). */
class ChirpKeysTest {
    private fun a(file: String, who: String) = ChirpKeys.Account(file, who, "{}")

    @Test
    fun `three files at most, in name order, one per account`() {
        val got = ChirpKeys.choose(listOf(a("c.json", "3"), a("a.json", "1"), a("b.json", "2"), a("d.json", "4"), a("a2.json", "1")), emptyList())
        assertEquals(listOf("a.json", "b.json", "c.json"), got.map { it.file })
    }

    @Test
    fun `an imported account comes after the files and never twice`() {
        val got = ChirpKeys.choose(listOf(a("a.json", "1")), listOf(a(ChirpKeys.IMPORTED, "1"), a(ChirpKeys.IMPORTED, "9")))
        assertEquals(listOf("1", "9"), got.map { it.who })
    }

    @Test
    fun `a file that was used and is gone is named`() {
        assertEquals("a.json is gone \u2192 b.json", ChirpKeys.missingNote("a.json", listOf("b.json"), "b.json"))
        assertNull(ChirpKeys.missingNote("a.json", listOf("a.json", "b.json"), "b.json"))
        assertNull(ChirpKeys.missingNote(null, listOf("b.json"), "b.json"))
    }

    @Test
    fun `Gemini Transcribe 1 is the default for both languages, Chirp next`() {
        for (l in listOf("en", "hr")) assertEquals(listOf(EngineCatalog.DEFAULT, "google_chirp"), EngineCatalog.defaultOrder(l).take(2))
        assertEquals("google_transcribe", EngineCatalog.DEFAULT)
    }

    @Test
    fun `only keys proven free tier, none named is none used`() {
        val all = listOf("abc", "paid")
        assertEquals("ba7816bf8f01cfea", GeminiFree.fingerprint("abc")) // SHA-256 test vector
        assertEquals(listOf("abc"), GeminiFree.pick(all, setOf("ba7816bf8f01cfea")))
        assertEquals(emptyList<String>(), GeminiFree.pick(all, emptySet()))
    }

    // ---- TT3 (23.12.2026): the lock to one account; the same cases as Vox v104's self tests

    private val sent = HashMap<String, Double>()
    private fun open(locked: Boolean, picked: String = "vox-chirp-2", found: Set<String> = setOf("vox-chirp", "vox-chirp-2", "vox-chirp-3"), seconds: Double = 1800.0) =
        ChirpAccounts.order(locked, picked, listOf("vox-chirp-2", "vox-chirp"), listOf("vox-chirp-2"), found, seconds, { sent[it] ?: 0.0 })
    private fun send(locked: Boolean, picked: String = "vox-chirp-2"): String? =
        open(locked, picked).firstOrNull()?.also { sent[it] = (sent[it] ?: 0.0) + 1800.0 }

    @Test
    fun `locked on the trial account - three requests all go there, no stop, files 1 and 3 present`() {
        assertEquals(listOf<String?>("vox-chirp-2", "vox-chirp-2", "vox-chirp-2"), List(3) { send(true) })
        assertEquals(listOf("vox-chirp-2"), open(true))
    }

    @Test
    fun `not locked - after a refusal the next account, never the third`() {
        assertEquals(listOf("vox-chirp-2", "vox-chirp"), open(false))
    }

    @Test
    fun `not locked - at the monthly stop the next account, then none`() {
        assertEquals(listOf("vox-chirp-2", "vox-chirp", null), List(3) { send(false) })
    }

    @Test
    fun `locked on an account without credit - its stop stays and no other account`() {
        assertEquals(listOf("vox-chirp", null), List(2) { send(true, "vox-chirp") })
    }

    @Test
    fun `a kept out account is never used, and a missing file opens no other`() {
        assertEquals(emptyList(), open(true, "vox-chirp-3"))
        assertEquals(emptyList(), open(true, found = setOf("vox-chirp", "vox-chirp-3")))
    }
}
