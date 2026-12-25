/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TTL1 (Marko, 25.12.2026): "TTT must have settings for Opus correction, or any other model that corrects the text
 * automatically, styling and grammar, separately for Croatian and English. Now when I long press ... E and switch to
 * Opus, Opus is on for both languages. This is not the way I want it to work."
 */
class MaStyleLangTest {
    private class Mem : MaStyleLang.Store {
        val map = HashMap<String, String>()
        override fun get(key: String): String? = map[key]
        override fun put(values: Map<String, String>) { map.putAll(values) }
    }

    private val hr = MaStyleLang.HR
    private val en = MaStyleLang.EN

    /** A phone after the one-time copy: the old single setting (off, Sonnet, Opus ticked) in both languages. */
    private fun store(on: Boolean = false, engine: String = MaStyleLang.SONNET, steps: String? = MaStyleLang.OPUS) =
        Mem().also { MaStyleLang.split(it, on, engine, steps) }

    @Test fun `English to Opus leaves Croatian as it was`() {
        val s = store()
        MaStyleLang.setProvider(s, en, MaStyleLang.OPUS)
        assertEquals(MaStyleLang.OPUS, MaStyleLang.provider(s, en))
        assertEquals(MaStyleLang.OFF, MaStyleLang.provider(s, hr))
        assertFalse(MaStyleLang.on(s, hr))
        assertEquals(MaStyleLang.SONNET, MaStyleLang.engine(s, hr))
    }

    @Test fun `Croatian to Sonnet leaves English as it was`() {
        val s = store(on = true, engine = MaStyleLang.OPUS)
        MaStyleLang.setProvider(s, hr, MaStyleLang.SONNET)
        assertEquals(MaStyleLang.SONNET, MaStyleLang.provider(s, hr))
        assertEquals(MaStyleLang.OPUS, MaStyleLang.provider(s, en))
    }

    @Test fun `Croatian off and English Opus holds`() {
        val s = store()
        MaStyleLang.setProvider(s, en, MaStyleLang.OPUS)
        MaStyleLang.setProvider(s, hr, MaStyleLang.OFF)
        assertEquals(MaStyleLang.OFF, MaStyleLang.provider(s, hr))
        assertEquals(MaStyleLang.OPUS, MaStyleLang.provider(s, en))
        assertTrue(MaStyleLang.on(s, en)); assertFalse(MaStyleLang.on(s, hr))
    }

    @Test fun `Croatian Sonnet and English off holds`() {
        val s = store()
        MaStyleLang.setProvider(s, hr, MaStyleLang.SONNET)
        MaStyleLang.setProvider(s, en, MaStyleLang.OFF)
        assertEquals(MaStyleLang.SONNET, MaStyleLang.provider(s, hr))
        assertEquals(MaStyleLang.OFF, MaStyleLang.provider(s, en))
    }

    @Test fun `the switch and the engine are two things in each language`() {
        val s = store()
        MaStyleLang.setEngine(s, en, MaStyleLang.HAIKU)          // the model row: the engine, not the switch
        assertEquals(MaStyleLang.OFF, MaStyleLang.provider(s, en))
        MaStyleLang.setOn(s, en, true)
        assertEquals(MaStyleLang.HAIKU, MaStyleLang.provider(s, en))
        assertEquals(MaStyleLang.SONNET, MaStyleLang.engine(s, hr))
        assertFalse(MaStyleLang.on(s, hr))
    }

    @Test fun `the ticked engines are per language`() {
        val s = store()
        assertTrue(MaStyleLang.setTicked(s, en, MaStyleLang.QWEN, true))
        assertEquals(listOf(MaStyleLang.OPUS, MaStyleLang.QWEN), MaStyleLang.ticked(s, en))
        assertEquals(listOf(MaStyleLang.OPUS), MaStyleLang.ticked(s, hr))
        assertTrue(MaStyleLang.setTicked(s, hr, MaStyleLang.HAIKU, true))
        assertTrue(MaStyleLang.setTicked(s, hr, MaStyleLang.OPUS, false))
        assertEquals(listOf(MaStyleLang.HAIKU), MaStyleLang.ticked(s, hr))
        assertEquals(listOf(MaStyleLang.OPUS, MaStyleLang.QWEN), MaStyleLang.ticked(s, en))
        assertFalse(MaStyleLang.setTicked(s, hr, MaStyleLang.HAIKU, false), "the last ticked engine stays")
    }

