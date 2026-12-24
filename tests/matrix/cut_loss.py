#!/usr/bin/env python3
"""Which spoken words are lost where TTT cuts a take (TO1, 24.12.2026).

    cut_loss.py make                      # the two takes with pauses (macOS voices + room noise): clips/{hr,en}_pauses.wav/.txt
    cut_loss.py measure [clip ...]        # each clip to Chirp 3: whole, cut as build 740 does, cut as now; lost words and time

The cutting is a port of SpeechGate.writeTrimmedWav and ChirpKeys (same Silero model, same settings).
"""
import base64, difflib, os, random, re, subprocess, sys, tempfile, time, wave
from concurrent.futures import ThreadPoolExecutor
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CLIPS = os.path.join(HERE, "clips")
VAD = os.path.join(HERE, "../../app/src/main/assets/dictate/silero_vad.onnx")
SR = 16000

# (words, level, pause after in seconds). Quiet ends and one-word answers, as people dictate.
TAKES = {
    "hr": ("Lana", [("Dobar dan", 1, 1.0), ("ovo je proba za koncert", 1, 0.9), ("da", .35, 1.1), ("Ivana donosi bubnjeve", 1, 1.0),
                    ("i", .5, 0.9), ("dvije gitare", .7, 1.2), ("ne", .35, 0.9), ("nego tri", .5, 1.0), ("Provjeri mikrofone", 1, 1.4),
                    ("pa", .4, 0.9), ("javi mi do petka", .8, 1.0), ("koliko nas dolazi", .4, 1.1), ("Hvala", .3, 0.9), ("to je sve", .25, 0.6)]),
    "en": ("Daniel", [("Good morning", 1, 1.0), ("this is a test for the concert", 1, 0.9), ("yes", .35, 1.1), ("Anna brings the drums", 1, 1.0),
                      ("and", .4, 0.9), ("two guitars", .7, 1.2), ("no", .35, 0.9), ("make it three", .5, 1.0), ("Check the microphones", 1, 1.4),
                      ("so", .4, 0.9), ("tell me before Friday", .8, 1.0), ("how many people are coming", .4, 1.1), ("Thanks", .3, 0.9), ("that is all", .25, 0.6)]),
}


# Numbers read one after another with pauses (Marko, 24.12.2026 09:16: "the pause always means space").
for _l, _v, _w in (("hr", "Lana", "dvanaest|sedam|trideset pet|osam|četrdeset dva|tri|devetnaest|pet"),
                   ("en", "Daniel", "twelve|seven|thirty five|eight|forty two|three|nineteen|five")):
    TAKES[_l + "_numbers"] = (_v, [(w, .8, 1.0) for w in _w.split("|")])
TAKES = {k if "_" in k else k + "_pauses": v for k, v in TAKES.items()}


def read(p):
    with wave.open(p) as w:
        assert w.getnchannels() == 1 and w.getsampwidth() == 2
        rate, x = w.getframerate(), np.frombuffer(w.readframes(w.getnframes()), np.int16)
    if rate != SR:
        with tempfile.NamedTemporaryFile(suffix=".wav") as t:
            subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", p, "-ar", str(SR), "-c:a", "pcm_s16le", t.name], check=True)
            return read(t.name)
    return x


