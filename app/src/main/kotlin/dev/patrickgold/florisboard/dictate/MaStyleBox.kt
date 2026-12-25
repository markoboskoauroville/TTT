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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import dev.patrickgold.jetpref.datastore.model.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.dictate.ui.MaHost
import dev.patrickgold.florisboard.dictate.ui.MaHostKey
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.patrickgold.florisboard.dictate.ui.MaTypeArrowIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AUTO CORRECTION AND AI: ONE BOX (Marko, 23.11.2026).
 *
 * "I really want to simplify this correction of the style ... after transcription there is a text inside with two types.
 * Original and styling. And then when I choose original or styling then I press button type and then it's typed inside the
 * application wherever the cursor was before I'm dictating. And the third one is replacement for RE ... reprompt ... there
 * is nothing, there is just ability for me to reprompt and give instructions for new message. And then after message is
 * corrected there is fourth tab which says new message. And then I can choose to type it. If not I can go back to reprompt
 * and prompt again. And this is completely replacing RE."
 *
 * - **The Style badge** on the recorder (and in Settings > Auto correction and AI): on = a dictation is not typed at once;
 *   this box opens with it. Off = the dictation is typed straight into the app, as before.
 * - **Tabs**: Original (what was transcribed, with his corrections) · Style (the same in his writing style, written by the
 *   chosen model at once) · Reprompt (an empty box for an instruction) · New message (what the model wrote from it).
 *   Since 13.12.2026 the box is a THREAD (StyleBoxScreen): every version stays on screen, top to bottom, each with its
 *   own T-arrow Type key; the tabs jump to their card; the box may take the whole screen.
 *   Original, Style and New message can be edited by hand before typing.
 * - **Type** puts the text of the tab in front into the app he came from, at the cursor (MaReResult, never sent).
 * - **Model row**, like a chat app's model picker: Sonnet (default), Opus, Haiku, Groq. Groq is also the backup when the
 *   Anthropic model does not answer. The choice is the one in Settings.
 * - **The RE key** opens this box on Reprompt, with the text of the field as Original. The RE chat and pop-up are gone
 *   from the keys; what RE learned (memory, lessons, his style, people) is still in every prompt (MaReChat.ask).
 */
object MaStyleBox {
    const val ORIGINAL = 0
    const val STYLE = 1
    const val REPROMPT = 2
    const val NEW = 3

    private const val STYLE_ASK = "Rewrite this message in my writing style. Keep the meaning, the facts and the language. " +
        "Fix dictation mistakes and punctuation. Do not add anything. Give only the rewritten message, as the draft."

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("ma_style_box", Context.MODE_PRIVATE)

    // ---- ONE SETTING PER LANGUAGE (TTL1, Marko, 25.12.2026): "TTT must have settings for Opus correction, or any other
    // model that corrects the text automatically, styling and grammar, separately for Croatian and English. Now when I long
    // press ... E and switch to Opus, Opus is on for both languages. This is not the way I want it to work."
    // The switch, the engine in force and the ticked engines exist once for Croatian (H) and once for English (E). The rule
    // is MaStyleLang (plain Kotlin, MaStyleLangTest); this object is its store on the phone and its Compose state. Every
    // function below takes the language; left out, it is the language of the dictation key in use (MaLanguage.dictation()).

    /** The language a call means when it names none: the one H or E set last (what the recorder's language badge shows). */
    fun lang(): String = MaLanguage.dictation()

    /** The stored values, in memory after the first read, so the engine can be read without a Context (MaReEngine). */
    private val mem = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var ready = false
    @Volatile private var storeCtx: Context? = null

    private val disk = object : MaStyleLang.Store {
        override fun get(key: String): String? = mem[key]
        override fun put(values: Map<String, String>) {
            mem.putAll(values)
            val app = storeCtx ?: return
            val sp = p(app)
            // A change made before the copy could be written (the settings not loaded yet): the whole view is written now.
            val all = if (sp.getString("split", null) != "1") { mem["split"] = "1"; ready = true; HashMap(mem) } else values
            sp.edit().apply { for ((k, v) in all) putString(k, v) }.apply()
        }
    }

    /** Called once the app's settings are loaded (FlorisApplication), and by the first read: makes the one-time copy. */
    fun attach(c: Context) { store(c) }

    private fun store(c: Context): MaStyleLang.Store {
        if (!ready) synchronized(mem) { if (!ready) load(c.applicationContext) }
        return disk
    }

    /**
     * Reads the file once. An install from before TTL1 has ONE setting (the pref "on", the engine maReEngine, the ticked
     * "steps"): it is copied to BOTH languages, once, so nothing changes until he changes one. The copy needs the old
     * engine, so it waits for the app's settings to be loaded; until then both languages show the old single setting.
     */
    private fun load(app: Context) {
        storeCtx = app
        val sp = p(app)
        migrate(app)
        mem.clear()
        for ((k, v) in sp.all) if (v is String) mem[k] = v
        if (MaStyleLang.isSplit(disk)) { ready = true; return }
        val loaded = (app as? dev.patrickgold.florisboard.FlorisApplication)?.preferenceStoreLoaded?.value ?: true
        val oldOn = sp.getBoolean("on", false)
        val oldEngine = MaReEngine.oldEngine()
        val oldSteps = sp.getString("steps", null)
        if (loaded) {
            MaStyleLang.split(disk, oldOn, oldEngine, oldSteps)
            MaLog.add("box", "style per language: the old setting (on=$oldOn, $oldEngine, ticked=$oldSteps) copied to Croatian and English")
            ready = true
        } else {
            storeCtx = null                                   // nothing is written yet
            MaStyleLang.split(disk, oldOn, oldEngine, oldSteps)
            mem.remove("split")
            storeCtx = app
        }
    }

