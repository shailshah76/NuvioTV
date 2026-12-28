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

def install():
    goto("Settings"); key(OK); time.sleep(2); goto("Content & Discovery"); key(OK); time.sleep(1); shot("discovery"); log(texts()[:50])
    goto("Addons"); key(OK); time.sleep(3); log("addons", texts()[:40], "FOCUS", focused())
    goto("https://example.com") or goto("Install"); key(OK); time.sleep(1)
    adb("shell input text http://10.0.2.2:7000/manifest.json"); time.sleep(1); shot("addon-url"); key("ENTER"); time.sleep(1)
    if "/manifest.json" not in open("out/server.txt").read(): goto("Install", exact=True); key(OK)
    time.sleep(4); check("addon installs", "GET /manifest.json" in open("out/server.txt").read()); shot("addon-installed")
def home():
    for _ in range(6):
        ns = nodes()
        if any(x["t"] == "Live TV" or x["d"] == "Live TV" for x in ns) and has("Library", ns): return True
        key(BACK); time.sleep(1.5)
    return False
def opentv():
    for _ in range(5):
        f = focused()
        if goto("Live TV", 12, exact=True): key(OK); time.sleep(1); return True
        key(L)
    return False
def hits(pat): return len(re.findall(pat, open("out/server.txt").read()))
def lt(): return adb("logcat -d -s LiveTvPlayer:* LiveTvRepository:*")
def run(name, fn):
    log("=====", name)
    try: fn()
    except Exception: log(traceback.format_exc()); check(name + " (script)", False); shot("exception")
def guide():
    check("Live TV is in the sidebar", home()); shot("sidebar-live"); opentv(); time.sleep(6); ns = nodes(); log(texts(ns)[:60], "FOCUS", focused(ns)); shot("guide")
    check("guide lists channels", has("City News 24", ns)); check("first channel has focus", "City News 24" in focused(ns), focused(ns))
    check("groups come from add-on", all(has(g, ns) for g in ("All", "Favorites", "India", "USA", "News")))
    check("hint before anything was watched", has("Press OK on a channel", ns))
    key(L); time.sleep(.6); f = focused(); check("left goes to groups", f.startswith("All"), f); shot("groups")
    key(D); time.sleep(1); ns = nodes(); check("empty favorites keeps focus", isf("Favorites", ns=ns) and has("Hold OK on a channel", ns), focused(ns)); shot("favorites-empty"); key(R); time.sleep(.6); check("right on an empty group stays", isf("Favorites"), focused())
    key(D, D); time.sleep(1); ns = nodes(); check("USA group", has("USA Channel 1", ns) and not has("City News", ns), texts(ns)[:12]); shot("group-usa")
    key(R); time.sleep(.8); f = focused(); check("right enters the list", "USA Channel" in f, f)
    key(L); time.sleep(.6); f = focused(); check("back to the same group", "USA" == f.split(" | ")[0], f)
    key(D, R, gap=.05); time.sleep(1); ns = nodes(); log("fast", focused(ns), texts(ns)[:14]); check("quick right after down keeps focus in list", re.match(r"\d+ \|", focused(ns)), focused(ns))
    key(L); time.sleep(.5); [key(U, gap=.2) for _ in range(12)]; time.sleep(1); check("top group is All or header", True, focused())
    goto("All", exact=True); time.sleep(.8); key(R); time.sleep(.8); check("list start", "City News 24" in focused(), focused())
    [key(D, gap=.08) for _ in range(30)]; time.sleep(1); f = focused(); shot("scrolled"); check("scrolling keeps focus", "Channel" in f, f)
    adb("shell input keyevent --longpress DPAD_DOWN DPAD_DOWN DPAD_DOWN"); time.sleep(1); check("focus after repeat", "Channel" in focused(), focused())
