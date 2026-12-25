# TTT lessons

- 10.11.2026 Keys only from text files: one picker, detect provider by shape, test with a free auth call, keep only the working keys. No manual key fields (they invite pasting keys into the chat).
- 10.11.2026 A benchmark whose references come from one engine is circular: say so next to the number (Groq 100/99).
- 10.11.2026 A long-press model picker closes on the pick; no OK button.
- 10.11.2026 Every H/E key follows the chosen engine of its language; old NET/LOCAL kinds must not keep their own engine.
- 10.11.2026 Dictation corrections: "creation" means Croatian, "Vesper" means Whisper (Marko's dictation).
- 10.11.2026 Cloudflare: an account-level user token is not enough; a token scoped "Workers AI" with the account id works (Workers AI 200). Workers AI is separate from Pages.
- Never uninstall the keyboard on his phone; always adb install -r.
- 10.11.2026 Multi-account keys are numbered by file order and shown as number only (Groq-2), never the value; rest until 00:00 UTC for daily quotas so the earlier number returns after reset. A test with an invalid first key proves the switch without spending quota.
- 10.11.2026 Feature-row buttons carry a width percent (relative weights, normalised, floor share); Marko: bigger H and E, smaller F1. Several pushes in a row queue builds: the Latest release is whichever run finishes last, so check targetCommit and versionCode of the one installed.
- 10.11.2026 Width percent per feature-row button is relative (normalised to 100) with a floor share; a long label stacks in two lines instead of shrinking to nothing. A switch that simulates a failure (Test: key 1 fails) is how rotation is tested without spending quota.
- 10.11.2026 Feature-row width is a percent per button, normalised; defaults only for rows of four or fewer so a ten-key row is not wrecked. A key tester drops invalid keys at import, so a rotation test needs a key that dies after import (or an engine test hook).
- 10.11.2026 Engine label next to H/E: target the letter's size (17 sp), shrink step by step by real text measurement (TextMeasurer), two lines only below 9 sp, never cut (build 604).
- 10.11.2026 Never look back: a key ring has a persistent forward-only cursor; an exhausted key moves it on and it stays, wrapping to key 1 only after the last. "Start at the lowest key not resting" retried exhausted keys and was wrong.
- 10.11.2026 H/E button text is name + n/total + minutes only; percentages live in the panel and model picker.
- 10.11.2026 A setting nobody finds does not exist: width belongs next to each button in the editor ("Fit" or percent), not in three steppers above the list. One source of truth for the active key: label and request read the same cursor, and a log line "key n/N used" lets adb prove it. Test hooks are removed after the test, not hidden.
- 10.11.2026 Never switch engine, provider or model automatically (Marko: "the whole engine fell back, I don't want that"): retry the same engine every 3 s up to 10 times, move only between keys of the same provider, and only on quota/refused, never on network errors. The cross-engine chain was the wrong default.
- 10.11.2026 Hard-coded model ids die (llama-3.1-8b-instant retired 16.8.2026): check them against the live list at every upgrade and say "model retired" out loud. Before every upgrade export the Nothing UI and refresh default_config.json.
- 10.11.2026 Hiding one thing must not hide its neighbour: the recorder shares the Smartbar strip with the suggestions; gate the strip on "keys open OR dictation busy", and test collapsed + record before calling it done.
- 13.11.2026 A cancel is not a delete: a cancelled dictation keeps its audio in the history as "audio only" until he clears the history. Only an explicit Clear or a per-entry delete removes audio.
- 13.11.2026 RE's memory lives in files the AI writes itself (TAKEOVER, LESSONS, SKILLS in Documents/TTTmini/re/); clearing the chat keeps them and a new chat reads only them.
- 13.11.2026 Per-person memory survives clearing the chat; only the People screen deletes a person.
- 13.11.2026 A rule only in a skill file is forgotten; a rule in CI is kept. Key/token fields, Material defaults and own colours in new screens now fail scripts/test_host_rules.py. A test that enforced a paste box (test_remote_db) was itself wrong and was turned around.
- 13.11.2026 New screens copy the host, not another app: no title bar, no blue/purple/gradients, the keyboard's own key, panel and recorder (ttt-design skill). Build 635's Messenger-blue RE chat was rejected.
- 13.11.2026 RE learns at the moment of the cue (Wrong, a correcting reply, an Edit), not only at Clear, and every memory change is pushed to GitHub.
- 13.11.2026 Read his other repos before building an engine: groq_ai_studio already measured Qwen on Groq (qwen3.8-27b stronger and cheaper than 3.6, no OpenAI models, strip <think>, give an output cap, examples beat rules) and MANTRA_ROUTER already defines Auto (Haiku judges, unsure = the higher model).
- 13.11.2026 A key picker says per key whether it works, at the moment of picking; counts alone are not enough. A feature with its own key (RE's Qwen) gets its own ring and its own picker.
- 13.11.2026 RE's GitHub access is a tool loop in text (<github_search>, <github_read>), so Anthropic and Qwen use it alike; read only, max 4 looks, the answer names its source.
- 13.11.2026 A debug broadcast that works for minutes must not hold goAsync: it froze TTT (ANR) during the RE comparison. Long jobs run in their own scope.
- 13.11.2026 A full-screen TTT window must be opaque (FlorisAppTheme) with stateAlwaysHidden, or the keyboard of the app behind stays on top of it.
- 13.11.2026 A bookmark must be read before anything that can write it: NavController calls a new OnDestinationChangedListener at once with the current (start) destination, which overwrote the settings bookmark with the home on every fresh start.
- 13.11.2026 Under the lock every input goes through ttt_remote.py (tap/swipe/key/text pass the lock first). A raw adb swipe under the lock released it (or met his tap): the lock went to overridden mid-test.
- 14.11.2026 RE followed the language of the INSTRUCTION: he speaks English to RE always, so a Croatian message came back English (or his English wrapper dragged it). The result language is the language of the message being edited, named last in the prompt; the badge must not tag a spoken instruction Croatian (MaLanguage.active() = EN during an RE instruction). A style that is only in a skill is not enough: ship it as a file in every RE prompt and tell RE never to ask.
- 14.11.2026 A second audio source must feed the SAME pipeline (file, peak, sink), not a copy of it; the take-ending callback must hop to the main thread, or stop() joins the capture thread from itself. The handshake has a hard 300 ms ceiling so a missing Mac never delays the phone mic.
- 14.11.2026 The 300 ms handshake ceiling was too tight: adb reverse carries the answer over the phone's adb route, and on Tailscale through a DERP relay (Nothing on mobile data) that is two round trips of 80-120 ms plus the adb hop. Screen Copy logged "connected ... disconnected after 0 bytes" for every H press. A missing link is refused at connect (no reverse = nothing listens), so the answer may wait 1.5 s without delaying the phone mic in the normal case.
- 14.11.2026 The Mac mic link was asked on EVERY press, so Marko's own dictation on the Pixel glass recorded the Mac. Who pressed is in the MotionEvent: a finger comes from the real touchscreen InputDevice (id > 0, not virtual); scrcpy and adb input inject with device id -1 ("Virtual", isVirtual true). Unknown source = phone mic.
- 14.11.2026 An AudioRecord without setPreferredDevice follows Android's input routing, and a USB audio device (Marko's Sony camera) outranks the built-in mic: TTT recorded silence from the camera. Pin the device on every AudioRecord (MicChoice), check getRoutedDevice() once frames flow and log it ([mic] in the TTT log).
- 14.11.2026 The chain_on gate hid Frankfurt: the Frankfurt branch lived inside EngineChain.dictate, which ran only when chain_on was true (and returned null when the key's engine was not "usable" on the phone). The Pixel's old UI config had chain_on false, so build 684 went the old direct path and Frankfurt never got a job. A switch that must win (FRA) is decided first, at the decision point, not inside an optional branch; the decision is logged (TTT-FRA).


## 24.11.2026: coded but not built, and asked whether to build
A fix pushed to a side branch is not delivered; Marko had to ask. After code: merge to main and push, that is the build. Never ask. Also: a style rule in a prompt ("then a blank line") is followed literally; enforce layout in code.

## 15.11.2026: setPreferredDevice returning true is not proof
It returned true while the take still went to the USB camera (another app already held that input open). Always read `routedDevice` back and log it; retry with a different audio source; show the real route to Marko.

## 28.11.2026: measure the real path with a known voice before guessing
- A synthetic-voice matrix through the keyboard's own transcribe() found in an hour what months of "sometimes it fails" did not: another engine answering silently, "Groq" being Sonnet, Android answering "" as success. Test the path the user takes, not an engine in isolation, and record WHO answered, not only whether text came back.
- "Success" with the wrong engine or an empty string is the worst failure: it looks like it worked. An empty answer to speech is an error; the answering engine is logged and checked.
- The phone's environment is part of the bug: Tailscale disabled (Frankfurt unreachable), Background data off (no internet when the keyboard hides on a metered network), a cached process frozen. Read `dumpsys netpolicy` / `package` before blaming code, and say the cause in the status line.
- A whole-request deadline must cover the upload; size it by audio length (1 s per audio second), not only by processing.
- Two devices writing one key store with "replace" wipe each other; copy additively and resend when the store says it has nothing.
- RE's Groq ring is preferred, but STYLE: GROQ falls back to TTT's own Groq keys (Marko asked for a simple switch that works; 13.11 rule "RE never uses TTT's Groq keys" relaxed for that case only).

## 8.12.2026: a spinner that never ends, and nothing working behind it
- Read the phone before the code: `dev.ttt.remote.STATUS` (state), `dev.ttt.remote.LOG` (the last line each take reached), `adb bugreport` (the thread stacks of a release build, no root needed), then one small probe over adb that does the suspected step alone. The probe (`RE_ENGINE`, one `prefs.set`) answered JobCancellationException in three seconds; reading 5000 lines of the controller had not.
- `catch (c: CancellationException) { throw c }` is only right when the job itself was cancelled. A CancellationException thrown by something inside a live job (a cancelled channel, a dead worker, an escaped timeout) is a failure: check `coroutineContext[Job]?.isCancelled`, keep the audio, say it.
- A status line that is not cleared at the start of a take shows the last take's "done" over a take that never got that far, and under one that died after it. Do not read it as proof of where this take is.
- A library worker that answers through a channel the caller owns can be killed by the caller's cancellation. Wait for it in NonCancellable.



## 12.12.2026: a chain of rewrites must stay tied to the source
Marko: "the source is lost, because second step is looking in the first step, and is not connected to the source." A second step (Reprompt) that takes the first step's output (Style) as its input loses his own words. Every step of a rewrite chain gets the SOURCE as its subject and the earlier result only as a named reference. Any new step added to the box follows `repromptMsgs`.

## 12.12.2026: two pushes a minute apart, the older build took "Latest"
The request commit (9a126cb0, build 731) and the fix (99668eb6, build 732) were pushed 51 s apart. Both workflows ran; 731 finished
last and was marked Latest, so the phone's update would have offered the build WITHOUT the fix. Corrected by hand
(`gh release edit build-732 --latest`). Rule: after a build, read which release is Latest and that its number is the newest;
push the request and the code far enough apart, or let the first run finish.

## 13.12.2026: a list that follows the newest item must watch the content, not only the count
The thread scrolled to its last row when the row count changed; an answer replaces the "is writing" card in place, the count stays, the taller card stayed half under the edge. Key the scroll on what can grow (answers, styled text), and look at the screenshot after the answer, not only after the request.
Also: the Pixel_7_API_35 emulator is shared by sessions; another session drove it during this test (its own app came to the front over the box). `dispatch acquire android-emulator` first; if someone is on it anyway, a separate AVD (avdmanager create avd ... -d pixel_7, own port) keeps the tests apart, and is deleted afterwards.

- **13.12.2026: `git add mine && git commit` also commits what someone else had staged.** A worker took another worker's staged line in skills/ttt/SKILL.md into d4f49a97 and had to undo it (5ba45d0f). When the index already holds foreign changes, commit with a pathspec: `git commit <my files> -m ...` (commits only those paths, leaves the rest staged).
- 24.12.2026 A voice detector's gaps are not silence: Silero reports nothing under 0.25 s, so short words between pauses were cut away (TO1). Before audio is removed, check its loudness against the room; prove it on a take whose words are known, whole against cut.
- 24.12.2026 Chirp 3 glues numbers read with pauses in its transcript; enableWordTimeOffsets takes most apart (not all: count the sounds under the number), costs about 1 s on 15 to 20 s of sound and may add a word after the end of the audio. A median over mixed short and long clips hid that second: time the same clip, long and short apart (TO1).
- 24.12.2026 A keyboard's "run" is the keyboard coming up, not its settings screen: an updater hooked only to the activity never runs for somebody who only types (TU1). The emulator Pixel_7_API_35 takes 6 GB: declare it honestly to `heavy run`; the guard's limit for one job is 4 GB.
- 25.12.2026 (TTL1) A setting read through a function with no argument is one setting, however many keys show it: the STYLE row sat in the panel of H and of E, so it looked per language and was not ("Opus is on for both languages"). A setting that is shown per key takes the key's language as an argument down to the store, and the request carries its own engine (MaReEngine.Pinned) instead of reading a global when it runs. In the cloud: Maven Central answered 429 to the cloud machine; a Gradle init script in ~/.gradle/init.d with Google's mirror (maven-central.storage-download.googleapis.com/maven2) made `./gradlew :app:testDebugUnitTest` run there, the repository untouched.
