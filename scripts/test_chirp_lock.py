#!/usr/bin/env python3
"""
Test 1 for TT3 (23.12.2026): Chirp 3 locked to one Google account by a switch, same words and setting names as Vox v104.
The wiring only; which account a request goes to is ChirpKeysTest.kt (CI).

    python3 scripts/test_chirp_lock.py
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


acc, keys, adapt = code(ENG / "ChirpAccounts.kt"), code(ENG / "ChirpKeys.kt"), code(ENG / "EngineAdapters.kt")
chain, ring, jobs = code(ENG / "EngineChain.kt"), code(ENG / "KeyRing.kt"), code(ENG / "EngineJobs.kt")
screen, host = code(SRC / "app/settings/dictate/MaVoiceButtonsScreen.kt"), code(SRC / "dictate/ui/MaHost.kt")

for name in ("chirpLock", "chirpAccount", "chirpAccounts", "chirpTrial", "chirpUsed"):
    check(f"stored as in Vox: {name}", f'"{name}"' in acc)
check("locked by default", 'getBoolean("chirpLock", true)' in acc)
check("the trial account by default", 'TRIAL = "vox-chirp-2"' in acc)
check("the paid third account is not in the list", "vox-chirp-3" not in acc)
check("the choice is one pure function", "fun order(" in acc)
check("every reader of the ring gets only the open accounts", "ChirpAccounts.open(" in keys)
chirp = adapt[adapt.find("suspend fun googleChirp"):adapt.find("suspend fun chirpWith")]
check("a request takes the open accounts and nothing else", "ChirpAccounts.open(" in chirp and "ChirpKeys.found" not in chirp.split("KeyRing.run")[-1])
check("the ring walks exactly that list", "lines = " in chirp and "lines: List<String>?" in ring)
check("the seconds are counted before the request", 0 < chirp.find("ChirpAccounts.reserve(") < chirp.find("chirpWith("))
check("the log names the project", "project" in chirp and "TTT-KEY" in chirp)
check("a refusal is said with the account's name", "ChirpAccounts.refused(" in chain and "ChirpAccounts.why(" in chain)
check("the switch has Vox's words", '"Lock to one account"' in screen and "it goes on to the next account when one is used up" in screen)
check("the account picker and the minutes", "ChirpAccounts.setPicked" in screen and "ChirpAccounts.line(" in screen)
check("on is green, off is white", "0xFF33D17A" in host and "MaHost.SwitchOn" in screen and "uncheckedTrackColor = Color.White" in screen)
check("adb can read and set it", "dev.ttt.engines.CHIRP_LOCK" in jobs)
check("no key text in a log line", not re.search(r"Log\.[a-z]\([^\n]*(private_key|\.line\b)", adapt + keys + acc))

print(f"{n - len(bad)}/{n} checks passed" if not bad else f"FAILED {len(bad)} of {n}: " + "; ".join(bad))
sys.exit(1 if bad else 0)
