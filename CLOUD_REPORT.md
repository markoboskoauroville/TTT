# CLOUD REPORT TTL1: the style (correction) setting is one per language (25.12.2026)

Order: CLOUD_TASK.md (f463f58). Cloud session, no phone, no emulator, no keys.

## BLOCKED / NOT DONE (read first)
- NOTHING WAS SEEN ON A SCREEN. No phone and no emulator in the cloud: every place of step 4 is proven by the unit test, the
  compile and the pinned code checks only. The screen test is at the end of this file, for S (emulator) and for Marko (phones).
- The session was started on the hub repository (claude-code), where CLOUD_TASK.md is not. The order was found in the TTT
  repository (main, f463f58) and done there. Nothing was changed in the hub.
- `./gradlew :app:testDebugUnitTest` with NO filter does not pass, before and after this change alike: 9 tests fail
  (MaFeatureOrderTest 4, MaRepromptTest 5) and then a test worker stops with OutOfMemoryError. Measured on the tree from
  before the change (e9433f8): the same 9, the same stop. None of them is in the CI list, none touches this change. Not
  repaired (outside the order). The task the workflow uses passes (below).

## BUILD
- Commit f205532 on main. The push started run 750 of "Build TTT APK" = release **build-750**, published
  25.12.2026 09:58 UTC, Latest. Both jobs green: unit-tests (with MaStyleLangTest) success, build (Gate G3 scripts, release
  APK, key scan, publish) success. This report is pushed with [skip ci], so 750 stays the build of the change.

## WHAT CHANGED (files)
New
- `app/src/main/kotlin/dev/patrickgold/florisboard/dictate/MaStyleLang.kt`: THE RULE, one module for both languages, plain
  Kotlin (no Android). Per language (hr = the H key, en = the E key): the switch, the engine in force, the ticked engines, the
  badge's steps, and `split`, the one-time copy of the old single setting into both.
- `app/src/test/kotlin/dev/patrickgold/florisboard/dictate/MaStyleLangTest.kt`: 12 tests.

Changed
- `dictate/MaStyleBox.kt`: the store on the phone (file ma_style_box: on_hr, on_en, engine_hr, engine_en, steps_hr, steps_en,
  split). `on`, `setOn`, `ticked`, `setTicked`, `steps`, `provider`, `shownProvider`, `setProvider`, `nextProvider`,
  `badgeProvider`, `setEngineOf` all take the language; left out it is `MaLanguage.dictation()`. The box remembers the language
  of its dictation (`lang`), opens with that language's engine, and its model row changes that language only (the row now starts
  with HR or ENG). The recorder badge reads the language being dictated and a tap changes that language only.
- `dictate/MaReEngine.kt`: `engine(lang)`, `setEngine(context, e, lang)`; the pref `maReEngine` is read only by `oldEngine()`
  for the one-time copy. `Pinned` + `here()`: a request carries its own engine.
- `dictate/MaLanguage.kt`: `dictation()`, the language H or E set last (as `active()` but without "an instruction is English").
- `dictate/DictateController.kt`: `reChatAnthropic` asks `MaReEngine.here()` (one line).
- `FlorisApplication.kt`: `MaStyleBox.attach` right after the settings are loaded = the one-time copy.
- `dictate/ui/MaFeatureRow.kt`: the STYLE row of the H/E long-press panel is "STYLE HR" / "STYLE ENG" and reads and writes the
  language of the key it was opened from. The RE key's panel is titled "re · HR" / "re · ENG" (see RE below).
- `app/settings/dictate/MaAutoScreen.kt`: Auto correction and AI has "AI: Croatian (the H key)" and "AI: English (the E key)",
  each with its switch, its four engines and its "Style badge steps"; "Memory, skill and screen reading" kept, in its own
  group "AI memory". One block of code drawn once per language.
- `app/settings/dictate/MaRowsScreen.kt`: the line "AI engine" names both languages.
- `dictate/engines/EngineMatrix.kt`: the style matrix gives each request its engine and no longer changes his setting.
- `dictate/engines/EngineJobs.kt`, `AndroidManifest.xml`, `tools/ttt_remote.py` (step 6, together): new `style`, `engine`
  takes the language, `box open --lang`, `status` has styleHr / styleEn.
- `scripts/test_host_rules.py`: 11 new checks under NO DOWNGRADES (TTL1). Pins that named the old single calls were moved to
  the per-language calls in `test_dictation_never_lost.py` (8), `test_reprompt_no_style.py` (1), `test_re_training.py` (2),
  `test_host_rules.py` (1).
- `.github/workflows/build-apk.yml`: `--tests '*MaStyleLangTest'` added to the unit test job (CI runs only the tests it lists).
- `momentaryupdates.md` (his words, pushed first: e9433f8), `TAKEOVER.md` (top), `LESSONS.md`, `DEVELOPMENT.md` (end),
  `skills/ttt/SKILL.md` (rule 35 and the run log).

