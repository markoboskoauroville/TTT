#!/usr/bin/env python3
"""
TU1 (Marko, 24.12.2026): "please add feature to TTT in every run to check if there is new version
available and auto update". Pins the wiring; the rule itself is UpdateRuleTest.kt (run by CI).

    python3 scripts/test_update_every_run.py
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
K = ROOT / "app/src/main/kotlin/dev/patrickgold/florisboard"
failures: list[str] = []
checks = 0


def check(name: str, ok: bool) -> None:
    global checks
    checks += 1
    if not ok:
        failures.append(name)


def code(path: Path) -> str:
    if not path.exists():
        return ""
    t = re.sub(r"/\*.*?\*/", "", path.read_text(), flags=re.S)
    return re.sub(r"^\s*//.*$", "", t, flags=re.M)


def body(src: str, name: str) -> str:
    i = src.find(f"fun {name}(")
    j = src.find("\n    }", i)
    return src[i:j] if i >= 0 else ""


rule = code(K / "app/UpdateRule.kt")
upd = code(K / "app/AppUpdater.kt")
ime = code(K / "FlorisImeService.kt")
act = code(K / "app/FlorisAppActivity.kt")
root = code(K / "ime/window/ImeRootView.kt")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
ci = (ROOT / ".github/workflows/build-apk.yml").read_text()

check("the gate is ten minutes", "10 * 60 * 1000L" in rule)
check("the updater uses the rule", all(f"UpdateRule.{f}(" in upd for f in ("due", "newer", "quiet", "mayTry")))
check("the keyboard looks each time it comes up", "AppUpdater.keyboardShown(" in body(ime, "onStartInputView"))
check("the keyboard going away is told", "AppUpdater.keyboardHidden(" in body(ime, "onWindowHidden"))
check("a touch on the keyboard is known", "AppUpdater.touched()" in body(root, "dispatchTouchEvent"))
check("the settings screen looks at start and at each return",
      "AppUpdater.checkAtStart(this)" in act and "AppUpdater.resume(this)" in act)
check("no question is asked", upd != "" and "AlertDialog" not in upd and "LATER" not in upd)
check("the network is off the keyboard thread", "work(" in body(upd, "check") and "thread(" in body(upd, "work"))
check("a take, a sending, a reading or an open box holds the install",
      all(w in body(upd, "working") for w in ("DictateController.state", "VoicedGuard.inTake", "MaReader.state",
                                              "MaStyleBox.visible", "MaReSession")))
check("Android may update without a touch",
      "UPDATE_PACKAGES_WITHOUT_USER_ACTION" in manifest and "USER_ACTION_NOT_REQUIRED" in upd)
check("after the update it says so", "MY_PACKAGE_REPLACED" in manifest and "class UpdatedReceiver" in upd)
check("the update never opens the settings over his app", "getLaunchIntentForPackage" not in upd.split("class UpdatedReceiver")[-1])
check("the rule's unit tests run in CI", "*UpdateRuleTest" in ci)

print(f"update at every run: {checks} checks, {len(failures)} failed")
for f in failures:
    print(f"  FAIL  {f}")
sys.exit(1 if failures else 0)