    /** The engine of one language without a Context (MaReEngine.engine): from memory; before the first read, the old one. */
    fun engineOf(lang: String = lang()): String =
        if (mem.containsKey("engine_" + MaStyleLang.lang(lang))) MaStyleLang.engine(disk, lang) else MaReEngine.oldEngine()

    /** The engine of one language is changed (the box's model row, Settings, the RE key's panel): that language only. */
    fun setEngineOf(c: Context, e: String, lang: String = lang()) {
        MaStyleLang.setEngine(store(c), lang, e)
        engineChanged(e, lang)
    }

    /** The Style switch of one language: on or off. */
    fun on(c: Context, lang: String = lang()): Boolean = MaStyleLang.on(store(c), lang)
    fun setOn(c: Context, v: Boolean, lang: String = lang()) {
        MaStyleLang.setOn(store(c), lang, v); shownBy[MaStyleLang.lang(lang)] = provider(c, lang)
    }
    fun badgeOn(c: Context, lang: String = lang()): Boolean = shownProvider(c, lang) != OFF

    // ---- STYLING STEPS (Marko, 13.12.2026): "I don't want three options ... in settings, I can select multiple options and
    // then I circle through options ... how much option I selected, that much steps I have ... by default, there is opus
    // selected and no styling, of course. But I can select Groq, I can select Haiku, whatever number of options."
    // The engines he ticks in Settings > Auto correction and AI are the badge's steps: a tap goes OFF -> each ticked engine
    // in order -> OFF, so the badge has (ticked + 1) steps. Default: Opus ticked, styling off. A step is the AI engine
    // (MaReEngine: opus, sonnet, haiku, qwen = Groq); the model id behind each family is MaReEngine's. Was (28.11.2026):
    // three fixed steps OFF -> ANTHROPIC -> GROQ. Since TTL1 (25.12.2026) each language has its own ticked engines.
    const val OFF = "off"
    const val ANTHROPIC = "anthropic"
    const val GROQ = "groq"

    /** Every engine that can be a step, in the order the badge goes through them. */
    val ENGINES = listOf(MaReEngine.OPUS, MaReEngine.SONNET, MaReEngine.HAIKU, MaReEngine.QWEN)

    /**
     * Once per install, before the first read (13.12.2026). A fresh install: Opus ticked, styling off. An install from before:
     * the badge stays as it was (on stays on, with the engine in force), and the ticked engines are Opus plus that engine,
     * so what was in force is still one of the steps (ANTHROPIC with Sonnet = Opus and Sonnet ticked; GROQ = Opus and Groq).
     * This is the OLD single setting; [load] copies it to both languages after it (TTL1).
     */
    @Volatile private var migrated = false
    private fun migrate(c: Context) {
        if (migrated) return
        val sp = p(c)
        if (!sp.contains("steps") && sp.getString("split", null) != "1") {
            val pi = runCatching { c.packageManager.getPackageInfo(c.packageName, 0) }.getOrNull()
            val fresh = pi == null || pi.firstInstallTime == pi.lastUpdateTime
            val wasOn = !fresh && sp.getBoolean("on", true)     // before the steps, "on" defaulted to true
            val ticked = linkedSetOf(MaReEngine.OPUS).apply { if (wasOn) add(MaReEngine.oldEngine()) }
            sp.edit().putBoolean("on", wasOn).putString("steps", ENGINES.filter { it in ticked }.joinToString(",")).apply()
            MaLog.add("box", "style steps: ${if (fresh) "fresh install" else "from before"}, on=$wasOn, ticked=$ticked")
        }
        migrated = true
    }

    /** The engines he ticked for one language, in badge order; never empty (Opus when nothing is). */
    fun ticked(c: Context, lang: String = lang()): List<String> = MaStyleLang.ticked(store(c), lang)

    /** Ticks or unticks one engine of one language; the last one cannot be unticked (OFF plus nothing would not be a switch). */
    fun setTicked(c: Context, e: String, v: Boolean, lang: String = lang()): Boolean {
        if (!MaStyleLang.setTicked(store(c), lang, e, v)) return false
        val set = MaStyleLang.ticked(store(c), lang)
        MaLog.add("box", "style steps ${MaStyleLang.badge(lang)}: ${set.joinToString(",")}")
        stepsVersion++
        return true
    }

    /** Bumped when the ticked engines change, so the badge and the panel redraw. */
    var stepsVersion by mutableStateOf(0)

    /** The badge's steps in one language: OFF, then every engine ticked for it. */
    fun steps(c: Context, lang: String = lang()): List<String> = MaStyleLang.steps(store(c), lang)

    /** The step in force in one language: OFF, or the engine its dictations are styled with. */
    fun provider(c: Context, lang: String = lang()): String = MaStyleLang.provider(store(c), lang)

    /** What the badge and the panel show, per language; empty until read once. */
    private val shownBy = androidx.compose.runtime.mutableStateMapOf<String, String>()
    fun shownProvider(c: Context, lang: String = lang()): String {
        val l = MaStyleLang.lang(lang)
        return shownBy[l] ?: provider(c, l).also { shownBy[l] = it }
    }

