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

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * AssemblyAI WHILE HE TALKS (TT1, 22.12.2026), as his Mac app Vox does.
 *
 * One request per take, opened when the microphone opens and fed by the recorder's own tap ([feed]): the audio is
 * uploaded as it is spoken, so at the stop only the last fraction of a second and the answer are left. The WAV is
 * written beside it exactly as before, and [result] gives null whenever anything at all went wrong, so the caller
 * sends the WAV as it always did. This class can make a take faster; it can never lose one.
 *
 * On the wire: multipart, `config` first (the service decodes as the bytes arrive and refuses audio it has no config
 * for), then `audio` as raw 16 kHz PCM, no declared length. A live body cannot be replayed, so nothing here retries.
 *
 * Bounds: a line that has not opened [OPEN_WAIT_MS] after the stop is given up, an answer [ANSWER_WAIT_MS] after that;
 * a take longer than [MAX_SECONDS] is given up while he still talks (the service refuses audio over 120 s).
 *
 * No Android in here, so LiveAssemblyTest runs it against a real server on localhost. Never logs a credential.
 */
class LiveAssembly(
    private val url: String,
    private val apiKey: String,
    /**
     * The `X-AAI-Model` header, which the sync door needs; null for the dictation door, which has one model. Asked in
     * [open], like [keyterms]: both may read files or build the client, which on the main thread costs a held key (#235).
     */
    private val model: () -> String? = { null },
    private val keyterms: () -> List<String> = { emptyList() },
    /** His "corrected dictation" switch: the cleaned text of the dictation door instead of the words as spoken. */
    private val corrected: Boolean = false,
    /** The rate of the frames given to [feed]; read at the first frame, when the recorder knows it. */
    private val sourceRate: () -> Int = { RATE },
) {
    private class Frame(val pcm: ByteArray)

    private val end = Frame(ByteArray(0))
    private val queue = LinkedBlockingQueue<Frame>()
    private val started = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val fedBytes = AtomicLong(0)
    private val opened = CompletableDeferred<Unit>()
    private val answer = CompletableDeferred<String?>()
    @Volatile private var aborted = false
    @Volatile private var call: Call? = null

    /** Why there is no live text, in a few words for the log; "" while all is well. */
    @Volatile var why: String = ""
        private set

    /** Starts the request; never on the main thread. The frames fed before this wait in the queue, so the beginning is never lost. */
    fun open() {
        if (aborted || !started.compareAndSet(false, true)) return
        val request = try {
            Request.Builder().url(url).header("Authorization", apiKey)
                .apply { model()?.let { header("X-AAI-Model", it) } }
                .post(Body(keyterms())).build()
        } catch (_: Exception) {
            // OkHttp puts the refused header value in this message, so the message is not passed on.
            giveUp("the request could not be built")
            return
        }
        val c = client.newCall(request)
        call = c
        if (aborted) { c.cancel(); return }
        c.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = giveUp("no answer (${e.javaClass.simpleName})")
            override fun onResponse(call: Call, response: Response) {
                val text = try {
                    response.use {
                        if (!it.isSuccessful) { giveUp("HTTP ${it.code}"); return }
                        textOf(it.body.string())
                    }
                } catch (e: Exception) {
                    giveUp("unreadable answer (${e.javaClass.simpleName})")
                    return
                }
                // An answer that came before the end was said cannot hold the whole take.
                if (!finished.get()) giveUp("answered before the end")
                else if (text.isBlank()) giveUp("empty answer")
                else answer.complete(text)
            }
        })
    }

    /** One frame of 16-bit mono PCM from the recorder. Called on the microphone thread: copies, queues, returns. */
    fun feed(pcm16: ByteArray, len: Int) {
        if (aborted || finished.get() || len <= 0) return
        if (fedBytes.addAndGet(len.toLong()) > MAX_SECONDS * 2L * sourceRate()) {
            giveUp("longer than $MAX_SECONDS s")
            return
        }
        queue.offer(Frame(pcm16.copyOf(len)))
    }

    /** The recorder has stopped and every frame is in: the rest goes out and the answer is asked for. */
    fun finish() {
        if (finished.compareAndSet(false, true)) queue.offer(end)
    }

    /** The text, or null when the WAV has to be sent after all. Waits at most [OPEN_WAIT_MS] + [ANSWER_WAIT_MS]. */
    suspend fun result(): String? {
        finish()
        if (withTimeoutOrNull(OPEN_WAIT_MS) { opened.await() } == null) giveUp("the line did not open")
        val text = withTimeoutOrNull(ANSWER_WAIT_MS) { answer.await() }
        if (text == null) giveUp("no answer in time")
        return text
    }

    /** Closes the request and forgets the audio. Harmless when it has already answered, or twice. */
    fun abort() = giveUp("closed")

    private fun giveUp(reason: String) {
        // Whoever completes the answer first decides: an abort after the text came changes nothing.
        if (!answer.complete(null)) return
        why = reason
        aborted = true
        queue.clear()
        queue.offer(end)
        opened.complete(Unit)
        call?.cancel()
    }

    private fun textOf(body: String): String {
        val o = Json.parseToJsonElement(body).jsonObject
        fun field(name: String) = (o[name] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        // A failed rewrite is a 200 with llm_response null: the spoken words are still there and are used.
        return if (corrected) field("llm_response").ifBlank { field("text") } else field("text")
    }

    private inner class Body(private val terms: List<String>) : RequestBody() {
        override fun contentType() = "multipart/form-data; boundary=$BOUNDARY".toMediaType()
        override fun contentLength() = -1L
        override fun isOneShot() = true

        override fun writeTo(sink: BufferedSink) {
            opened.complete(Unit)
            sink.writeUtf8(head()).flush()
            var down: PcmDownsampler? = null
            while (true) {
                val f = queue.take()
                if (aborted) throw IOException("closed")
                if (f === end) break
                val d = down ?: PcmDownsampler(sourceRate(), RATE).also { down = it }
                sink.write(d.feed(f.pcm, f.pcm.size))
                sink.flush()
            }
            down?.let { sink.write(it.finish()) }
            sink.writeUtf8("\r\n--$BOUNDARY--\r\n").flush()
        }

        private fun head(): String {
            val config = buildJsonObject {
                put("sample_rate", RATE)
                put("channels", 1)
                put("language_codes", JsonArray(listOf(JsonPrimitive("en"))))
                capped().takeIf { it.isNotEmpty() }?.let { t -> put("keyterms_prompt", JsonArray(t.map { JsonPrimitive(it) })) }
            }
            return "--$BOUNDARY\r\nContent-Disposition: form-data; name=\"config\"\r\nContent-Type: application/json\r\n\r\n$config\r\n" +
                "--$BOUNDARY\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"live.pcm\"\r\nContent-Type: audio/pcm\r\n\r\n"
        }

        /** The service's limit: 100 terms, 8000 characters in all. */
        private fun capped(): List<String> {
            var chars = 0
            return terms.map { it.trim() }.filter { it.isNotEmpty() }.take(100).takeWhile { chars += it.length; chars <= 8000 }
        }
    }

    companion object {
        const val SYNC_URL = "https://sync.assemblyai.com/v1/transcribe/live"
        const val DICTATION_URL = "https://dictation.assemblyai.com/v1/transcribe/live"

        /** What is sent, whatever the microphone runs at. */
        const val RATE = 16_000
        const val MAX_SECONDS = 110
        const val OPEN_WAIT_MS = 1_000L
        const val ANSWER_WAIT_MS = 4_000L
        private const val BOUNDARY = "ttt-live-7f3a9c51e2"

        /** One client for every take, so the next one finds the connection still open. */
        val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                // Named on every request: a client without a User-Agent is refused by some hosts (OpenAiCompatibleClient).
                .addInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", "TTT/1.0 (Android; Mantra Productions)").build()) }
                .connectTimeout(8, TimeUnit.SECONDS)
                .fastFallback(true)
                .retryOnConnectionFailure(false)
                .writeTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                // The talking is inside the call; nothing lives longer than the longest take and its answer.
                .callTimeout(MAX_SECONDS + 30L, TimeUnit.SECONDS)
                .build()
        }
    }
}

