#!/usr/bin/env python3
"""
Test 1 for TT2 (22.12.2026): Chirp 3 as an engine of H and E (the default is Gemini Transcribe 1 since 24.12.2026, test_google_transcribe.py), with up to three service accounts read from
Download/API. The wiring only; the choosing of files and the cutting of long takes are ChirpKeysTest.kt (CI).

    python3 scripts/test_chirp_default.py
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard"
ENG = SRC / "dictate/engines"
bad: list[str] = []
n = 0


def check(name: str, ok: bool) -> None:
    global n
    n += 1
    if not ok:
        bad.append(name)


def code(p: Path) -> str:
    if not p.exists():
        return ""
    s = re.sub(r"/\*.*?\*/", "", p.read_text(), flags=re.S)
    return re.sub(r"(^|\s)//.*$", "", s, flags=re.M)


logic, store, adapt = code(ENG / "EngineLogic.kt"), code(ENG / "EngineStore.kt"), code(ENG / "EngineAdapters.kt")
files, chain, relay = code(ENG / "ChirpKeys.kt"), code(ENG / "EngineChain.kt"), code(ENG / "FrankfurtRelay.kt")
row, screen = code(SRC / "dictate/ui/MaFeatureRow.kt"), code(SRC / "app/settings/dictate/MaVoiceButtonsScreen.kt")
app, ctl = code(SRC / "FlorisApplication.kt"), code(SRC / "dictate/DictateController.kt")

for l in ("EN", "HR"):
    check(f"Chirp right after the default in the {l} order", f'DEFAULT_{l} = listOf("google_transcribe", "google_chirp"' in logic)
check("a phone with a Google key starts on Chirp", "adoptChirpDefault" in store and "adoptChirpDefault" in app)
check("his own later choice is not undone", "chirp_default_v1" in store and "keepChoice" in code(ENG / "EngineLive.kt"))
check("the folder is Download/API", '"API"' in files and "DIRECTORY_DOWNLOADS" in files)
check("three accounts at most", "const val MAX = 3" in files)
check("the ring reads the folder", "ChirpKeys.lines" in store)
check("Chirp goes through the key ring", 'KeyRing.run(c, "google_chirp"' in adapt)
check("a token per account, not one for all", "ConcurrentHashMap" in adapt and "gToken:" not in adapt)
check("the measured fast address", "eu-speech.googleapis.com" in adapt and "us-speech.googleapis.com" not in adapt)
check("the log names engine and file", bool(re.search(r'Log\.i\("TTT-KEY", "chirp_3 ', adapt)))
check("long takes are cut", "TakeCut.pieces" in adapt and "TakeCut.join" in adapt)
check("a missing file is said", "missingNote" in adapt)
check("no key anywhere: the folder is named", "ChirpAccounts.why(" in chain and "no Google key file in Download/API" in code(ENG / "ChirpAccounts.kt"))
check("three accounts never go to Frankfurt's one-account ring", '"google_chirp"' not in relay.split("fun handles")[0] and 'id != "google_chirp"' in relay)
check("Chirp never falls to the old AssemblyAI path", "engSelected in dev.patrickgold.florisboard.dictate.engines.EngineCatalog.OWN_PATH" in ctl)
for name, s in (("panel", row), ("settings", screen)):
    check(f"{name}: orange and marked default", "MaDefaultEngineOrange" in s and "EngineCatalog.DEFAULT" in s and '"default' in s)
check("no key text in a log line", not re.search(r"Log\.[a-z]\([^\n]*(private_key|\.json\b)", adapt + files))

print(f"{n - len(bad)}/{n} checks passed" if not bad else f"FAILED {len(bad)} of {n}: " + "; ".join(bad))
sys.exit(1 if bad else 0)
