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
            "cloudflare" -> cloudflare(c, wav, lang)
            "gemini" -> KeyRing.run(c, "gemini", "Gemini") { k -> geminiWith(k, wav, lang, names) }
            "deepgram" -> KeyRing.run(c, "deepgram", "Deepgram") { k -> deepgram(k, wav, lang, names) }
            "assemblyai" -> KeyRing.run(c, "assemblyai", "AssemblyAI") { k -> assemblyai(k, wav, lang, names) }
            "speechmatics" -> KeyRing.run(c, "speechmatics", "Speechmatics") { k -> speechmatics(k, wav, lang) }
            "soniox" -> KeyRing.run(c, "soniox", "Soniox") { k -> soniox(k, wav, lang) }
            "google_v1" -> KeyRing.run(c, "google_v1", "Google") { k -> googleV1(k, wav, lang, names) }
            "google_transcribe" -> KeyRing.run(c, "google_transcribe", "Transcribe 1 key") { k -> googleTranscribe(k, wav, lang, names) }
            "google_chirp" -> googleChirp(c, wav, lang)
            "elevenlabs" -> KeyRing.run(c, "elevenlabs", "ElevenLabs") { k -> elevenlabs(k, wav, lang) }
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

    private suspend fun cloudflare(c: Context, wav: File, lang: String): String {
        val k = key(c, "cloudflare")
        if (k.size < 2) throw EngineFailure(FailKind.NOT_CONFIGURED, "needs account id and token")
        val b64 = withContext(Dispatchers.IO) { Base64.encodeToString(wav.readBytes(), Base64.NO_WRAP) }
        val body = JSONObject().put("audio", b64).put("language", lang2(lang)).toString().toRequestBody(JSONT)
        val req = Request.Builder().url("https://api.cloudflare.com/client/v4/accounts/${k[0]}/ai/run/@cf/openai/whisper-large-v3-turbo")
            .header("Authorization", "Bearer ${k[1]}").post(body).build()
        return JSONObject(send(req)).getJSONObject("result").getString("text")
    }

    private suspend fun geminiWith(k: String, wav: File, lang: String, names: List<String>): String {
        val b64 = withContext(Dispatchers.IO) { Base64.encodeToString(wav.readBytes(), Base64.NO_WRAP) }
        val l = if (lang2(lang) == "en") "English" else "Croatian"
        val p = "Transcribe this speech exactly and verbatim in $l, with punctuation, no commentary." +
            if (names.isNotEmpty()) " Names that may occur: " + names.joinToString(", ").take(600) + "." else ""
        val b = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", p))
                        .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav").put("data", b64))),
                ),
            ),
        )
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent")
            .header("x-goog-api-key", k).post(b.toString().toRequestBody(JSONT)).build()
        return JSONObject(send(req)).getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0).getString("text").trim()
    }

    /** A take over this many seconds goes in pieces: one request carries 20 MB at most and must answer within the read timeout. */
    private const val TRANSCRIBE_MAX_SECONDS = 120

    /** Google's newest transcription model (24.12.2026), the same request as Vox v122's Adapters.googleTranscribe. */
    private suspend fun googleTranscribe(k: String, wav: File, lang: String, names: List<String>): String = inPieces(wav, TRANSCRIBE_MAX_SECONDS) { bytes ->
        val b64 = withContext(Dispatchers.IO) { Base64.encodeToString(bytes, Base64.NO_WRAP) }
        val cfg = JSONObject().put("languageCodes", JSONArray().put(gLang(lang)))
        if (names.isNotEmpty()) cfg.put("customVocabulary", JSONArray(names.take(200)))
        val part = JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", b64))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(part))))
            .put("generationConfig", JSONObject().put("audioTranscriptionConfig", cfg))
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-transcribe-1:generateContent")
            .header("x-goog-api-key", k).post(body.toString().toRequestBody(JSONT)).build()
        val parts = JSONObject(send(req)).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        // Google's guide: the parts carry no space between them.
        (0 until parts.length()).mapNotNull { n -> parts.optJSONObject(n)?.let { it.optJSONObject("audioTranscription")?.optString("text") ?: it.optString("text") } }
            .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
    }

    private suspend fun deepgram(k: String, wav: File, lang: String, names: List<String>): String {
        val u = Uri.Builder().scheme("https").authority("api.deepgram.com").path("/v1/listen")
            .appendQueryParameter("model", "nova-3").appendQueryParameter("language", lang2(lang))
            .appendQueryParameter("smart_format", "true")
        names.take(50).forEach { u.appendQueryParameter("keyterm", it) }
        val req = Request.Builder().url(u.build().toString()).header("Authorization", "Token $k").post(wav.asRequestBody(WAV)).build()
        return JSONObject(send(req)).getJSONObject("results").getJSONArray("channels").getJSONObject(0)
            .getJSONArray("alternatives").getJSONObject(0).getString("transcript")
    }

    private suspend fun elevenlabs(k: String, wav: File, lang: String): String {
        val req = Request.Builder().url("https://api.elevenlabs.io/v1/speech-to-text").header("xi-api-key", k)
            .post(multipart(mapOf("model_id" to "scribe_v1", "language_code" to lang2(lang)), "file", wav)).build()
        return JSONObject(send(req)).getString("text")
    }

    private fun gLang(lang: String) = if (lang2(lang) == "en") "en-US" else "hr-HR"

    private suspend fun googleV1(k: String, wav: File, lang: String, names: List<String>): String {
        val b64 = withContext(Dispatchers.IO) { Base64.encodeToString(wav.readBytes(), Base64.NO_WRAP) }
        val cfg = JSONObject().put("encoding", "LINEAR16").put("sampleRateHertz", 16000).put("languageCode", gLang(lang))
            .put("enableAutomaticPunctuation", true)
        if (names.isNotEmpty()) cfg.put("speechContexts", JSONArray().put(JSONObject().put("phrases", JSONArray(names.take(100)))))
        val body = JSONObject().put("config", cfg).put("audio", JSONObject().put("content", b64))
        val req = Request.Builder().url("https://speech.googleapis.com/v1/speech:recognize").header("x-goog-api-key", k)
            .post(body.toString().toRequestBody(JSONT)).build()
        val res = JSONObject(send(req)).optJSONArray("results") ?: return ""
        return (0 until res.length()).joinToString(" ") { res.getJSONObject(it).getJSONArray("alternatives").getJSONObject(0).optString("transcript") }.trim()
    }

    /** One access token per service account (its e-mail), kept 50 min. */
    private val gTokens = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    private fun b64url(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** OAuth for the service account: a signed JWT exchanged for an access token (cached 50 min). */
    private suspend fun googleToken(account: JSONObject): String {
        val who = account.getString("client_email")
        gTokens[who]?.let { if (it.second > System.currentTimeMillis()) return it.first }
        val now = System.currentTimeMillis() / 1000
        val head = b64url("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val uri = account.optString("token_uri", "https://oauth2.googleapis.com/token")
        val claims = b64url(
            JSONObject().put("iss", who).put("scope", "https://www.googleapis.com/auth/cloud-platform")
                .put("aud", uri).put("iat", now).put("exp", now + 3000).toString().toByteArray(),
        )
        val pem = account.getString("private_key").replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").replace(Regex("\\s"), "")
        val pk = try {
            java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(Base64.decode(pem, Base64.DEFAULT)))
        } catch (e: Exception) { throw EngineFailure(FailKind.AUTH, "key file unreadable") }
        val sig = java.security.Signature.getInstance("SHA256withRSA").apply { initSign(pk); update("$head.$claims".toByteArray()) }.sign()
        val form = okhttp3.FormBody.Builder().add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer").add("assertion", "$head.$claims.${b64url(sig)}").build()
        val tok = try {
            JSONObject(send(Request.Builder().url(uri).post(form).build())).getString("access_token")
        } catch (f: EngineFailure) {
            // Google answers 400 (invalid_grant) for a deleted or revoked key: that is a refused key, so the ring goes on.
            throw if (f.message.orEmpty().startsWith("HTTP 400")) EngineFailure(FailKind.AUTH, "HTTP 400 at the token door") else f
        }
        gTokens[who] = tok to System.currentTimeMillis() + 50 * 60_000L
        return tok
    }

    /**
     * Chirp 3 (Google Speech v2) with the accounts [ChirpAccounts] opens: locked = the picked one only; not locked, a refused or
     * used-up account hands over to the next. A file that was used last time and is gone is said in the status line.
     */
    private suspend fun googleChirp(c: Context, wav: File, lang: String): String {
        val sec = ClipBuffer.seconds(wav)
        val acc = withContext(Dispatchers.IO) { ChirpAccounts.open(c, sec).take(ChirpKeys.MAX) }
        if (acc.isEmpty()) throw EngineFailure(FailKind.NOT_CONFIGURED, ChirpAccounts.why(c, sec))
        val next = acc.getOrElse(KeyRing.cursor(c, "google_chirp")) { acc[0] }.file
        ChirpKeys.missingNote(ChirpKeys.lastFile(c), ChirpKeys.found(c).map { it.file }, next)?.let {
            android.util.Log.i("TTT-KEY", "chirp_3 $it")
            KeyRing.statusSink?.invoke("Chirp 3: $it")
        }
        return KeyRing.run(c, "google_chirp", "Chirp 3 key", lines = acc.map { it.line }) { line ->
            val a = acc.first { it.line == line }
            val file = a.file
            // Counted before it goes; the lock may have changed since the list was made: then nothing is sent.
            if (!ChirpAccounts.reserve(c, a.project, sec)) throw EngineFailure(FailKind.NOT_CONFIGURED, ChirpAccounts.why(c, sec))
            val t0 = System.currentTimeMillis()
            try {
                val text = chirpWith(JSONObject(line), wav, lang) { ChirpAccounts.reserve(c, a.project, sec) }
                android.util.Log.i("TTT-KEY", "chirp_3 ${gLang(lang)} project ${a.project} key file $file: ok, ${System.currentTimeMillis() - t0} ms")
                ChirpKeys.setLastFile(c, file)
                text
            } catch (f: EngineFailure) {
                android.util.Log.i("TTT-KEY", "chirp_3 ${gLang(lang)} project ${a.project} key file $file: ${f.kind} ${f.message?.take(30)}")
                throw f
            }
        }
    }

    /** The whole take with one account; over [ChirpKeys.MAX_SECONDS] in overlapping pieces cut at quiet places, sent side by side, joined with [TakeCut]. */
    private suspend fun chirpWith(account: JSONObject, wav: File, lang: String, again: () -> Boolean): String {
        val project = account.optString("project_id").ifEmpty { throw EngineFailure(FailKind.AUTH, "no project id") }
        val tok = googleToken(account)
        return inPieces(wav, ChirpKeys.MAX_SECONDS) { chirpPiece(project, tok, it, lang, again) }
    }

    /** [ask] with the whole take; over [max] seconds in overlapping pieces cut at quiet places, sent side by side, joined with [TakeCut]. */
    private suspend fun inPieces(wav: File, max: Int, ask: suspend (ByteArray) -> String): String {
        val bytes = withContext(Dispatchers.IO) { wav.readBytes() }
        if (ClipBuffer.seconds(wav) <= max) return ask(bytes)
        val head = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val rate = head.getInt(24)
        val pcm = ShortArray((bytes.size - 44) / 2)
        head.position(44)
        head.asShortBuffer().get(pcm)
        val pieces = TakeCut.pieces(pcm, rate, max)
        return TakeCut.join(kotlinx.coroutines.coroutineScope {
            pieces.map { r -> async { ask(wavOf(pcm, r, rate)) } }.awaitAll()
        })
    }

    /** 16-bit mono WAV of the samples [r]. */
    private fun wavOf(pcm: ShortArray, r: IntRange, rate: Int): ByteArray {
        val size = (r.last - r.first + 1) * 2
        val b = java.nio.ByteBuffer.allocate(44 + size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        for (i in r) b.putShort(pcm[i])
        return b.array()
    }

    /**
     * One piece. Numbers read with pauses come back written together ([TakeCut.glued]): then, and only then, the piece is asked
     * for once more with the words' times and put apart. [again] counts those minutes and may refuse; no second answer within
     * 8 s = the first one stands.
     */
    private suspend fun chirpPiece(project: String, tok: String, wav: ByteArray, lang: String, again: () -> Boolean): String {
        val first = chirpAsk(project, tok, wav, lang, times = false)
        val plain = first.joinToString(" ") { it.optString("transcript") }.trim()
        if (plain.none { it.isDigit() } || wav.size < 46) return plain
        val rate = java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(24)
        val x = withContext(Dispatchers.Default) { TakeCut.samples(wav) }
        if (!TakeCut.glued(plain, TakeCut.spoken(x, rate)) || !again()) return plain
        val timed = try {
            kotlinx.coroutines.withTimeoutOrNull(8_000) { chirpAsk(project, tok, wav, lang, times = true) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } ?: return plain
        val words = timed.flatMap { alt ->
            val w = alt.optJSONArray("words") ?: JSONArray()
            (0 until w.length()).map { i ->
                val o = w.getJSONObject(i)
                fun at(k: String) = o.optString(k).removeSuffix("s").toDoubleOrNull() ?: 0.0
                TakeCut.Heard(o.optString("word"), at("startOffset"), at("endOffset"))
            }
        }
        return TakeCut.spaced(words, x, rate).ifBlank { plain }
    }

    /** One request, its best alternatives. The "eu" door, as Vox v98: measured a third faster than "us" from Zagreb (CS1, 22.12.2026), same words. */
    private suspend fun chirpAsk(project: String, tok: String, wav: ByteArray, lang: String, times: Boolean): List<JSONObject> {
        val b64 = withContext(Dispatchers.IO) { Base64.encodeToString(wav, Base64.NO_WRAP) }
        val cfg = JSONObject().put("autoDecodingConfig", JSONObject()).put("languageCodes", JSONArray().put(gLang(lang))).put("model", "chirp_3")
        if (times) cfg.put("features", JSONObject().put("enableWordTimeOffsets", true))
        val body = JSONObject().put("config", cfg).put("content", b64)
        val req = Request.Builder().url("https://eu-speech.googleapis.com/v2/projects/$project/locations/eu/recognizers/_:recognize")
            .header("Authorization", "Bearer $tok").post(body.toString().toRequestBody(JSONT)).build()
        val res = JSONObject(send(req)).optJSONArray("results") ?: return emptyList()
        return (0 until res.length()).mapNotNull { res.getJSONObject(it).optJSONArray("alternatives")?.optJSONObject(0) }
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

    private suspend fun speechmatics(k: String, wav: File, lang: String): String {
        val cfg = JSONObject().put("type", "transcription").put("transcription_config", JSONObject().put("language", lang2(lang)))
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("config", cfg.toString()).addFormDataPart("data_file", "clip.wav", wav.asRequestBody(WAV)).build()
        val id = JSONObject(send(Request.Builder().url("https://asr.api.speechmatics.com/v2/jobs").header("Authorization", "Bearer $k").post(form).build())).getString("id")
        while (true) {
            val st = JSONObject(send(Request.Builder().url("https://asr.api.speechmatics.com/v2/jobs/$id").header("Authorization", "Bearer $k").get().build()))
                .getJSONObject("job").getString("status")
            if (st == "done") break
            if (st == "rejected" || st == "deleted") throw EngineFailure(FailKind.ERROR, "job $st")
            delay(800)
        }
        return send(Request.Builder().url("https://asr.api.speechmatics.com/v2/jobs/$id/transcript?format=txt").header("Authorization", "Bearer $k").get().build()).trim()
    }

    private suspend fun soniox(k: String, wav: File, lang: String): String {
        val auth = "Bearer $k"
        val fileId = JSONObject(
            send(Request.Builder().url("https://api.soniox.com/v1/files").header("Authorization", auth).post(multipart(emptyMap(), "file", wav)).build()),
        ).getString("id")
        val body = JSONObject().put("model", "stt-async-v6").put("file_id", fileId).put("language_hints", JSONArray().put(lang2(lang)))
        val id = JSONObject(send(Request.Builder().url("https://api.soniox.com/v1/transcriptions").header("Authorization", auth).post(body.toString().toRequestBody(JSONT)).build())).getString("id")
        try {
            while (true) {
                val st = JSONObject(send(Request.Builder().url("https://api.soniox.com/v1/transcriptions/$id").header("Authorization", auth).get().build())).getString("status")
                if (st == "completed") break
                if (st == "error") throw EngineFailure(FailKind.ERROR, "engine error")
                delay(600)
            }
            return JSONObject(send(Request.Builder().url("https://api.soniox.com/v1/transcriptions/$id/transcript").header("Authorization", auth).get().build())).getString("text")
        } finally {
            runCatching { http.newCall(Request.Builder().url("https://api.soniox.com/v1/files/$fileId").header("Authorization", auth).delete().build()).execute().close() }
        }
    }

    /** A tiny test: only the HTTP status, never a body. Used to prove a key answers. */
    suspend fun ping(c: Context, id: String, wav: File): String = try {
        run(c, id, wav, "en", emptyList()); "answers (200)"
    } catch (f: EngineFailure) { "${f.kind} (${f.message})" } catch (t: Throwable) { "failed (${t.javaClass.simpleName})" }
}