## WHAT THE CODE WAS, MEASURED (S's measurement verified)
- True: `MaStyleBox.provider(c)` was `if (!on(c)) OFF else MaReEngine.engine()`; one pref "on", one "steps", one engine
  (`prefs.dictate.maReEngine`). The H/E panel had its language in hand (`lang`) and did not pass it.
- Readers and writers found by grep and what each means now:
  - H/E panel STYLE row (MaFeatureRow): the panel's key language.
  - Recorder badge (MaStyleBadge): the language being dictated (`activeInputLanguage`).
  - `DictateController.commitOutput` `MaStyleBox.on(context)`: the language of the take (H or E set it; line unchanged).
  - Settings (MaAutoScreen): both, each named.
  - The box (open, model row, Style and Reprompt requests): the language of the dictation in the box.
  - RE key panel and letter (MaFeatureRow), RE chat (MaReChatActivity), the old spoken-instruction path and
    `requestRewordRawDirect` (DictateController), MaRowsScreen, EngineJobs: see RE below.
  - EngineMatrix: no longer writes the setting.
- How the app knows the language of a dictation: the H and E keys call `MaLanguage.set(context, language)` before the
  recording starts (MaFeatureRow, onClick of the record key); the pref `dictate.activeInputLanguage` is that language until
  the next key. `EngineStore.slotKey` ("sel_hr" / "sel_en") keeps the transcription engine per language the same way.

## RE / REPROMPT (what I did and why)
- The box opened by the RE key (Reprompt tab): its language is the one the language badge shows at that moment; its requests
  and its model row use and change that language's engine. Why: the order says the model row changes "the language of the
  dictation in the box", and from the RE key there is no dictation, so the language in force on the keys is the only one known.
  The language of the TEXT in the field is not read for this.
- RE outside the box (RE chat, RE pop-up, the adb `re` command, "Speak an instruction"): `MaReEngine.engine()` = the engine
  of the language the dictation keys are on. The RE key's long-press panel says which in its title and changes only that one.
  Why not a third, separate RE engine: he asked for two settings, and a third engine nobody sees a language for would be the
  same confusion again.
- KNOWN CONSEQUENCE: "Speak an instruction" (RE long press) sets the language to English first, as it did before, so a spoken
  instruction always runs on the ENGLISH engine, and the language badge stays ENG after it (old behaviour, not changed).
- A request already running keeps its engine: the box puts it in the request (`MaReEngine.Pinned`), so pressing the other
  language's key while Style is being written cannot change who writes it (rule 11).

## TESTS AND THEIR OUTPUT
1. RED first (step 2), before `MaStyleLang` existed: `./gradlew :app:testDebugUnitTest --tests '*MaStyleLangTest'`
   `e: .../MaStyleLangTest.kt:35:22 Unresolved reference 'MaStyleLang'.` ... `Execution failed for task ':app:compileDebugUnitTestKotlin'` `BUILD FAILED in 2m 47s` (the app itself compiled).
2. GREEN (step 3): the same command, `BUILD SUCCESSFUL in 1m 20s`,
   `testsuite name="dev.patrickgold.florisboard.dictate.MaStyleLangTest" tests="12" skipped="0" failures="0" errors="0"`.
   What the 12 prove: English to Opus leaves Croatian; Croatian to Sonnet leaves English; Croatian OFF + English Opus holds;
   Croatian Sonnet + English OFF holds; switch and engine are separate per language; ticked engines per language; the badge
   steps through its own language's ticks; the old single setting is copied to both; the copy happens once only; old engine
   names (anthropic, groq) read as before; any code that is not English is Croatian; the names equal MaReEngine's.
3. The task the workflow uses, with the new test added:
   `./gradlew :app:testDebugUnitTest --tests '*EngineLogicTest' --tests '*LiveAssemblyTest' --tests '*ChirpKeysTest' --tests '*TakeCutTest' --tests '*TakeSendTest' --tests '*UpdateRuleTest' --tests '*MaStyleLangTest' --no-daemon`
   `BUILD SUCCESSFUL in 33s`: UpdateRuleTest 8, MaStyleLangTest 12, TakeCutTest 10, ChirpKeysTest 10, EngineLogicTest 18,
   LiveAssemblyTest 11, TakeSendTest 14 = 83 tests, 0 failures, 0 errors. `:app:compileDebugKotlin` passed (the app compiles).
   The release APK itself (NDK part) was not built in the cloud; CI built it (run 750, green).
4. Every script test of the repository (the loop of Gate G3), old tree against new tree: 83 scripts + verify.py, every
   one passes on both. Lines that differ:
   `test_host_rules.py: host rules, test 1: 96 checks, 0 failed` -> `107 checks, 0 failed (35 text fields examined)`;
   `verify.py: checked 10 file(s) — nothing to report`; two tests count one or two more checks because of the new files.
   The new test_host_rules.py run on the OLD tree stops (MaStyleLang.kt missing): red there.
