#!/usr/bin/env python3
"""TO1: no spoken word is cut away with the pauses. Runs on the Mac the trim the app's source uses now (port in
cut_loss.py) over the two takes; the Kotlin itself is tested by TakeCutTest.kt on GitHub."""
import os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import cut_loss as c

src = os.path.join(c.HERE, "../../app/src/main/kotlin/dev/patrickgold/florisboard/dictate/")
gate, ctrl, adapt = (open(src + f).read() for f in ("audio/SpeechGate.kt", "DictateController.kt", "engines/EngineAdapters.kt"))
new = "TakeCut.kept(" in gate
mx, keep = (int(re.search(rf"{k} = (\d+)", ctrl).group(1)) for k in ("TRIM_MAX_SILENCE_MS", "TRIM_KEEP_SILENCE_MS"))
bad = []
for lang in ("hr", "en"):
    x = c.read(f"{c.CLIPS}/{lang}_pauses.wav")
    rows = [l.split(" ", 3) for l in open(f"{c.CLIPS}/{lang}_pauses.marks").read().splitlines()]
    segs = [(int(r[1]), int(r[2])) for r in rows if r[0] == "vad"]
    kept = c.trim_new(x, segs, mx, keep // 2) if new else c.trim_old(x, segs, mx, keep)
    have = c.np.zeros(len(x), bool)
    for a, b in kept: have[max(0, a):b] = True
    lost = [r[3] for r in rows if r[0] == "word" and not have[int(r[1]):int(r[2])].all()]
    print(f"{lang}: {have.sum()/c.SR:.1f} of {len(x)/c.SR:.1f} s sent, words cut away or clipped: {lost or 'none'}")
    bad += lost
if "TakeCut.join(" not in adapt: bad.append("the pieces of a long take are joined without overlap")
j = c.join
for got, want in ((["a b c d", "c d e"], "a b c d e"), (["je da da", "da ne"], "je da da ne"), (["proba Dragi Ivane", "Dragi Ivane, proba je"], "proba Dragi Ivane, proba je"),
                  (["one two", "three"], "one two three"), (["to the hou", "to the house now"], "to the house now"), (["", "x"], "x"), (["leave by 10:00.", "by 10. The drive"], "leave by 10:00. The drive")):
    if j(got).replace(",", "") != want.replace(",", ""): bad.append(f"join {got} -> {j(got)}")
if "enableWordTimeOffsets" not in adapt or "TakeCut.spaced(" not in adapt: bad.append("numbers read with pauses are typed glued")
print("RED:" if bad else "GREEN", *bad, sep="\n  " if bad else " ")
sys.exit(bool(bad))
