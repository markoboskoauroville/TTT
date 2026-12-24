/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.send

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import dev.patrickgold.florisboard.dictate.data.history.DictateHistoryEntry
import dev.patrickgold.florisboard.dictate.data.history.DictateHistoryStore
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Sends the Chirp takes to his Mac (C12, 24.12.2026). Off until an address is set. The dictation only drops a row into the
 * queue, on a background thread; a job of Android's JobScheduler (as the weekly benchmark) does the sending.
 *
 * The audio can only go into the tailnet: the address must lie in 100.64.0.0/10, and the socket is tied to a VPN that holds
 * such an address itself. Mobile carriers use the same range inside their own networks, so the number alone proves nothing.
 */
object TakeSender {
    private const val JOB = 6320
    private const val TAG = "TTT-SEND"
    private const val NEWEST = 10

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var running = false
    private var again = false
    @Volatile private var stop = false
    @Volatile private var socket: Socket? = null
    @Volatile private var queue: TakeSendQueue? = null

    private val _line = MutableStateFlow("")
    /** "queued N, sent M, last: ..." for Settings. */
    val line = _line.asStateFlow()

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("ttt_take_send", Context.MODE_PRIVATE)

    private fun queue(c: Context): TakeSendQueue = queue ?: synchronized(lock) {
        queue ?: TakeSendQueue(File(c.applicationContext.filesDir, "take_send_queue.json")).also { queue = it }
    }

    fun on(c: Context): Boolean = sp(c).getBoolean("on", false)

    fun setOn(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("on", v).apply()
        if (!v) {
            jobs(c).cancel(JOB)
            stopRound()
        }
        wake(c)
    }

    /** "address:port" as he set it, or "" (the default: nothing is sent). */
    fun address(c: Context): String = sp(c).getString("address", "").orEmpty()

    /** False = refused (not in 100.64.0.0/10), the old one stays. Blank clears it. */
    fun setAddress(c: Context, s: String): Boolean {
        val t = TakeTarget.parse(s)
        if (t == null && s.isNotBlank()) return false
        sp(c).edit().putString("address", t?.let { "${it.host}:${it.port}" }.orEmpty()).apply()
        wake(c)
        return true
    }

    // ---------------------------------------------------------------- in