    /** Puts a step in force in ONE language: OFF, or styling on with that engine. Old names: ANTHROPIC = Opus, GROQ = Groq. */
    fun setProvider(c: Context, v: String, lang: String = lang()) {
        val l = MaStyleLang.lang(lang)
        val e = when (v) { ANTHROPIC -> MaReEngine.OPUS; GROQ -> MaReEngine.QWEN; else -> v }
        MaStyleLang.setProvider(store(c), l, e)
        if (e != OFF && l == this.lang) engine = e           // the box in front holds a dictation of that language
        shownBy[l] = e
        MaLog.add("box", "style ${MaStyleLang.badge(l)}: $e")
    }

    /** The AI engine of one language was changed elsewhere (the box's model row, Settings): its badge shows it when styling is on. */
    fun engineChanged(e: String, lang: String = lang()) {
        val l = MaStyleLang.lang(lang)
        if (shownBy[l] != null && shownBy[l] != OFF) shownBy[l] = e
        if (l == this.lang) engine = e
    }

    /** The next step after [v] in one language: the one after it among its steps; an engine not ticked there goes to OFF. */
    fun nextProvider(c: Context, v: String, lang: String = lang()): String = MaStyleLang.nextProvider(store(c), lang, v)

    /** The name of a step: off, or the engine (Groq with its model). */
    fun modelLabel(c: Context, v: String = provider(c)): String = when (v) {
        OFF -> "off"
        MaReEngine.QWEN, GROQ -> "Groq " + MaReEngine.qwenShort(c)
        ANTHROPIC -> MaReEngine.label(MaReEngine.OPUS)
        else -> MaReEngine.label(v)
    }

    /** How long a Style request may take before the Original is shown instead (the dictation is never held hostage). */
    const val STYLE_TIMEOUT_MS = 30_000L

    /** The box is on screen: a dictation made inside it is typed into its own field, never opens a second box. */
    @Volatile var visible = false

    // ---- REPROMPTING = NO STYLING (Marko, 13.12.2026): "When I am reprompting then I don't need styling ... so it doesn't
    // create this effect of styling inside styling which is confusing. Styling badge and transcription should be off
    // automatically when I am in the process of reprompting my text." While a reprompt window is open (this box, or the
    // older MaRepromptActivity), what he dictates there is an instruction: the badge shows STYLE off and the transcription
    // gets none of the AI passes (phone style, spell check, auto-format, auto-apply prompts). His saved choice is NOT
    // changed: when the window closes, the badge and the next dictation are styled exactly as before.

    /** How many reprompt windows are open (a counter, so an old window closing late cannot end a newer one's reprompt). */
    @Volatile private var windows = 0

    /** A reprompt window is open: styling is off for now (Compose reads this, so the badge follows at once). */
    var reprompting by mutableStateOf(false)
        private set

    /** Now, from any thread: true while a reprompt window is open. */
    fun repromptingNow(): Boolean = windows > 0

    fun repromptWindowOpened() { windows++; reprompting = true; MaLog.add("box", "reprompting: styling off") }
    fun repromptWindowClosed() {
        windows = (windows - 1).coerceAtLeast(0)
        reprompting = windows > 0
        if (!reprompting) MaLog.add("box", "reprompt over: styling back to ${provider(appCtx ?: return)} (${MaStyleLang.badge(lang())})")
    }

    /** What the badge shows right now: OFF while reprompting, else his choice. */
    fun badgeProvider(c: Context, lang: String = lang()): String = if (reprompting) OFF else shownProvider(c, lang)

    var original by mutableStateOf("")
    var styled by mutableStateOf("")
    var tab by mutableStateOf(ORIGINAL)
    var styling by mutableStateOf(false)
    var writing by mutableStateOf(false)
    var status by mutableStateOf("")
    var engine by mutableStateOf(MaReEngine.SONNET)

    /** The language of the dictation in the box (TTL1): its engine writes here, the model row changes that language only. */
    var lang by mutableStateOf(MaStyleLang.HR)
        private set
    private var pkg: String? = null
    private var fieldId = 0
    private var replace = false
    private var asked = ""
    @Volatile private var appCtx: Context? = null

    // ---- THE THREAD (Marko, 13.12.2026): "I always see the previous message ... it's like a chat interface, vertically
    // from the top to the bottom. Original, first step, and then when I reprompt, third step. I already see all three
    // messages, and I can send any one of them." Original and Style stay at the top; every Reprompt answer is added below
    // and none is replaced. It lives in this object, not in the window (rule 26): closing the box never loses a version,
    // and the RE key on a field that holds one of them opens the same thread again.

    /** One answer to an instruction: what he asked, who wrote it, the text (he can still edit it by hand). */
    class Step(val asked: String, val by: String, text: String) { var text by mutableStateOf(text) }

    /** Every Reprompt answer, oldest first. */
    val replies = mutableStateListOf<Step>()

    /** The reply the New message tab and Type point at; -1 = the newest. */
    var pick by mutableStateOf(-1)
    fun picked(): Step? = replies.getOrNull(pick) ?: replies.lastOrNull()

    /** Who wrote the Style version (shown on its card). */
    var styledBy by mutableStateOf("")

    /** The Reprompt box's text, kept when the box closes; given back when an instruction got no answer. */
    var instruction by mutableStateOf("")

    /** The instruction being answered now (shown in the thread under the last version while the model writes). */
    var asking by mutableStateOf("")

