#!/usr/bin/env python3
"""
The style box as a thread (13.12.2026).

Marko: "I want in this style edit mode that I always see the previous message ... For each step, it's like a chat
interface, vertically from the top to the bottom. Original, first step, and then when I reprompt, third step. I already
see all three messages, and I can send any one of them ... make an icon at each of these windows ... a T, which means
type, and the arrow, so I can type any of them."

    python3 scripts/test_box_thread.py

Checked in the source (no device needed); the emulator run is in TAKEOVER.md.
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard"
t = (KT / "dictate/MaStyleBox.kt").read_text()
icon = (KT / "dictate/ui/MaTypeArrow.kt").read_text()
jobs = (KT / "dictate/engines/EngineJobs.kt").read_text()
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
failures = []


def check(name, ok):
    if not ok:
        failures.append(name)


rep = t[t.index("fun reprompt(app: Context"):t.index("fun pickEngine(")]
scr = t[t.index("private fun StyleBoxScreen("):t.index("private fun AskedBalloon(")]
card = t[t.index("private fun VersionCard("):t.index("The Style badge on the recorder")]

check("a Reprompt answer is ADDED to the thread, never written over the last one", "replies.add(Step(t, writer(who), it))" in rep
      and "newMessage = it" not in rep)
check("a Reprompt still works from the source (rule 32)", "val msgs = repromptMsgs(original, styled, newMessage, t)" in rep)
check("the changed version a reprompt sends is the newest answer", "get() = replies.lastOrNull()?.text.orEmpty()" in t)
check("an instruction without an answer comes back into the box", rep.count("this@MaStyleBox.instruction = t") == 2)
check("a new dictation starts a new thread; the old one's late answers are ignored",
      "replies.clear()" in t and t.count("if (g != gen) return@withContext") == 2 and "newThread(text.trim())" in t)
check("the RE key on a field holding a version reopens the same thread",
      "replies.any { it.text.trim() == ft }" in t and "if (!sameThread) newThread(ft)" in t)
check("cards: Original first, then Style 1, then every instruction and its answer, then the one being written",
      scr.index("add(ThreadRow.Original)") < scr.index("add(ThreadRow.Style)") < scr.index("b.replies.forEachIndexed")
      < scr.index("add(ThreadRow.Writing)"))
check("card names: Original, Style 1, Reprompt n", '"Reprompt ${i + 1 + (if (hasStyle()) 1 else 0)}"' in t
      and 'name = "Original"' in scr and 'name = "Style 1"' in scr and "name = b.replyName(row.i)" in scr)
check("every card's T-arrow types exactly its own text", 'onTypeIt = { onType(b.original, "Original") }' in scr
      and 'onTypeIt = { onType(b.styled, "Style 1") }' in scr and "onTypeIt = { onType(s.text, b.replyName(row.i)) }" in scr
      and "icon = MaTypeArrowIcon" in card and "onTypeIt()" in card)
check("the T-arrow key is named for TalkBack and adb", 'contentDescription = "Type $name"' in card)
check("Type types through the one path (MaStyleBox.type -> acceptFor, never sent)",
      "if (MaStyleBox.type(text, which))" in t and "MaReResult.acceptFor(t, pkg, fieldId" in t)
check("the T-arrow glyph is a T and an arrow, tinted by the key", "M2.5,5 H12.5 M7.5,5 V19" in icon and "L21.5,14" in icon)
check("the newest version scrolls into view, also when an answer replaces the writing card",
      "LaunchedEffect(rows.size, b.replies.size, b.styled.isBlank())" in scr and "animateScrollToItem(rows.lastIndex)" in scr)
check("the box may take the whole screen (no 36 % cap)", "0.36f" not in t and "weight(1f, fill = false)" in scr)
check("a tap on a card chooses it for Type and Copy", "onChoose = { b.tab = MaStyleBox.NEW; b.pick = row.i }" in scr
      and "MaStyleBox.NEW -> b.picked()?.text.orEmpty()" in scr)
check("adb: dev.ttt.remote.BOX open / reprompt / state", '"dev.ttt.remote.BOX" ->' in jobs and "DictateController.openBoxForTest(" in jobs
      and "box.threadJson()" in jobs and 'android:name="dev.ttt.remote.BOX"' in manifest)

if failures:
    print("FAILED:", *failures, sep="\n  ")
    sys.exit(1)
print("box thread: 16 checks passed")