    @Test fun `the badge steps through the engines ticked for its own language`() {
        val s = store()
        MaStyleLang.setTicked(s, en, MaStyleLang.QWEN, true)
        assertEquals(listOf(MaStyleLang.OFF, MaStyleLang.OPUS, MaStyleLang.QWEN), MaStyleLang.steps(s, en))
        assertEquals(listOf(MaStyleLang.OFF, MaStyleLang.OPUS), MaStyleLang.steps(s, hr))
        assertEquals(MaStyleLang.QWEN, MaStyleLang.nextProvider(s, en, MaStyleLang.OPUS))
        assertEquals(MaStyleLang.OFF, MaStyleLang.nextProvider(s, hr, MaStyleLang.OPUS))
        assertEquals(MaStyleLang.OFF, MaStyleLang.nextProvider(s, hr, MaStyleLang.HAIKU), "not ticked goes to off")
    }

    @Test fun `the old single setting is copied to both languages`() {
        val s = Mem()
        assertFalse(MaStyleLang.isSplit(s))
        assertTrue(MaStyleLang.split(s, on = true, engine = MaStyleLang.OPUS, steps = "opus,qwen"))
        assertTrue(MaStyleLang.isSplit(s))
        for (l in MaStyleLang.LANGS) {
            assertEquals(MaStyleLang.OPUS, MaStyleLang.provider(s, l))
            assertEquals(listOf(MaStyleLang.OPUS, MaStyleLang.QWEN), MaStyleLang.ticked(s, l))
        }
    }

    @Test fun `the copy happens once only`() {
        val s = Mem()
        MaStyleLang.split(s, on = true, engine = MaStyleLang.OPUS, steps = "opus")
        MaStyleLang.setProvider(s, hr, MaStyleLang.OFF)
        assertFalse(MaStyleLang.split(s, on = true, engine = MaStyleLang.QWEN, steps = "qwen"))
        assertEquals(MaStyleLang.OFF, MaStyleLang.provider(s, hr))
        assertEquals(MaStyleLang.OPUS, MaStyleLang.provider(s, en))
        assertEquals(listOf(MaStyleLang.OPUS), MaStyleLang.ticked(s, en))
    }

    @Test fun `old stored engine names read as before`() {
        val s = Mem()
        MaStyleLang.split(s, on = true, engine = "anthropic", steps = null)
        assertEquals(MaStyleLang.SONNET, MaStyleLang.engine(s, hr))
        assertEquals(listOf(MaStyleLang.OPUS), MaStyleLang.ticked(s, en))
        val g = Mem()
        MaStyleLang.split(g, on = true, engine = "groq", steps = "opus,qwen")
        assertEquals(MaStyleLang.QWEN, MaStyleLang.provider(g, en))
    }

    @Test fun `any language code that is not English is Croatian`() {
        assertEquals(en, MaStyleLang.lang("en-US")); assertEquals(en, MaStyleLang.lang("EN"))
        assertEquals(hr, MaStyleLang.lang("hr")); assertEquals(hr, MaStyleLang.lang("auto")); assertEquals(hr, MaStyleLang.lang(null))
    }

    @Test fun `the engine names are the ones the requests use`() {
        assertEquals(MaReEngine.OPUS, MaStyleLang.OPUS); assertEquals(MaReEngine.SONNET, MaStyleLang.SONNET)
        assertEquals(MaReEngine.HAIKU, MaStyleLang.HAIKU); assertEquals(MaReEngine.QWEN, MaStyleLang.QWEN)
    }
}
