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

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * How long the keyboard takes to come up (Marko, 9.12.2026: "the keyboard after restarting the phone, it needs a long time
 * to start. I am trying to type and keyboard is not showing up").
 *
 * Every step of a cold start says when it happened: milliseconds since this process began, and seconds since the phone
 * booted. Logcat tag TTT-START, and the same lines in TTT's own log (Settings, log) once that log is open, so a slow start
 * after a reboot can be read afterwards without a cable. Each step is noted once.
 */
object MaStartLog {
    private val seen = HashSet<String>()
    private val waiting = ArrayList<String>()
    @Volatile private var logReady = false

    @Synchronized
    fun mark(step: String) {
        if (!seen.add(step)) return
        val sinceProcess = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        val line = "$step: ${sinceProcess} ms after the process began, ${SystemClock.elapsedRealtime() / 1000} s after boot"
        Log.i("TTT-START", line)
        if (logReady) MaLog.add("start", line) else waiting += line
    }

    /** TTT's own log is open: the steps noted before it go in. */
    @Synchronized
    fun logOpen() {
        logReady = true
        waiting.forEach { MaLog.add("start", it) }
        waiting.clear()
    }
}