def write(p, x):
    with wave.open(p, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(np.asarray(x, np.int16).tobytes())


def make():
    rng = np.random.default_rng(24)
    for name, (voice, parts) in TAKES.items():
        out, marks = [np.zeros(SR // 2)], []
        for words, level, pause in parts:
            with tempfile.TemporaryDirectory() as d:
                a, b = d + "/a.aiff", d + "/b.wav"
                subprocess.run(["say", "-v", voice, "-o", a, words], check=True)
                subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-i", a, "-ac", "1", "-ar", str(SR), "-c:a", "pcm_s16le", b], check=True)
                y = read(b) * level * .5
                on = np.flatnonzero(np.abs(y) > np.abs(y).max() * .1); at = sum(map(len, out))
                marks.append(f"word {at + on[0]} {at + on[-1]} {words}")
                out += [y, np.zeros(int(pause * SR))]
        x = np.concatenate(out)
        noise = np.convolve(rng.normal(0, 1, len(x)), np.ones(8) / 8, "same")
        x = x + noise / noise.std() * 33  # room noise near -60 dBFS
        write(f"{CLIPS}/{name}.wav", np.clip(x, -32767, 32767))
        open(f"{CLIPS}/{name}.txt", "w").write(" ".join(p[0] for p in parts))
        marks += [f"vad {a} {b}" for a, b in segments(read(f"{CLIPS}/{name}.wav"))]
        open(f"{CLIPS}/{name}.marks", "w").write("\n".join(marks) + "\n")  # sample places, for TakeCutTest.kt
        print(name, round(len(x) / SR, 1), "s")


# Number takes that Chirp glued before the fix: (voice, pause, words).
NUMBERS = {"hr_digits": ("Lana", .7, "jedan dva tri četiri pet šest sedam".split()),
           "hr_mix": ("Lana", 1.5, ["pet", "dvanaest", "sedam", "trideset", "dvije tisuće dvadeset šest"]),
           "en_mix": ("Daniel", 1.5, ["five", "twelve", "seven", "thirty", "twenty twenty six"]),
           "en_tens": ("Daniel", .3, "twenty five thirty two forty one".split())}


def make_numbers():
    rng = np.random.default_rng(3)
    for name, (voice, pause, ws) in NUMBERS.items():
        out = [np.zeros(4000)]
        for w in ws:
            with tempfile.TemporaryDirectory() as d:
                a, b = d + "/a.aiff", d + "/b.wav"
                subprocess.run(["say", "-v", voice, "-o", a, w], check=True)
                subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-i", a, "-ac", "1", "-ar", str(SR), "-c:a", "pcm_s16le", b], check=True)
                y = read(b); on = np.flatnonzero(np.abs(y) > 200)
                out += [y[on[0]:on[-1]] * .5, np.zeros(int(pause * SR))]
        x = np.concatenate(out)
        write(f"{CLIPS}/{name}.wav", x + rng.normal(0, 33, len(x)))
        open(f"{CLIPS}/{name}.txt", "w").write(" ".join(ws))


def segments(x):
    import sherpa_onnx as so
    c = so.VadModelConfig()
    c.silero_vad.model = VAD; c.silero_vad.threshold = .5; c.silero_vad.min_silence_duration = .25
    c.silero_vad.min_speech_duration = .25; c.silero_vad.window_size = 512; c.silero_vad.max_speech_duration = 20
    c.sample_rate = SR
    v = so.VoiceActivityDetector(c, buffer_size_in_seconds=600)
    f = x.astype(np.float32) / 32768; out = []
    def drain():
        while not v.empty():
            out.append((v.front.start, v.front.start + len(v.front.samples))); v.pop()
    for i in range(0, len(f), 512):
        v.accept_waveform(f[i:i + 512]); drain()
    v.flush(); drain()
    return out


def trim_old(x, segs, max_ms=700, keep_ms=250):
    mx, pad, kept, cur = max_ms * SR // 1000, keep_ms * SR // 2000, [], 0
    for a, b in segs:
        kept += [(cur, cur + pad), (a - pad, a)] if a - cur > mx else [(cur, a)]
        kept.append((a, b)); cur = max(cur, b)
    kept.append((cur, cur + pad) if len(x) - cur > mx else (cur, len(x)))
    return kept


def sounds(x, a, b):
    """The stretches of x[a:b] that are louder than the room: the quiet or short words the voice detector missed."""
    step = SR // 50
    n = (b - a) // step
    if n <= 0: return []
    e = np.sqrt((x[a:a + n * step].astype(float).reshape(n, step) ** 2).mean(1))
    floor = max(np.sort(e)[n // 5], 8.0)
    out = []
    for i in np.flatnonzero(e > floor * 2):
        if out and i - out[-1][1] <= 5: out[-1][1] = i + 1
        else: out.append([i, i + 1])
    return [(a + i * step, a + j * step) for i, j in out if j - i >= 2]


def trim_new(x, segs, max_ms=700, pad_ms=125):
    """Every sound is kept with pad_ms on both sides; only what is left between them, and is long, goes."""
    mx, pad, n = max_ms * SR // 1000, pad_ms * SR // 1000, len(x)
    loud, cur = [], 0
    for a, b in list(segs) + [(n, n)]:
        if a > cur: loud += sounds(x, cur, a)
        if b > a: loud.append((a, b))
        cur = max(cur, b)
    kept, cur = [], 0
    for a, b in loud + [(n, n)]:
        if a - cur > mx:
            kept += [(cur, min(cur + pad, a)), (max(a - pad, cur + pad), a)]
        elif a > cur: kept.append((cur, a))
        if b > max(a, cur): kept.append((max(a, cur), b))
        cur = max(cur, b)
    return [k for k in kept if k[1] > k[0]]


def cuts_old(x, max_s=50):
    mx, step, out, a = max_s * SR, SR // 10, [], 0
    while len(x) - a > mx:
        at = np.arange(a + mx - min(15 * SR, mx // 2), a + mx - step + 1, step)
        e = [np.abs(x[i:i + step].astype(int)).sum() for i in at]
        cut = at[max(i for i, v in enumerate(e) if v == min(e))] + step // 2
        out.append((a, cut)); a = cut
    return out + [(a, len(x))]


def quietest(x, a, b):
    step = SR // 10
    at = range(a, max(a + 1, b - step + 1), step)
    e = [int(np.abs(x[i:i + step].astype(int)).sum()) for i in at]
    return at[max(i for i, v in enumerate(e) if v == min(e))] + step // 2


def cuts_new(x, max_s=50, overlap_s=3):
    """As cuts_old, but each next piece starts again 1 to overlap_s seconds before the cut, also at a quiet place."""
    mx, ov, out, a = max_s * SR, overlap_s * SR, [], 0
    while len(x) - a > mx:
        cut = quietest(x, a + mx - min(15 * SR, mx // 2), a + mx)
        out.append((a, cut)); a = quietest(x, cut - ov, cut - ov // 3)
    return out + [(a, len(x))]


def join(texts, most=25):
    """The words said twice at a seam are written once: the longest run ending a piece and starting the next."""
    out = []
    key = lambda w: re.sub(r"[^\w]", "", w.replace(":00", "").lower())
    for t in texts:
        b = t.split()
        if not b: continue
        ka, kb, best = [key(w) for w in out[-most:]], [key(w) for w in b[:most]], None
        for skip_a in (0, 1):            # a word half heard at either edge
            for skip_b in (0, 1):
                for k in range(min(len(ka) - skip_a, len(kb) - skip_b), 0, -1):
                    if (skip_a or skip_b) and k < 2: break
                    if ka[len(ka) - skip_a - k:len(ka) - skip_a] == kb[skip_b:skip_b + k]:
                        if best is None or k > best[0]: best = (k, skip_a, skip_b)
                        break
        if best:
            k, skip_a, skip_b = best
            if skip_a: out.pop()
            b = b[skip_b + k:]
        out += b
    return " ".join(out)


def spoken(x, a=0, b=None):
    """How many sounds with a pause of a quarter of a second or more between them: twin of TakeCut.spoken."""
    n, last = 0, -SR
    for i, j in sounds(x, 0, len(x)):
        if j <= a or (b is not None and i >= b): continue
        if n == 0 or i - last >= SR // 4: n += 1
        last = j
    return n


def glued(text, n):
    """Does the answer look like numbers written together? n = spoken() of the take. Twin of TakeCut.glued."""
    w = [re.sub(r"^\W+|\W+$", "", q) for q in text.split()]
    if any(re.search(r"\d/\d", q) or (re.fullmatch(r"\d{3,}", q) and not re.fullmatch(r"(19|20)\d\d", q)) for q in w): return n > 1
    d = sum(q[:1].isdigit() for q in w)
    return d > 0 and d * 2 >= len(w) and n > len(w)


def spaced(words, x):
    """words = (word, start, end): twin of TakeCut.spaced."""
    out = []
    for w, a, b in words:
        if a * SR >= len(x): continue
        core = w.strip(".,;:!?")
        parts = list(core) if core.isdigit() else re.split("[/:]", core) if re.fullmatch(r"[\d/:]+", core) else []
        if len(parts) > 1 and spoken(x, int(a * SR), int(b * SR)) == len(parts): w = w.replace(core, " ".join(parts))
        out.append(w)
    return " ".join(out)


def norm(t): return re.sub(r"[^\w ]", " ", t.lower()).split()


def lost(said, got):
    a, b = norm(said), norm(got)
    out = []
    for op, i, j, k, l in difflib.SequenceMatcher(None, a, b, False).get_opcodes():
        if op != "equal": out.append(f"{op} #{i} {' '.join(a[i:j])!r} -> {' '.join(b[k:l])!r}")
    return out


class Chirp:
    KEY = os.path.expanduser("~/Downloads/API/vox-chirp-2-63dff99e88a4.json")
    def __init__(self):
        import requests
        from google.oauth2 import service_account
        from google.auth.transport.requests import Request
        self.rq = requests
        self.c = service_account.Credentials.from_service_account_file(self.KEY, scopes=["https://www.googleapis.com/auth/cloud-platform"])
        assert self.c.project_id == "vox-chirp-2"
        self.c.refresh(Request())
    def ask(self, x, lang, times):
        with tempfile.NamedTemporaryFile(suffix=".wav") as t:
            write(t.name, x); s = base64.b64encode(open(t.name, "rb").read()).decode()
        cfg = {"autoDecodingConfig": {}, "languageCodes": [{"hr": "hr-HR", "en": "en-US"}[lang]], "model": "chirp_3"}
        if times: cfg["features"] = {"enableWordTimeOffsets": True}
        r = self.rq.post("https://eu-speech.googleapis.com/v2/projects/vox-chirp-2/locations/eu/recognizers/_:recognize", timeout=120,
                         headers={"Authorization": "Bearer " + self.c.token}, json={"config": cfg, "content": s})
        r.raise_for_status()
        return [q["alternatives"][0] for q in r.json().get("results", []) if q.get("alternatives")]
    def one(self, x, lang):
        """As EngineAdapters.chirpPiece: asked again with word times only when numbers look written together."""
        plain = " ".join(q.get("transcript", "") for q in self.ask(x, lang, False)).strip()
        if not glued(plain, spoken(x)): return plain
        at = lambda w, k: float(w.get(k, "0s")[:-1])
        return spaced([(w["word"], at(w, "startOffset"), at(w, "endOffset")) for q in self.ask(x, lang, True) for w in q.get("words", [])], x) or plain
    def many(self, xs, lang):
        t = time.time()
        with ThreadPoolExecutor(8) as p: out = list(p.map(lambda x: self.one(x, lang), xs))
        return out, time.time() - t


def take(x, kept):
    n = len(x)
    return np.concatenate([x[max(0, a):min(n, b)] for a, b in kept if min(n, b) > max(0, a)])


def measure(names):
    ch = Chirp()
    for n in names:
        x, said, lang = read(f"{CLIPS}/{n}.wav"), open(f"{CLIPS}/{n}.txt").read(), n[:2]
        segs = segments(x)
        print(f"\n== {n} {len(x)/SR:.1f} s, speech found:", " ".join(f"{a/SR:.2f}-{b/SR:.2f}" for a, b in segs))
        ways = {"whole": x, "trimmed as 740": take(x, trim_old(x, segs)),
                **{f"now, margin {m}": take(x, trim_new(x, segs, pad_ms=m)) for m in (125,)}}
        for k, y in ways.items():
            for _ in range(2):
                got, sec = ch.many([y[a:b] for a, b in cuts_old(y)], lang)
                print(f"-- {k}: {len(y)/SR:.1f} s, {len(got)} piece(s), {sec:.2f} s, differences: {lost(said, ' '.join(got)) or 'none'}")
        print("   last text:", got)


def seams(max_s):
    """Many seams on purpose: the takes cut every [max_s] seconds, without and with the overlap."""
    ch = Chirp()
    for lang in ("hr", "en"):
        names = [f"{lang}_long", f"{lang}_para", f"{lang}_pauses"]
        x = np.concatenate([read(f"{CLIPS}/{n}.wav") for n in names])
        whole = " ".join(ch.many([read(f"{CLIPS}/{n}.wav") for n in names], lang)[0])
        for k, f, j in (("cut as 740", cuts_old, " ".join), ("overlap now", cuts_new, join)):
            r = f(x, max_s); got, sec = ch.many([x[a:b] for a, b in r], lang)
            print(f"-- {lang} {k}: {len(x)/SR:.0f} s in {len(r)} pieces, {sec:.2f} s, against the uncut text: {lost(whole, j(got)) or 'none'}")
            for a, b in zip(got, got[1:]): print("     seam:", " ".join(a.split()[-9:]), "|", " ".join(b.split()[:9]))


if __name__ == "__main__":
    if sys.argv[1:2] == ["seams"]: seams(int(sys.argv[2])); sys.exit()
    if sys.argv[1:2] == ["make"]: make(); make_numbers()
    else: measure(sys.argv[2:] or ["hr_pauses", "en_pauses"])
