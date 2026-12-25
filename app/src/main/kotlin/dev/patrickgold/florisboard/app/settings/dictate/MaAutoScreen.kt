/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.app.settings.dictate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import kotlinx.coroutines.launch

/**
 * AUTO CORRECTIONS: EVERY AUTOMATIC CHANGE TO TEXT, ONE SWITCH EACH.
 *
 * Marko, 9.11.2026, after typing AT2020 on Amazon and the keyboard eating a 2: "I want no automatic
 * replacement of anything. If there is auto replacement there must be a special item in the menu ...
 * put them under that menu, so I can quickly disable or enable them." The toolbar's AUTO key and
 * Settings, AUTO corrections both open this screen.
 *
 * The rule (TAKEOVER, LESSONS): nothing in this app changes text he typed unless its switch is on
 * here. Every new automatic behaviour gets a switch on this screen, off by default, in the same commit.
 * Typing and dictation ones are all off on a fresh install and were switched off once on every existing
 * one (DictateLegacyMigrator.applyAutoOffV1IfNeeded, V2 for dictation).
 */
@Composable
fun MaAutoScreen() = FlorisScreen {
    title = "Auto correction and AI"

    content {
        val prefs by FlorisPreferenceStore
        val scope = rememberCoroutineScope()

        // AI: THE TWO OPTIONS (Marko, 23.11.2026: "there is only two options we need to have ... auto correction and AI ... I can
        // choose which engine I'm using"). The Style badge and the engine; the same two are on the recorder and in the box.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        // TTL1 (Marko, 25.12.2026): "TTT must have settings for Opus correction, or any other model that corrects the text
        // automatically, styling and grammar, separately for Croatian and English." Everything the one setting had is here
        // twice, Croatian first: the switch, the engine and the badge's steps. One block of code, drawn once per language.
        val nav = dev.patrickgold.florisboard.app.LocalNavController.current
        for (lang in dev.patrickgold.florisboard.dictate.MaStyleLang.LANGS) {
            val langName = dev.patrickgold.florisboard.dictate.MaStyleLang.name(lang)
            val key = if (lang == dev.patrickgold.florisboard.dictate.MaStyleLang.EN) "E" else "H"
            var styleOn by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(dev.patrickgold.florisboard.dictate.MaStyleBox.on(ctx, lang)) }
            var engine by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(dev.patrickgold.florisboard.dictate.MaReEngine.engine(lang)) }
            PreferenceGroup(title = "AI: $langName (the $key key)") {
                Preference(
                    title = (if (styleOn) "\u2713 " else "") + "$langName: style box after dictation: " + (if (styleOn) "on" else "off"),
                    summary = "On: a $langName dictation opens a box with Original and Style (your writing style); Type puts the one you choose into the app. " +
                        "Reprompt and New message are in the same box (the RE key opens it). Off: $langName dictation is typed at once. " +
                        "The STYLE badge on the recorder is this same switch while you dictate $langName.",
                    onClick = { styleOn = !styleOn; dev.patrickgold.florisboard.dictate.MaStyleBox.setOn(ctx, styleOn, lang) },
                )
                for (e in listOf("sonnet", "opus", "haiku", "qwen")) {
                    Preference(
                        title = (if (engine == e) "\u25cf " else "\u25cb ") + "$langName: " + dev.patrickgold.florisboard.dictate.MaReEngine.label(e) +
                            (if (e == "sonnet") " (default)" else ""),
                        summary = when (e) {
                            "qwen" -> "Groq. Also the backup: it answers whenever the Anthropic model does not."
                            "opus" -> "Anthropic, the strongest, slower and dearer."
                            "haiku" -> "Anthropic, the fastest and cheapest."
                            else -> "Anthropic. The engine for style, reprompt and what the keyboard learns."
                        },
                        onClick = { engine = e; dev.patrickgold.florisboard.dictate.MaReEngine.setEngine(ctx, e, lang) },
                    )
                }
            }
            // THE BADGE'S STEPS (Marko, 13.12.2026): "in settings, I can select multiple options and then I circle through
            // options". Every ticked engine is one step of the STYLE badge after OFF; Opus is ticked by default.
            var ticked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(dev.patrickgold.florisboard.dictate.MaStyleBox.ticked(ctx, lang)) }
            PreferenceGroup(title = "Style badge steps: $langName") {
                for (e in dev.patrickgold.florisboard.dictate.MaStyleBox.ENGINES) {
                    val isOn = e in ticked
                    Preference(
                        title = (if (isOn) "\u2611 " else "\u2610 ") + "$langName: " + dev.patrickgold.florisboard.dictate.MaReEngine.label(e),
                        summary = if (isOn) "A tap on the STYLE badge while you dictate $langName goes through it: OFF, then " +
                            ticked.joinToString(", ") { dev.patrickgold.florisboard.dictate.MaReEngine.label(it) } + ", then OFF again."
                            else "Not a step of the STYLE badge in $langName. Tick it to add it.",
                        onClick = {
                            if (!dev.patrickgold.florisboard.dictate.MaStyleBox.setTicked(ctx, e, !isOn, lang)) {
                                android.widget.Toast.makeText(ctx, "At least one engine stays ticked.", android.widget.Toast.LENGTH_SHORT).show()
                            }
                            ticked = dev.patrickgold.florisboard.dictate.MaStyleBox.ticked(ctx, lang)
                        },
                    )
                }
            }
        }
        PreferenceGroup(title = "AI memory") {
            Preference(
                title = "Memory, skill and screen reading",
                summary = "What the AI learned about your writing, the Groq key for it, and the Read screen switches (the former RE Magic page).",
                onClick = { nav.navigate(dev.patrickgold.florisboard.app.Routes.Settings.MaRe) },
            )
        }

        Preference(
            title = "Switch every typing correction off",
            summary = "One press: the four switches under While you type go off.",
            onClick = {
                scope.launch {
                    prefs.suggestion.autoCorrect.set(false)
                    prefs.correction.autoCapitalization.set(false)
                    prefs.correction.autoSpacePunctuation.set(false)
                    prefs.correction.doubleSpacePeriod.set(false)
                }
            },
        )

        PreferenceGroup(title = "While you type") {
            SwitchPreference(
                prefs.suggestion.autoCorrect,
                title = "Auto-correct words",
                summary = "Replaces a word that looks like a typo when you press space or a mark. Never touches a word with a digit in it.",
            )
            SwitchPreference(
                prefs.correction.autoCapitalization,
                title = "Auto-capitalise",
                summary = "Starts a sentence with a capital letter by itself.",
            )
            SwitchPreference(
                prefs.correction.autoSpacePunctuation,
                title = "Auto-space around punctuation",
                summary = "Adds a space after a full stop or comma and removes the one before it.",
            )
            SwitchPreference(
                prefs.correction.doubleSpacePeriod,
                title = "Double space makes a full stop",
                summary = "Two taps on space become a full stop and a space.",
            )
        }

        PreferenceGroup(title = "On dictation") {
            SwitchPreference(
                prefs.dictate.maMicPhoneOnly,
                title = "Microphone: Phone only",
                summary = "Off = Auto: the Mac's microphone when Screen Copy Mantra links it (the key shows MAC MIC), else the phone's. On = always the phone's.",
            )
            SwitchPreference(
                prefs.dictate.maSpokenFixups,
                title = "Spoken fix-ups",
                summary = "Croatian letters and spelling, your name with a k, a dictated e-mail address or time put together.",
            )
            SwitchPreference(
                prefs.dictate.maTextReplacements,
                title = "Text replacements list",
                summary = "Your find-and-replace list (Custom mappings) applied to every dictation.",
            )
            SwitchPreference(
                prefs.dictate.maCorrectionsEnabled,
                title = "Learned corrections",
                summary = "Words you fixed twice in a dictation are fixed for you from then on.",
            )
            SwitchPreference(
                prefs.dictate.maAiCorrectDictation,
                title = "Correct Croatian dictation with AI",
                summary = "Off: after transcription no model is called, no tokens are spent. On: the passes below may run.",
            )
            SwitchPreference(
                prefs.dictate.maPhoneStyleEnabled,
                title = "Phone style rewrite",
                summary = "An AI pass that rewrites a longer dictation the way you write on the phone.",
            )
            SwitchPreference(
                prefs.dictate.maSpellcheckEnabled,
                title = "AI spell check (Croatian)",
                summary = "An AI pass that repairs invented Croatian words in a dictation.",
            )
            SwitchPreference(
                prefs.dictate.autoFormattingEnabled,
                title = "Spoken formatting to Markdown",
                summary = "Turns spoken cues such as \"new paragraph\" into Markdown on every transcript.",
            )
            SwitchPreference(
                prefs.dictate.autoEnter,
                title = "Press Enter after a dictation",
                summary = "Sends the field's action key right after the text is written.",
            )
        }
    }
}