    /** The newest version written after an instruction (empty before the first Reprompt): the changed version a reprompt sends. */
    var newMessage: String
        get() = replies.lastOrNull()?.text.orEmpty()
        set(v) { replies.lastOrNull()?.text = v }

    /** A new message starts a new thread; work still running for the old one is ignored when it answers. */
    private var gen = 0

    private fun newThread(text: String) {
        gen++
        original = text; styled = ""; styledBy = ""; status = ""; asked = ""; asking = ""; instruction = ""
        replies.clear(); pick = -1
        styling = false; writing = false
    }

    /** The Style card is in the thread when there is a styled text or it is being written. */
    fun hasStyle(): Boolean = styled.isNotBlank() || styling

    /** The card names (13.12.2026): Original, Style 1, Reprompt 2, Reprompt 3 ... (Reprompt 1 when there is no Style). */
    fun replyName(
        i: Int,
    ): String = "Reprompt ${i + 1 + (if (hasStyle()) 1 else 0)}"

    /** What a card says about its writer: the model, and when Groq stood in for Anthropic, that too. */
    private fun writer(who: String): String =
        if (engine != MaReEngine.QWEN && MaReEngine.lastAnswered.startsWith("groq:")) "Groq (backup)" else who

    private fun open(context: Context) {
        // The language of the key the dictation came from (H or E); from the RE key, the one the language badge shows.
        lang = MaLanguage.dictation()
        engine = MaStyleLang.engine(store(context), lang)
        context.startActivity(
            Intent(context.applicationContext, MaStyleBoxActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        )
    }

    private fun target(context: Context, p: String?, f: Int, fieldText: String?) {
        appCtx = context.applicationContext
        pkg = p?.takeIf { it != context.packageName }
        fieldId = f
        MaReChat.pkg = pkg; MaReChat.fieldId = f; MaReChat.fieldText = fieldText?.trim()?.takeIf { it.isNotEmpty() }
        MaReChat.screen = null; MaReChat.person = null
        MaReChat.scope.launch { if (pkg != null) MaReChat.person = runCatching { MaSkills.chatTitle() }.getOrNull()?.trim()?.takeIf { it.length in 2..60 } }
    }

    /** A finished dictation (DictateController.commitOutput): shown here instead of being typed, when the badge is on. */
    fun openAfterDictation(context: Context, text: String, p: String?, f: Int) {
        target(context, p, f, null)
        replace = false
        newThread(text.trim())
        tab = STYLE
        open(context)
        style(context.applicationContext)
    }

    /**
     * The RE key: the field's text as Original (Type then replaces it), the box on Reprompt. When the field holds one of
     * the versions of the thread already here (he typed it from the box and came back), the same thread opens again,
     * every version still in it (13.12.2026).
     */
    fun openFromKey(context: Context, p: String?, f: Int, fieldText: String?) {
        val ft = fieldText?.trim().orEmpty()
        val sameThread = ft.isNotEmpty() && p != null && p == pkg && original.isNotBlank() &&
            (ft == original.trim() || ft == styled.trim() || replies.any { it.text.trim() == ft })
        target(context, p, f, fieldText)
        if (!sameThread) newThread(ft)
        replace = ft.isNotEmpty()
        tab = REPROMPT
        open(context)
    }

    /** adb (dev.ttt.remote.BOX state): the thread as the screen shows it, card by card. Text only, never a key. */
    fun threadJson(): org.json.JSONObject {
        val cards = org.json.JSONArray()
        cards.put(org.json.JSONObject().put("name", "Original").put("text", original))
        if (hasStyle()) cards.put(org.json.JSONObject().put("name", "Style 1").put("by", styledBy).put("text", styled))
        replies.forEachIndexed { i, s -> cards.put(org.json.JSONObject().put("name", replyName(i)).put("asked", s.asked).put("by", s.by).put("text", s.text)) }
        return org.json.JSONObject().put("visible", visible).put("tab", tab).put("styling", styling).put("writing", writing)
            .put("status", status).put("cards", cards)
    }

    private fun ctx() = MaReChat.Ctx(pkg, MaReChat.person, null, field = null)

    private suspend fun ask(app: Context, msgs: List<MaReChat.Msg>, use: String = engine): String {
        // The request carries its own engine (TTL1): the one of the box's language, as the model row shows it, whatever
        // the other language's setting is and whatever key he presses while it runs.
        val a = withContext(Dispatchers.IO + MaReEngine.Pinned(use)) { MaReChat.ask(app, msgs, ctx()) { s -> MaReChat.scope.launch(Dispatchers.Main) { status = s } } }
        val m = MaReChat.Msg(false, a)
        // One line break between paragraphs, never an empty line (Marko 23.11.2026), whatever the guide says.
        return MaPhoneStyle.singleLineBreaks((m.draft ?: m.shown).trim())
    }

    /** adb matrix (EngineMatrix, 28.11.2026): the Style tab's exact request for [text] on [use]; his setting is not touched. */
    suspend fun styleForTest(app: Context, text: String, use: String = engine): String =
        ask(app, listOf(MaReChat.Msg(true, MaReSession.FIELD_PREFIX + text), MaReChat.Msg(true, STYLE_ASK)), use)

    /** Writes the Style tab from Original with the chosen model. */
    fun style(app: Context) {
        val text = original
        if (text.isBlank() || styling) return
        styling = true; status = ""
        val who = MaReEngine.label(engine)
        val g = gen
        MaReChat.scope.launch {
            val r = runCatching {
                kotlinx.coroutines.withTimeout(STYLE_TIMEOUT_MS) {
                    ask(app, listOf(MaReChat.Msg(true, MaReSession.FIELD_PREFIX + text), MaReChat.Msg(true, STYLE_ASK)))
                }
            }
            withContext(Dispatchers.Main) {
                if (g != gen) return@withContext            // a newer message took the box meanwhile
                styling = false
                r.onSuccess {
                    if (it.isBlank()) { failed(who, "empty answer") } else { styled = it; styledBy = writer(who); status = backupNote() }
                }.onFailure { e ->
                    if (e is kotlinx.coroutines.TimeoutCancellationException) failed(who, "no answer in ${STYLE_TIMEOUT_MS / 1000} s")
                    else if (e !is CancellationException) failed(who, (e.message ?: e.javaClass.simpleName).take(80))
                }
            }
        }
    }

    /**
     * The chosen provider failed, has no key or did not answer in time (28.11.2026): the dictation is never lost. The box
     * turns to Original at once (Type puts it in the app) with one small line saying why.
     */
    private fun failed(who: String, why: String) {
        if (tab == STYLE) tab = ORIGINAL
        status = "Style ($who) failed: $why. Original shown."
    }

    /** When Groq answered in place of the Anthropic model (the backup), the box says so. */
    private fun backupNote(): String =
        if (engine != MaReEngine.QWEN && MaReEngine.lastAnswered.startsWith("groq:")) "Anthropic did not answer: Groq wrote it (backup)." else ""

    /** Said to the model with a changed version, so it never takes that version for his own words. */
    const val CHANGED_PREFIX = "A changed version of that message already exists (written by the Style step or after an earlier " +
        "instruction). It is NOT the source: the source is the message in the field above, in his own words. Work from the " +
        "source. Use the changed version only as what he has already seen, and take from it only what the next instruction " +
        "refers to.\nChanged version:\n"

    /**
     * The request of a Reprompt (12.12.2026). Marko: "it reprompts my changed message. No. The whole system must understand
     * the source message, and there is a changed message ... Now the source is lost, because second step is looking in the
     * first step, and is not connected to the source."
     * Until then the instruction was applied to the newest text (New message, else Style), and Original was never sent.
     * Now the SOURCE (Original, his own words) is always the message in the field; the newest changed version goes along,
     * named as a changed version, so every step is tied to the source and nothing drifts from step to step.
     */
    fun repromptMsgs(original: String, styled: String, newMessage: String, instruction: String): List<MaReChat.Msg> {
        val changed = newMessage.ifBlank { styled }.trim()
        val source = original.trim().ifBlank { changed }            // nothing dictated or in the field: the newest text is all there is
        val out = ArrayList<MaReChat.Msg>()
        if (source.isNotBlank()) out.add(MaReChat.Msg(true, MaReSession.FIELD_PREFIX + source))
        if (changed.isNotBlank() && changed != source) out.add(MaReChat.Msg(true, CHANGED_PREFIX + changed))
        out.add(MaReChat.Msg(true, instruction))
        return out
    }

    /** Reprompt: his instruction, worked from the source (rule 32). The answer is ADDED to the thread as the next version
     *  (13.12.2026), every earlier one stays where it is, and the New message tab points at it. */
    fun reprompt(app: Context, instruction: String) {
        val t = instruction.trim()
        if (t.isEmpty() || writing) return
        asked = t; asking = t
        writing = true; status = ""
        val msgs = repromptMsgs(original, styled, newMessage, t)
        val who = MaReEngine.label(engine)
        val g = gen
        MaReHabits.note("reprompt in the box", "${t.length} chars, version ${replies.size + 1}")
        MaReChat.scope.launch {
            val r = runCatching { ask(app, msgs) }
            withContext(Dispatchers.Main) {
                if (g != gen) return@withContext            // a newer message took the box meanwhile
                writing = false; asking = ""
                r.onSuccess {
                    if (it.isBlank()) {
                        if (this@MaStyleBox.instruction.isBlank()) this@MaStyleBox.instruction = t
                        status = "No answer: empty. Your instruction is back in the box."
                    } else {
                        replies.add(Step(t, writer(who), it)); pick = -1; status = backupNote(); tab = NEW
                    }
                }.onFailure { e ->
                    if (e !is CancellationException) {
                        if (this@MaStyleBox.instruction.isBlank()) this@MaStyleBox.instruction = t
                        status = "No answer: " + (e.message ?: e.javaClass.simpleName).take(100)
                    }
                }
            }
        }
    }

    fun pickEngine(app: Context, e: String) {
        if (e == engine) return
        // The model row changes the engine of the language of the dictation in the box, and only that one (TTL1).
        setEngineOf(app, e, lang); engine = e
        // On Style, the other model writes it again; elsewhere the choice waits for the next request.
        if (tab == STYLE && !styling) { styled = ""; style(app) }
    }

    /** Type: the text goes into the field he came from, at the cursor (or over the message RE was opened on). */
    fun type(text: String, which: String = listOf("Original", "Style", "Reprompt", "New message")[tab]): Boolean {
        val t = text.trim()
        if (t.isEmpty() || pkg == null) return false
        MaReHabits.note("typed from the box", "$which, ${t.length} chars")
        MaReResult.acceptFor(t, pkg, fieldId, words = asked, replace = replace)
        deliverSoon(t)
        return true
    }

    /**
     * After Type the box closes and the app behind gets its field back, but the keyboard is not always shown again, so
     * the old wait for the keyboard's next onStartInputView could leave the text waiting until it expired (60 s).
     * Now the text goes in as soon as the IME has the field's connection again (tried for 4 s); if it never does, it is
     * on the clipboard with a note, so a dictation is never lost (28.11.2026).
     */
    private fun deliverSoon(t: String) {
        val app = appCtx ?: return
        MaReChat.scope.launch(Dispatchers.Main) {
            for (wait in listOf(350L, 400L, 600L, 900L, 1750L)) {
                kotlinx.coroutines.delay(wait)
                if (!MaReResult.pending()) return@launch
                dev.patrickgold.florisboard.FlorisImeService.maDeliverReNow()
            }
            kotlinx.coroutines.delay(300)
            if (MaReResult.pending()) {
                val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("TTT", t))
                Toast.makeText(app, "The app did not take the text: it is on the clipboard, paste it.", Toast.LENGTH_LONG).show()
                MaLog.add("box", "type: field not back in 4 s, ${t.length} chars put on the clipboard")
            }
        }
    }

