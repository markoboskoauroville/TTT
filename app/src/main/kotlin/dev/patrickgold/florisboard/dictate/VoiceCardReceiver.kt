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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import java.net.HttpURLConnection
import java.net.URL

/**
 * THE VOICE SUBTITLE CARD in the shade (Marko, 7.12.2026: "I am missing subtitles"; his rule of 15.11.2026: no pop-ups,
 * everything in the shade, only while the voice speaks).
 *
 * The phone's voice daemon voiced (Termux, repo TERMUX_VOICE) sends the sentence being spoken here, by an explicit
 * broadcast (`am broadcast -n com.mantraproductions.tttlight/dev.patrickgold.florisboard.dictate.VoiceCardReceiver`):
 *   dev.ttt.voice.CARD  --es t <title> --es s <sentence> --es st <state line> --ez p <paused>
 *   dev.ttt.voice.CLEAR
 * and posts it on this app's own channel: normal importance (in the main part of the shade, expanded, on the lock
 * screen with its words) but WITHOUT sound or vibration. Termux:API cannot make such a channel (it rings once per reading,
 * or goes silent and folded at the bottom), that is why the card lives here. It answers voiced with
 * POST /cardack {"ok": true|false} (Termux's `am` never waits for a broadcast result); false = notifications are off for
 * this app, and voiced falls back to its own Termux:API card.
 * The three buttons come back here and are passed to voiced: pause/play, quieter, louder (7.12.2026; stop, restart and
 * next are on voiced's own "Voice controls" card).
 */
class VoiceCardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_CARD -> {
                val code = show(context, intent)
                resultCode = code
                // Termux's `am` does not wait for a broadcast result, so the answer goes back over HTTP (7.12.2026)
                val pending = goAsync()
                Thread { post("cardack", "{\"ok\":${code == 1}}"); pending.finish() }.start()
            }
            ACTION_CLEAR -> {
                context.getSystemService(NotificationManager::class.java)?.cancel(TAG, ID)
                resultCode = 1
            }
            ACTION_BUTTON -> {
                val path = intent.getStringExtra("b")?.takeIf { it in BUTTONS } ?: return
                val pending = goAsync()
                Thread { post(path, ""); pending.finish() }.start()
            }
        }
    }

    private fun post(path: String, body: String) {
        runCatching {
            val c = URL("http://127.0.0.1:8840/$path").openConnection() as HttpURLConnection
            c.connectTimeout = 800
            c.readTimeout = 1500
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }

    private fun show(context: Context, intent: Intent): Int {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return 2
        if (!nm.areNotificationsEnabled()) return 2
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Voice subtitle", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "The sentence the phone's voice is speaking, while it speaks"
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        }
        val ch = nm.getNotificationChannel(CHANNEL)
        if (ch == null || ch.importance == NotificationManager.IMPORTANCE_NONE) return 2
        val title = intent.getStringExtra("t") ?: "Voice"
        val sentence = intent.getStringExtra("s") ?: ""
        val state = intent.getStringExtra("st") ?: ""
        val paused = intent.getBooleanExtra("p", false)
        fun action(label: String, path: String, code: Int): Notification.Action {
            val pi = PendingIntent.getBroadcast(context, code,
                Intent(context, VoiceCardReceiver::class.java).setAction(ACTION_BUTTON).putExtra("b", path),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_media_pause), label, pi).build()
        }
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(title)
            .setContentText(sentence)
            .setSubText(state)
            .setStyle(Notification.BigTextStyle().bigText(sentence))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            // the ranking still compares Notification.priority after the channel's importance: MAX puts the card first among
            // the normal ones, so Android shows it expanded at the top of the shade (no sound, no pop-up: the channel decides those)
            .also { @Suppress("DEPRECATION") it.setPriority(Notification.PRIORITY_MAX) }
            .addAction(action(if (paused) "▶ play" else "⏸ pause", "pause", 1))
            // 7.12.2026 (Marko: "I cannot hear it. Please give me controls."): the volume pair here, beside pause/play;
            // stop, restart and next are on the phone voice's own "Voice controls" card
            .addAction(action("🔉 quieter", "voldown", 2))
            .addAction(action("🔊 louder", "volup", 3))
            .build()
        return runCatching { nm.notify(TAG, ID, n); 1 }.getOrDefault(2)
    }

    companion object {
        const val ACTION_CARD = "dev.ttt.voice.CARD"
        const val ACTION_CLEAR = "dev.ttt.voice.CLEAR"
        const val ACTION_BUTTON = "dev.ttt.voice.BUTTON"
        const val CHANNEL = "voice_subtitle"
        const val TAG = "voiced"
        const val ID = 8840
        private val BUTTONS = setOf("pause", "stop", "restart", "voldown", "volup")
    }
}
