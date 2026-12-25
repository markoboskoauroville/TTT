#!/usr/bin/env python3
"""
Test 1 for Marko's standing rules, enforced by the build instead of by memory (13.11.2026: "where is the hole in the
system? Why it's not constantly improving?"). The rules were written in the skill and still broken; now a push that
breaks them fails CI.

  1. No key / token / password text field anywhere in the app: keys enter only through "Import keys from file".
  2. The new TTT screens use the host look (.claude/skills/ttt-design): MaHost colours and keys, no Material default
     buttons, no title bar, no DropdownMenu; the feature row's long-press panels are MaKeyPanel.
  3. A recorder outside the keyboard reuses the keyboard's readout (MaRecorderReadout).

    python3 scripts/test_host_rules.py
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard"
failures, checks = [], 0


def check(name, ok, detail=""):
    global checks
    checks += 1
    if not ok:
        failures.append(f"{name}: {detail}")


def code(path):
    t = path.read_text()
    t = re.sub(r"/\*.*?\*/", "", t, flags=re.S)
    return re.sub(r"^\s*//.*$", "", t, flags=re.M)


# 1. no key fields
KEYWORDS = re.compile(r"(api[ _-]?key|key_label|token|password|paste the|secret)", re.I)
fields = 0
for f in SRC.rglob("*.kt"):
    t = code(f)
    for m in re.finditer(r"\b(Outlined)?TextField\s*\(", t):
        fields += 1
        block = t[m.start():m.start() + 900]
        lab = re.search(r"label\s*=\s*\{[^}]*\}", block)
        bad = (lab and KEYWORDS.search(lab.group(0))) or "PasswordVisualTransformation()" in block.split("\n\n")[0]
        if "isSecret" in block:
            bad = False  # the generic settings field; checked below by its callers
        check(f"no key field in {f.relative_to(SRC)}", not bad, (lab.group(0) if lab else "password field")[:80])
callers = [f for f in SRC.rglob("*.kt") if re.search(r"isSecret\s*=\s*true", code(f))]
check("no caller asks for a secret field", not callers, ", ".join(str(c.relative_to(SRC)) for c in callers))

# 2. host look on the new screens
HOST = ["dictate/MaReChatActivity.kt", "dictate/MaHistoryActivity.kt", "dictate/ui/MaKeyPanel.kt", "dictate/MaRePopup.kt", "dictate/MaStyleBox.kt"]
for rel in HOST:
    t = code(SRC / rel)
    for bad in ["FilledTonalButton(", "FloatingActionButton(", "DropdownMenu(", "TopAppBar(", "Brush.linearGradient"]:
        check(f"{rel} has no {bad}", bad not in t)
for rel in ["dictate/MaReChatActivity.kt", "dictate/MaHistoryActivity.kt", "dictate/MaRePopup.kt"]:
    t = code(SRC / rel)
    check(f"{rel} uses MaHost", "MaHost." in t)
    stray = [c for c in re.findall(r"Color\(0x[0-9A-Fa-f]{8}\)", t) if c not in ("Color(0x33E8B15C)", "Color(0x1FFFFFFF)")]
    check(f"{rel} has no own colours", not stray, ", ".join(sorted(set(stray))))
chat = code(SRC / "dictate/MaReChatActivity.kt")
check("RE chat has no title bar", "\"RE Magic\"" not in chat)
check("RE chat recorder is the keyboard readout", "MaRecorderReadout(" in chat)
row = code(SRC / "dictate/ui/MaFeatureRow.kt")
i = row.find("MaFeatureKey.REPROMPT ->")
j = row.find("MaFeatureKey.WHATSAPP ->", i)
pop = code(SRC / "dictate/MaRePopup.kt")
check("RE pop-up: ordinary entry box, Accept and Reprompt keys", "BasicTextField(" in pop and '"Accept"' in pop and '"Reprompt"' in pop and "TextField(" not in pop.replace("BasicTextField(", ""))
check("RE pop-up works in the background (MaReSession on MaReChat.scope, delivered when closed)", "object MaReSession" in pop and "MaReChat.scope.launch {" in pop and "deliverInBackground(" in pop and "rememberCoroutineScope" not in pop)
check("RE pop-up shows the whole chat, foldable", "LazyColumn(" in pop and "UnfoldMore" in pop and "MaReChat.load()" in pop)
check("RE: long press on any message copies it (pop-up and full chat)", pop.count("maCopyOnLongPress(") >= 3 and chat.count("maCopyOnLongPress(") >= 2 and "onLongClick" in pop)
# NO DOWNGRADES (Marko, 21.11.2026): features he uses that a UI rewrite once dropped are pinned here.
retx = code(SRC / "app/settings/dictate/HistoryRetranscribe.kt")
check("History re-transcribe: HR/ENG switch at the top, the kept text saves its language",
      '"HR  Croatian"' in retx and '"ENG  English"' in retx and "onKeep(result!!.text.trim(), result!!.lang)" in retx
      and "DictateHistoryStore.setLanguage(" in code(SRC / "dictate/MaHistoryActivity.kt"))
check("RE reads the whole message in the field (select all + copy as the last way) and shows it as 'Your message'",
      "readWholeField(" in row and "android.R.id.selectAll" in code(SRC / "dictate/MaReChat.kt")
      and "showFieldText(MaReChat.fieldText)" in pop and "FieldBox(" in pop)
fixhr = code(SRC / "dictate/nlp/MaCroatianFix.kt")
check("Croatian fix never swaps a known word for another (21.11.2026: opciji, stvarom stay)", "known < RARE" not in fixhr and "RARE_MARGIN" not in fixhr)
sync = code(SRC / "dictate/nlp/MaCorrectionsSync.kt")
dc = code(SRC / "dictate/nlp/MaDictationCorrections.kt")
check("Shared corrections: MANTRA_CORRECTIONS, own device file only, union merge, applied rules are the union",
      "MANTRA_CORRECTIONS" in sync and "learned/${own.name}" in sync and "fun merge(" in sync and "sumOf { it.count }" in sync
      and "MaCorrectionsSync.recordLocal(" in dc and "_effective.value, MaLanguage.active()" in dc
      and "MaCorrectionsSync.offerTokens(" in code(SRC / "dictate/engines/KeyImporter.kt"))
acc = code(SRC / "dictate/overlay/DictateAccessibilityService.kt")
check("NO DOWNGRADES: the hairline VU meter shows on every recording (keyboard up or not) at the very top",
      "state is DictateController.UiState.Recording\n" in acc and "&& !imeUp" not in acc
      and "LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS" in code(SRC / "dictate/overlay/MaRecordingLine.kt"))
api = code(SRC / "app/settings/dictate/MaApiScreen.kt")
check("API entry: first in the default order, A-key icon, one file picker, no text fields",
      "MaSettingsEntry.API," in code(SRC / "app/settings/MaSettingsOrder.kt") and "MaSettingsEntry.API -> MaApiIcon" in code(SRC / "app/settings/MaSettingsOrderScreen.kt")
      and "KeyImporter.importUris(" in api and "TextField(" not in api)
check("Settings sync: the repository comes from the token, never typed",
      "fun discoverRepo(" in code(SRC / "dictate/MaSettingsSync.kt") and "OutlinedTextField(" not in code(SRC / "app/settings/dictate/MaSettingsSyncScreen.kt"))
imp = code(SRC / "dictate/engines/KeyImporter.kt")
check("API screen lists every key and tests them all without removing any, plain-word answers, never a key value",
      "KeyImporter.testAll(" in api and "KeyImporter.rows(" in api and '"Test all keys"' in api
      and "fun testAll(" in imp and "fun explain(" in imp and "setLines" not in imp[imp.index("fun testAll("):imp.index("suspend fun retest(")])
box = code(SRC / "dictate/MaStyleBox.kt")
ctrl2 = code(SRC / "dictate/DictateController.kt")
check("The box: four tabs, Type, model row (Sonnet default, Opus, Haiku, Groq), host look",
      '"Original", "Style", "Reprompt", "New message"' in box and '"Type"' in box and "MaReEngine.SONNET, MaReEngine.OPUS, MaReEngine.HAIKU, MaReEngine.QWEN" in box
      and "MaHost." in box and not re.findall(r"Color\(0x[0-9A-Fa-f]{8}\)", box))
check("A dictation opens the box when the Style badge is on, never from inside the box",
      "MaStyleBox.openAfterDictation(" in ctrl2 and "!MaStyleBox.visible && MaStyleBox.on(context)" in ctrl2
      and "MaStyleBadge()" in code(SRC / "dictate/ui/MaRecordMeter.kt"))
check("Type goes into the field he came from (never sent)", "MaReResult.acceptFor(" in box)
# NO DOWNGRADES for the box as a thread (Marko, 13.12.2026): every action of the tabbed box stays, in sight.
scr = box[box.index("private fun StyleBoxScreen("):box.index("private fun AskedBalloon(")]
check("NO DOWNGRADES: the box keeps its four tab keys, Type, Send, Send Source, Copy, Close, the model row, the instruction box with Send on Enter",
      '"Original", "Style", "Reprompt", "New message"' in scr and '"Type"' in scr and '"Send"' in scr and '"Send Source"' in scr
      and "Icons.Default.ContentCopy" in scr and "Icons.Default.Close" in scr and "b.pickEngine(app, e)" in scr
      and "keyboardActions = KeyboardActions(onSend = { send() })" in scr and "BackHandler { onClose() }" in scr)
check("NO DOWNGRADES: Original, Style and every new message can still be edited by hand in the box",
      "onEdit = { b.original = it }" in scr and "onEdit = { b.styled = it }" in scr and "onEdit = { s.text = it }" in scr
      and "value = text, onValueChange = onEdit" in box)
check("The box is a thread: every version on screen top to bottom, each with its own T-arrow Type key, as tall as the screen",
      "LazyColumn(" in scr and "b.replies.forEachIndexed" in scr and "weight(1f, fill = false)" in scr
      and "icon = MaTypeArrowIcon" in box and "maxText" not in box and "animateScrollToItem(rows.lastIndex)" in scr)
check("The thread lives in the session object, not in the window (rule 26)",
      "val replies = mutableStateListOf<Step>()" in box and "var instruction by mutableStateOf(\"\")" in box
      and "var instruction by remember" not in scr)
check("Settings: Auto correction and AI holds the style switch and the engine", '"Auto correction and AI"' in code(SRC / "app/settings/dictate/MaAutoScreen.kt")
      and "MaStyleBox.setOn(" in code(SRC / "app/settings/dictate/MaAutoScreen.kt") and "MaReEngine.setEngine(ctx, e, lang)" in code(SRC / "app/settings/dictate/MaAutoScreen.kt"))
# NO DOWNGRADES, TTL1 (Marko, 25.12.2026): "TTT must have settings for Opus correction, or any other model that corrects the
# text automatically, styling and grammar, separately for Croatian and English. Now when I long press ... E and switch to
# Opus, Opus is on for both languages. This is not the way I want it to work." The style setting is one per language, and
# every place that shows or changes it says and uses its own language. The rule itself: MaStyleLangTest (CI).
lng = code(SRC / "dictate/MaStyleLang.kt")
auto = code(SRC / "app/settings/dictate/MaAutoScreen.kt")
eng = code(SRC / "dictate/MaReEngine.kt")
start = code(SRC / "FlorisApplication.kt")
check("NO DOWNGRADES: the style setting is one per language in ONE module (switch, engine, ticked engines), no Android in it",
      "object MaStyleLang" in lng and "val LANGS = listOf(HR, EN)" in lng and "import android" not in (SRC / "dictate/MaStyleLang.kt").read_text()
      and all(("fun %s(s: Store, lang: String" % n) in lng for n in ("on", "setOn", "engine", "setEngine", "ticked", "setTicked", "steps", "provider", "setProvider", "nextProvider")))
check("NO DOWNGRADES: nothing reads or writes the old single setting but the one-time copy",
      [str(f.relative_to(SRC)) for f in SRC.rglob("*.kt") if "maReEngine" in code(f)] == ["dictate/MaReEngine.kt"] or
      sorted(str(f.relative_to(SRC)) for f in SRC.rglob("*.kt") if "maReEngine" in code(f)) == ["app/AppPrefs.kt", "dictate/MaReEngine.kt"])
check("NO DOWNGRADES: the old single setting is copied to both languages once, after the settings are loaded",
      "fun split(s: Store, on: Boolean, engine: String?, steps: String?): Boolean" in lng and "if (isSplit(s)) return false" in lng
      and "MaStyleLang.split(disk, oldOn, oldEngine, oldSteps)" in box and "preferenceStoreLoaded" in box
      and start.index("preferenceStoreLoaded.value = true") < start.index("MaStyleBox.attach(this@FlorisApplication)"))
check("NO DOWNGRADES: no style function of the box is without its language",
      all(re.search(r"fun %s\(c: Context(, \w+: \w+)*, lang: String = lang\(\)\)" % n, box)
          for n in ("on", "setOn", "ticked", "setTicked", "steps", "provider", "shownProvider", "setProvider", "nextProvider", "badgeProvider", "setEngineOf")))
check("NO DOWNGRADES: the STYLE row of the H/E panel shows and changes the language of the key it was opened from",
      "MaStyleBox.shownProvider(context, lang)" in row and "MaStyleBox.steps(context, lang)" in row and "MaStyleBox.setProvider(context, pv, lang)" in row
      and '"STYLE " + dev.patrickgold.florisboard.dictate.MaStyleLang.badge(lang)' in row
      and not re.search(r"MaStyleBox\.(shownProvider|steps|setProvider|provider|nextProvider)\(context(, pv)?\)", row))
bdg = box[box.index("internal fun MaStyleBadge("):]
check("NO DOWNGRADES: the recorder badge is the setting of the language being dictated, a tap changes that language only",
      "prefs.dictate.activeInputLanguage.collectAsState()" in bdg and "val lang = MaStyleLang.lang(code)" in bdg
      and "MaStyleBox.badgeProvider(context, lang)" in bdg and "MaStyleBox.setProvider(context, MaStyleBox.nextProvider(context, pv, lang), lang)" in bdg)
check("NO DOWNGRADES: Settings has Croatian and English, each with its own switch, engine and badge steps",
      "for (lang in dev.patrickgold.florisboard.dictate.MaStyleLang.LANGS)" in auto and "MaStyleBox.on(ctx, lang)" in auto
      and "MaStyleBox.setOn(ctx, styleOn, lang)" in auto and "MaReEngine.engine(lang)" in auto and "MaReEngine.setEngine(ctx, e, lang)" in auto
      and "MaStyleBox.ticked(ctx, lang)" in auto and "MaStyleBox.setTicked(ctx, e, !isOn, lang)" in auto
      and '"AI: $langName (the $key key)"' in auto and '"Memory, skill and screen reading"' in auto)
check("NO DOWNGRADES: the box's model row changes the engine of the language of the dictation in the box, and says which",
      "lang = MaLanguage.dictation()" in box and "engine = MaStyleLang.engine(store(context), lang)" in box
      and "setEngineOf(app, e, lang); engine = e" in box and "Text(MaStyleLang.badge(b.lang)" in scr)
check("NO DOWNGRADES: a request of the box runs on the engine of its own language, whatever the other language holds",
      "withContext(Dispatchers.IO + MaReEngine.Pinned(use))" in box and "coroutineContext[Pinned]" in eng
      and "MaReEngine.here() == MaReEngine.QWEN" in ctrl2 and "when (here())" in eng)
check("NO DOWNGRADES: a dictation is styled by the setting of the key it was made with (H = Croatian, E = English)",
      "fun lang(): String = MaLanguage.dictation()" in box and "fun dictation(): String" in code(SRC / "dictate/MaLanguage.kt")
      and "fun on(c: Context, lang: String = lang()): Boolean = MaStyleLang.on(store(c), lang)" in box)
check("NO DOWNGRADES: the adb remote reads and sets the style of one language (rule 19: EngineJobs and ttt_remote together)",
      '"dev.ttt.remote.STYLE"' in code(SRC / "dictate/engines/EngineJobs.kt") and "box.setProvider(app, v, l)" in code(SRC / "dictate/engines/EngineJobs.kt")
      and "dev.ttt.remote.STYLE" in (ROOT / "app/src/main/AndroidManifest.xml").read_text()
      and 'call("dev.ttt.remote.STYLE"' in (ROOT / "tools/ttt_remote.py").read_text()
      and 'call("dev.ttt.remote.RE_ENGINE", 20, l=pos[0], e=pos[1])' in (ROOT / "tools/ttt_remote.py").read_text())
appk = code(SRC / "FlorisApplication.kt")
check("FAST START: the keyboard can draw before the word model, books, sync and model checks load; every step is timed (TTT-START)",
      appk.index("preferenceStoreLoaded.value = true") < appk.index("MaNgram.initialize(this@FlorisApplication)")
      and "Thread.sleep(120_000L)" in appk and 'MaStartLog.mark("keyboard on screen for the first time")' in code(SRC / "FlorisImeService.kt"))
check("RE usage habits are logged", "MaReHabits.note(" in pop and "usage_habits" in code(SRC / "dictate/MaReChat.kt"))
check("RE pop-up opens from the RE key", "popup = MaReChat.popupOn(context)" in chat)
check("RE long press is the key panel", "MaKeyPanel(" in row[i:j] and "DropdownMenu" not in row[i:j])

# 3. the GitHub token and the GIF key come from files
imp = code(SRC / "dictate/engines/KeyImporter.kt")
check("key picker takes the GitHub token", "github_pat_" in imp and "MaRemoteDb.saveToken" in imp)
check("key picker takes the KLIPY key", "klipyApiKey.set" in imp)
db = code(SRC / "dictate/MaRemoteDb.kt")
check("RE memory files are synced", '"re/"' in db)

for f in failures:
    print("FAIL", f)
print(f"host rules, test 1: {checks} checks, {len(failures)} failed ({fields} text fields examined)")
sys.exit(1 if failures else 0)