    /** At the app's start: what still waits goes on, and again whenever a VPN (Tailscale) comes up. */
    fun start(c: Context) {
        val app = c.applicationContext
        runCatching {
            val vpn = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                vpn,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { scope.launch { runCatching { kick(app) } } }
                },
            )
        }.onFailure { Log.w(TAG, "no network callback: ${it.javaClass.simpleName}") }
        wake(app)
    }

    /** A dictation is finished and in the history as [historyId]. Returns at once. */
    fun offer(c: Context, historyId: Long?, engine: String) {
        if (historyId == null || !isChirp(engine)) return
        val app = c.applicationContext
        scope.launch {
            runCatching {
                if (!on(app)) return@launch
                val e = DictateHistoryStore.getById(app, historyId) ?: return@launch
                if (add(app, e, engine)) kick(app)
                refresh(app)
            }.onFailure { Log.w(TAG, "not queued: ${it.javaClass.simpleName}") }
        }
    }

    private fun add(c: Context, e: DictateHistoryEntry, engine: String): Boolean {
        val audio = e.audioPath ?: return false
        if (e.failed || !File(audio).exists()) return false
        // What Chirp wrote, not what a rewrite made of it.
        val text = e.originalText.ifBlank { e.text }
        return queue(c).add(TakeRow(takeId(e.createdAt), e.id, takeTime(e.createdAt), e.language, engine, text, audio))
    }

    /** Queues the Chirp takes the history still keeps, each once: the newest ten, or [all]. Returns how many are new. */
    suspend fun queueKept(c: Context, all: Boolean): Int {
        val kept = DictateHistoryStore.getAll(c).filter { isChirp(it.providerName) && !it.failed && it.audioPath != null }
        val n = (if (all) kept else kept.take(NEWEST)).reversed().count { add(c, it, it.providerName) }
        if (n > 0) kick(c)
        refresh(c)
        return n
    }

    // ---------------------------------------------------------------- out

    private fun jobs(c: Context) = c.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler

    private fun schedule(c: Context, delayMs: Long) {
        jobs(c).schedule(
            JobInfo.Builder(JOB, ComponentName(c.applicationContext, TakeSendJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(delayMs)
                .setPersisted(true)
                .build(),
        )
    }

    /** Sends soon. A round that runs already is told to look again; scheduling the same job would stop it. */
    private fun kick(c: Context) {
        if (!on(c) || address(c).isEmpty() || queue(c).rows().isEmpty()) return
        synchronized(lock) { if (running) again = true else schedule(c, 0L) }
    }

    /** The job's work. [finished] is called unless the system stopped the job itself. */
    internal fun round(c: Context, finished: () -> Unit) {
        synchronized(lock) {
            if (running) { again = true; finished(); return }
            running = true; again = false; stop = false
        }
        scope.launch {
            var wait: Long?
            while (true) {
                wait = runCatching { drain(c) }.getOrElse { Log.w(TAG, "round: ${it.javaClass.simpleName}"); TakeSendQueue.backoff(3) }
                refresh(c)
                synchronized(lock) {
                    if (again && !stop) { again = false; return@synchronized }
                    running = false
                    if (!stop) finished()
                    val next = wait
                    if (next != null && on(c) && address(c).isNotEmpty()) schedule(c, next.coerceAtLeast(if (stop) 30_000L else 0L))
                    return@launch
                }
            }
        }
    }

    internal fun stopRound() {
        stop = true
        runCatching { socket?.close() }
    }

    private fun drain(c: Context): Long? {
        if (!on(c)) return null
        val target = TakeTarget.parse(address(c)) ?: return null
        return queue(c).drain({ System.currentTimeMillis() }, { stop }) { row ->
            val wav = File(row.audio)
            // He may have deleted the take, its words or its audio since.
            val still = runBlocking { DictateHistoryStore.getById(c, row.historyId) }?.let { !it.failed && it.audioPath != null } == true
            if (!still || !wav.exists()) PostResult.Gone else post(c, target, row, wav)
        }
    }

    private fun post(c: Context, target: TakeTarget, row: TakeRow, wav: File): PostResult {
        val vpn = tailnet(c) ?: return PostResult.NoConnection("Tailscale is off")
        return try {
            Socket().use { s ->
                socket = s
                vpn.bindSocket(s)
                s.soTimeout = 60_000
                s.connect(InetSocketAddress(target.inet(), target.port), 8_000)
                TakePost.send(s, "${target.host}:${target.port}", row, Build.MODEL, wav)
            }
        } catch (e: IOException) {
            PostResult.NoConnection("the Mac does not answer")
        } finally {
            socket = null
        }
    }

    /** The VPN that holds an address of the tailnet itself, or null. */
    @Suppress("DEPRECATION")
    private fun tailnet(c: Context): Network? {
        val cm = c.applicationContext.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                cm.getLinkProperties(n)?.linkAddresses.orEmpty().any { a ->
                    TakeTarget.inTailnet(a.address.address.map { it.toInt() and 0xFF })
                }
        }
    }

    // ---------------------------------------------------------------- what he sees

    fun status(c: Context): String {
        val s = queue(c).state()
        val last = when {
            s.error.isNotEmpty() -> s.error
            s.okAt > 0L -> DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(s.okAt))
            else -> "never"
        }
        val gone = if (s.gone > 0L) ", ${s.gone} deleted before they went" else ""
        return "queued ${s.queued}, sent ${s.sent}, last: $last$gone"
    }

    private fun refresh(c: Context) { _line.value = status(c) }

    /** Off the main thread, because the queue is a file: send what waits, and show the counts. */
    fun wake(c: Context) { scope.launch { runCatching { kick(c); refresh(c) } } }

    /** The adb answer, also in logcat (tag TTT-SEND): counts and switches, never the address, never a word he said. */
    fun report(c: Context): String =
        ("${status(c)}; switch ${if (on(c)) "on" else "off"}, address ${if (address(c).isEmpty()) "empty" else "set"}, " +
            "Tailscale ${if (tailnet(c) != null) "up" else "off"}").also { Log.i(TAG, it) }
}

class TakeSendJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        TakeSender.round(applicationContext) { jobFinished(p, false) }
        return true
    }

    /** The round ends by itself, keeps what is left and plans the next one. */
    override fun onStopJob(p: JobParameters): Boolean { TakeSender.stopRound(); return false }
}