    /** The box was asked to open after a dictation (DictateController checks it really did: [openedAt]). */
    @Volatile var openedAt = 0L
}

class MaStyleBoxActivity : ComponentActivity() {
    private var typed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MaRemoteDb.attach(this)
        MaReChat.ensureMemory()
        MaStyleBox.visible = true
        MaStyleBox.repromptWindowOpened()
        MaStyleBox.openedAt = System.currentTimeMillis()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = MaHost.Bg, surface = MaHost.Bg)) {
                StyleBoxScreen(onType = { text, which -> if (MaStyleBox.type(text, which)) { typed = true; finish() } }, onClose = { finish() })
            }
        }
    }

    override fun onDestroy() {
        MaStyleBox.visible = false
        MaStyleBox.repromptWindowClosed()
        MaReader.stop()
        if (!typed) MaReResult.closedWithoutInsert()
        DictateController.recoverAfterPopup()
        super.onDestroy()
    }
}

/** One row of the thread, top to bottom. */
private sealed class ThreadRow {
    object Original : ThreadRow()
    object Style : ThreadRow()
    class Asked(val text: String) : ThreadRow()
    class Reply(val i: Int) : ThreadRow()
    object Writing : ThreadRow()
}

/**
 * THE BOX AS A THREAD (Marko, 13.12.2026): "I want that this application open, even if it can take the full screen of a
 * phone. For each step, it's like a chat interface, vertically from the top to the bottom ... make an icon at each of
 * these windows ... a T, which means type, and the arrow, so I can type any of them. I can go back and forth with text."
 *
 * Top: the four tab keys of 23.11.2026, now keys that jump to their card (Reprompt goes to the instruction box). Middle:
 * the thread, growing up to the whole screen and scrolling: Original (his balloon, right), Style 1 and every Reprompt
 * answer (left), each instruction as his small balloon above its answer, the newest at the bottom and scrolled into view.
 * Every card: its name and writer, its text (editable by hand), and under it the T-arrow key that types exactly that
 * version into the app. A tap on a card chooses it (green ring) for the Type, Copy keys at the end. Bottom: the
 * instruction box, the model row, the keys (Type / Send, Send Source, Copy, Close), as before.
 */
