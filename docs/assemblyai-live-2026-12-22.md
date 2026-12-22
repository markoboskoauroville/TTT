# TT1: AssemblyAI in TTT, time from the stop to the text (22.12.2026)

BEFORE: installed 1726 on the Pixel 7, direct (FRA off), engine assemblyai, `run_matrix.py ... stt --engines assemblyai --routes direct --runs 3`.
A finished WAV goes through the keyboard's own transcribe(): speech gate, encoding, upload, answer. Typing is not included.

| clip | seconds of speech | run 1 | run 2 | run 3 | median s |
|---|---|---|---|---|---|
| en_short | 2.3 | 1.20 | 1.31 | 1.44 | 1.31 |
| en_para | 15.2 | 5.85 | 2.85 | 3.14 | 3.14 |
| en_long | 45.0 | (138.70) | 7.66 | 7.28 | 7.47 (runs 2 and 3) |
| hr_short | 2.7 | 3.66 | 3.90 | 3.95 | 3.90 |
| hr_para | 14.5 | 6.27 | 6.14 | 5.64 | 6.14 |
| hr_long | 35.5 | 7.40 | 8.41 | 8.00 | 8.00 |

138.70 is not AssemblyAI: the keyboard was hidden and had no internet ("retry 4/10, no internet"); it went through once the keyboard was up.
Raw lines: tests/matrix/results/tt1-baseline-1726-2026-12-22.jsonl.

AFTER: built in 738 (LiveAssembly), not measured on a phone yet: `run_matrix.py <serial> live --runs 3`, steps in TAKEOVER.md. Target: English under 1 s.