/**
 * [from] to [to] Hz while the audio is still arriving: the filter of MaResample (windowed sinc, 32 taps either side,
 * cut just under half the output rate), which reads whole files, with the last taps carried from one frame to the
 * next, so the seams between frames cannot be heard. Plain linear steps fold everything over 8 kHz into the speech.
 */
internal class PcmDownsampler(from: Int, to: Int) {
    private val g = gcd(from, to)
    private val step = from / g          // input samples per [phases] output samples
    private val phases = to / g
    private val same = from == to
    private val taps: Array<DoubleArray> = if (same) emptyArray() else Array(phases) { p ->
        val cut = if (to < from) 0.5 * to / from else 0.5
        DoubleArray(2 * HALF + 1) { k ->
            val t = p.toDouble() / phases - (k - HALF)
            if (abs(t) > HALF) 0.0 else sinc(2.0 * cut * t) * 2.0 * cut * 0.5 * (1.0 + cos(PI * t / HALF))
        }
    }

    private var held = ShortArray(0)     // the input still needed
    private var heldFrom = 0L            // where held[0] sits in the take
    private var next = 0L                // the next output sample

    fun feed(pcm: ByteArray, len: Int): ByteArray {
        if (same) return if (len == pcm.size) pcm else pcm.copyOf(len)
        val n = len / 2
        val all = held.copyOf(held.size + n)
        for (i in 0 until n) all[held.size + i] = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
        held = all
        return run(last = false)
    }

    /** What is left at the end of the take, where the filter has no more samples to wait for. */
    fun finish(): ByteArray = if (same) ByteArray(0) else run(last = true)

    private fun run(last: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val total = heldFrom + held.size
        while (true) {
            val at = next * step
            val near = at / phases
            if (if (last) near >= total else near + HALF >= total) break
            val h = taps[(at % phases).toInt()]
            var acc = 0.0
            var norm = 0.0
            for (k in h.indices) {
                val j = near + k - HALF
                if (j < 0 || j >= total) continue
                acc += held[(j - heldFrom).toInt()] * h[k]
                norm += h[k]
            }
            val v = (if (abs(norm) > 1e-9) acc / norm else 0.0).coerceIn(-32768.0, 32767.0).toInt()
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
            next++
        }
        val keep = (next * step / phases - HALF).coerceIn(heldFrom, total)
        held = held.copyOfRange((keep - heldFrom).toInt(), held.size)
        heldFrom = keep
        return out.toByteArray()
    }

    private companion object {
        const val HALF = 32
        fun sinc(x: Double) = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