@Composable
private fun StyleBoxScreen(onType: (String, String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val b = MaStyleBox
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val askFocus = remember { FocusRequester() }
    BackHandler { onClose() }

    fun current(): String = when (b.tab) {
        MaStyleBox.ORIGINAL -> b.original
        MaStyleBox.STYLE -> b.styled
        MaStyleBox.NEW -> b.picked()?.text.orEmpty()
        else -> ""
    }
    fun currentName(): String = when (b.tab) {
        MaStyleBox.ORIGINAL -> "Original"
        MaStyleBox.STYLE -> "Style 1"
        MaStyleBox.NEW -> b.replyName(if (b.pick in b.replies.indices) b.pick else b.replies.lastIndex)
        else -> "Reprompt"
    }
    fun send() {
        val t = b.instruction
        if (t.isBlank() || b.writing) return
        b.instruction = ""
        b.reprompt(app, t)
    }

    val rows = buildList<ThreadRow> {
        add(ThreadRow.Original)
        if (b.hasStyle()) add(ThreadRow.Style)
        b.replies.forEachIndexed { i, s -> add(ThreadRow.Asked(s.asked)); add(ThreadRow.Reply(i)) }
        if (b.writing) { add(ThreadRow.Asked(b.asking)); add(ThreadRow.Writing) }
    }
    fun rowOfReply(i: Int) = (if (b.hasStyle()) 2 else 1) + 2 * i + 1
    // The newest at the bottom, in view: when a version or an instruction is added, the thread follows it. Keyed on the
    // answers too: an answer takes the place of the "is writing" card (same row count, a taller card), and on the
    // emulator (build 734) the new card was left half below the edge when only the row count was watched.
    LaunchedEffect(rows.size, b.replies.size, b.styled.isBlank()) { if (rows.isNotEmpty()) list.animateScrollToItem(rows.lastIndex) }
    fun jump(row: Int) { scope.launch { list.animateScrollToItem(row.coerceIn(0, (rows.size - 1).coerceAtLeast(0))) } }

    Box(modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Box(modifier = Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() })
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(MaHost.Bg)
                .border(1.dp, MaHost.Key, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(top = 6.dp, start = 3.dp, end = 3.dp, bottom = 2.dp),
        ) {
            // ---- the four tabs: each jumps to its card (Reprompt: the instruction box)
            Row(modifier = Modifier.fillMaxWidth()) {
                for ((i, name) in listOf("Original", "Style", "Reprompt", "New message").withIndex()) {
                    val sel = b.tab == i
                    MaHostKey(
                        name, Modifier.weight(if (i == 3) 1.35f else 1f), ring = if (sel) MaHost.RingOn else null, lit = sel,
                        ink = if (sel) MaHost.Ink else MaHost.Muted, fontSize = 13, padH = 2,
                    ) {
                        b.tab = i
                        when (i) {
                            MaStyleBox.ORIGINAL -> jump(0)
                            MaStyleBox.STYLE -> jump(1)
                            MaStyleBox.REPROMPT -> runCatching { askFocus.requestFocus() }
                            else -> { b.pick = -1; if (b.replies.isNotEmpty()) jump(rowOfReply(b.replies.lastIndex)) }
                        }
                    }
                }
            }
            // ---- the thread, top to bottom; as tall as the screen allows, then it scrolls
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 3.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(rows) { _, row ->
                    when (row) {
                        ThreadRow.Original -> VersionCard(
                            name = "Original", by = "", text = b.original, mine = true,
                            chosen = b.tab == MaStyleBox.ORIGINAL, empty = "Nothing was dictated.",
                            onChoose = { b.tab = MaStyleBox.ORIGINAL }, onEdit = { b.original = it },
                            onTypeIt = { onType(b.original, "Original") },
                        )
                        ThreadRow.Style -> VersionCard(
                            name = "Style 1", by = if (b.styling) MaReEngine.label(b.engine) else b.styledBy, text = b.styled, mine = false,
                            chosen = b.tab == MaStyleBox.STYLE,
                            empty = if (b.styling) MaReEngine.label(b.engine) + " is writing…" else "No styled text yet.",
                            onChoose = { b.tab = MaStyleBox.STYLE }, onEdit = { b.styled = it },
                            onTypeIt = { onType(b.styled, "Style 1") },
                        )
                        is ThreadRow.Asked -> AskedBalloon(row.text)
                        is ThreadRow.Reply -> {
                            val s = b.replies.getOrNull(row.i)
                            if (s != null) VersionCard(
                                name = b.replyName(row.i), by = s.by, text = s.text, mine = false,
                                chosen = b.tab == MaStyleBox.NEW && b.picked() === s, empty = "Empty answer.",
                                onChoose = { b.tab = MaStyleBox.NEW; b.pick = row.i }, onEdit = { s.text = it },
                                onTypeIt = { onType(s.text, b.replyName(row.i)) },
                            )
                        }
                        ThreadRow.Writing -> VersionCard(
                            name = b.replyName(b.replies.size), by = MaReEngine.label(b.engine), text = "", mine = false, chosen = false,
                            empty = MaReEngine.label(b.engine) + " is writing…", onChoose = {}, onEdit = {}, onTypeIt = {}, editable = false,
                        )
                    }
                }
            }
            if (b.status.isNotBlank()) Text(b.status, color = MaHost.Muted, fontSize = 13.sp, maxLines = 2, modifier = Modifier.padding(horizontal = 12.dp))
            // ---- the instruction box (Reprompt): always at the bottom of the thread, like a chat's entry box
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp, max = 150.dp).padding(horizontal = 3.dp, vertical = 4.dp)
                    .clip(MaHost.KeyShape).background(MaHost.Key)
                    .border(1.5.dp, if (b.tab == MaStyleBox.REPROMPT) MaHost.RingSwitch else MaHost.Key, MaHost.KeyShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (b.instruction.isEmpty()) Text(
                    if (b.writing) "Writing the new message…" else "Reprompt: what should the new message say, or what should change?",
                    color = MaHost.Muted, fontSize = 17.sp,
                )
                BasicTextField(
                    value = b.instruction, onValueChange = { b.instruction = it },
                    textStyle = TextStyle(color = MaHost.Ink, fontSize = 17.sp), cursorBrush = SolidColor(MaHost.Gold),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(askFocus)
                        .onFocusChanged { if (it.isFocused) b.tab = MaStyleBox.REPROMPT }
                        .verticalScroll(rememberScrollState()),
                )
            }
            // ---- the model row, as in a chat app: one is lit, a tap changes it
            // TTL1 (25.12.2026): the row is the engine of the language of the dictation in the box (HR or ENG, written first);
            // a tap changes that language only.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(MaStyleLang.badge(b.lang), color = MaHost.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp))
                for (e in listOf(MaReEngine.SONNET, MaReEngine.OPUS, MaReEngine.HAIKU, MaReEngine.QWEN)) {
                    val sel = b.engine == e
                    MaHostKey(
                        MaReEngine.label(e), Modifier.weight(1f), ring = if (sel) MaHost.Gold else null, lit = sel,
                        ink = if (sel) MaHost.Gold else MaHost.Muted, fontSize = 13, padH = 2,
                    ) { b.pickEngine(app, e) }
                }
            }
            // ---- the keys at the end
            Row(modifier = Modifier.fillMaxWidth()) {
                if (b.tab == MaStyleBox.REPROMPT) {
                    MaHostKey(
                        "Send", Modifier.weight(2.2f), icon = Icons.AutoMirrored.Filled.Send, ink = MaHost.Gold, ring = MaHost.RingOn,
                        enabled = b.instruction.isNotBlank() && !b.writing, fontSize = 15,
                    ) { send() }
                } else {
                    MaHostKey(
                        "Type", Modifier.weight(2.2f), icon = Icons.Default.Check, ring = MaHost.RingOn,
                        enabled = current().isNotBlank(), fontSize = 15,
                    ) { onType(current(), currentName()) }
                }
                // Send Source (Marko, 12.12.2026: "When this UI open and I don't like what it's there, I can just press a
                // button Send Source"): his own words go into the app from any tab, whatever Style or a reprompt wrote.
                if (b.tab != MaStyleBox.ORIGINAL) {
                    MaHostKey("Send Source", Modifier.weight(1.7f), enabled = b.original.isNotBlank(), fontSize = 12) {
                        b.tab = MaStyleBox.ORIGINAL
                        onType(b.original, "Original (Send Source)")
                    }
                }
                MaHostKey(null, Modifier.weight(0.8f), icon = Icons.Default.ContentCopy, enabled = current().isNotBlank()) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("TTT", current()))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }
                MaHostKey(null, Modifier.weight(0.8f), icon = Icons.Default.Close) { onClose() }
            }
        }
    }
}

