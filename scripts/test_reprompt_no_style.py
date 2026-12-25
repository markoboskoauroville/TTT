#!/usr/bin/env python3
"""
Reprompting = no styling (13.12.2026).

Marko: "When I am reprompting then I don't need styling ... so it doesn't create this effect of styling inside styling
which is confusing. Styling badge and transcription should be off automatically when I am in the process of reprompting."

    python3 scripts/test_reprompt_no_style.py

Checked in the source (no device needed).
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KT = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard/dictate"
box = (KT / "MaStyleBox.kt").read_text()
dc = (KT / "DictateController.kt").read_text()
rep = (KT / "MaRepromptActivity.kt").read_text()
failures = []


def check(name, ok):
    if not ok:
        failures.append(name)


act = box[box.index("class MaStyleBoxActivity"):]
badge = box[box.index("internal fun MaStyleBadge("):]
check("the box counts as a reprompt window while it is on screen",
      "MaStyleBox.repromptWindowOpened()" in act and "MaStyleBox.repromptWindowClosed()" in act)
check("the old reprompt window counts too",
      "MaStyleBox.repromptWindowOpened()" in rep and "MaStyleBox.repromptWindowClosed()" in rep)
check("a counter, so a late close of an old window cannot end a newer reprompt",
      "windows = (windows - 1).coerceAtLeast(0)" in box and "reprompting = windows > 0" in box)
check("the badge shows OFF while reprompting", "fun badgeProvider(c: Context, lang: String = lang()): String = if (reprompting) OFF else shownProvider(c, lang)" in box
      and "MaStyleBox.badgeProvider(context, lang)" in badge)
check("the badge cannot be cycled while reprompting", "clickable(enabled = !paused)" in badge)
check("his saved choice is not touched by a reprompt (no setOn/setProvider in the window hooks)",
      "setOn(" not in box[box.index("fun repromptWindowOpened"):box.index("fun badgeProvider")]
      and "setProvider(" not in box[box.index("fun repromptWindowOpened"):box.index("fun badgeProvider")])
check("no phone style or spell check on a reprompt dictation",
      "if (!prefs.dictate.maAiCorrectDictation.get() || reprompting) local" in dc)
check("no auto-format or auto-apply prompts on a reprompt dictation",
      "val processed = if (reprompting) checked else if (alreadyFormatted" in dc)
check("a reprompt dictation never opens the style box", "MaStyleBox.on(context) && !MaStyleBox.repromptingNow()" in dc)

if failures:
    for f in failures:
        print("FAIL:", f)
    sys.exit(1)
print("reprompt no style: all checks passed")
