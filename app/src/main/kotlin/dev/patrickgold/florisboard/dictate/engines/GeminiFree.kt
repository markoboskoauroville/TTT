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

import android.content.Context

/**
 * The keys of Gemini Transcribe 1 (TTG1, 24.12.2026), the twin of Vox v122's Keys.provenFree: of the Gemini keys on this phone
 * only those whose Google project was measured to be free tier. Which ones is a setting of the phone (fingerprints, never keys),
 * set over adb (dev.ttt.engines.GEMINI_FREE); none named = none used, so a paid project is never billed.
 */
object GeminiFree {
    const val NONE = "no Gemini key proven free tier on this phone"
    private const val PREF = "gemini_free_keys"

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("ttt_engines", Context.MODE_PRIVATE)

    fun proven(c: Context): Set<String> = p(c).getStringSet(PREF, null) ?: emptySet()

    /** Fingerprints as Vox writes them; anything else is dropped. */
    fun setProven(c: Context, prints: List<String>) =
        p(c).edit().putStringSet(PREF, prints.filter { Regex("[0-9a-f]{16}").matches(it) }.toSet()).apply()

    fun lines(c: Context): List<String> = pick(EngineKeys.ownLines(c, "gemini"), proven(c))

    fun pick(all: List<String>, proven: Set<String>): List<String> = all.filter { fingerprint(it) in proven }

    /** The first 16 hex digits of the key's SHA-256, the same as Vox's Ring.fingerprint. */
    fun fingerprint(key: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
