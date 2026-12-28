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

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import dev.patrickgold.florisboard.dictate.MaLanguage
import dev.patrickgold.florisboard.dictate.MaProviders
import dev.patrickgold.florisboard.dictate.audio.TakeCut
import dev.patrickgold.florisboard.dictate.provider.LocalModelManager
import dev.patrickgold.florisboard.dictate.provider.LocalTranscriptionProvider
import dev.patrickgold.florisboard.dictate.provider.ProviderRegistry
import dev.patrickgold.florisboard.dictate.provider.TranscriptionRequest
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * One adapter per engine: a 16 kHz mono WAV in, the text out, or an [EngineFailure] that says why
 * (429 / 402 or a quota message = QUOTA, so the chain switches at once). Keys come from
 * [EngineKeys] and never appear in a message, a log or an exception.
 */
object EngineAdapters {
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()
    private val WAV = "audio/wav".toMediaType()
    private val JSONT = "application/json".toMediaType()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) { cont.resume(response) }
        })
    }

    /** The body of a 2xx answer; any other status becomes a typed failure. The body is never put in a message. */
    private suspend fun send(req: Request): String {
        http.newCall(req).await().use { r ->
            val body = runCatching { r.body.string() }.getOrDefault("")
            if (r.isSuccessful) return body
            val low = body.lowercase()
            // A retired model id is said plainly, never a silent failure (Marko / research 10.11.2026).
            if (r.code == 404 && (low.contains("model_not_found") || low.contains("decommission") || low.contains("does not exist"))) {
                throw EngineFailure(FailKind.NOT_CONFIGURED, "model retired")
            }
            val kind = when {
                r.code == 429 || r.code == 402 -> FailKind.QUOTA
                r.code == 401 -> FailKind.AUTH
                r.code == 403 -> if (low.contains("quota") || low.contains("credit") || low.contains("limit")) FailKind.QUOTA else FailKind.AUTH
                else -> FailKind.ERROR
            }
            throw EngineFailure(kind, "HTTP ${r.code}" + if (r.code == 400) ": " + body.take(140).replace(Regex("\\s+"), " ") else "")
        }
    }

    private fun lang2(lang: String) = if (lang == "en") "en" else "hr"

    private fun multipart(fields: Map<String, String>, fileField: String, wav: File): MultipartBody {
        val b = MultipartBody.Builder().setType(MultipartBody.FORM)
        fields.forEach { (k, v) -> b.addFormDataPart(k, v) }
        b.addFormDataPart(fileField, "clip.wav", wav.asRequestBody(WAV))
        return b.build()
    }

    suspend fun run(c: Context, id: String, wav: File, lang: String, names: List<String>): String {
        if (id == EngineCatalog.FAKE) throw EngineFailure(FailKind.QUOTA, "HTTP 429 (test engine)")
        return when (id) {
            "parakeet" -> parakeet(c, wav, lang, names)
            "android" -> androidRecognizer(c, wav, lang)
            "groq_turbo" -> KeyRing.run(c, "groq", "Groq") { k -> groq(k, "whisper-large-v3-turbo", wav, lang, names) }
            "groq_v3" -> KeyRing.run(c, "groq", "Groq") { k -> groq(k, "whisper-large-v3", wav, lang, names) }
            "assemblyai" -> KeyRing.run(c, "assemblyai", "AssemblyAI") { k -> assemblyai(k, wav, lang, names) }
            // ONLY GROQ AND ASSEMBLYAI (Marko, 28.12.2026: "I don't want Chirp ... samo Groq modele i AssemblyAI. Ostali modeli
            // trebaju biti odvojeni od koda."): every other cloud engine left the app; its code is kept, not compiled, in
            // removed-engines/ at the top of the repository.
            else -> throw EngineFailure(FailKind.NOT_CONFIGURED, "unknown engine")
        }
    }

    private fun key(c: Context, id: String): List<String> =
        EngineKeys.lines(c, id).ifEmpty { throw EngineFailure(FailKind.NOT_CONFIGURED, "no key") }

    // ------------------------------------------------------------------ on the phone

    private suspend fun parakeet(c: Context, wav: File, lang: String, names: List<String>): String = withContext(Dispatchers.Default) {
        val local = MaProviders.localTranscriptionAccount()
        val model = MaProviders.transcriptionModelFor(c, local, ProviderRegistry.LOCAL)
        if (!LocalModelManager.isInstalled(c, model)) throw EngineFailure(FailKind.NOT_CONFIGURED, "model not installed")
        LocalTranscriptionProvider(LocalTranscriptionProvider.modelDir(c, model))
            .transcribe(TranscriptionRequest(audioFile = wav, model = model, language = lang2(lang))).text
    }

    /** SpeechRecognizer on the device (Android 13+ reads the audio from a file descriptor). */
    private suspend fun androidRecognizer(c: Context, wav: File, lang: String): String {
        if (android.os.Build.VERSION.SDK_INT < 33) throw EngineFailure(FailKind.NOT_CONFIGURED, "needs Android 13")
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) throw EngineFailure(FailKind.NOT_CONFIGURED, "no on-device recognizer")
        val pcm = File(c.cacheDir, "engine_raw.pcm")
        withContext(Dispatchers.IO) { wav.inputStream().use { i -> i.skip(44); pcm.outputStream().use { o -> i.copyTo(o) } } }
        return suspendCancellableCoroutine { cont ->
            Handler(Looper.getMainLooper()).post {
                val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(c)
                val pfd = ParcelFileDescriptor.open(pcm, ParcelFileDescriptor.MODE_READ_ONLY)
                fun finish(r: Result<String>) {
                    runCatching { sr.destroy() }; runCatching { pfd.close() }
                    if (cont.isActive) cont.resumeWith(r)
                }
                cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { runCatching { sr.destroy() }; runCatching { pfd.close() } } }
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: android.os.Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(p: android.os.Bundle?) {}
                    override fun onEvent(t: Int, p: android.os.Bundle?) {}
                    override fun onError(e: Int) {
                        // 12 / 13 = the language is not on this phone's recognizer (the matrix 28.11.2026: Croatian, every
                        // take, 10 retries x 3 s for nothing): not set up, said at once. 7 = no match: nothing heard.
                        finish(when (e) {
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                Result.failure(EngineFailure(FailKind.NOT_CONFIGURED, "no ${if (lang2(lang) == "en") "English" else "Croatian"} on this phone's recognizer"))
                            SpeechRecognizer.ERROR_NO_MATCH -> Result.success("")
                            else -> Result.failure(EngineFailure(FailKind.ERROR, "recognizer error $e"))
                        })
                    }
                    override fun onResults(r: android.os.Bundle?) {
                        val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        finish(Result.success(t))
                    }
                })
                val i = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang2(lang) == "en") "en-US" else "hr-HR")
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                sr.startListening(i)
            }
        }
    }

    // ------------------------------------------------------------------ cloud, one call

    /** Groq with one key; [KeyRing] rolls to the next key on a quota or refused answer. */
    /** One Groq text-to-text call (RE): faithful rewrite, same language, only the text back. Temperature low. */
    suspend fun groqChat(k: String, model: String, system: String, user: String): String {
        val msgs = org.json.JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val body = JSONObject().put("model", model).put("messages", msgs).put("temperature", 0.2).toString().toRequestBody(JSONT)
        val req = Request.Builder().url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer $k").header("User-Agent", "curl/8").post(body).build()
        return JSONObject(send(req)).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
    }

    private suspend fun groq(k: String, model: String, wav: File, lang: String, names: List<String>): String {
        val fields = linkedMapOf("model" to model, "response_format" to "json", "temperature" to "0", "language" to lang2(lang))
        if (names.isNotEmpty()) fields["prompt"] = names.joinToString(", ").take(600)
        val req = Request.Builder().url("https://api.groq.com/openai/v1/audio/transcriptions")
            .header("Authorization", "Bearer $k").header("User-Agent", "curl/8")
            .post(multipart(fields, "file", wav)).build()
        return JSONObject(send(req)).getString("text")
    }

    // ------------------------------------------------------------------ cloud, upload then poll

    private suspend fun assemblyai(k: String, wav: File, lang: String, names: List<String>): String {
        val up = JSONObject(
            send(Request.Builder().url("https://api.assemblyai.com/v2/upload").header("authorization", k).post(wav.asRequestBody("application/octet-stream".toMediaType())).build()),
        ).getString("upload_url")
        val b = JSONObject().put("audio_url", up).put("language_code", lang2(lang)).put("speech_models", JSONArray().put("universal-3-5-pro").put("universal-2"))
        if (names.isNotEmpty()) b.put("word_boost", JSONArray(names.take(100)))
        val id = JSONObject(send(Request.Builder().url("https://api.assemblyai.com/v2/transcript").header("authorization", k).post(b.toString().toRequestBody(JSONT)).build())).getString("id")
        while (true) {
            val r = JSONObject(send(Request.Builder().url("https://api.assemblyai.com/v2/transcript/$id").header("authorization", k).get().build()))
            when (r.getString("status")) {
                "completed" -> return r.optString("text")
                "error" -> throw EngineFailure(FailKind.ERROR, "engine error")
            }
            delay(700)
        }
    }

    /** A tiny test: only the HTTP status, never a body. Used to prove a key answers. */
    suspend fun ping(c: Context, id: String, wav: File): String = try {
        run(c, id, wav, "en", emptyList()); "answers (200)"
    } catch (f: EngineFailure) { "${f.kind} (${f.message})" } catch (t: Throwable) { "failed (${t.javaClass.simpleName})" }
}