5. Rule 15 on the diff: no TextField / OutlinedTextField, no DropdownMenu, no TopAppBar, no new `Color(0x...)` in the added
   lines (grep of the + lines: 0); no key, token or password in the diff; no new screen and no title bar; rules 1 to 35 read
   against the diff. `python3 -m py_compile tools/ttt_remote.py` ok.

How the cloud ran Gradle (nothing of it is in the repository): Android SDK command line tools, platform 36, build-tools
36.0.0 and NDK 29 downloaded into the session; `tools/fetch-sherpa-onnx.sh` and `tools/fetch-llama-cpp.sh` as CI does; Maven
Central answered HTTP 429 to the cloud machine, so a Gradle init script in ~/.gradle/init.d put Google's mirror of Maven
Central first.

## WHAT COULD NOT BE TESTED WITHOUT A PHONE (exactly)
1. The one-time copy on a real install from before (build 749 with his real setting, then 750): that both languages show
   what the single setting was, and the log line "style per language: the old setting ... copied to Croatian and English".
2. The long-press panel of H and of E: that the row reads "STYLE HR" / "STYLE ENG", the right chip is lit, a tap lights it
   at once, and the label is not cut at the panel's width.
3. The recorder badge: that it changes when he goes from H to E (it follows the language pref through Compose) and that a tap
   changes only the language being dictated.
4. Settings > Auto correction and AI: the two blocks on the screen, their length (the screen is about twice as long), the
   tick marks.
5. The box: the HR / ENG label at the start of the model row (width on the Nothing and the Pixel), and that Style is really
   written by the engine of the dictation's language (`answeredBy`).
6. A real dictation with H and with E end to end (Croatian OFF: typed at once; English Opus: the box opens, Opus writes).
7. The adb commands `style`, `engine`, `box open --lang`, `status` (styleHr, styleEn) against a running app.
8. That the release APK build-750 installs and starts (it was built and published by CI, not installed anywhere).

## THE TEST FOR S (emulator Pixel 7) AND FOR MARKO (phones), STEP BY STEP
Prepare (S): the emulator has a build from before (749 or older) with styling in a known state, for example ON with Sonnet.
`python3 tools/ttt_remote.py install 750` (adb install -r, never uninstall).
1. THE COPY: `python3 tools/ttt_remote.py style` -> `hr` and `en` both show the old setting (style "sonnet", on true, the same
   ticked list). `python3 tools/ttt_remote.py log | grep "style per language"` shows the copy line once. Force-stop, start
   again: no second copy line.
2. E ONLY: open a text field, long press **E** -> the row reads "STYLE ENG". Tap OPUS. Close. Long press **H** -> the row
   reads "STYLE HR" and still shows what it had (Sonnet in the example), NOT Opus. `ttt_remote.py style` -> en "opus", hr
   "sonnet". This is his sentence: "switch to Opus, Opus is on for both languages" must no longer happen.
3. H ONLY: long press H -> tap OFF. Long press E -> still OPUS. `style` -> hr "off", en "opus".
4. THE BADGE: press H (recording, HR badge): the style badge reads muted "STYLE" (off). Stop. Press E (ENG badge): the
   style badge reads "Opus" with the gold ring. While on E tap the badge once: it steps through English's ticked engines only;
   `style` shows hr unchanged.
5. A DICTATION: with hr OFF and en OPUS, dictate one Croatian sentence with H -> typed straight into the field, no box.
   Dictate one English sentence with E -> the box opens, the model row starts with "ENG", Opus is lit, the Style card is
   written by Opus (`ttt_remote.py box state` -> the writer). Without a microphone: `ttt_remote.py box open "this is a
   test" --lang en` then `box state`.
6. THE OTHER WAY ROUND: `ttt_remote.py style hr sonnet`, `ttt_remote.py style en off`. H dictation -> box, row starts "HR",
   Sonnet lit and writes; E dictation -> typed at once.
7. THE MODEL ROW: in a box opened from an E dictation tap Haiku. Close. `style` -> en engine "haiku", hr engine unchanged.
8. SETTINGS: Settings > Auto correction and AI -> "AI: Croatian (the H key)" and "AI: English (the E key)", each with its
   switch, four engines and "Style badge steps: ...". Tick Groq under English steps only -> long press E shows a GROQ chip,
   long press H does not.
9. THE RE KEY: long press RE -> the panel title is "re · HR" or "re · ENG" (the language badge), the lit engine is that
   language's; picking one changes only that language (`style`).
10. NOTHING LOST (rule 27): the STYLE row still has OFF and every ticked engine; the badge still pauses to "STYLE" while the
    box / reprompt window is open and comes back after; Type, Send, Copy, the four tabs and the model row are all in the box.
Marko on the phones: steps 2, 3, 4, 5, 6 and 8 by hand on the Nothing and the Pixel (install 750, never uninstall).

## STOPPED after step 8, as ordered. No other feature, no refactor outside the steps.