/** His instruction in the thread: his small balloon on the right, above the answer it asked for. */
@Composable
private fun AskedBalloon(text: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text, color = MaHost.Sand, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth(0.8f).wrapContentWidth(Alignment.End)
                .clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)).background(MaHost.Mine)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/**
 * One version in the thread: name and writer on top (the name in gold, a number is gold in the host look), the text
 * (his on the right in his balloon, the model's on the left on a key face, in gold as drafts are), and under it the
 * T-arrow key that types this version. A tap on the card chooses it (green ring).
 */
@Composable
private fun VersionCard(
    name: String, by: String, text: String, mine: Boolean, chosen: Boolean, empty: String,
    onChoose: () -> Unit, onEdit: (String) -> Unit, onTypeIt: () -> Unit, editable: Boolean = true,
) {
    val shape = if (mine) RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp) else RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        Column(
            modifier = Modifier.fillMaxWidth(0.94f).clip(shape).background(if (mine) MaHost.Mine else MaHost.Key)
                .border(1.5.dp, if (chosen) MaHost.RingOn else if (mine) MaHost.Mine else MaHost.Key, shape)
                .clickable(onClick = onChoose).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = MaHost.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (by.isNotBlank()) Text("  ·  $by", color = MaHost.Muted, fontSize = 13.sp, maxLines = 1)
            }
            Box(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                if (text.isEmpty()) Text(empty, color = MaHost.Muted, fontSize = 17.sp)
                BasicTextField(
                    value = text, onValueChange = onEdit, readOnly = !editable,
                    textStyle = TextStyle(color = if (mine) MaHost.Ink else MaHost.Gold, fontSize = 17.sp),
                    cursorBrush = SolidColor(MaHost.Gold),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onChoose() },
                )
            }
        }
        if (text.isNotBlank()) {
            MaHostKey(
                null, Modifier.width(76.dp).semantics { contentDescription = "Type $name" }, icon = MaTypeArrowIcon, ring = MaHost.RingOn, ink = MaHost.Ink,
            ) { onTypeIt() }
        }
    }
}

