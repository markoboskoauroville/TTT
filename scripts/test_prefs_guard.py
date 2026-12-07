#!/usr/bin/env python3
"""
Test 1 for the stalled transcription of 8.12.2026: a cancelled save must not kill the settings store, and a send
that ends by a cancellation he did not ask for keeps the audio and says so.

    python3 scripts/test_prefs_guard.py
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard"

failures: list[str] = []
checks = 0


def check(name: str, ok: bool, detail: str = "") -> None:
    global checks
    checks += 1
    if not ok:
        failures.append(f"{name}: {detail}")


def code(path: str) -> str:
    s = (SRC / path).read_text()
    return re.sub(r"^\s*//.*$", "", re.sub(r"/\*.*?\*/", "", s, flags=re.S), flags=re.M)


guard = code("dictate/MaPrefsGuard.kt")
dc = code("dictate/DictateController.kt")
app = code("FlorisApplication.kt")
jobs = code("dictate/engines/EngineJobs.kt")
rules = (ROOT / "app/proguard-rules.pro").read_text()
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()

# ---------------------------------------------------------------- the guard itself
check("the save handler waits where it cannot be cancelled",
      "withContext(NonCancellable) { inner.onValueChanged(newValue) }" in guard,
      "a coroutine cancelled during a save kills JetPref's worker; every later save throws CancellationException")
check("the guard reaches the library's field by its name", 'getDeclaredField("valuePersistHandler")' in guard, "no handler to wrap")
check("R8 keeps that field and the handler interface",
      "-keep class dev.patrickgold.jetpref.datastore.model.PreferenceDataImpl { *; }" in rules
      and "PreferenceData$ValuePersistHandler" in rules, "reflection finds nothing in the release build")
check("the guard goes on when the store has loaded", "MaPrefsGuard.install()" in app, "no setting is guarded")
check("the guard is counted and logged", '"guard: $ok of $n settings protected' in guard, "a guard that did not install is not seen")
check("a dictation checks the guard", "MaPrefsGuard.ensure()" in dc, "an import takes the guard off and nothing puts it back")
check("an import or export cannot be cancelled half-way and re-arms the guard",
      re.search(r"suspend fun <T> whole\(block: suspend \(\) -> T\): T = withContext\(NonCancellable\)", guard) is not None
      and "runCatching { install() }" in guard, "a cancelled backup kills the store the same way")

unwrapped = []
for f in SRC.rglob("*.kt"):
    for ln in code(str(f.relative_to(SRC))).splitlines():
        if re.search(r"FlorisPreferenceStore\.(export|import)\(", ln) and "MaPrefsGuard.whole" not in ln:
            unwrapped.append(f.name)
check("every whole-store export and import goes through the guard", not unwrapped, "unguarded in " + ", ".join(sorted(set(unwrapped))))

# ---------------------------------------------------------------- the dictation path
check("the saves after the answer cannot end the dictation",
      "prefs.dictate.maLastSendMs.setQuietly(maSendMs)" in dc and "prefs.dictate.maLastSendFormat.setQuietly(maFormatTag)" in dc
      and "prefs.dictate.lastDictation.setQuietly(text)" in dc and "prefs.dictate.totalAudioSeconds.setQuietly(" in dc,
      "a save that throws ends the take: no text, audio deleted, the line on 'sending' for ever")
check("setQuietly logs instead of throwing", re.search(r"fun <V : Any> PreferenceData<V>\.setQuietly\(value: V\) \{\s*try \{\s*withContext\(NonCancellable\) \{ set\(value\) \}\s*\} catch \(t: Throwable\)", guard) is not None,
      "the helper lets the exception out")
m = re.search(r"\} catch \(c: CancellationException\) \{(.*?)\} catch \(e: DictateApiException\) \{\s*outcome = \"apiError\"", dc, re.S)
body = m.group(1) if m else ""
check("only his own stop ends a send quietly", "if (coroutineContext[Job]?.isCancelled != false) {" in body and "throw c" in body,
      "any CancellationException is taken for the stop button")
check("a cancellation he did not ask for keeps the audio", "keepAudio = retainFailedAudio(audioFile, live, recordedSeconds, force = true)" in body
      and "recordFailedHistory(" in body and "ErrorAction.RESEND" in body and 'MaLog.add("stt", "FAILED internal' in body,
      "the audio is deleted and nothing is logged")
check("a send that ended cannot leave the line on sending", dc.count("maWatchSend(transcribeJob)") == 2
      and "transcribeJob === job && s is UiState.Transcribing && !s.held" in dc, "an orphaned Transcribing state spins for ever")

# ---------------------------------------------------------------- the adb test
check("adb can test the store under cancelled saves", '"dev.ttt.remote.PREFS_TEST" ->' in jobs
      and '<action android:name="dev.ttt.remote.PREFS_TEST"/>' in manifest and '.put("alive", alive)' in jobs,
      "no way to measure the fix on a phone")
check("adb STATUS shows the guard", '.put("prefsGuard",' in jobs, "the guard count is not readable over adb")

if failures:
    print("\n".join("FAIL " + f for f in failures))
print(f"settings store guard, test 1: {checks} checks, {len(failures)} failed")
sys.exit(1 if failures else 0)
