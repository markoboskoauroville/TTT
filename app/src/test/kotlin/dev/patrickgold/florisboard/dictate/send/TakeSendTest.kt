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

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** C12 (24.12.2026): the send queue, the retry, the address check and the wire format. */
class TakeSendTest {
    private val dir: File = Files.createTempDirectory("takes").toFile()
    private val file = File(dir, "queue.json")
    private fun row(id: String, history: Long = 1) = TakeRow(id, history, "2026-12-24T08:42:00Z", "en", "Google Chirp 3 (v2)", "words, š\n\"x\"", "/none/$id.wav")

    // ---- the address

    @Test
    fun `only an address of the tailnet is accepted`() {
        assertEquals("100.64.0.1", TakeTarget.parse("100.64.0.1")?.host)
        assertEquals(TakeTarget("100.127.255.254", 9000), TakeTarget.parse(" 100.127.255.254:9000 "))
        assertEquals(8874, TakeTarget.parse("100.100.0.1")?.port)
        for (bad in listOf("", "100.63.255.255", "100.128.0.1", "8.8.8.8", "192.168.1.2", "127.0.0.1", "0.0.0.0", "my-mac", "mac.ts.net",
            "100.64.0", "100.64.0.256", "100.064.0.1", "100.64.0.1.evil.com", "http://100.64.0.1", "100.64.0.1/x", "100.64.0.1@8.8.8.8",
            "100.64.0.1:0", "100.64.0.1:70000", "100.64.0.1:", "::ffff:100.64.0.1"
        )) assertNull(TakeTarget.parse(bad), bad)
    }

    @Test
    fun `the address goes to the socket as numbers, without a name lookup`() {
        assertContentEquals(byteArrayOf(100, 64, 0, 1), TakeTarget.parse("100.64.0.1")!!.inet().address)
    }

    // ---- the queue

    @Test
    fun `the queue survives the app and takes an id once`() {
        assertTrue(TakeSendQueue(file).add(row("a")))
        val again = TakeSendQueue(file)
        assertEquals(listOf(row("a")), again.rows())
        assertFalse(again.add(row("a")))
        again.drain({ 0 }) { PostResult.Stored }
        assertFalse(TakeSendQueue(file).add(row("a")), "a take that was sent is never queued again")
        assertEquals(1, TakeSendQueue(file).state().sent)
    }

    @Test
    fun `a broken file starts an empty queue`() {
        file.writeText("{\"rows\":[{")
        val q = TakeSendQueue(file)
        assertEquals(0, q.rows().size)
        assertTrue(q.add(row("a")))
    }

    @Test
    fun `a row leaves only when it was stored`() {
        val q = TakeSendQueue(file)
        listOf("a", "b", "c").forEach { q.add(row(it)) }
        val wait = q.drain({ 0 }) { if (it.id == "b") PostResult.Refused("HTTP 500") else PostResult.Stored }
        assertEquals(listOf("b"), TakeSendQueue(file).rows().map { it.id })
        assertEquals(TakeSendQueue.backoff(1), wait)
        assertEquals("HTTP 500", q.state().error)
        assertEquals(2, q.state().sent)
    }

    @Test
    fun `no connection ends the round, everything stays, the wait grows`() {
        val q = TakeSendQueue(file)
        listOf("a", "b").forEach { q.add(row(it)) }
        var calls = 0
        val waits = (1..3).map { q.drain({ 0 }) { calls++; PostResult.NoConnection("no answer") } }
        assertEquals(3, calls)
        assertEquals(listOf(30_000L, 60_000L, 120_000L), waits)
        assertEquals(2, q.rows().size)
        val seen = mutableListOf<String>()
        assertNull(q.drain({ 5 }) { seen += it.id; PostResult.Stored })
        assertEquals(listOf("a", "b"), seen)
        assertEquals(TakeSendState(queued = 0, sent = 2, gone = 0, okAt = 5, error = ""), q.state())
    }

    @Test
    fun `the wait has a ceiling`() {
        assertEquals(3_600_000L, TakeSendQueue.backoff(12))
        assertEquals(3_600_000L, TakeSendQueue.backoff(4000))
    }

