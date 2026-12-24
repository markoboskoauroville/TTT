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

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * THE TALK GUARD on the phone (Marko, 7.12.2026): "When I talk, the transcription is paused, what you are talking. When I
 * stop transcription, the talking continues." The same behaviour as the Mac's MicGuard.
 *
 * The phone's voice is the Termux daemon voiced (repo TERMUX_VOICE, http://127.0.0.1:8840). While a take records, this
 * tells it `POST /guard {"on":true,"who":"TTT"}` at once and every 2 s; `{"on":false}` when the take ends. voiced pauses
 * the voice where it is and goes on 0.8 s after the take ends; 6 s without a beat and it goes on by itself, so a crash of
 * this app never leaves the voice silent. Any OTHER app recording from the microphone (calls excepted) is reported the same
 * way with `"who":"other"`; voiced decides by its setting guard_other_apps. No voiced on the phone: every post fails
 * silently in under a second, on a background thread, and nothing else changes.
 */
object VoicedGuard {
    private const val URL_GUARD = "http://127.0.0.1:8840/guard"
    private const val BEAT_SECONDS = 2L
    private const val SOURCE_HOTWORD = 1999   // MediaRecorder.AudioSource.HOTWORD (hidden): an always-listening hotword

    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "voiced-guard").apply { isDaemon = true } }
    private var takeBeat: ScheduledFuture<*>? = null
    private var otherBeat: ScheduledFuture<*>? = null
    @Volatile private var watching = false
    private var readerWatch: ScheduledFuture<*>? = null
    @Volatile private var readerOn = false
    private var readerBeatAt = 0L

    /** the audio session of TTT's own take, so it is not counted as "another app" */
    @Volatile var ownSession: Int = 0

    /** any take of TTT's own is running (keyboard, RE chat, bubble, Mac microphone) */
    val inTake: Boolean @Synchronized get() = takeBeat != null

    @Synchronized
    fun takeStarted() {
        takeBeat?.cancel(false)
        takeBeat = exec.scheduleWithFixedDelay({ post(true, "TTT") }, 0, BEAT_SECONDS, TimeUnit.SECONDS)
    }

    @Synchronized
    fun takeEnded() {
        takeBeat?.cancel(false)
        takeBeat = null
        ownSession = 0
        exec.execute { post(false, "TTT") }
    }

    /** started once from the keyboard service: other apps on the microphone (anonymised by Android, no root needed) */
    fun watchOtherApps(context: Context) {
        if (watching || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        watching = true
        runCatching {
            am.registerAudioRecordingCallback(object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                    otherApps(configs.orEmpty())
                }
            }, Handler(Looper.getMainLooper()))
            otherApps(am.activeRecordingConfigurations.orEmpty())
        }.onFailure { watching = false }
    }

    /**
     * ONE VOICE ON THE PHONE (stage 3, 7.12.2026): while TTT's screen reader (MaReader) speaks or fetches, the phone's voice
     * daemon waits (`"who":"reader"`), and goes on 0.8 s after the reader stops or pauses. The reader keeps its own voice,
     * karaoke line, scroll-and-continue and watching; only the two voices never speak at once. He pressed the reader, so the
     * reader wins. Checked once a second, posted only while it reads (a beat every 2 s) and once when it stops.
     */
    @Synchronized
    fun watchReader() {
        if (readerWatch != null) return
        readerWatch = exec.scheduleWithFixedDelay({
            val st = runCatching { dev.patrickgold.florisboard.dictate.MaReader.state }.getOrNull()
            val on = st == dev.patrickgold.florisboard.dictate.MaReader.State.SPEAKING ||
                st == dev.patrickgold.florisboard.dictate.MaReader.State.LOADING
            val now = System.currentTimeMillis()
            if (on && (!readerOn || now - readerBeatAt >= BEAT_SECONDS * 1000)) {
                readerBeatAt = now
                post(true, "reader")
            } else if (!on && readerOn) {
                post(false, "reader")
            }
            readerOn = on
        }, 1, 1, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun otherApps(configs: List<AudioRecordingConfiguration>) {
        val busy = configs.any {
            val src = it.clientAudioSource
            src != MediaRecorder.AudioSource.VOICE_COMMUNICATION && src != SOURCE_HOTWORD &&
                (ownSession == 0 || it.clientAudioSessionId != ownSession)
        }
        if (busy && otherBeat == null) {
            otherBeat = exec.scheduleWithFixedDelay({ post(true, "other") }, 0, BEAT_SECONDS, TimeUnit.SECONDS)
        } else if (!busy && otherBeat != null) {
            otherBeat?.cancel(false)
            otherBeat = null
            exec.execute { post(false, "other") }
        }
    }

    private fun post(on: Boolean, who: String) {
        runCatching {
            val c = URL(URL_GUARD).openConnection() as HttpURLConnection
            c.connectTimeout = 600
            c.readTimeout = 800
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write("{\"on\":$on,\"who\":\"$who\"}".toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }
}