/**
 * The Style badge on the recorder, the status line he always sees while he talks (28.11.2026): which styling this
 * dictation gets. "STYLE" (muted = off), "Sonnet" or "Groq" (gold ring = on). A tap goes OFF -> ANTHROPIC -> GROQ -> OFF.
 */
@Composable
internal fun MaStyleBadge(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // While he reprompts (13.12.2026) the badge says STYLE off and a tap does nothing: his choice comes back on close.
    // TTL1 (Marko, 25.12.2026): the badge is the setting of the language being dictated (H = Croatian, E = English, the
    // language badge beside it on the recorder says which); a tap changes that language only.
    val prefs by dev.patrickgold.florisboard.app.FlorisPreferenceStore
    val code by prefs.dictate.activeInputLanguage.collectAsState()
    val lang = MaStyleLang.lang(code)
    val pv = MaStyleBox.badgeProvider(context, lang)
    val on = pv != MaStyleBox.OFF
    val paused = MaStyleBox.reprompting
    Text(
        // As short as the old "✓ STYLE": the slot under the clock is narrow and "✓ STYLE Groq" was cut to "✓ STYL" on the
        // Pixel (28.11.2026). The gold ring says styling is on, the word says who writes it; muted STYLE = off.
        text = when (pv) {
            // No check mark: "✓ Sonnet" was still cut to "✓ Sonn" on the Pixel (build 713). The gold ring is the "on".
            // The engine in force (13.12.2026: the steps are the engines he ticked): Opus, Sonnet, Haiku or Groq.
            MaStyleBox.OFF -> "STYLE"
            else -> MaReEngine.label(pv)
        },
        color = if (on) MaHost.Gold else MaHost.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
        modifier = modifier.clip(RoundedCornerShape(6.dp))
            .border(1.dp, if (on) MaHost.Gold else MaHost.Muted.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .clickable(enabled = !paused) { MaStyleBox.setProvider(context, MaStyleBox.nextProvider(context, pv, lang), lang) }.padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
