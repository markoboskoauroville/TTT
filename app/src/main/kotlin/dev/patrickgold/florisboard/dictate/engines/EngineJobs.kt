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

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.send.TakeSender
import java.io.File
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The weekly benchmark: Wi-Fi (unmetered) and charging, once a week, only while the switch is on. */
class EngineBenchmarkJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(p: JobParameters): Boolean {
        val c = applicationContext
        if (!EngineStore.weeklyOn(c)) return false
        job = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { EngineBenchmark.run(c) { } }
            jobFinished(p, false)
        }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { job?.cancel(); return true }

    companion object {
        private const val ID = 6310

        fun schedule(c: Context, on: Boolean) {
            val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (!on) { js.cancel(ID); return }
            js.schedule(
                JobInfo.Builder(ID, ComponentName(c, EngineBenchmarkJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresCharging(true)
                    .setPersisted(true)
                    .setPeriodic(TimeUnit.DAYS.toMillis(7))
                    .build(),
            )
        }
    }
}

/**
 * Debug hooks for testing over adb (the shell holds android.permission.DUMP, which the manifest
 * requires of the sender, so no other app can call this):
 *   engines_keys            encrypt the key files pushed to Android/data/<app>/files/keys, delete them
 *   engines_seed            import clips from files/seed (<lang>_<n>.wav + .txt reference)
 *   engines_fake on|off     the always-429 test engine in front of the chain
 *   engines_demo            run the chain on the newest clip, showing every status for a few seconds
 *   engines_ping <engine>   one tiny call; status only
 *   engines_bench           run the benchmark
 *   engines_report          print state (counts, quota left, key present yes/no)
 * Output goes to files/engines_log.txt (never a key).
 */
/** The remote API's answer for one command: files/remote/<id>.json (id from the extra "id", else "last"). */
internal fun remoteOut(app: Context, i: Intent, o: JSONObject) {
    val dir = File(app.getExternalFilesDir(null), "remote").apply { mkdirs() }
    runCatching { File(dir, (i.getStringExtra("id") ?: "last").replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json").writeText(o.put("at", System.currentTimeMillis()).toString(1)) }
}

class EngineDebugReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        val log = File(app.getExternalFilesDir(null), "engines_log.txt")
        fun out(s: String) { runCatching { log.appendText(s + "\n") } }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (i.action) {
                    "dev.ttt.engines.KEYS" -> EngineKeys.importPushed(app).forEach { out("keys " + it) }
                    "dev.ttt.engines.RETEST" -> KeyImporter.retest(app) { }.summary.lines().forEach { out("retest " + it) }
                    "dev.ttt.engines.ENABLE" -> { EngineStore.setEnabled(app, i.getStringExtra("e") ?: "", i.getStringExtra("v") != "off"); out("enable " + i.getStringExtra("e")) }
                    "dev.ttt.engines.SEED" -> {
                        val d = File(app.getExternalFilesDir(null), "seed")
                        var n = 0
                        var t = System.currentTimeMillis() - 100_000
                        for (w in d.listFiles().orEmpty().filter { it.name.endsWith(".wav") }.sortedBy { it.name }) {
                            val lang = if (w.name.startsWith("en")) "en" else "hr"
                            val ref = File(d, w.name.removeSuffix(".wav") + ".txt").takeIf { it.exists() }?.readText()?.trim().orEmpty()
                            if (ClipBuffer.add(app, w, lang, ref, "seed", t) != null) n++
                            t += 1000
                        }
                        out("seed: $n clips (hr ${ClipBuffer.count(app, "hr")}, en ${ClipBuffer.count(app, "en")})")
                    }
                    "dev.ttt.engines.FAKE" -> { EngineStore.setFakeOn(app, i.getStringExtra("v") == "on"); out("fake engine " + (i.getStringExtra("v") == "on")) }
                    "dev.ttt.engines.DEMO" -> {
                        val lang = if (i.getStringExtra("lang") == "en") "en" else "hr"
                        val clip = ClipBuffer.latest(app, lang, 1).firstOrNull()
                        if (clip == null) { out("demo: no clip") } else {
                            val chain = EngineChain.usableIds(app, lang).let { if (EngineCatalog.FAKE in it) it else listOf(EngineCatalog.FAKE) + it }
                                .map { EngineChain.candidate(app, it, clip.wav, lang, record = false) }
                            val hold = i.getLongExtra("hold", 4000L)
                            try {
                                val r = FallbackRunner.run(chain, EngineChain.timeoutMs(clip.seconds, false), { s ->
                                    out("status: $s"); DictateController.showEngineStatus(s)
                                })
                                out("demo result: ${r.engineName} ${r.ms} ms, ${r.text.length} chars")
                            } catch (e: AllEnginesFailed) { out("demo: all failed " + e.attempts.map { it.id + ":" + it.kind }) }
                            delay(hold)
                            DictateController.showEngineStatus("")
                        }
                    }
                    "dev.ttt.engines.EXPORT_UI" -> {
                        val f = dev.patrickgold.florisboard.dictate.MaUiConfig.exportTo(app, i.getIntExtra("v", 1))
                        out("ui exported " + f.length() + " bytes")
                    }
                    // Takes to the Mac (TakeSender, 24.12.2026). Each one answers with the counts, in logcat too (tag TTT-SEND).
                    "dev.ttt.engines.TAKES_ADDRESS" -> {
                        // address=<a tailnet address>, port=<n> (default 8874); address=none clears it.
                        val a = i.getStringExtra("address").orEmpty().trim()
                        val port = i.getIntExtra("port", dev.patrickgold.florisboard.dictate.send.TakeTarget.DEFAULT_PORT)
                        val ok = a.isNotEmpty() && TakeSender.setAddress(app, if (a == "none") "" else if (':' in a) a else "$a:$port")
                        remoteOut(app, i, JSONObject().put("ok", ok).put("status", TakeSender.report(app)))
                    }
                    "dev.ttt.engines.TAKES_SWITCH" -> {
                        val v = i.getStringExtra("v")
                        val ok = v == "on" || v == "off"
                        if (ok) TakeSender.setOn(app, v == "on")
                        remoteOut(app, i, JSONObject().put("ok", ok).put("status", TakeSender.report(app)))
                    }
                    "dev.ttt.engines.TAKES_SEND_KEPT" -> {
                        // The newest 10 Chirp takes the history keeps; all=true: every one.
                        val n = TakeSender.queueKept(app, i.getBooleanExtra("all", false))
                        remoteOut(app, i, JSONObject().put("ok", true).put("new", n).put("status", TakeSender.report(app)))
                    }
                    "dev.ttt.engines.TAKES_STATUS" -> remoteOut(app, i, JSONObject().put("ok", true).put("status", TakeSender.report(app)))
                    "dev.ttt.engines.CHIRP_LOCK" -> {
                        // TT3: v=on|off, account=<project>, accounts=<project,project> (the ones Chirp may use); without extras it only reads.
                        i.getStringExtra("accounts")?.let { a -> ChirpAccounts.setAllowed(app, a.split(',').map { it.trim() }.filter { it.isNotEmpty() }) }
                        val ok = i.getStringExtra("account")?.let { ChirpAccounts.setPicked(app, it) } ?: true
                        i.getStringExtra("v")?.let { ChirpAccounts.setLocked(app, it != "off") }
                        remoteOut(app, i, ChirpAccounts.state(app).put("ok", ok))
                    }
                    "dev.ttt.engines.GEMINI_FREE" -> {
                        // TTG1: keys=<fingerprint,fingerprint> names the Gemini keys proven free tier and takes the engine over from
                        // Chirp 3; without it the command only reads. Counts only in the answer.
                        i.getStringExtra("keys")?.let { k -> GeminiFree.setProven(app, k.split(',').map { it.trim() }); EngineStore.adoptTranscribeDefault(app) }
                        remoteOut(app, i, JSONObject().put("ok", true).put("proven", GeminiFree.proven(app).size)
                            .put("onThisPhone", GeminiFree.lines(app).size).put("geminiKeys", EngineKeys.ownLines(app, "gemini").size)
                            .put("hH", EngineStore.selected(app, "hr")).put("hE", EngineStore.selected(app, "en")))
                    }
                    "dev.ttt.engines.SIMNET" -> {
                        KeyRing.simulateNetFailures = i.getIntExtra("n", 3)
                        out("simulating " + KeyRing.simulateNetFailures + " network failures")
                    }
                    // ---- The remote API (Marko, 13.11.2026: "make Python API so you can do anything from the distance").
                    // Only adb can send these (the receiver needs android.permission.DUMP). Answers go to
                    // files/remote/<id>.json, which tools/ttt_remote.py pulls. Never a key value.
                    "dev.ttt.remote.TYPE" -> {
                        val t = i.getStringExtra("t").orEmpty()
                        kotlinx.coroutines.withContext(Dispatchers.Main) { DictateController.insertHistoryText(app, t) }
                        remoteOut(app, i, JSONObject().put("ok", true).put("typed", t.length))
                    }
                    "dev.ttt.remote.STATUS" -> {
                        val prefs by dev.patrickgold.florisboard.app.FlorisPreferenceStore
                        val v = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode }.getOrDefault(0L)
                        val rings = JSONObject()
                        for (r in listOf("groq", "gemini", "google_v1", "deepgram", "assemblyai", "speechmatics", "soniox", "elevenlabs",
                            "speechify", "anthropic", "cloudflare", "google_chirp", dev.patrickgold.florisboard.dictate.MaReEngine.RING,
                            dev.patrickgold.florisboard.dictate.MaReGithub.RING)) rings.put(r, (if (r == "google_chirp") EngineKeys.lines(app, r) else EngineKeys.ownLines(app, r)).size)
                        remoteOut(app, i, JSONObject().put("versionCode", v)
                            .put("reEngine", dev.patrickgold.florisboard.dictate.MaReEngine.engine())
                            // TTL1 (25.12.2026): the style setting per language: the step in force (off or the engine).
                            .put("styleHr", dev.patrickgold.florisboard.dictate.MaStyleBox.provider(app, "hr"))
                            .put("styleEn", dev.patrickgold.florisboard.dictate.MaStyleBox.provider(app, "en"))
                            .put("reChat", dev.patrickgold.florisboard.dictate.MaReChat.chatOn(app))
                            .put("reTraining", dev.patrickgold.florisboard.dictate.MaReTraining.active(app))
                            .put("reTrainingLast", dev.patrickgold.florisboard.dictate.MaReTraining.lastSummary)
                            .put("readerVoice", prefs.dictate.maReaderVoice.get())
                            .put("language", dev.patrickgold.florisboard.dictate.MaLanguage.active())
                            .put("state", DictateController.state.value.javaClass.simpleName)
                            .put("keysPerRing", rings)
                            .put("githubDb", dev.patrickgold.florisboard.dictate.MaRemoteDb.hasToken())
                            .put("hH", EngineStore.selected(app, "hr")).put("hE", EngineStore.selected(app, "en"))
                            // The switches that decide the dictation path (28.11.2026), so adb sees why a take went where it went.
                            .put("fraOn", FrankfurtRelay.on(app)).put("chainOn", EngineStore.chainOn(app)).put("clipsOn", EngineStore.clipsOn(app))
                            .put("fraLast", FrankfurtRelay.lastState(app) ?: "")
                            .put("prefsGuard", "${dev.patrickgold.florisboard.dictate.MaPrefsGuard.guarded}/${dev.patrickgold.florisboard.dictate.MaPrefsGuard.total}")
                            .put("styleOn", dev.patrickgold.florisboard.dictate.MaStyleBox.on(app))
                            .put("legacyProvider", dev.patrickgold.florisboard.dictate.MaProviders.transcriptionAccount().providerId)
                            .put("legacyHasKey", dev.patrickgold.florisboard.dictate.MaProviders.transcriptionAccount().apiKey.isNotBlank())
                            .put("rewordProvider", dev.patrickgold.florisboard.dictate.MaProviders.rewordingAccount().providerId)
                            .put("rewordHasKey", dev.patrickgold.florisboard.dictate.MaProviders.rewordingAccount().apiKey.isNotBlank())
                            .put("aiCorrect", prefs.dictate.maAiCorrectDictation.get()))
                    }
                    "dev.ttt.remote.PREFS_TEST" -> {
                        // The settings store under cancelled saves (MaPrefsGuard, 8.12.2026): n saves of one setting, its
                        // own value, each cancelled at a different moment; then one plain save. alive=false means the
                        // store's worker died and every save throws until the process restarts. raw=on takes the
                        // guard off for the run, to show the test can fail (restart TTT afterwards: am force-stop).
                        val prefs by dev.patrickgold.florisboard.app.FlorisPreferenceStore
                        val guard = dev.patrickgold.florisboard.dictate.MaPrefsGuard
                        val p = prefs.dictate.maLastSendMs
                        val keep = p.get()
                        val n = i.getIntExtra("n", 200)
                        val raw = i.getStringExtra("raw") == "on"
                        guard.ensure()
                        var cancelled = 0
                        guard.bypass = raw
                        try {
                            repeat(n) { k ->
                                val j = launch { p.set(keep) }
                                if (k % 3 != 0) kotlinx.coroutines.yield()
                                if (k % 3 == 2) delay(1)
                                j.cancel()
                                j.join()
                                if (j.isCancelled) cancelled++
                            }
                        } finally {
                            guard.bypass = false
                        }
                        var error = ""
                        val alive = try {
                            kotlinx.coroutines.withTimeout(5000) { p.set(keep) }.isSuccess
                        } catch (t: Throwable) {
                            error = t.javaClass.simpleName
                            false
                        }
                        remoteOut(app, i, JSONObject().put("alive", alive).put("raw", raw).put("saves", n).put("cancelled", cancelled)
                            .put("guarded", guard.guarded).put("total", guard.total).put("error", error))
                    }
                    "dev.ttt.remote.LOG" -> {
                        // The app's own log (MaLog, 400 lines, lengths and states, never a key or his text) for adb (28.11.2026).
                        remoteOut(app, i, JSONObject().put("log", dev.patrickgold.florisboard.dictate.MaLog.readAll()))
                    }
                    "dev.ttt.engines.MATRIX" -> {
                        // The engine matrix (EngineMatrix, 28.11.2026): e=engines (comma), r=fra,direct, n=runs, only=clip names,
                        // live=true: each clip is spoken in real time into the live upload (TT1).
                        val engines = (i.getStringExtra("e") ?: EngineCatalog.ALL.joinToString(",") { it.id }).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val routes = (i.getStringExtra("r") ?: "fra,direct").split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val only = i.getStringExtra("only")?.split(',')?.map { it.trim() }?.toSet()
                        val n = i.getIntExtra("n", 1)
                        dev.patrickgold.florisboard.dictate.MaReChat.scope.launch(Dispatchers.IO) {
                            EngineMatrix.transcription(app, engines, routes, n, only, i.getBooleanExtra("live", false)) { out(it) }
                        }
                    }
                    "dev.ttt.engines.STYLE_MATRIX" -> {
                        val pv = (i.getStringExtra("p") ?: "anthropic,groq").split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val only = i.getStringExtra("only")?.split(',')?.map { it.trim() }?.toSet()
                        val n = i.getIntExtra("n", 1)
                        dev.patrickgold.florisboard.dictate.MaReChat.scope.launch(Dispatchers.IO) {
                            EngineMatrix.styling(app, pv, n, only) { out(it) }
                        }
                    }
                    "dev.ttt.remote.CLAUDE_SAY" -> {
                        // A Claude Code session on the Mac writes to Marko (MaClaudeLink, 13.11.2026), by text over adb:
                        // am broadcast -a dev.ttt.remote.CLAUDE_SAY -n <pkg>/<receiver> --es from "<session>" --es text "<message>"
                        val from = i.getStringExtra("from").orEmpty()
                        val text = i.getStringExtra("text").orEmpty()
                        // image: a picture pushed first into files/claude_inbox/ (adb push), path relative to files/.
                        val image = i.getStringExtra("image")?.takeIf { it.isNotBlank() }
                        val ok = text.isNotBlank() || image != null
                        if (ok) kotlinx.coroutines.withContext(Dispatchers.Main) { dev.patrickgold.florisboard.dictate.MaClaudeLink.receive(app, from, text, image) }
                        remoteOut(app, i, JSONObject().put("ok", ok).put("from", from).put("chars", text.length)
                            .put("chatOpen", dev.patrickgold.florisboard.dictate.MaClaudeLink.chatOpen)
                            .put("waitingToMac", dev.patrickgold.florisboard.dictate.MaClaudeLink.waiting()))
                    }
                    "dev.ttt.remote.CLAUDE_FLUSH" -> {
                        // One send round now (13.11.2026, the Mac's request); logcat tag TTT-CLAUDE has a line per attempt.
                        val link = dev.patrickgold.florisboard.dictate.MaClaudeLink
                        val before = link.waiting()
                        val left = link.flushNow(app)
                        if (left > 0) link.flush(app)
                        remoteOut(app, i, JSONObject().put("ok", left == 0).put("before", before).put("waiting", left)
                            .put("url", link.url(app)).put("status", link.status))
                    }
                    "dev.ttt.remote.CLAUDE_URL" -> {
                        // The relay's address, when the Mac's Tailscale address changes (default MaClaudeLink.DEFAULT_URL).
                        val u = i.getStringExtra("url").orEmpty()
                        if (u.startsWith("http")) dev.patrickgold.florisboard.dictate.MaClaudeLink.setUrl(app, u)
                        dev.patrickgold.florisboard.dictate.MaClaudeLink.flush(app)
                        remoteOut(app, i, JSONObject().put("ok", true).put("url", dev.patrickgold.florisboard.dictate.MaClaudeLink.url(app))
                            .put("token", dev.patrickgold.florisboard.dictate.MaClaudeLink.hasToken(app)))
                    }
                    "dev.ttt.remote.BOX" -> {
                        // The style box as a thread (13.12.2026). op=open t=... : opens it with t as the dictation, on the
                        // field the keyboard is on (Style is a real request); op=reprompt t=... : one instruction, its answer
                        // added to the thread; op=state : the cards (name, writer, text). Never a key.
                        val box = dev.patrickgold.florisboard.dictate.MaStyleBox
                        val t = i.getStringExtra("t").orEmpty()
                        val o = kotlinx.coroutines.withContext(Dispatchers.Main) {
                            when (i.getStringExtra("op") ?: "state") {
                                "open" -> {
                                    // l=hr|en (TTL1): as a dictation made with H or with E; without it, the language the keys are on.
                                    i.getStringExtra("l")?.takeIf { it == "hr" || it == "en" }?.let { dev.patrickgold.florisboard.dictate.MaLanguage.setNow(it) }
                                    JSONObject().put("ok", true).put("app", DictateController.openBoxForTest(app, t) ?: "no field in front")
                                }
                                "reprompt" -> { box.reprompt(app, t); JSONObject().put("ok", t.isNotBlank()) }
                                else -> box.threadJson().put("ok", true)
                            }
                        }
                        remoteOut(app, i, o)
                    }
                    "dev.ttt.remote.RE_ENGINE" -> {
                        val e = i.getStringExtra("e").orEmpty()
                        // TTL1 (25.12.2026): the engine is kept per language, so the command takes one: l=hr or l=en.
                        val l = i.getStringExtra("l")
                        val ok = e in listOf("opus", "sonnet", "haiku", "qwen") && l in listOf("hr", "en")
                        if (ok) kotlinx.coroutines.withContext(Dispatchers.Main) { dev.patrickgold.florisboard.dictate.MaReEngine.setEngine(app, e, l!!) }
                        remoteOut(app, i, JSONObject().put("ok", ok).put("error", if (ok) "" else "engine opus|sonnet|haiku|qwen and language hr|en")
                            .put("engineHr", dev.patrickgold.florisboard.dictate.MaReEngine.engine("hr"))
                            .put("engineEn", dev.patrickgold.florisboard.dictate.MaReEngine.engine("en")))
                    }
                    "dev.ttt.remote.STYLE" -> {
                        // TTL1 (25.12.2026): the style setting of ONE language. l=hr|en, v=off|opus|sonnet|haiku|qwen puts that
                        // step in force there (as a tap on its STYLE chip); without v it only reads. The answer shows both.
                        val box = dev.patrickgold.florisboard.dictate.MaStyleBox
                        val l = i.getStringExtra("l")
                        val v = i.getStringExtra("v")
                        val ok = (l == null && v == null) || (l in listOf("hr", "en") && (v == null || v == box.OFF || v in box.ENGINES))
                        if (ok && l != null && v != null) kotlinx.coroutines.withContext(Dispatchers.Main) { box.setProvider(app, v, l) }
                        val o = JSONObject().put("ok", ok).put("error", if (ok) "" else "language hr|en, step off|opus|sonnet|haiku|qwen")
                        for (x in dev.patrickgold.florisboard.dictate.MaStyleLang.LANGS) o.put(x, JSONObject()
                            .put("style", box.provider(app, x)).put("on", box.on(app, x))
                            .put("engine", dev.patrickgold.florisboard.dictate.MaReEngine.engine(x))
                            .put("ticked", box.ticked(app, x).joinToString(",")))
                        remoteOut(app, i, o.put("dictating", dev.patrickgold.florisboard.dictate.MaLanguage.dictation()))
                    }
                    "dev.ttt.remote.RE_ASK" -> {
                        // One RE answer with the live context (the app and screen RE last saw), engine = his choice or e=...
                        val t = i.getStringExtra("t").orEmpty()
                        val e = i.getStringExtra("e")
                        dev.patrickgold.florisboard.dictate.MaReChat.scope.launch {
                            if (e != null) dev.patrickgold.florisboard.dictate.MaReEngine.override = e
                            val t0 = System.currentTimeMillis()
                            val r = runCatching {
                                dev.patrickgold.florisboard.dictate.MaReChat.ask(app, listOf(dev.patrickgold.florisboard.dictate.MaReChat.Msg(true, t))) { out("re status: " + it) }
                            }
                            dev.patrickgold.florisboard.dictate.MaReEngine.override = null
                            remoteOut(app, i, JSONObject().put("ok", r.isSuccess).put("answer", r.getOrNull().orEmpty())
                                .put("error", r.exceptionOrNull()?.message.orEmpty()).put("ms", System.currentTimeMillis() - t0)
                                .put("model", dev.patrickgold.florisboard.dictate.MaReEngine.lastChoice))
                        }
                    }
                    "dev.ttt.engines.SAY" -> {
                        // Debugging with Marko away from the screen (13.11.2026): the Reader voice (Beatrice, Speechify,
                        // his key in TTT) speaks the update, and Voice Engine shows it as subtitles.
                        val t = i.getStringExtra("t").orEmpty()
                        kotlinx.coroutines.withContext(Dispatchers.Main) { dev.patrickgold.florisboard.dictate.MaVoice.say(app, t, force = true) }
                        out("say " + t.length + " chars")
                    }
                    "dev.ttt.engines.RE_COMPARE" -> {
                        // The engine comparison (13.11.2026): invented chats through Opus, Sonnet, Auto and Qwen; results in re_compare.json.
                        val engines = (i.getStringExtra("e") ?: "opus,sonnet,anthropic_auto,qwen").split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val only = i.getStringExtra("only")?.split(',')?.map { it.trim() }?.toSet()
                        // Its own scope: a run takes minutes and must not hold the broadcast (that was an ANR on 13.11.2026).
                        dev.patrickgold.florisboard.dictate.MaReChat.scope.launch {
                            val f = dev.patrickgold.florisboard.dictate.MaReCompare.run(app, engines, only) { out("compare " + it) }
                            out("compare done: " + f.absolutePath)
                        }
                    }
                    "dev.ttt.engines.RE" -> {
                        // Debug: one RE rewrite with the chosen RE engine, the result's first words logged (a test sentence, no key).
                        val t = i.getStringExtra("t") ?: "Make this shorter: the weather today is very very nice and sunny."
                        val t0 = System.currentTimeMillis()
                        val r = runCatching {
                            if (dev.patrickgold.florisboard.dictate.MaReEngine.isQwen())
                                dev.patrickgold.florisboard.dictate.MaReEngine.groq(app, t) { out("status: " + it) }
                            else dev.patrickgold.florisboard.dictate.DictateController.askModel(t, "debug RE") ?: "(no answer)"
                        }
                        out("re " + dev.patrickgold.florisboard.dictate.MaReEngine.label() + " " + (System.currentTimeMillis() - t0) + " ms: " +
                            (r.getOrNull()?.take(100) ?: ("failed " + r.exceptionOrNull()?.message)))
                    }
                    "dev.ttt.engines.PING" -> {
                        val id = i.getStringExtra("e") ?: "groq_turbo"
                        val clip = ClipBuffer.latest(app, "en", 1).firstOrNull() ?: ClipBuffer.latest(app, "hr", 1).firstOrNull()
                        out("ping $id: " + if (clip == null) "no clip" else EngineAdapters.ping(app, id, clip.wav))
                    }
                    "dev.ttt.engines.BENCH" -> {
                        // Long: release the broadcast at once (no ANR); the run needs the app in the foreground,
                        // because Android freezes a cached process. The Settings button is the normal way.
                        pending.finish()
                        val r = EngineBenchmark.run(app) { }
                        out("bench saved: " + r.saved)
                        r.json.lines().forEach { out("json " + it) }
                        out("HR\n" + EngineBenchmark.table(r.rows, "hr")); out("EN\n" + EngineBenchmark.table(r.rows, "en"))
                        r.skipped.forEach { out("note: $it") }
                    }
                    "dev.ttt.engines.AAC_BENCH" -> {
                        // AAC against WAV in Frankfurt (15.11.2026); long: release the broadcast at once.
                        pending.finish()
                        out(FrankfurtRelay.aacBench(app) { out("aac " + it) })
                    }
                    "dev.ttt.engines.REPORT" -> {
                        for (s in EngineCatalog.ALL) {
                            val left = EngineChain.quotaLeft(app, s)
                            out("${s.id}: key=${EngineKeys.has(app, s.id)} available=${EngineChain.available(app, s.id)} enabled=${EngineStore.enabled(app, s.id)} quotaLeft=${left ?: "n/a"}")
                        }
                        out("clips hr=${ClipBuffer.count(app, "hr")} en=${ClipBuffer.count(app, "en")}")
                        for (l in listOf("hr", "en")) ClipBuffer.list(app, l).take(8).forEach { out("clip $l ${it.id} engine=${it.engine} sec=${"%.1f".format(it.seconds)} refwords=${it.reference.trim().split(Regex("\\s+")).size}") }
                    }
                }
            } catch (t: Throwable) { out("error: " + t.javaClass.simpleName) } finally { runCatching { pending.finish() } }
        }
    }
}