    @Test
    fun `a refused take waits its own time and does not hold the others`() {
        val q = TakeSendQueue(file)
        q.add(row("bad"))
        q.drain({ 0 }) { PostResult.Refused("HTTP 400") }
        q.add(row("good"))
        val seen = mutableListOf<String>()
        val wait = q.drain({ 10_000 }) { seen += it.id; PostResult.Stored }
        assertEquals(listOf("good"), seen)
        assertEquals(20_000L, wait)
        assertEquals("HTTP 400", q.state().error, "a refused take that still waits is not hidden by a later success")
    }

    @Test
    fun `a take he deleted is dropped, not sent`() {
        val q = TakeSendQueue(file)
        q.add(row("a"))
        assertNull(q.drain({ 0 }) { PostResult.Gone })
        assertEquals(TakeSendState(0, 0, 1, 0, ""), q.state())
    }

    @Test
    fun `a stop leaves the rest in the queue`() {
        val q = TakeSendQueue(file)
        listOf("a", "b").forEach { q.add(row(it)) }
        var n = 0
        q.drain({ 0 }, stopped = { n >= 1 }) { n++; PostResult.Stored }
        assertEquals(listOf("b"), q.rows().map { it.id })
    }

    @Test
    fun `a take that comes during a round is not lost`() {
        val q = TakeSendQueue(file)
        q.add(row("a"))
        val wait = q.drain({ 0 }) { if (it.id == "a") q.add(row("b")); PostResult.Stored }
        assertEquals(listOf("b"), q.rows().map { it.id })
        assertEquals(0L, wait)
    }

    @Test
    fun `only Chirp takes, and the id stays the same`() {
        assertTrue(isChirp("Google Chirp 3 (v2)"))
        assertFalse(isChirp("Groq Whisper turbo"))
        assertEquals("20261224-084200-123", takeId(1_798_101_720_123L))
    }

    // ---- the wire

    private fun answer(reply: String, use: (Socket) -> PostResult): Pair<PostResult, ByteArray> {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            var got = ByteArray(0)
            val t = thread {
                server.accept().use { s ->
                    val i = s.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(i.read().toChar())
                    val n = Regex("Content-Length: (\\d+)").find(head)!!.groupValues[1].toInt()
                    got = head.toString().toByteArray() + i.readNBytes(n)
                    s.getOutputStream().apply { write(reply.toByteArray()); flush() }
                }
            }
            val r = Socket(InetAddress.getLoopbackAddress(), server.localPort).use(use)
            t.join(5000)
            return r to got
        }
    }

    @Test
    fun `the request is one JSON line and the wav`() {
        val wav = File(dir, "x.wav").apply { writeBytes(ByteArray(100_000) { it.toByte() }) }
        val ok = "HTTP/1.0 200 OK\r\n\r\n{\"ok\": true, \"id\": \"a\", \"stored\": false}"
        val (r, got) = answer(ok) { TakePost.send(it, "100.64.0.1:8874", row("a"), "Pixel 7", wav) }
        assertEquals(PostResult.Stored, r)
        val text = got.toString(Charsets.ISO_8859_1)
        assertTrue(text.startsWith("POST /take HTTP/1.1\r\n"))
        val body = got.copyOfRange(text.indexOf("\r\n\r\n") + 4, got.size)
        val cut = body.indexOf('\n'.code.toByte())
        assertEquals(
            "{\"id\":\"a\",\"device\":\"Pixel 7\",\"time\":\"2026-12-24T08:42:00Z\",\"language\":\"en\",\"engine\":\"Google Chirp 3 (v2)\"," +
                "\"text\":\"words, š\\n\\\"x\\\"\",\"bytes\":100000}",
            body.copyOfRange(0, cut).toString(Charsets.UTF_8),
        )
        assertContentEquals(wav.readBytes(), body.copyOfRange(cut + 1, body.size))
    }

    @Test
    fun `only a 200 of the receiver itself counts as stored`() {
        val wav = File(dir, "x.wav").apply { writeBytes(ByteArray(10)) }
        fun send(reply: String) = answer(reply) { TakePost.send(it, "h", row("a"), "d", wav) }.first
        assertEquals(PostResult.Refused("HTTP 500"), send("HTTP/1.0 500 no\r\n\r\n{}"))
        assertIs<PostResult.Refused>(send("HTTP/1.0 200 OK\r\n\r\n<html>another server</html>"))
        assertIs<PostResult.Refused>(send("HTTP/1.0 302 Found\r\nLocation: http://example.com/\r\n\r\n"))
        assertIs<PostResult.NoConnection>(send(""))
        assertNotNull(send("garbage"))
    }
}