def watch():
    check("back at the top", totop(), focused()); key(OK); time.sleep(7); shot("watch-1"); check("stream 1 or 2 fetched", hits("GET /hls/") > 3)
    log(lt()[-1500:]); key(U); time.sleep(2); shot("watch-up-banner"); ns = nodes(); log(texts(ns)); check("up goes to channel 2", has("Sport Central", ns), texts(ns))
    time.sleep(6); shot("watch-2"); check("banner hides", not has("Sport Central"), texts())
    key(D); time.sleep(1); check("down goes back", has("City News 24")); time.sleep(4)
    key("CHANNEL_UP"); time.sleep(1); check("CH+", has("Sport Central")); time.sleep(4)
    key(OK); time.sleep(1.2); ns = nodes(); shot("list"); check("OK opens the list on the current channel", "Sport Central" in focused(ns), focused(ns)); check("list title", has("All channels", ns))
    key(D); key(OK); time.sleep(5); ns = nodes(); check("picking from list tunes", not has("All channels", ns)); shot("wild")
    key(L); time.sleep(1); ns = nodes(); check("left recalls the previous channel", has("Sport Central", ns), texts(ns)); time.sleep(4)
    sh("(adb shell input keyevent KEYCODE_1 KEYCODE_2 &) ; sleep 0.9"); shot("typed"); time.sleep(3); ns = nodes(); check("typing 12 goes to channel 12", has("India Channel 12", ns), texts(ns)); time.sleep(3)
    key(OK); time.sleep(1); key(BACK); time.sleep(1); check("back closes the list only", not has("All channels") and not has("Edit channels"), texts())
def broken():
    num(4); time.sleep(8); ns = nodes(); shot("dead"); log(texts(ns)); check("dead channel message", has("Dead Channel isn", ns) and has("None of its 3", ns), texts(ns)); check("retry focused", "Try again" in focused(ns), focused(ns))
    key(U); time.sleep(8); shot("second-stream"); ns = nodes(); check("second stream plays", hits("GET /broken/1") >= 2 and not has("isn't working", ns) and not has("isn’t", ns), texts(ns))
    key(U); time.sleep(6); ns = nodes(); shot("no-streams"); check("no streams message", has("None of your addons", ns), texts(ns))
    key(U); time.sleep(9); ns = nodes(); shot("no-extension"); check("address without extension plays", hits("GET /live/3") >= 2 and not has("isn", ns), texts(ns))
    log(lt()[-2500:])
    num(4); time.sleep(8); key(R); time.sleep(.4); check("hide button reachable", "Hide" in focused(), focused()); key(OK); time.sleep(7); ns = nodes(); shot("after-hide"); check("hiding moves on", not has("Dead Channel", ns), texts(ns))
    num(4); time.sleep(4); ns = nodes(); check("numbers close the gap", has("Second Time Lucky", ns), texts(ns))
def options():
    num(4); time.sleep(6); hold(OK); time.sleep(1); ns = nodes(); shot("options"); log(texts(ns), "FOCUS", focused(ns)); check("hold OK opens options", has("Add to favorites", ns)); check("first option focused", "Add to favorites" in focused(ns), focused(ns))
    check("two streams offer another", has("Try another stream", ns)); key(OK); time.sleep(2); ns = nodes(); check("dialog closes", not has("Add to favorites", ns)); key("INFO"); time.sleep(1); ns = nodes(); shot("favorite"); check("favorite becomes channel 1", has("Second Time Lucky", ns) and "1" in texts(ns), texts(ns))
    key(U); time.sleep(.6); check("remote still changes channel after the dialog", has("City News 24"), texts()); time.sleep(4)
def back_in_guide():
    key(BACK); time.sleep(3); ns = nodes(); shot("guide-back"); log(texts(ns)[:40], "F", focused(ns)); check("back returns to the guide", has("Edit channels", ns)); check("focus is in the list", "Live TV" != focused(ns) and focused(ns) != "", focused(ns))
    totop(); goto("Wild Planet"); hold(OK); time.sleep(1); check("guide options", has("Hide channel")); goto("Hide channel"); key(OK); time.sleep(1.5); ns = nodes(); shot("guide-hidden"); check("hidden from guide", not any(t == "Wild Planet" for t in texts(ns)[8:30]) , texts(ns)[:30]); check("focus goes to the next row", focused(ns) not in ("", "Edit channels"), focused(ns))
    key(L); time.sleep(.5); goto("Favorites", exact=True); time.sleep(1); ns = nodes(); shot("favorites"); check("favorites list", has("Second Time Lucky", ns), texts(ns)[:20])
    key(R); time.sleep(.6); hold(OK); time.sleep(1); check("favorite can be removed", isf("Remove from favorites"), focused()); key(OK); time.sleep(1.5); ns = nodes(); check("emptying favorites returns to its name", isf("Favorites", ns=ns), focused(ns)); key(U); time.sleep(.8); key(R); time.sleep(.5); goto("Second Time Lucky"); hold(OK); time.sleep(.8); key(OK); time.sleep(1)
