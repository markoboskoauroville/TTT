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
import android.os.Environment
import java.io.File
import org.json.JSONObject

/**
 * Chirp 3's keys (Marko, 22.12.2026: "they all need to have in same location that file which is download API ... make it
 * compatible with three keys"): every Google service account JSON in Download/API, in file-name order, three at most.
 * The folder is read again whenever it changes, so a file put there works at once and a file taken away is gone at once.
 * An account imported with the picker follows after the files. Only file names are ever shown or logged, never content.
 */
object ChirpKeys {
    const val MAX = 3

    /** Google's one-request door takes audio under a minute; Vox cuts at 50 s too. */
    const val MAX_SECONDS = 50

    /** [who] is the account (its e-mail): the same account in two files counts once. [project] is the name shown. */
    data class Account(val file: String, val who: String, val line: String, val project: String = "")

    const val IMPORTED = "imported key"

    fun folder(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "API")

    /** Pure: sorted by file name, one per account, [max] at most; [stored] (the picker's) after the files. */
    fun choose(files: List<Account>, stored: List<Account>, max: Int = MAX): List<Account> =
        (files.sortedBy { it.file } + stored).distinctBy { it.who }.take(max)

    /** Pure: what to say when the file used last time is no longer there; null when nothing is missing. */
    fun missingNote(last: String?, now: List<String>, next: String): String? =
        if (last == null || last == IMPORTED || last in now || now.isEmpty()) null else "$last is gone \u2192 $next"

    /**
     * Pure: where to cut 16-bit mono [pcm] so that no piece is over [maxSeconds]: at the quietest tenth of a second in the
     * last 15 s of each piece. Returns the sample ranges, first to last, nothing left out and nothing twice.
     */
    fun cuts(pcm: ShortArray, rate: Int, maxSeconds: Int = MAX_SECONDS): List<IntRange> {
        val max = maxSeconds * rate
        val step = rate / 10
        val out = ArrayList<IntRange>()
        var from = 0
        while (pcm.size - from > max) {
            var best = from + max - step
            var quiet = Long.MAX_VALUE
            var at = from + max - minOf(15 * rate, max / 2)
            while (at + step <= from + max) {
                var sum = 0L
                for (i in at until at + step) sum += kotlin.math.abs(pcm[i].toInt())
                if (sum <= quiet) { quiet = sum; best = at }
                at += step
            }
            val cut = best + step / 2
            out += from until cut
            from = cut
        }
        if (from < pcm.size) out += from until pcm.size
        return out
    }

    private fun account(file: String, text: String): Account? {
        val line = KeyText.serviceAccount(text) ?: return null
        val j = runCatching { JSONObject(line) }.getOrNull() ?: return null
        return Account(file, j.optString("client_email").ifEmpty { return null }, line, j.optString("project_id"))
    }

    private var seen = ""
    private var held: List<Account> = emptyList()

    /** The folder's accounts; read again only when a name, size or date in it changed. */
    @Synchronized
    private fun fromFolder(): List<Account> = runCatching {
        val list = folder().listFiles { f -> f.isFile && f.name.endsWith(".json", true) && f.length() in 1..20_000 }.orEmpty().sortedBy { it.name }
        val now = list.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
        if (now != seen) {
            held = list.mapNotNull { f -> runCatching { account(f.name, f.readText()) }.getOrNull() }
            seen = now
        }
        held
    }.getOrDefault(emptyList())

    /** Every account there is, the kept out ones too: for the picker and the key tests, never for a request. */
    fun found(c: Context): List<Account> =
        choose(fromFolder(), EngineKeys.ownLines(c, "google_chirp").mapNotNull { account(IMPORTED, it) }, Int.MAX_VALUE)

    /** One JSON line per account a request may use now ([ChirpAccounts]: the lock, the kept out ones, the monthly stop). */
    fun lines(c: Context): List<String> = ChirpAccounts.open(c).take(MAX).map { it.line }

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("ttt_engines", Context.MODE_PRIVATE)
    fun lastFile(c: Context): String? = p(c).getString("chirp_last_file", null)
    fun setLastFile(c: Context, f: String) = p(c).edit().putString("chirp_last_file", f).apply()
}
