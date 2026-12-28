#!/usr/bin/env python3
"""Only Groq and AssemblyAI (Marko, 28.12.2026: "I don't want Chirp ... samo Groq modele i AssemblyAI. Ostali modeli
trebaju biti odvojeni od koda"). The cloud engines of the app are exactly these; the others are not in the compiled code."""
import re, sys
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard"
fails = []
def check(name, ok):
    if not ok: fails.append(name)
logic = (SRC / "dictate/engines/EngineLogic.kt").read_text()
ids = re.findall(r'EngineSpec\("([a-z0-9_]+)"', logic.split("val FAKE_SPEC")[0])
check("the engine list is Parakeet, Android, Groq turbo, Groq, AssemblyAI", ids == ["parakeet", "android", "groq_turbo", "groq_v3", "assemblyai"])
check("the default is Groq large-v3", 'const val DEFAULT = "groq_v3"' in logic)
ad = (SRC / "dictate/engines/EngineAdapters.kt").read_text()
for gone in ["googleChirp", "googleTranscribe", "geminiWith", "deepgram(", "speechmatics(", "soniox(", "elevenlabs(", "cloudflare(", "googleV1("]:
    check(f"no {gone} in the adapters", gone not in ad)
check("Groq and AssemblyAI adapters stay", "private suspend fun groq(" in ad and "private suspend fun assemblyai(" in ad)
eng = SRC / "dictate/engines"
for f in ["ChirpKeys.kt", "ChirpAccounts.kt", "GeminiFree.kt"]:
    check(f"{f} is out of the app", not (eng / f).exists() and (ROOT / "removed-engines" / (f + ".txt")).exists())
all_kt = "\n".join(p.read_text() for p in SRC.rglob("*.kt"))
for word in ["ChirpKeys", "ChirpAccounts", "GeminiFree", "chirp_3", "gemini-transcribe"]:
    check(f"nothing compiled names {word}", word not in all_kt)
fra = (eng / "FrankfurtRelay.kt").read_text()
check("Frankfurt gets only Groq and AssemblyAI keys", 'val RINGS = listOf("groq", "assemblyai")' in fra)
check("a removed engine stored on a key becomes Groq or AssemblyAI at start", "fun adoptGroqDefault(" in (eng / "EngineStore.kt").read_text()
      and "adoptGroqDefault(this@FlorisApplication)" in (SRC / "FlorisApplication.kt").read_text())
if fails:
    print("FAILED " + str(len(fails)) + ": " + "; ".join(fails)); sys.exit(1)
print("only Groq and AssemblyAI: ok")
