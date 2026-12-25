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

/**
 * THE STYLE SETTING, ONE PER LANGUAGE (TTL1, Marko, 25.12.2026): "TTT must have settings for Opus correction, or any
 * other model that corrects the text automatically, styling and grammar, separately for Croatian and English. Now when I
 * long press the action button in my keyboard called E and switch to Opus, Opus is on for both languages. This is not
 * the way I want it to work."
 *
 * Everything the single setting had exists twice, once for Croatian (the H key) and once for English (the E key): the
 * switch (off / on), the engine in force (Opus, Sonnet, Haiku, Groq) and the engines ticked as the badge's steps. One
 * module, both languages through it: every function takes the language, nothing is written per language by hand.
 *
 * Plain Kotlin on a [Store], so the rule is tested without a phone (MaStyleLangTest). On the phone the store is the
 * "ma_style_box" preferences file (MaStyleBox); it is the only reader and writer.
 */
object MaStyleLang {
    const val HR = "hr"
    const val EN = "en"

    /** Croatian first, as the H key is first in the row. */
    val LANGS = listOf(HR, EN)

    const val OFF = "off"
    const val OPUS = "opus"
    const val SONNET = "sonnet"
    const val HAIKU = "haiku"
    const val QWEN = "qwen"

    /** Every engine that can be a step, in the order the badge goes through them. */
    val ENGINES = listOf(OPUS, SONNET, HAIKU, QWEN)

    /** Where the setting is kept: strings by key. */
    interface Store {
        fun get(key: String): String?
        fun put(values: Map<String, String>)
    }

    /** One of the two, whatever the code looks like: English when it says English, Croatian for everything else (as MaLanguage). */
    fun lang(code: String?): String = if (code.orEmpty().substringBefore('-').trim().lowercase() == EN) EN else HR

    /** What a screen calls the language. */
    fun name(lang: String): String = if (lang(lang) == EN) "English" else "Croatian"

    /** What a badge calls it: HR or ENG (MaLanguage.badge). */
    fun badge(lang: String): String = if (lang(lang) == EN) "ENG" else "HR"

    private const val SPLIT = "split"
    private fun kOn(l: String) = "on_" + lang(l)
    private fun kEngine(l: String) = "engine_" + lang(l)
    private fun kSteps(l: String) = "steps_" + lang(l)

    /** An engine name as stored, old names included (anthropic, anthropic_auto, empty = Sonnet; groq = Groq). */
    fun engineName(e: String?): String = when (e) {
        OPUS -> OPUS
        HAIKU -> HAIKU
        QWEN, "groq" -> QWEN
        else -> SONNET
    }

    private fun stepsOf(s: String?): List<String> {
        val set = s.orEmpty().split(',').map { it.trim() }.toSet()
        return ENGINES.filter { it in set }.ifEmpty { listOf(OPUS) }
    }

    fun isSplit(s: Store): Boolean = s.get(SPLIT) == "1"

    /**
     * ONCE per install: the old single setting ([on], [engine], the ticked [steps]) is copied to BOTH languages, so
     * nothing changes until he changes one. Returns true when it copied; false when it was done before (nothing touched).
     */
    fun split(s: Store, on: Boolean, engine: String?, steps: String?): Boolean {
        if (isSplit(s)) return false
        val m = LinkedHashMap<String, String>()
        for (l in LANGS) {
            m[kOn(l)] = if (on) "1" else "0"
            m[kEngine(l)] = engineName(engine)
            m[kSteps(l)] = stepsOf(steps).joinToString(",")
        }
        m[SPLIT] = "1"
        s.put(m)
        return true
    }

    /** The switch of one language. */
    fun on(s: Store, lang: String): Boolean = s.get(kOn(lang)) == "1"
    fun setOn(s: Store, lang: String, v: Boolean) = s.put(mapOf(kOn(lang) to if (v) "1" else "0"))

    /** The engine of one language, in force when its switch is on. */
    fun engine(s: Store, lang: String): String = engineName(s.get(kEngine(lang)))
    fun setEngine(s: Store, lang: String, e: String) = s.put(mapOf(kEngine(lang) to engineName(e)))

    /** The engines ticked for one language, in badge order; never empty (Opus when nothing is). */
    fun ticked(s: Store, lang: String): List<String> = stepsOf(s.get(kSteps(lang)))

    /** Ticks or unticks one engine of one language; the last one cannot be unticked. */
    fun setTicked(s: Store, lang: String, e: String, v: Boolean): Boolean {
        val now = ticked(s, lang).toMutableSet()
        if (v) now.add(e) else if (now.size > 1) now.remove(e) else return false
        s.put(mapOf(kSteps(lang) to ENGINES.filter { it in now }.joinToString(",")))
        return true
    }

    /** The badge's steps in one language: OFF, then every engine ticked for it. */
    fun steps(s: Store, lang: String): List<String> = listOf(OFF) + ticked(s, lang)

    /** The step in force in one language: OFF, or the engine its dictations are corrected with. */
    fun provider(s: Store, lang: String): String = if (!on(s, lang)) OFF else engine(s, lang)

    /** Puts a step in force in ONE language: OFF (the engine is kept for the next on), or on with that engine. */
    fun setProvider(s: Store, lang: String, v: String) {
        if (v == OFF) s.put(mapOf(kOn(lang) to "0"))
        else s.put(mapOf(kOn(lang) to "1", kEngine(lang) to engineName(v)))
    }

    /** The step after [v] among that language's steps; an engine that is not ticked there goes to OFF. */
    fun nextProvider(s: Store, lang: String, v: String): String {
        val st = steps(s, lang)
        val i = st.indexOf(v)
        return if (i < 0) OFF else st[(i + 1) % st.size]
    }
}
