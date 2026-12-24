---
name: ttt
description: TTT, Talk to Type Advanced Keyboard (repo TTT, folder TTT_MINI): Marko's Android dictation keyboard, H/E record keys, engine panel, key picker, benchmark. Use for ANY TTT / keyboard / H key / E key / dictation engine / key import / benchmark task.
---
# TTT skill
1. Read TAKEOVER.md and LESSONS.md in the repo; DEVELOPMENT.md has the build log. Save Marko's request word for word in momentaryupdates.md and push before any code.
2. Build only by GitHub Actions on push to main (release build-NNN Latest); install on the Nothing with `adb install -r`; test the Pixel 7 emulator too. Never uninstall.
3. Keys: only from text files through the one picker ("Import keys from file", "Re-test keys"); no manual fields; never print key values. Files on the phone: /sdcard/Download/API/MacOS.
4. Engines: long press on H or E opens the vertical 13-provider panel; pick closes it. H/E follow the chosen engine (sel_hr/sel_en). AI correction after dictation stays off (maAiCorrectDictation).
5. Accuracy percent per model comes from docs/benchmark-2026-11-09.md method (last 5 HR + 5 EN dictations); state the circularity caveat.
6. Mistakes already made: key fields for manual paste; a picker with OK button; trusting a benchmark against its own references.
7. Vocabulary: "creation" = Croatian, "Vesper" = Whisper.
8. Multi-account keys: numbered Groq-1, Groq-2, Gemini-1 (KeyRing.kt); on 429/quota/401 switch to the next number, return to earlier ones when their rest (00:00 UTC for daily quota) ends; status shows the number. Test by putting an invalid key first.
9. Feature-row width: percent per button (maKeyWidths, MaKeyWidths.kt), default H 40 / F1 20 / E 40, normalised, floor 8%; steppers in Settings > Feature row.
9. Feature-row width: percent per button (MaKeyWidths), H 40 / F1 20 / E 40; labels never cut (stack in two lines). Rotation test: Settings > Feature row > "Test: key 1 fails".
9. Feature-row widths: percent per button (MaKeyWidths.kt, steppers H/F1/E in Settings > Feature row), defaults H 40 / F1 20 / E 40 for rows of four or fewer.
10. Key ring is forward-only: persistent cursor per provider, never back to a lower key, wraps to 1 after the last. H/E label: "Gemini 2/25 45" (name, n/total, minutes left); percent only in panel/pickers.
11. NEVER switch engine/provider/model automatically: same engine, retry every 3 s (10 times), next key of the same provider only on quota/refused, network errors never move the ring; audio kept, Resend from History.
12. Before EVERY TTT upgrade: export the Nothing UI (broadcast dev.ttt.engines.EXPORT_UI, pull ui_config.json), check for secrets, refresh app/src/main/assets/default_config.json (raise version). UI only. RE engine = Anthropic or Groq (switch in Settings and long press on RE).
13. The recorder (dictation not idle) is shown in every view; suggestions only with the letter keys open. Test: collapse the keyboard, press record, screenshot.
14. DESIGN: before any UI work load the ttt-design skill; every new screen, panel, recorder or menu reuses the keyboard's modules (MaHostKey, MaKeyPanel, MaRecorderReadout) and MaHost colours. No title bars, no Material default looks.
15. BEFORE EVERY PUSH, the checklist (the hole Marko found 13.11.2026: rules written but not checked): grep the diff and the touched screens for TextField/OutlinedTextField with key/token/password labels (none allowed), DropdownMenu on the keyboard (none), new hard-coded colours (only MaHost); re-read rules 1-15 against the diff; record the request in momentaryupdates.md, the state in TAKEOVER.md, the mistake in LESSONS.md, the rule here.
16. RE memory lives in Documents/TTTmini/re/ (TAKEOVER, LESSONS, SKILLS, people/, notes/) and is pushed to the private repo RE_MAGIC_DATABASE after every change (MaRemoteDb, token only from a key file).
17. RE engine = Anthropic SONNET ONLY (22.11.2026); Qwen on Groq (own ring re_qwen) only as the fallback when Sonnet fails, same prompt. No choices, no training mode. (Older: Auto/Opus/Sonnet/Qwen, replaced.) Compare them with the adb broadcast dev.ttt.engines.RE_COMPARE (files/re_compare.json).
18. DEBUGGING ON HIS PHONE = SPEAK, TEXT ONLY: every update goes as text to Voice Engine v4 (POST /say on 127.0.0.1:8720 via adb forward; tools/voice/say_on_phone.sh "text"); Voice Engine speaks it through Speechify in Beatrice with subtitles. Never send audio, never a robot voice. adb over Tailscale: tools/voice/adb_tailscale_fwd.py 15555 100.67.149.40 5555, then adb connect 127.0.0.1:15555.
19. REMOTE: tools/ttt_remote.py drives TTT over adb (say, status, type, re, engine, compare, shot, ui, tap, install). Add a command there and in EngineJobs.kt together; answers in files/remote/<id>.json; never a key value.
20. AUTO-ROTATE STAYS OFF on his phone (13.11.2026): never accelerometer_rotation 1 or user-rotation free; rotate by hand with `cmd window user-rotation lock N` only for a test, then lock 0. Voice: only text travels (MANTRA_MANIFEST modules/voice-text-only.md).
21. SHARING THE PHONE (MANTRA_MANIFEST phone-lock.md): `ttt_remote.py lock "what"` before touching the screen, `done` (unlock + his Claude chat in front) as soon as it is not needed, tidy first; after LET ME USE IT never touch it until he says so.
22. THE SOLUTION AT THE NOSE (13.11.2026, MANTRA_MANIFEST solution-at-the-nose.md): a message about a missing key/permission/failed step IS the fix (file picker in Download/Api, the permission request, Retry/Resend). Never send him to Settings. First ask whether the gate is needed at all.
23. FRANKFURT RELAY (14.11.2026): cloud transcription runs on chromium-vm (ttt-relay :8897, vm-chromium ttt-relay/) when FrankfurtRelay.on (default). Same rules there (rule 10/11, copied in ttt_relay.py): change one, change both. Never fall back to direct by itself; FRA chip on the H/E panel = the switch. Keys go there write-only, automatically.
24. MICROPHONE (14.11.2026): every AudioRecord is pinned with setPreferredDevice through audio/MicChoice (RecordingController.start, the one place): the phone's built-in mic by default, a USB camera/sound card/headset never takes the take by itself. The long press of H/E lists the inputs under the FRA header (one setting for all languages); an unplugged choice falls back to the phone and comes back with the device (type + product name). Bluetooth SCO opens only when a BT headset is the choice. The Mac mic (Screen Copy) is decided first and stays separate.
24. RE TAP = POP-UP (15.11.2026): RE opens MaRePopup above the keyboard, an ordinary entry box he taps and types into; keys at the end Accept, Reprompt (same request from scratch, tries kept), Edit, Copy, Speak, Chat, Close. The full chat is the Chat key or the long-press switch. No special interface in the pop-up.
25. LOCAL FIRST (15.11.2026, skill local-first, MANTRA_MANIFEST modules/local-first-free-sdks.md): screen text from accessibility, then ML Kit OCR on the phone (fallback ON by default); models get text only, never pictures; a free on-device kit before any paid model; suggest the next one.
26. RE = REPLY (15.11.2026): the pop-up is a Claude-style chat of the whole RE thread (foldable); the work runs in MaReSession, never in the window: closing it never loses a request, the draft goes into the field by itself (deliverInBackground, never sent). Every use is a line in re/HABITS_LOG.md (MaReHabits); learn keeps notes/usage-habits.md.
27. NO DOWNGRADES (21.11.2026, MANTRA_MANIFEST modules/no-downgrades.md): before redesigning a screen list every action of the old one; keep all, in sight; pin each used feature in scripts/test_host_rules.py "NO DOWNGRADES". A reported downgrade is fixed first.
28. THE BOX (23.11.2026, replaces RE): MaStyleBox. STYLE badge on = a dictation opens the box (Original / Style / Reprompt / New message), Type puts the chosen text in the app; RE key = Reprompt tab. Engine: Sonnet default, Opus / Haiku / Groq by choice (model row, Settings > Auto correction and AI), Groq is the backup. Rules 17, 24, 26 describe what it replaced.
29. ALWAYS BUILD (24.11.2026): after coding, merge to main and push: that is the build (GitHub Actions release). Never ask whether to build or open a pull request.
30. PARAGRAPHS (24.11.2026): one line break between paragraphs (like Ctrl+Enter), never an empty line, in every style/RE output (MaPhoneStyle.singleLineBreaks).
31. STYLING SWITCH + MATRIX (28.11.2026): STYLE = OFF / ANTHROPIC / GROQ, on the recorder badge (tap cycles) and the STYLE row of the H/E panel (MaStyleBox.setProvider); GROQ = RE's Groq ring else TTT's Groq keys; any style failure shows Original, never loses the words. Before calling an engine fix done, run the matrix (tests/matrix/run_matrix.py: synthetic clips through the real transcribe(), both routes, and STYLE_MATRIX) and check WHO answered (answeredBy), not only that text came back. docs/engine-matrix-2026-11-28.md.
33. CHIRP 3 = ONE ACCOUNT BY A SWITCH (23.12.2026): ChirpAccounts.kt, same words and stored names as Vox; locked by default to vox-chirp-2, a refusal is said by name, never another account while locked; accounts outside the list are kept out. Change one app, change both.
## Run log
- 28.11.2026: builds 708-711, engine matrix on the Pixel 7, 9 root causes fixed, STYLING switch; relay v3.
- 14.11.2026: RE language rule (result = language of the message edited, instruction always English; MaReStyle.rule last in every RE prompt, MaLanguage.active()=EN during an instruction) and Marko style guide assets/re_style.md (also RE_MAGIC_DATABASE re_style.md) in every RE prompt; test scripts/test_re_language_style.py.
- 13.11.2026: RE engines Auto/Opus/Sonnet/Qwen, RE Qwen key picker with per-key test, per-key results in the main picker, MaReCompare harness.
- 13.11.2026: RE chat redesigned in the host look (ttt-design skill, MaHost/MaKeyPanel/MaRecorderReadout), per-answer keys, lessons at once, re/ synced to GitHub, token and KLIPY key only from files, CI test_host_rules.py.
- 13.11.2026: build 635 (audio-only history, full-screen History, RE Magic chat with memory, per-person People screen); compiled, not yet installed (no adb in the cloud session, Pixel 7 offline).
- 10.11.2026: shipped default UI, RE Groq switch, Groq small model gpt-oss-20b.
- 10.11.2026: no automatic engine switch, 3 s retries.
- 10.11.2026: forward-only cursor, short H/E label.
- 10.11.2026: width percent per button (build 596).
- 10.11.2026: width percent per button (build 596).
- 10.11.2026: numbered keys with automatic switch (build 592).
- 10.11.2026: builds 577 to 590 (labels, key picker, engine panel, benchmark percent); open: Croatian voice check, history re-transcribe by hand.

- **Pressable controls highlight** on hover/press, nothing else does: MANTRA_MANIFEST modules/workflow-interface.md, "Pressable controls highlight" (Marko 10.11.2026).

**Copyright footer (10.11.2026):** at the very bottom of the app's Settings, one muted centred line "© 2026 Mantra Productions" (MANTRA_MANIFEST modules/copyright-footer.md).
34. GEMINI TRANSCRIBE 1 (25.12.2026): the default engine (google_transcribe), only on keys proven free tier (GeminiFree.kt, adb GEMINI_FREE), always direct, never Frankfurt; no proven key = the phone stays on Chirp 3. Twin of Vox v122: change one, change both.
