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

import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.jetpref.datastore.model.PreferenceData
import java.lang.reflect.Field
import kotlin.Suppress
import kotlin.jvm.Volatile
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A cancelled save must not kill the settings store (8.12.2026).
 *
 * ### What happened
 *
 * Marko: "my TTT app stopped transcribing ... braille spinner is going indefinitely ... even audio is not
 * stored, if I click X to close stalled transcription I can't retranscribe, so everything gets lost."
 *
 * Read on the Nothing over adb, build 726: Frankfurt had answered in 1.3 s, no thread was working, the state
 * was still Transcribing, and one fresh `prefs.x.set()` from adb threw JobCancellationException.
 *
 * ### Why
 *
 * JetPref 0.3.0 (and its main branch) saves through ONE worker that reads a queue. `set()` puts an event on
 * the queue and waits on the event's own answer channel; when the waiting coroutine is cancelled, that channel
 * is cancelled with it. The worker then tries to answer into the cancelled channel, the answer throws
 * CancellationException OUTSIDE its runCatching, the worker ends, and the queue is cancelled. From that moment
 * every `set()` in the whole process throws CancellationException until the keyboard process restarts.
 *
 * Any coroutine cancelled in the few milliseconds of a save does it: a Settings screen left while a switch is
 * being saved, the keyboard closing, a cancelled dictation.
 *
 * The dictation job saved `maLastSendMs` right after the text came back. The exception looked like "he pressed
 * stop", so the job ended quietly: no text typed, the audio deleted, the line left on "sending" for ever.
 *
 * ### The fix here
 *
 * Every setting's save handler is wrapped so the wait for the worker's answer cannot be cancelled. The library
 * keeps the handler in a private field, so it is reached by reflection (proguard-rules.pro keeps the names) and
 * the count is logged at start: "guard: N of N". A whole-store import replaces the handlers, so [whole] and
 * [ensure] put the guard back. DictateController has the second net: a send that ends by a cancellation he did
 * not ask for keeps the audio and says so.
 */
object MaPrefsGuard {
    private val prefs by FlorisPreferenceStore

    /** How many settings carry the guard, of how many there are (shown by adb STATUS and in the log). */
    @Volatile
    var guarded = 0
        private set

    @Volatile
    var total = 0
        private set

    /** adb test only (PREFS_TEST raw=on): saves go through unprotected, to show that the test can fail. */
    @Volatile
    var bypass = false

    /** Reflection did not find the library's field: do not try again on every dictation. */
    @Volatile
    private var broken = false

    private var handlerField: Field? = null
    private var mutexField: Field? = null

    private class Guarded(val inner: PreferenceData.ValuePersistHandler<Any>) : PreferenceData.ValuePersistHandler<Any> {
        override suspend fun onValueChanged(newValue: Any?): Result<Unit> =
            if (bypass) inner.onValueChanged(newValue) else withContext(NonCancellable) { inner.onValueChanged(newValue) }
    }

    private fun findFields(entry: Any): Boolean {
        if (handlerField != null) return true
        return runCatching {
            val c = entry.javaClass
            val h = c.getDeclaredField("valuePersistHandler")
            h.isAccessible = true
            mutexField = runCatching { c.getDeclaredField("cachedValueWriteGuard").also { it.isAccessible = true } }.getOrNull()
            handlerField = h
            true
        }.getOrDefault(false)
    }

    /** Wraps one setting's handler. True when it is guarded afterwards. */
    private suspend fun guard(entry: PreferenceData<*>): Boolean {
        if (!findFields(entry)) return false
        val f = handlerField ?: return false
        if (f.declaringClass != entry.javaClass) return false
        val lock = mutexField?.get(entry) as? Mutex
        // Under the setting's own write lock, the one set() holds while it reads this field.
        if (lock != null) return lock.withLock { swap(f, entry) }
        return swap(f, entry)
    }

    @Suppress("UNCHECKED_CAST")
    private fun swap(f: Field, entry: Any): Boolean {
        val current = f.get(entry)
        if (current is Guarded) return true
        if (current !is PreferenceData.ValuePersistHandler<*>) return false
        f.set(entry, Guarded(current as PreferenceData.ValuePersistHandler<Any>))
        return true
    }

    /** Guards every setting. Called once the store has loaded, and again after an import. */
    suspend fun install(): Int {
        var ok = 0
        var n = 0
        for (entry in prefs.declaredPreferenceEntries.values) {
            n++
            if (runCatching { guard(entry) }.getOrDefault(false)) ok++
        }
        val changed = ok != guarded || n != total
        total = n
        guarded = ok
        broken = ok == 0
        if (changed) MaLog.add("prefs", "guard: $ok of $n settings protected against a cancelled save")
        return ok
    }

    /** One look at one setting before a dictation; everything is guarded again when an import took it off. */
    suspend fun ensure() {
        if (broken) return
        val f = handlerField
        val ok = f != null && runCatching { f.get(prefs.dictate.maLastSendMs) is Guarded }.getOrDefault(false)
        if (!ok) runCatching { install() }
    }

    /**
     * A whole-store export or import. It waits on the same worker in the same way, so it runs where it cannot be
     * cancelled half-way; an import hands every setting a fresh handler, so the guard goes back on after it.
     */
    suspend fun <T> whole(block: suspend () -> T): T = withContext(NonCancellable) {
        try {
            block()
        } finally {
            runCatching { install() }
        }
    }
}

/**
 * Saves a setting from inside a dictation: never cancelled half-way, and a save that fails is logged instead
 * of thrown. A figure that could not be stored must never cost him the words.
 */
suspend fun <V : Any> PreferenceData<V>.setQuietly(value: V) {
    try {
        withContext(NonCancellable) { set(value) }
    } catch (t: Throwable) {
        MaLog.add("prefs", "a setting was not saved (${t.javaClass.simpleName}): $key")
    }
}
