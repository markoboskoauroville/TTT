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
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which Google account Chirp 3 may use (Marko, 23.12.2026: "add a switch, which actually is the way to lock it on one account or
 * go to a different account. Now we lock it to the account which has $300 there"). The Android twin of Vox v104's
 * ChirpAccounts.swift: the same words, the same stored names, the same rule.
 *   Locked (the default): every request goes to the picked account, no other key ever.
 *   Not locked: the next account, in the order of [allowed], when one is refused or at its monthly stop.
 * Accounts are named by PROJECT, never the key. One that is not in [allowed] is kept out, also when its file is there.
 */
object ChirpAccounts {
    /** The account with the trial credit (the strategy tab's reading, no billing page was opened): locked there = no stop. */
    const val TRIAL = "vox-chirp-2"
    private val ALLOWED = listOf(TRIAL, "vox-chirp")

    /** An hour a month and account, less two minutes: Vox's stop. */
    const val LIMIT = 3_600.0 - 120.0

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("ttt_engines", Context.MODE_PRIVATE)
    private fun list(c: Context, key: String): List<String>? =
        p(c).getString(key, null)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }

    fun allowed(c: Context): List<String> = list(c, "chirpAccounts") ?: ALLOWED
    fun trial(c: Context): List<String> = list(c, "chirpTrial") ?: listOf(TRIAL)
    fun locked(c: Context): Boolean = p(c).getBoolean("chirpLock", true)
    fun picked(c: Context): String = p(c).getString("chirpAccount", null) ?: allowed(c).firstOrNull().orEmpty()

    fun setLocked(c: Context, on: Boolean) = p(c).edit().putBoolean("chirpLock", on).apply()

    /** False = kept out, or its file is missing: not stored. */
    fun setPicked(c: Context, project: String): Boolean {
        if (project !in allowed(c) || ChirpKeys.found(c).none { it.project == project }) return false
        p(c).edit().putString("chirpAccount", project).apply()
        return true
    }

    fun setAllowed(c: Context, projects: List<String>) = p(c).edit().putString("chirpAccounts", projects.joinToString(",")).apply()

    /** Pure: the accounts a request of [seconds] may go to, in order. */
    fun order(
        locked: Boolean, picked: String, allowed: List<String>, trial: List<String>, found: Set<String>,
        seconds: Double, used: (String) -> Double, limit: Double = LIMIT,
    ): List<String> {
        val may = allowed.filter { it in found }
        return if (locked) may.filter { it == picked && (it in trial || used(it) + seconds <= limit) }
        else may.filter { used(it) + seconds <= limit }
    }

    fun open(c: Context, seconds: Double = 0.0): List<ChirpKeys.Account> {
        val found = ChirpKeys.found(c)
        return order(locked(c), picked(c), allowed(c), trial(c), found.map { it.project }.toSet(), seconds, { used(c, it) })
            .mapNotNull { pr -> found.firstOrNull { it.project == pr } }
    }

    // ------------------------------------------------------------------ the seconds sent this month, per account (this phone only)

    private fun month() = Quota.windowStart(QuotaReset.MONTHLY, System.currentTimeMillis())
    private fun all(c: Context) = runCatching { JSONObject(p(c).getString("chirpUsed", null) ?: "{}") }.getOrDefault(JSONObject())

    fun used(c: Context, project: String): Double =
        all(c).optJSONObject(project)?.takeIf { it.optLong("start") >= month() }?.optDouble("seconds", 0.0) ?: 0.0

    /** Counted BEFORE the request; false = that account is not open any more, so nothing is sent. */
    @Synchronized
    fun reserve(c: Context, project: String, seconds: Double): Boolean {
        if (open(c, seconds).none { it.project == project }) return false
        val a = all(c).put(project, JSONObject().put("start", month()).put("seconds", used(c, project) + seconds))
        p(c).edit().putString("chirpUsed", a.toString()).apply()
        return true
    }

    // ------------------------------------------------------------------ what is shown

    /** Every account for the picker: the allowed ones in their order, then the kept out ones. */
    data class Option(val project: String, val text: String, val usable: Boolean)

    fun options(c: Context): List<Option> {
        val found = ChirpKeys.found(c).map { it.project }.toSet()
        val may = allowed(c)
        return may.map { Option(it, it + (if (it in trial(c)) " \u00b7 trial credit" else "") + (if (it in found) "" else " \u00b7 file missing"), it in found) } +
            (found - may.toSet()).sorted().map { Option(it, "$it \u00b7 kept out", false) }
    }

    fun line(c: Context): String {
        val min = allowed(c).joinToString(", ") { "$it ${kotlin.math.ceil(used(c, it) / 60).toInt()} min" }
        val stop = if (locked(c) && picked(c) in trial(c)) "No stop: the trial credit pays." else "Stops at ${(LIMIT / 60).toInt()} minutes a month on each account."
        return "Sent this month from this phone: $min. $stop"
    }

    private const val CHOOSE = "pick another account or switch the lock off (Voice transcription buttons)"

    /** Why no account is open for a take of [seconds]. */
    fun why(c: Context, seconds: Double = 0.0): String {
        val found = ChirpKeys.found(c).map { it.project }.toSet()
        val who = picked(c)
        return when {
            found.isEmpty() -> "no Google key file in Download/API"
            locked(c) && who !in found -> "locked to $who, its key file is not in Download/API; $CHOOSE"
            locked(c) && who !in allowed(c) -> "locked to $who, which is kept out; $CHOOSE"
            locked(c) -> "locked to $who, its ${(LIMIT / 60).toInt()} minutes this month are used up; $CHOOSE"
            allowed(c).none { it in found } -> "no key file of an allowed account in Download/API"
            open(c, seconds).isEmpty() -> "every account is at its ${(LIMIT / 60).toInt()} minutes this month"
            else -> "no account is open"
        }
    }

    /** What to say when Google refused: never another account behind his back while locked. */
    fun refused(c: Context): String =
        if (locked(c)) "Google refused ${picked(c)} (locked); $CHOOSE" else "every account is out of free use or refused"

    /** For adb and the tests: never a key. */
    fun state(c: Context): JSONObject = JSONObject().put("chirpLock", locked(c)).put("chirpAccount", picked(c))
        .put("chirpAccounts", JSONArray(allowed(c))).put("found", JSONArray(ChirpKeys.found(c).map { it.project }))
        .put("open", JSONArray(open(c).map { it.project })).put("line", line(c))
}
