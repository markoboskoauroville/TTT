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

import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy

/** TT1 (22.12.2026): the live upload against a real HTTP server on localhost. */
class LiveAssemblyTest {
    private val server = MockWebServer()

    @BeforeTest fun up() = server.start()
    @AfterTest fun down() { runCatching { server.shutdown() } }

    private fun live(corrected: Boolean = false, terms: List<String> = emptyList(), rate: Int = 16_000) =
        LiveAssembly(server.url("/v1/transcribe/live").toString(), "test-key", { "some-model" }, { terms }, corrected) { rate }

    private fun answer(json: String) = MockResponse().setBody(json)

    private fun ms(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }

    @Test
    fun `the frames arrive in order, config first, and the text comes back`() = runBlocking {
        server.enqueue(answer("""{"text":" Hello there. ","words":[]}"""))
        val l = live(terms = listOf("Svemir", " "))
        l.feed(byteArrayOf(1, 2, 3, 4), 2)     // before the line is open: waits, not lost; only len bytes count
        l.open()
        l.feed(byteArrayOf(5, 6), 2)
        assertEquals("Hello there.", l.result())
        val r = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("test-key", r.getHeader("Authorization"))
        assertEquals("some-model", r.getHeader("X-AAI-Model"))
        assertEquals("chunked", r.getHeader("Transfer-Encoding"))
        val body = r.body.readByteString()
        val s = body.string(Charsets.ISO_8859_1)
        assertTrue(s.indexOf("name=\"config\"") in 0 until s.indexOf("name=\"audio\""))
        assertTrue("\"sample_rate\":16000" in s && "\"channels\":1" in s && "\"language_codes\":[\"en\"]" in s)
        assertTrue("\"keyterms_prompt\":[\"Svemir\"]" in s)
        val audio = s.substringAfter("Content-Type: audio/pcm\r\n\r\n").substringBefore("\r\n--")
        assertContentEquals(byteArrayOf(1, 2, 5, 6), audio.toByteArray(Charsets.ISO_8859_1))
    }

    @Test
    fun `the recorder may reuse its buffer`() = runBlocking {
        server.enqueue(answer("""{"text":"ok"}"""))
        val l = live()
        val buf = byteArrayOf(7, 7)
        l.feed(buf, 2)
        buf.fill(9)
        l.open()
        l.result()
        assertTrue("\u0007\u0007\r\n--" in server.takeRequest().body.readString(Charsets.ISO_8859_1))
    }

    @Test
    fun `the corrected text only when he wants it, the spoken words when the rewrite failed`() = runBlocking {
        suspend fun ask(corrected: Boolean, json: String): String? {
            server.enqueue(answer(json))
            return live(corrected).also { it.open(); it.feed(ByteArray(4), 4) }.result()
        }
        assertEquals("um hi", ask(false, """{"text":"um hi","llm_response":"Hi."}"""))
        assertEquals("Hi.", ask(true, """{"text":"um hi","llm_response":"Hi."}"""))
        assertEquals("um hi", ask(true, """{"text":"um hi","llm_response":null,"llm_error":"x"}"""))
    }

    @Test
    fun `a refusal, an empty answer and nonsense all mean send the WAV`() = runBlocking {
        for (r in listOf(MockResponse().setResponseCode(401), answer("""{"text":""}"""), answer("<html>"))) {
            server.enqueue(r)
            val l = live().also { it.open(); it.feed(ByteArray(4), 4) }
            assertNull(l.result())
            assertTrue(l.why.isNotBlank() && "test-key" !in l.why, l.why)
        }
    }

    @Test
    fun `a service that never answers is given up in time`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val l = live().also { it.open(); it.feed(ByteArray(4), 4) }
        val took = ms { runBlocking { assertNull(l.result()) } }
        assertTrue(took in 3_500..6_000, "$took ms")
        assertEquals("no answer in time", l.why)
    }

    @Test
    fun `a line that never opens is given up after a second`() {
        val l = live()   // open() never ran: the same as a line that did not open
        val took = ms { runBlocking { assertNull(l.result()) } }
        assertTrue(took in 800..2_500, "$took ms")
        assertEquals("the line did not open", l.why)
    }

    @Test
    fun `no server at all does not wait`() {
        val url = server.url("/").toString()
        server.shutdown()
        val l = LiveAssembly(url, "test-key")
        l.open(); l.feed(ByteArray(4), 4)
        assertTrue(ms { runBlocking { assertNull(l.result()) } } < 3_000)
    }

    @Test
    fun `cancel frees the upload, and after the text it changes nothing`() = runBlocking {
        val gone = live().also { it.open(); it.feed(ByteArray(4), 4); it.abort() }
        assertNull(gone.result())
        assertEquals("closed", gone.why)
        server.enqueue(answer("""{"text":"kept"}"""))
        val l = live().also { it.open(); it.feed(ByteArray(4), 4) }
        assertEquals("kept", l.result())
        l.abort()
        assertEquals("kept", l.result())
        assertEquals("", l.why)
    }

    @Test
    fun `over 110 seconds is given up while he talks`() = runBlocking {
        val l = live()
        val second = ByteArray(32_000)
        repeat(110) { l.feed(second, second.size) }
        assertEquals("", l.why)
        l.feed(second, 2)
        assertEquals("longer than 110 s", l.why)
        assertNull(l.result())
    }

    // ---- the filter

    private fun tone(hz: Double, rate: Int, seconds: Double) = ByteArray((rate * seconds).toInt() * 2).also { b ->
        for (i in 0 until b.size / 2) {
            val v = (10_000 * sin(2 * PI * hz * i / rate)).toInt()
            b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte()
        }
    }

    private fun down(b: ByteArray, rate: Int, chunk: Int): ByteArray {
        val d = PcmDownsampler(rate, 16_000)
        var out = ByteArray(0)
        for (at in b.indices step chunk) { val f = b.copyOfRange(at, minOf(b.size, at + chunk)); out += d.feed(f, f.size) }
        return out + d.finish()
    }

    /** The loudest sample away from the two ends, where the filter is cut short. */
    private fun peak(b: ByteArray): Int = (200 until b.size / 2 - 200).maxOf { i ->
        abs(((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort().toInt())
    }

    @Test
    fun `frame size cannot be heard`() {
        for (rate in listOf(48_000, 44_100, 32_000)) {
            val t = tone(440.0, rate, 0.5)
            assertContentEquals(down(t, rate, t.size), down(t, rate, 1_234), "$rate")
            assertTrue(abs(down(t, rate, 1_234).size / 2 - 8_000) <= 1, "$rate")
        }
    }

    @Test
    fun `speech stays, what 16 kHz cannot hold goes`() {
        assertTrue(peak(down(tone(1_000.0, 48_000, 0.5), 48_000, 3_840)) in 9_700..10_300)
        assertTrue(peak(down(tone(12_000.0, 48_000, 0.5), 48_000, 3_840)) < 100)
    }
}
