import sys, traceback; sys.path.insert(0, "ci")
from drv import *
def setup():
    adb("shell settings put global window_animation_scale 1"); adb("logcat -c")
    adb(f"shell monkey -p {PKG} -c android.intent.category.LEANBACK_LAUNCHER 1"); time.sleep(20); shot("first")
    for step in range(12):
        ns = nodes(); log("setup", step, texts(ns)[:30], "FOCUS", focused(ns))
        if has("Continue without account", ns): goto("Continue without account"); key(OK); time.sleep(5)
        elif has("Advanced", ns): goto("Advanced"); key(OK); time.sleep(3); key(OK) if has("Continue") and goto("Continue") else None; time.sleep(3)
        elif has("Continue", ns): goto("Continue"); key(OK); time.sleep(5)
        else: break
    time.sleep(8); shot("home")
try:
    setup(); ns = nodes(); log("home", texts(ns)[:60]); key(BACK); time.sleep(1); shot("sidebar"); log("sidebar", texts()[:40], "FOCUS", focused())
    goto("Settings"); key(OK); time.sleep(3); shot("settings"); log(texts()[:60])
except Exception: log(traceback.format_exc()); shot("exception")
finish()
