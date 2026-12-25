# CLOUD TASK TTL1: the correction (styling) setting is separate for Croatian and English (25.12.2026)

Order from the strategy tab S2 on the Mac. You are a cloud session: you have this repository and no Mac, no phone, no keys.

## HIS WORDS (Marko, 25.12.2026 about 10:15, word for word; save them in momentaryupdates.md first, skill rule 1)
"And please update my TTT. You can do it from the cloud, get the cloud session running.
TTT must have settings for Opus correction, or any other model that corrects the text automatically, styling and grammar,
separately for Croatian and English.
Now when I long press the action button in my keyboard called E and switch to Opus, Opus is on for both languages.
This is not the way I want it to work."

## WHAT S READS IN IT (not his words)
- The automatic correction after a dictation (the STYLE step: off, or on with an engine: Opus, Sonnet, Haiku, Groq) is ONE
  setting today, shared by both languages. It becomes TWO: one for Croatian (the H key) and one for English (the E key).
- A change made from the long press of E changes ONLY English. A change made from the long press of H changes ONLY Croatian.
- A dictation started with H is corrected by the Croatian setting; one started with E by the English setting.
  Example that must work: Croatian OFF, English Opus. And: Croatian Sonnet, English OFF.
- Everything the single setting has today exists per language: off / on, the engine in force, and the ticked engines the
  badge steps through. Nothing of today's screens is lost (skill rule 27, NO DOWNGRADES).
- Wherever the setting is shown or changed, it is clear WHICH language it is for: the STYLE row in the H/E long-press panel
  (the panel opened from H shows and changes Croatian, from E English), the badge on the recorder (shows the setting of the
  language being dictated, a tap changes that language only), Settings > Auto correction and AI (Croatian and English,
  each with its own choice), the model row in the box (changes the language of the dictation in the box).
- An install from before: at the first start the old single setting is copied to BOTH languages, so nothing changes until
  he changes one. Once only.

## WHAT S MEASURED IN THE CODE (25.12, commit d418042b; verify, do not trust)
- `app/src/main/kotlin/dev/patrickgold/florisboard/dictate/MaStyleBox.kt`: `provider(c)` is `if (!on(c)) OFF else MaReEngine.engine()`;
  `setProvider`, `nextProvider`, `badgeProvider`, `shownProvider`, the ticked engines and the pref "on" are all single.
- `MaReEngine.kt` (same package tree; find it): `engine()` reads ONE pref `prefs.dictate.maReEngine`, `setEngine` writes it.
- The other places that read or write the setting are NOT listed here on purpose: find every one with grep
  (`MaStyleBox.provider`, `setProvider`, `nextProvider`, `badgeProvider`, `shownProvider`, `MaReEngine.engine`, `setEngine`,
  `maReEngine`, the ticked-engines pref) and decide for each which language it means. The RE / Reprompt use of the engine
  that is not a dictation correction: say in the report what you did with it and why.
- How the app knows the language of a dictation (H or E): find it (`sel_hr`, `sel_en`, `MaLanguage`), do not guess.

## STEPS (each with its test; red first, then green)
1. Read TAKEOVER.md, LESSONS.md, skills/ttt/SKILL.md (all rules; rule 14: load the ttt-design skill before any UI; rule 15: the
   checklist before every push) and scripts/test_host_rules.py. Save his words in momentaryupdates.md, commit, push.
2. Write the failing test first: a unit test (beside `app/src/test/.../EngineLogicTest.kt`, or a scripts/ test in the style of
   the existing ones) that proves: setting English to Opus leaves Croatian as it was; setting Croatian leaves English;
   OFF in one language and on in the other holds; the ticked engines are per language; the one-time copy of the old single
   setting into both languages. Run it red.
3. Make the setting per language in the data layer (one module, both languages through it, no copy of the code per language).
   Test of step 2 green.
4. The four places it is shown and changed (panel STYLE row, recorder badge, Settings, the box's model row), each bound to the
   right language, reusing MaHostKey / MaKeyPanel / MaRecorderReadout and MaHost colours. No new screen, no title bars.
5. Pin it in scripts/test_host_rules.py under NO DOWNGRADES. Run every test of the repository that runs without a device.
   `./gradlew :app:testDebugUnitTest` (or the task the workflows use) must pass, and the app must compile.
6. Refresh the adb remote if it has a style command (tools/ttt_remote.py and EngineJobs.kt together, rule 19): the command
   takes the language.
7. Rule 15 checklist on the diff. TAKEOVER.md, LESSONS.md, DEVELOPMENT.md, skills/ttt/SKILL.md (a new rule 35 with the date)
   updated. Commit to main and push (one branch: main; the push starts the build the repository has today).
8. Write CLOUD_REPORT.md at the root: what changed (files), the tests and their output, the build number the push produced
   if you can read it, what you could NOT test without a phone (list it exactly), and the test S must run on the emulator
   and he on the phones, step by step.

## RULES
- Nothing is deployed anywhere but this repository's main. No key or password printed or committed.
- Never switch engine, provider or model automatically (skill rule 11). The dictation is never lost (rules 31, 32).
- Blocked: write it at the top of CLOUD_REPORT.md and go on with what does not depend on it. Ask nobody.
- STOP after step 8. No other feature, no refactor outside what the steps need.
