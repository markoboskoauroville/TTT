#!/usr/bin/env python3
"""
TTG1 (Marko, 24.12.2026: "Don't use chirp. Use the most more advanced model now"; the free tier accepted by him 22:33).
Google's gemini-transcribe-1, the twin of Vox v122: the default engine, on keys proven free tier only, Chirp 3 kept in the list.

    python3 scripts/test_google_transcribe.py
"""
import re
import sys
from pathlib import Path

SRC = Path(__file__).resolve().parent.parent / "app/src/main/kotlin/dev/patrickgold/florisboard"
ENG = SRC / "dictate/engines"
bad: list[str] = []
n = 0


def check(name: str, ok: bool) -> None:
    global n
    n += 1
    if not ok:
        bad.append(name)


def code(p: Path) -> str:
    s = re.sub(r"/\*.*?\*/", "", p.read_text(), flags=re.S) if p.exists() else ""
    return re.sub(r"(^|\s)//.*$", "", s, flags=re.M)


logic, store, adapt = code(ENG / "EngineLogic.kt"), code(ENG / "EngineStore.kt"), code(ENG / "EngineAdapters.kt")
chain, relay, jobs = code(ENG / "EngineChain.kt"), code(ENG / "FrankfurtRelay.kt"), code(ENG / "EngineJobs.kt")
free = code(ENG / "GeminiFree.kt")
app, ctl = code(SRC / "FlorisApplication.kt"), code(SRC / "dictate/DictateController.kt")

check("it is the default engine", 'const val DEFAULT = "google_transcribe"' in logic)
for l in ("EN", "HR"):
    check(f"first in the {l} order, Chirp 3 kept right after it", f'DEFAULT_{l} = listOf("google_transcribe", "google_chirp"' in logic)
check("both are in the list", 'EngineSpec("google_transcribe"' in logic and 'EngineSpec("google_chirp"' in logic)
check("the model and its request", "models/gemini-transcribe-1:generateContent" in adapt and "audioTranscriptionConfig" in adapt)
check("its own ring over the proven keys", 'KeyRing.run(c, "google_transcribe"' in adapt)
check("only keys proven free tier", 'engineId == "google_transcribe"' in store and "GeminiFree.lines(c)" in store and "in proven" in free)
check("none proven = none used", "emptySet()" in free)
check("no key and no fingerprint in the source", not re.search(r'"(AIza|AQ\.)[^"]*"|"[0-9a-f]{16}"', free + jobs + adapt))
check("never to Frankfurt, which has other keys", 'id != "google_transcribe"' in relay)
check("selected where Chirp 3 is selected, once, only with a proven key",
      "adoptTranscribeDefault" in store and "adoptTranscribeDefault" in app and "transcribe_default_v1" in store)
check("neither Google engine falls to the old AssemblyAI path", "EngineCatalog.OWN_PATH" in ctl and 'OWN_PATH = setOf(DEFAULT, "google_chirp")' in logic)
check("an engine with its own keys needs no AssemblyAI key, at the start and at the send",
      "private fun ownEngineReady" in ctl and ctl.count("!ownEngineReady(") == 2)
check("no proven key is said by name", "GeminiFree.NONE" in chain)
check("the proven keys are set over adb, counts only in the answer", '"dev.ttt.engines.GEMINI_FREE"' in jobs)

print(f"{n - len(bad)}/{n} checks passed" if not bad else f"FAILED {len(bad)} of {n}: " + "; ".join(bad))
sys.exit(1 if bad else 0)
