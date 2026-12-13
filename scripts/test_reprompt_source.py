#!/usr/bin/env python3
"""
A Reprompt works from the source message (12.12.2026).

Marko: "it reprompts my changed message. No. The whole system must understand the source message, and there is a changed
message ... Now the source is lost, because second step is looking in the first step, and is not connected to the source."

    python3 scripts/test_reprompt_source.py

Checked in the source (no device needed): the Reprompt request is built by repromptMsgs, Original is the message in the
field, the changed version (New message, else Style) goes along under CHANGED_PREFIX, and the old line that took the
newest text as the base is gone.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
t = (ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard/dictate/MaStyleBox.kt").read_text()
failures = []


def check(name, ok):
    if not ok:
        failures.append(name)


body = t[t.index("fun repromptMsgs("):t.index("/** Reprompt: his instruction")]
check("reprompt() builds its request with repromptMsgs", "val msgs = repromptMsgs(original, styled, newMessage, t)" in t)
check("the old base (newest text first) is gone", "newMessage.ifBlank { styled.ifBlank { original } }" not in t)
check("the source is Original", re.search(r"val source = original\.trim\(\)", body) is not None)
check("the source is the message in the field", "FIELD_PREFIX + source" in body)
check("the changed version is New message, else Style", "newMessage.ifBlank { styled }" in body)
check("the changed version is named as changed", "CHANGED_PREFIX + changed" in body)
check("a changed version equal to the source is not sent twice", "changed != source" in body)
check("the instruction comes last", body.rstrip().endswith("return out\n    }") and "out.add(MaReChat.Msg(true, instruction))" in body)
check("the model is told it is not the source", "NOT the source" in t and "Work from the" in t)
check("Send Source key types Original from any other tab", 'MaHostKey("Send Source"' in t and "onType(b.original, \"Original (Send Source)\")" in t)
order = [body.index("FIELD_PREFIX + source"), body.index("CHANGED_PREFIX + changed"), body.index("Msg(true, instruction)")]
check("order: source, changed version, instruction", order == sorted(order))

if failures:
    print("FAILED:", *failures, sep="\n  ")
    sys.exit(1)
print("reprompt source: 11 checks passed")
