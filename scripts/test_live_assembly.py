#!/usr/bin/env python3
"""
Test 1 for TT1 (22.12.2026): AssemblyAI gets the audio WHILE he talks, and no recording is ever lost to it.

    python3 scripts/test_live_assembly.py

What this can prove without a phone: the wiring (who may go live, who closes it, what happens when it does not
answer) and the order on the wire. The behaviour of the class itself, against a real HTTP server on localhost, is
LiveAssemblyTest.kt (Kotlin, run by the unit-tests job). What neither can prove is the time on his phone: that is
tests/matrix/run_matrix.py <serial> live.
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


def code(path: Path) -> str:
    """The file without comments; empty when it is not there, so a missing file is a red check and not a crash."""
    if not path.exists():
        return ""
    s = re.sub(r"/\*.*?\*/", "", path.read_text(), flags=re.S)
    return re.sub(r"(^|\s)//.*$", "", s, flags=re.M)


def body(src: str, head: str) -> str:
    """The braces of the function starting at [head]; "" when it is missing."""
    at = src.find(head)
    if at < 0:
        return ""
    i = src.find("{", src.find(")", at))
    depth = 0
    for j in range(i, len(src)):
        depth += {"{": 1, "}": -1}.get(src[j], 0)
        if depth == 0:
            return src[at:j + 1]
    return ""


live = code(SRC / "dictate/engines/LiveAssembly.kt")
dc = code(SRC / "dictate/DictateController.kt")
matrix = code(SRC / "dictate/engines/EngineMatrix.kt")
jobs = code(SRC / "dictate/engines/EngineJobs.kt")
runner = (ROOT / "tests/matrix/run_matrix.py").read_text()
workflow = (ROOT / ".github/workflows/build-apk.yml").read_text()

# ---------------------------------------------------------------- the class
check("the class is there", "class LiveAssembly(" in live, "dictate/engines/LiveAssembly.kt is missing")
check("it can be tested without a phone", live != "" and "import android" not in live, "it needs Android to run")
check("both live doors", '"https://sync.assemblyai.com/v1/transcribe/live"' in live
      and '"https://dictation.assemblyai.com/v1/transcribe/live"' in live, "a wrong address is a 404")
c, a = live.find('name=\\"config\\"'), live.find('name=\\"audio\\"')
check("config goes before the audio", 0 <= c < a, "the server refuses audio before config (400)")
check("raw PCM says its rate", '"sample_rate"' in live and '"channels"' in live, "raw PCM without a rate is a 400")
check("the length is never declared", "contentLength" in live and "-1L" in live and "isOneShot" in live,
      "a live upload has no length and cannot be replayed")
check("cut before the service's 120 s", re.search(r"MAX_SECONDS\s*=\s*110\b", live) is not None, "413 in the middle of a take")
check("the line has 1 s to open", re.search(r"OPEN_WAIT_MS\s*=\s*1_?000L", live) is not None)
check("the answer has 4 s", re.search(r"ANSWER_WAIT_MS\s*=\s*4_?000L", live) is not None)
check("the wait is bounded", live.count("withTimeoutOrNull") >= 2, "a dead line would hold the take for ever")
check("the sink never waits", "LinkedBlockingQueue" in live and ".put(" not in body(live, "fun feed("),
      "the microphone thread would lose audio")
check("the frame is copied", "copyOf" in body(live, "fun feed("), "the recorder reuses its buffer")
check("48 kHz comes down through a filter", "PcmDownsampler" in live and "sinc" in live and "Pcm16Resampler" not in live,
      "plain linear folds the hiss into the speech")
check("nothing heavy on the main thread", "model: () ->" in live and "keyterms: () ->" in live
      and re.search(r"Dispatchers\.IO\)\s*\{\s*l\.open\(\)", dc) is not None, "a stalled UI thread drops a held key (#235)")
check("no key in a log or a message", not re.search(r"(Log\.|println|why\s*=).*[kK]ey\b", live), "a key could be written down")

# ---------------------------------------------------------------- who may go live
gate = body(dc, "private fun liveAssemblyAllowed(")
check("one place decides", gate != "", "no liveAssemblyAllowed()")
for what, need in {
    "English only": "MaLanguage.EN",
    "only the key's own engine": 'EngineStore.selected(appContext, MaLanguage.EN) == "assemblyai"',
    "a Talk-to key is not touched": "MaProviders.engineOverride == null",
    "Frankfurt off": "!dev.patrickgold.florisboard.dictate.engines.FrankfurtRelay.on(appContext)",
    "the account is AssemblyAI": "TranscriptionApi.ASSEMBLYAI_ASYNC",
    "not the single-call chat path": "transcriptionViaChat",
    "his proxy is respected": "dictateProxyConfig() == null",
}.items():
    check(what, need in gate, f"{need} is not asked")
check("the engine choice is only read", "setSelected" not in dc, "his E and H engines are his")

# ---------------------------------------------------------------- the recording
start = body(dc, "private fun startRecording(")
check("it hangs on the recorder's own tap", "::feed" in start or ".feed(" in start, "nothing feeds it")
check("not in a segmented take", re.search(r"!segmented\s*&&[^\n]*liveAssemblyAllowed|liveAssemblyAllowed[^\n]*!segmented", start) is not None)
check("not in a continued take", "seedAccumulatedMs == 0L" in start and "openLiveAssembly" in start, "half the take would be missing")
check("the recorder does not wait for the line", start.find(".open()") > start.find("rc.start("), "the microphone opens later")
check("never registered as the realtime session", "realtimeSession = live" not in dc and "RealtimeSession" not in live,
      "that path types a preview and has its own stop")
check("a failed start closes it", "dropLiveAssembly()" in start[start.rfind("catch (t: Throwable)"):] if start else False)
check("cancel closes it", "dropLiveAssembly()" in body(dc, "fun cancelRecording("))
check("a hidden keyboard closes it", "dropLiveAssembly()" in body(dc, "fun stashRecordingOnHide("))
check("a pause closes it", "dropLiveAssembly()" in body(dc, "fun togglePause("), "the service aborts a silent upload")

# ---------------------------------------------------------------- the stop
stop = body(dc, "private fun stopAndTranscribe(")
check("the end is said after the last frame", 0 <= stop.find("activeRecorder?.stop()") < stop.find(".finish()"), "the last word is cut")
check("the take is handed over", "liveTake = liveTake" in stop)
tr = body(dc, "private fun transcribe(")
check("transcribe waits for it, bounded", ".result()" in tr)
check("another engine, on the phone or direct: not live", all(x in tr for x in ("sendEngine == null", "!sendLocal", "!sendDirect")))
check("silence is still dropped", "SpeechGate.hasSpeech" in tr[tr.find(".result()") - 900:tr.find(".result()") + 1500], "ghost text on silence")
check("no answer = the present path with the WAV", tr.count("liveText == null") >= 3, "the old path must run untouched")
check("every way out closes it", "liveTake?.abort()" in tr[tr.rfind("finally"):] if tr else False, "an open upload is left behind")
check("the present path is still there", "ASSEMBLYAI_DICTATION" in tr and "ASSEMBLYAI_SYNC" in tr and "sameEngineRetry" in tr)
check("history keeps the audio as before", "audioFile = audioFile" in tr)

# ---------------------------------------------------------------- the matrix
check("the matrix can talk in real time", "live: Boolean" in matrix and "debugTakeLive" in matrix)
feedf = body(dc, "suspend fun debugTakeLive(")
check("through the same opener and sink", "openLiveAssembly(" in feedf and ".feed(" in feedf, "it would measure something else")
check("at the speed of speech", "delay(" in feedf, "a clip pushed at once measures an upload")
check("the clock starts at the stop", "stoppedAt" in feedf and "stoppedAt" in matrix, "the talking would be counted")
check("adb can ask for it", 'getBooleanExtra("live"' in jobs)
check("the runner has the mode", '"live"' in runner and '"--ez", "live", "true"' in runner)
check("the Kotlin test runs in CI", "LiveAssemblyTest" in workflow, "a test nobody runs")

print(f"live AssemblyAI, test 1: {checks} checks, {len(failures)} failed")
for f in failures:
    print(f"  FAIL  {f}")
sys.exit(1 if failures else 0)
