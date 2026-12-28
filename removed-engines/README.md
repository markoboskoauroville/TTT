# Engines taken out of TTT (28.12.2026)

Marko, 28.12.2026: *"I don't want Chirp. Zbog svih modela želim imati samo Groq modele i AssemblyAI. Ostali modeli trebaju
biti odvojeni od koda."* (Only the Groq models and AssemblyAI; the other models separated from the code.)

Nothing in this folder is compiled or tested by the build. It is the code as it was, kept so an engine can be put back:

| File | What it was |
|---|---|
| `EngineAdaptersOther.kt.txt` | the request code for Cloudflare, Gemini, Gemini Transcribe 1, Deepgram, ElevenLabs, Google Speech v1, Chirp 3, Speechmatics, Soniox (cut from `dictate/engines/EngineAdapters.kt`) |
| `ChirpKeys.kt.txt`, `ChirpAccounts.kt.txt`, `ChirpLockSettings.kt.txt` | Chirp 3's Google accounts, the lock to one account and its settings block |
| `GeminiFree.kt.txt` | the free-tier key list of Gemini Transcribe 1 |
| `ChirpKeysTest.kt.txt`, `test_chirp_default.py.txt`, `test_chirp_lock.py.txt`, `test_google_transcribe.py.txt` | their tests |

To put one back: move its adapter into `EngineAdapters.kt`, add its line to `EngineAdapters.run` and its `EngineSpec` to
`EngineCatalog.ALL` (`EngineLogic.kt`), and change `scripts/test_only_groq_assemblyai.py`, which pins today's list.