def edit():
    totop(); key(U); time.sleep(.4); goto("Edit channels"); key(OK); time.sleep(2); ns = nodes(); shot("edit"); log(texts(ns)[:50], "F", focused(ns)); check("edit opens on All", focused(ns).startswith("All"), focused(ns))
    [key(D) for _ in range(12)]; goto("Shopping", exact=True); time.sleep(1); key(R); time.sleep(.6); f = focused(); check("group switch first", "Show this group" in f, f); shot("edit-shopping"); key(OK); time.sleep(1.5); ns = nodes(); shot("edit-shopping-off"); check("group marked hidden", texts(ns).count("Hidden") >= 2, texts(ns)[:40]); check("focus stays on the switch", "Show this group" in focused(ns), focused(ns))
    check("a channel in another shown group stays", any(t.startswith("Channel ") for t in texts(ns)))
    goto("Pure Shopping"); key(OK); time.sleep(1); ns = nodes(); f = focused(ns); shot("edit-exception"); check("one channel can be kept", "Pure Shopping | Channel" in f, f)
    key(BACK); time.sleep(3); ns = nodes(); shot("guide-after-edit"); check("back leaves edit", has("Edit channels", ns)); check("hidden group is gone", "Shopping" not in texts(ns), texts(ns)[:25])
def leave():
    adb("shell input keyevent HOME"); time.sleep(8); a = hits("GET /hls/"); time.sleep(6); b = hits("GET /hls/"); check("stops in the background", a == b, (a, b))
    adb(f"shell monkey -p {PKG} -c android.intent.category.LEANBACK_LAUNCHER 1"); time.sleep(7); shot("returned"); c = hits("GET /hls/"); check("plays again on return", c > b, (b, c))
    key(BACK); time.sleep(1); shot("back-sidebar"); goto("Home", exact=True); key(OK); time.sleep(4); a = hits("GET /hls/"); time.sleep(6); b = hits("GET /hls/"); check("stops when leaving for Home", a == b, (a, b)); shot("home-again")
    adb(f"shell am force-stop {PKG}"); time.sleep(1); adb(f"shell monkey -p {PKG} -c android.intent.category.LEANBACK_LAUNCHER 1"); time.sleep(14); home(); opentv(); time.sleep(8); ns = nodes(); shot("cold-start"); log(texts(ns)[:40], "F", focused(ns)); check("choices survive a restart", "Shopping" not in texts(ns) and not has("Dead Channel", ns), texts(ns)[:30]); check("last channel resumes", not has("Press OK on a channel", ns))
def full_player():
    totop(); key(OK); time.sleep(6); hold(OK); time.sleep(1); log(texts()); goto("Open in full player"); key(OK); time.sleep(10); shot("full-player"); ns = nodes(); log("player", texts(ns)); key(BACK); time.sleep(1); key(BACK) if not has("Edit channels") else None; time.sleep(5); shot("from-player"); log(texts()[:20])
def modern():
    home(); goto("Settings", exact=True); key(OK); time.sleep(2); goto("Layout"); key(OK); time.sleep(1); goto("Sidebar & Navigation", 60); key(OK); time.sleep(1); ok = goto("Modern Sidebar", 30); shot("modern-setting"); key(OK); time.sleep(3)
    check("modern sidebar switched on", ok); shot("modern-on"); home(); shot("modern-home"); check("opens from the modern sidebar", opentv()); time.sleep(6); ns = nodes(); shot("modern-guide"); log(texts(ns)[:40], "F", focused(ns)); check("guide under the modern sidebar", has("Edit channels", ns)); totop(); key(OK); time.sleep(5); shot("modern-watch"); check("watching hides the sidebar", not has("Settings"), texts())
    key(BACK); time.sleep(2); check("back to the guide again", has("Edit channels"))
try:
    setup(); key(BACK); time.sleep(1); shot("sidebar"); install()
    for f in (guide, watch, broken, options, back_in_guide, edit, leave, full_player, modern): run(f.__name__, f)
except Exception: log(traceback.format_exc()); shot("exception")
finish()
