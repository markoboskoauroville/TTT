/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Records microphone audio into a 16 kHz mono PCM16 **WAV** file in the app cache.
 *
 * WAV is used (rather than the previous AAC/m4a) because it is universally accepted by every
 * transcription path — including the multimodal `chat/completions` `input_audio` endpoint (issue #130),
 * which only takes wav/mp3 — and 16 kHz mono is exactly what speech models consume, so there is no
 * quality loss and the payload stays small (~1.9 MB/min). Captured via [AudioRecord]; raw PCM is streamed
 * to the file behind a placeholder header that is patched with the real sizes on [stop], so long
 * recordings never have to be held in memory.
 *
 * Requires the RECORD_AUDIO runtime permission; [start] throws if the microphone cannot be acquired.
 */
class RecordingController(private val context: Context) {

    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var raf: RandomAccessFile? = null
    // Serializes access to [raf]/[pcmBytes] between the capture thread's per-frame write and a caller's
    // [rotate]/[stop], so a mid-recording segment cut can never race with a frame write.
    private val fileLock = Any()
    private var segmentSeq = 0
    @Volatile private var recording = false
    @Volatile private var paused = false
    @Volatile private var pcmBytes = 0L

    /**
     * Audio written so far, in bytes, for the size readout on the record button.
     *
     * The counter the writer already keeps, rather than asking the filesystem: it is exact, costs
     * nothing to read, and does not go stale behind a buffer that has not been flushed yet.
     */
    val bytesWritten: Long
        get() = pcmBytes

    /** The rate this recording is actually running at, chosen by [bestRate] when it started. */
    @Volatile
    var activeSampleRate: Int = SAMPLE_RATE
        private set

    /** First rate the hardware accepts, with its minimum buffer. Ends at 16 kHz, which always works. */
    private fun bestRate(): Pair<Int, Int> {
        for (rate in PREFERRED_RATES) {
            val min = AudioRecord.getMinBufferSize(rate, CHANNEL, ENCODING)
            if (min > 0) return rate to min
        }
        error("AudioRecord unavailable on this device")
    }
    /** Peak |sample| (0..32767) seen since the last [maxAmplitude] call; drives the waveform. */
    @Volatile private var peak = 0

    /** The file the current/last recording was written to, or null if nothing was recorded yet. */
    var outputFile: File? = null
        private set

    val isRecording: Boolean
        get() = recording

    /**
     * Starts a new recording. Throws if the microphone cannot be acquired (e.g. permission missing or
     * another app holds it). On failure everything is released so the controller stays usable.
     *
     * [audioSource] defaults to the local mic; pass [MediaRecorder.AudioSource.VOICE_COMMUNICATION]
     * when recording is routed through a Bluetooth SCO headset.
     *
     * [pcmSink], if given, receives every captured mono 16-bit LE PCM frame as it arrives — used to stream
     * audio to a realtime transcription session (issue #128) while the WAV is still written in parallel
     * (so the batch path / fallback / resend flows are intact). The buffer is reused after the callback
     * returns, so consumers must synchronously copy/encode/queue the first [len] bytes if they need to keep
     * them. Called on the capture thread; keep it non-blocking (hand the bytes to a queue/socket and return).
     */
    @SuppressLint("MissingPermission") // caller holds RECORD_AUDIO; an init failure is handled below.
    fun start(
        audioSource: Int = MediaRecorder.AudioSource.MIC,
        pcmSink: ((pcm16: ByteArray, len: Int) -> Unit)? = null,
        allowMacMic: Boolean = false,
        onSourceLost: (() -> Unit)? = null,
    ) {
        if (recording) return
        // MAC MIC (14.11.2026): Auto tries the Screen Copy link first (connect 300 ms, answer up to 1.5 s), the same file/peak/sink pipeline below
        // is fed from the socket; anything else falls through to AudioRecord exactly as before.
        if (allowMacMic) {
            val link = MacMicLink.open(MAC_RATE)
            if (link != null && startFromMac(link, pcmSink, onSourceLost)) { VoicedGuard.takeStarted(); return }
        }
        // Capture at whatever this phone actually offers, best first, rather than asking for 16 kHz
        // and letting AudioRecord's own resampler do the reduction. That resampler is a plain
        // decimator on many devices and discards detail the recogniser could have used. Taking the
        // full rate and reducing it afterwards, with a real filter, keeps it.
        val (rate, minBuf) = bestRate()
        activeSampleRate = rate
        val bufferSize = minBuf * 2
        // MIC CHOICE (Marko, 14.11.2026): pin the take to the microphone chosen on the H/E long press, the phone's own by
        // default, so a USB camera / sound card plugged in never takes the recording. Absent choice = phone microphone.
        // 15.11.2026 (stuck on USB): setPreferredDevice returns true but Android may still route the take to the USB input
        // (another app, e.g. Manual Camera, already holds it open, and the policy reuses that input). So the route is read
        // back at once and, when it is not the wanted device, the take is reopened with another audio source (a different
        // source cannot reuse the USB input), then logged either way.
        val wantedMic = MicChoice.preferredDevice(context)
        val rec = openPinned(audioSource, rate, bufferSize, wantedMic)
        val file = File(context.cacheDir, AUDIO_FILE_NAME)
        val out = try {
            RandomAccessFile(file, "rw").apply {
                setLength(0)
                write(ByteArray(WAV_HEADER_SIZE)) // placeholder; patched in stop()
            }
        } catch (t: Throwable) {
            runCatching { rec.release() }
            throw t
        }
        record = rec
        raf = out
        outputFile = file
        pcmBytes = 0
        peak = 0
        paused = false
        recording = true
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) rec.startRecording()
        VoicedGuard.ownSession = rec.audioSessionId
        VoicedGuard.takeStarted()   // 7.12.2026: the phone's voice (voiced) waits while Marko talks
        thread = Thread {
            val buf = ByteArray(bufferSize)
            while (recording) {
                val n = rec.read(buf, 0, buf.size)
                // Keep reading while paused (so the mic buffer never overflows) but drop the samples.
                if (n > 0 && !paused) {
                    // Write under the lock so a concurrent rotate() sees a consistent raf/pcmBytes and the
                    // frame lands in the correct segment file (never split across a rotation).
                    synchronized(fileLock) {
                        runCatching { raf?.write(buf, 0, n) }
                        pcmBytes += n
                    }
                    updatePeak(buf, n)
                    if (pcmSink != null) runCatching { pcmSink(buf, n) }
                }
            }
        }.also { it.start() }
    }

    /**
     * Opens an AudioRecord pinned to [wanted], started, with its route read back. Tries [first] source, then the others, until
     * Android really routes it to [wanted]; if none does, the first source is reopened unpinned-by-result and the mismatch is
     * reported (MicChoice.noteRouted) so the panel says what is really in use.
     */
    private fun openPinned(first: Int, rate: Int, bufferSize: Int, wanted: android.media.AudioDeviceInfo?): AudioRecord {
        val sources = listOf(
            first,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        ).distinct()
        var firstRec: AudioRecord? = null
        for ((i, src) in sources.withIndex()) {
            val r = runCatching { AudioRecord(src, rate, CHANNEL, ENCODING, bufferSize) }.getOrNull()
            if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { runCatching { r?.release() }; continue }
            MicChoice.apply(r, wanted)
            if (wanted == null) { MicChoice.noteRouted(null, null); return r }
            val started = runCatching { r.startRecording() }.isSuccess
            var routed: android.media.AudioDeviceInfo? = null
            if (started) {
                for (t in 0 until 8) { // up to ~400 ms for the route to settle
                    routed = runCatching { r.routedDevice }.getOrNull()
                    if (routed != null) break
                    try { Thread.sleep(50) } catch (_: InterruptedException) {}
                }
            }
            if (routed != null && routed.id == wanted.id) {
                MicChoice.noteRouted(wanted, routed, source = src)
                firstRec?.let { runCatching { it.release() } }
                return r
            }
            MicChoice.noteRouted(wanted, routed, source = src, retrying = i < sources.size - 1)
            if (i == 0) {
                firstRec = r
                runCatching { r.stop() }
            } else runCatching { r.release() }
        }
        // Nothing honoured the pin: use the first source as it routes (reported in the panel).
        val fr = firstRec
        if (fr != null) {
            runCatching { fr.startRecording() }
            MicChoice.noteRouted(wanted, runCatching { fr.routedDevice }.getOrNull(), source = first, giveUp = true)
            return fr
        }
        error("AudioRecord failed to initialize")
    }

    private var macLink: MacMicLink.Link? = null

    /** True while this take is fed by the Mac microphone. */
    val fromMac: Boolean get() = macLink != null

    private fun startFromMac(link: MacMicLink.Link, pcmSink: ((ByteArray, Int) -> Unit)?, onLost: (() -> Unit)?): Boolean {
        val file = File(context.cacheDir, AUDIO_FILE_NAME)
        val out = try {
            RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(WAV_HEADER_SIZE)) }
        } catch (t: Throwable) {
            runCatching { link.socket.close() }
            return false
        }
        activeSampleRate = link.rate
        macLink = link
        raf = out
        outputFile = file
        pcmBytes = 0
        peak = 0
        paused = false
        recording = true
        MacMicLink.setActive(true)
        thread = Thread {
            val buf = ByteArray(link.rate / 5 * 2 + 2) // ~200 ms, even length
            var carry = 0
            var dropped = false
            while (recording) {
                val n = try { link.input.read(buf, carry, buf.size - carry) } catch (_: Exception) { -1 }
                if (n < 0) { dropped = true; break }
                var len = carry + n
                carry = len and 1                 // keep a lone odd byte for the next read
                len -= carry
                if (len > 0 && !paused) {
                    synchronized(fileLock) {
                        runCatching { raf?.write(buf, 0, len) }
                        pcmBytes += len
                    }
                    updatePeak(buf, len)
                    if (pcmSink != null) runCatching { pcmSink(buf, len) }
                }
                if (carry == 1) buf[0] = buf[len]
            }
            if (dropped && recording) {
                android.util.Log.i("TTT-MACMIC", "link dropped, ending the take with ${pcmBytes} bytes")
                runCatching { onLost?.invoke() }
            }
        }.also { it.start() }
        return true
    }

    /**
     * Cuts the current segment WITHOUT stopping the microphone (long-form segmented dictation, issue
     * #170): finalizes the in-progress WAV, hands it back for background transcription, and immediately
     * reopens a fresh WAV so recording continues seamlessly. Returns the finalized segment file, or null
     * if nothing usable was captured since the last cut. Safe to call off the main thread while recording.
     */
    fun rotate(): File? = synchronized(fileLock) {
        if (!recording) return@synchronized null
        val old = raf ?: return@synchronized null
        val bytes = pcmBytes
        val base = outputFile
        val segment = try {
            old.seek(0)
            old.write(wavHeader(bytes))
            old.close()
            if (bytes > 0 && base != null) {
                val seg = File(context.cacheDir, "dictate_seg_${segmentSeq++}.wav")
                seg.delete()
                if (base.renameTo(seg)) seg else null
            } else null
        } catch (_: Throwable) {
            null
        }
        // Reopen a fresh WAV (the base name is now free after the rename) for the continuing recording.
        val file = File(context.cacheDir, AUDIO_FILE_NAME)
        raf = try {
            RandomAccessFile(file, "rw").apply {
                setLength(0)
                write(ByteArray(WAV_HEADER_SIZE))
            }
        } catch (_: Throwable) {
            null
        }
        outputFile = file
        pcmBytes = 0
        segment
    }

    /**
     * Stops the recording and returns the finished WAV file, or null if nothing usable was captured. The
     * recorder is always released.
     */
    fun stop(): File? {
        if (!recording) return null
        recording = false
        VoicedGuard.takeEnded()
        // AudioRecord.read(byte[], …) is blocking. Stop the native recorder first so a read waiting for
        // microphone frames returns before we join the capture thread. On the normal path, release only
        // after the reader exits; if stop fails, release early so the microphone still cannot leak.
        val mac = macLink
        macLink = null
        if (mac != null) { MacMicLink.setActive(false); runCatching { mac.socket.close() } }
        MicChoice.clearActive()
        val rec = record
        record = null
        val stopped = rec != null && runCatching { rec.stop() }.isSuccess
        if (!stopped) runCatching { rec?.release() }
        runCatching { thread?.join() }
        thread = null
        if (stopped) runCatching { rec?.release() }
        return synchronized(fileLock) {
            val out = raf ?: return@synchronized null
            raf = null
            val bytes = pcmBytes
            val file = outputFile
            try {
                out.seek(0)
                out.write(wavHeader(bytes))
                out.close()
                if (bytes > 0) file else { file?.delete(); null }
            } catch (_: Throwable) {
                runCatching { out.close() }
                file?.delete()
                null
            }
        }
    }

    /** The peak microphone amplitude (0..32767) since the previous call, or 0 when not recording. */
    fun maxAmplitude(): Int {
        val p = peak
        peak = 0
        return p
    }

    /** Pauses the in-progress recording (samples are dropped until [resume]). No-op if not recording. */
    fun pause() {
        paused = true
    }

    /** Resumes a previously paused recording. No-op if not recording. */
    fun resume() {
        paused = false
    }

    /** Stops and discards the current recording without returning it. */
    fun cancel() {
        stop()
        outputFile?.delete()
    }

    private fun updatePeak(buf: ByteArray, length: Int) {
        var max = peak
        var i = 0
        while (i + 1 < length) {
            val sample = (buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8) // little-endian PCM16
            val abs = if (sample < 0) -sample else sample
            if (abs > max) max = abs
            i += 2
        }
        peak = max.coerceAtMost(32767)
    }

    private fun wavHeader(dataLen: Long): ByteArray {
        val byteRate = activeSampleRate * CHANNELS * BITS_PER_SAMPLE / 8
        return ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36 + dataLen).toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)                                  // PCM subchunk size
            putShort(1)                                 // audio format = PCM
            putShort(CHANNELS.toShort())
            putInt(activeSampleRate)
            putInt(byteRate)
            putShort((CHANNELS * BITS_PER_SAMPLE / 8).toShort()) // block align
            putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataLen.toInt())
        }.array()
    }

    companion object {
        private const val AUDIO_FILE_NAME = "dictate_audio.wav"
        /** Tried best first; the last entry is the rate the recogniser wants and always exists. */
        private val PREFERRED_RATES = intArrayOf(48_000, 44_100, 32_000, 16_000)

        private const val SAMPLE_RATE = 16_000
        private const val MAC_RATE = 16_000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
        private const val WAV_HEADER_SIZE = 44
    }
}
