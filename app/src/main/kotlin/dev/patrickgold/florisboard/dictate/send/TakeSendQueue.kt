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
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/*
 * Takes to the Mac (C12, 24.12.2026): each finished Chirp take (audio and text) goes to his own Mac over Tailscale, where a
 * second hearing finds the words Chirp writes wrong. Plain Kotlin without Android types, so the unit tests run it as it is.
 */

/** Where the takes go. Only an address of a tailnet (100.64.0.0/10), written in numbers: no name can lead anywhere else. */
data class TakeTarget(val host: String, val port: Int) {
    /** The address as bytes: no name lookup. */
    fun inet(): InetAddress = InetAddress.getByAddress(host.split('.').map { it.toInt().toByte() }.toByteArray())

    companion object {
        const val DEFAULT_PORT = 8874
        private val FORM = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?::(\d{1,5}))?""")

        /** True for four plain numbers inside 100.64.0.0/10. */
        fun inTailnet(parts: List<Int>) = parts.size == 4 && parts.all { it in 0..255 } && parts[0] == 100 && parts[1] in 64..127

        /** "address" or "address:port"; null = refused. */
        fun parse(s: String): TakeTarget? {
            val g = FORM.matchEntire(s.trim())?.groupValues ?: return null
            val parts = g.subList(1, 5).map { it.toInt() }
            if (!inTailnet(parts) || parts.joinToString(".") != g.subList(1, 5).joinToString(".")) return null
            val port = if (g[5].isEmpty()) DEFAULT_PORT else g[5].toInt()
            return if (port in 1..65_535) TakeTarget(parts.joinToString("."), port) else null
        }
    }
}

fun isChirp(engine: String) = engine.contains("chirp", ignoreCase = true)

private val ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)

/** The take's id on the Mac, from the moment of the take: the row number would start again at 1 after a new install. */
fun takeId(createdAt: Long): String = ID_TIME.format(Instant.ofEpochMilli(createdAt))

fun takeTime(createdAt: Long): String = Instant.ofEpochMilli(createdAt).toString()

/** One take that waits. The words are kept here as Chirp wrote them: a later re-transcribe may change the history. */
data class TakeRow(
    val id: String,
    val historyId: Long,
    val time: String,
    val language: String,
    val engine: String,
    val text: String,
    val audio: String,
    /** How often the Mac refused it, and when it is tried again. */
    val tries: Int = 0,
    val nextAt: Long = 0L,
)

sealed interface PostResult {
    /** HTTP 200 of the receiver: it is on the Mac's disk. */
    data object Stored : PostResult
    /** The Mac answered something else: this take waits, the others go on. */
    data class Refused(val why: String) : PostResult
    /** Nobody there: the round ends. */
    data class NoConnection(val why: String) : PostResult
    /** The take or its audio is no longer on the phone. */
    data object Gone : PostResult
}

data class TakeSendState(val queued: Int, val sent: Long, val gone: Long, val okAt: Long, val error: String)

/** The queue, in one file that is replaced whole at every change, so it survives a kill at any moment. */
class TakeSendQueue(private val file: File) {
    private val rows = ArrayList<TakeRow>()
    private val done = LinkedHashSet<String>()
    private var sent = 0L
    private var gone = 0L
    private var okAt = 0L
    private var error = ""
    private var fails = 0

    init {
        runCatching {
            val o = Json.parseToJsonElement(file.readText()).jsonObject
            val waiting = o.getValue("rows").jsonArray.map { e ->
                val r = e.jsonObject
                fun s(k: String) = r.getValue(k).jsonPrimitive.content
                fun n(k: String) = r.getValue(k).jsonPrimitive.long
                TakeRow(s("id"), n("history"), s("time"), s("language"), s("engine"), s("text"), s("audio"), n("tries").toInt(), n("next"))
            }
            done += o.getValue("done").jsonArray.map { it.jsonPrimitive.content }
            sent = o.getValue("sent").jsonPrimitive.long
            gone = o.getValue("gone").jsonPrimitive.long
            okAt = o.getValue("okAt").jsonPrimitive.long
            fails = o.getValue("fails").jsonPrimitive.long.toInt()
            error = o.getValue("error").jsonPrimitive.content
            rows += waiting
        }
    }

    private fun save() {
        val o = buildJsonObject {
            put("sent", sent); put("gone", gone); put("okAt", okAt); put("fails", fails); put("error", error)
            putJsonArray("done") { done.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("rows") {
                rows.forEach { r ->
                    add(buildJsonObject {
                        put("id", r.id); put("history", r.historyId); put("time", r.time); put("language", r.language); put("engine", r.engine)
                        put("text", r.text); put("audio", r.audio); put("tries", r.tries); put("next", r.nextAt)
                    })
                }
            }
        }
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { it.write(o.toString().toByteArray()); it.fd.sync() }
        if (!tmp.renameTo(file)) throw IOException("the send queue could not be saved")
    }

    /** False when this take waits already or was sent before. */
    @Synchronized
    fun add(row: TakeRow): Boolean {
        if (row.id in done || rows.any { it.id == row.id }) return false
        rows += row
        save()
        return true
    }

    @Synchronized
    fun rows(): List<TakeRow> = rows.toList()

    @Synchronized
    fun state() = TakeSendState(rows.size, sent, gone, okAt, error)

    @Synchronized
    private fun note(row: TakeRow, r: PostResult, now: Long) {
        val i = rows.indexOfFirst { it.id == row.id }
        when (r) {
            PostResult.Stored -> {
                if (i >= 0) rows.removeAt(i)
                done += row.id
                while (done.size > KEEP_IDS) done.remove(done.first())
                sent++; okAt = now; fails = 0
                if (rows.none { it.tries > 0 }) error = ""
            }
            PostResult.Gone -> { if (i >= 0) rows.removeAt(i); gone++ }
            is PostResult.Refused -> {
                if (i >= 0) rows[i] = row.copy(tries = row.tries + 1, nextAt = now + backoff(row.tries + 1))
                error = r.why
            }
            is PostResult.NoConnection -> { fails++; error = r.why }
        }
        save()
    }

    /**
     * One round over the takes that are due, oldest first. [post] runs without a lock, so a new take never waits for it.
     * Returns in how many ms the next round is due, or null when nothing waits.
     */
    fun drain(now: () -> Long, stopped: () -> Boolean = { false }, post: (TakeRow) -> PostResult): Long? {
        for (row in rows()) {
            if (stopped()) return 0L
            if (row.nextAt > now()) continue
            val r = post(row)
            note(row, r, now())
            if (r is PostResult.NoConnection) return backoff(synchronized(this) { fails })
        }
        return rows().minOfOrNull { (it.nextAt - now()).coerceAtLeast(0L) }
    }

    companion object {
        private const val KEEP_IDS = 5_000

        /** 30 s, 1 min, 2 min ... one hour at most. */
        fun backoff(tries: Int): Long = (30_000L shl (tries - 1).coerceIn(0, 7)).coerceAtMost(3_600_000L)
    }
}

/** The request, by hand on a socket: Android's HTTP clients refuse http:// here, and the app's network rules stay as they are. */
object TakePost {
    fun head(row: TakeRow, device: String, bytes: Long): JsonObject = buildJsonObject {
        put("id", row.id); put("device", device); put("time", row.time); put("language", row.language); put("engine", row.engine)
        put("text", row.text); put("bytes", bytes)
    }

    /** [socket] is connected already. The caller closes it. */
    fun send(socket: Socket, host: String, row: TakeRow, device: String, wav: File): PostResult = try {
        val size = wav.length()
        val line = (head(row, device, size).toString() + "\n").toByteArray()
        val out = socket.getOutputStream().buffered(1 shl 16)
        out.write(
            ("POST /take HTTP/1.1\r\nHost: $host\r\nContent-Type: application/octet-stream\r\n" +
                "Content-Length: ${line.size + size}\r\nConnection: close\r\n\r\n").toByteArray(),
        )
        out.write(line)
        wav.inputStream().use { it.copyTo(out, 1 shl 16) }
        out.flush()
        val answer = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        val code = Regex("""HTTP/1\.\d (\d{3})""").matchAt(answer, 0)?.groupValues?.get(1)
        val body = answer.substringAfter("\r\n\r\n", "")
        when {
            answer.isEmpty() -> PostResult.NoConnection("the Mac closed the line")
            code != "200" -> PostResult.Refused("HTTP ${code ?: "?"}")
            // Another server at that address may answer 200 to anything: the take counts only when its id comes back.
            runCatching { Json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.content }.getOrNull() != row.id ->
                PostResult.Refused("another server answered")
            else -> PostResult.Stored
        }
    } catch (e: IOException) {
        PostResult.NoConnection("the line broke (${e.javaClass.simpleName})")
    }
}
