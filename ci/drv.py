import subprocess, time, re, os, xml.etree.ElementTree as ET
OUT = "out"; os.makedirs(OUT, exist_ok=True); PKG = "com.nuviodebug.com"
n = [0]; errs = [0]; recovering = [False]; slow = [0]; results = []
def sh(c, t=30):
    try:
        r = subprocess.run(c, shell=True, capture_output=True, text=True, errors="replace", timeout=t)
        if r.returncode and r.stderr.strip() and errs[0] < 40: errs[0] += 1; print("ERR", c[:80], r.stderr.strip()[:300], flush=True); open(f"{OUT}/err.txt", "a").write(c[:80] + " => " + r.stderr[:300] + "\n")
        if ("device offline" in r.stderr or "no devices" in r.stderr or "error: closed" in r.stderr) and not recovering[0]:
            recovering[0] = True
            for i in range(12):
                quiet = dict(shell=True, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
                for c2 in ["adb reconnect offline"] + (["adb kill-server", "adb start-server"] if i % 4 == 3 else []):
                    try: subprocess.run(c2, timeout=20, **quiet)
                    except subprocess.TimeoutExpired: pass
                time.sleep(5)
                try: up = subprocess.run("adb shell echo up", shell=True, capture_output=True, text=True, timeout=20).stdout.strip() == "up"
                except subprocess.TimeoutExpired: up = False
                if up: break
            else:
                open(f"{OUT}/abort", "w").write("offline"); print("device lost", flush=True); os._exit(3)
            recovering[0] = False; print("reconnected", flush=True)
            return sh(c, t)
        return r.stdout
    except subprocess.TimeoutExpired:
        slow[0] += 1
        if slow[0] > 6: open(f"{OUT}/abort", "w").write("hung"); print("device hung", flush=True); os._exit(3)
        return ""
def adb(c, t=30): return sh("adb " + c, t)
def key(*ks, gap=0.35):
    for k in ks: adb(f"shell input keyevent {k}"); time.sleep(gap)
U, D, L, R, OK, BACK, MENU = "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT", "DPAD_CENTER", "BACK", "MENU"
def hold(k): adb(f"shell input keyevent --longpress {k}"); time.sleep(0.8)
def shot(name):
    n[0] += 1; p = f"{OUT}/{n[0]:02d}-{name}"
    sh(f"adb exec-out screencap -p > {p}.png ; python3 -c \"from PIL import Image; i=Image.open('{p}.png').convert('RGB'); i.thumbnail((960,540)); i.save('{p}.jpg', quality=82)\" && rm {p}.png")
    log(f"[shot] {p}.jpg")
def log(*a):
    s = time.strftime("%H:%M:%S ") + " ".join(map(str, a)); print(s, flush=True); open(f"{OUT}/log.txt", "a").write(s + "\n")
def nodes():
    for _ in range(3):
        adb("shell rm -f /sdcard/u.xml"); adb("shell uiautomator dump /sdcard/u.xml", 40); x = adb("shell cat /sdcard/u.xml")
        try: root = ET.fromstring(x[x.index("<?xml"):] if "<?xml" in x else x)
        except Exception: time.sleep(1); continue
        r = []
        def walk(e, foc):
            f = foc or e.get("focused") == "true"
            b = re.findall(r"-?\d+", e.get("bounds", "")) or [0] * 4
            r.append(dict(t=e.get("text") or "", d=e.get("content-desc") or "", f=e.get("focused") == "true", inf=f, sel=e.get("selected") == "true", chk=e.get("checked") == "true", b=tuple(map(int, b))))
            for c in e: walk(c, f)
        walk(root, False); return r
    return []
def texts(ns=None): return [x["t"] or x["d"] for x in (ns or nodes()) if x["t"] or x["d"]]
def focused(ns=None):
    ns = ns or nodes(); return " | ".join(x["t"] or x["d"] for x in ns if x["inf"] and (x["t"] or x["d"]))
def has(s, ns=None): return any(s in t for t in texts(ns))
def wait(s, t=30):
    e = time.time() + t
    while time.time() < e:
        if has(s): return True
        time.sleep(1)
    return False
def goto(s, tries=40, exact=False):
    """Steers the remote towards the item showing s."""
    for it in range(tries):
        ns = nodes(); f = [x for x in ns if x["f"]]; m = lambda x: (s == (x["t"] or x["d"])) if exact else (s in x["t"] or s in x["d"])
        if any(m(x) and x["inf"] for x in ns): return True
        tg = [x for x in ns if m(x)]
        if not f: key(D); continue
        if not tg: key(D if it < tries // 2 else U, gap=.15); continue
        fb, tb = f[-1]["b"], tg[0]["b"]; fx, fy, tx, ty = (fb[0]+fb[2])/2, (fb[1]+fb[3])/2, (tb[0]+tb[2])/2, (tb[1]+tb[3])/2
        if tb[1] >= fb[3] - 5: key(D)
        elif tb[3] <= fb[1] + 5: key(U)
        elif tx > fx: key(R)
        else: key(L)
    return False
def num(s):
    for c in str(s): key(f"KEYCODE_{c}", gap=.15)
def isf(*names, ns=None):
    f = focused(ns).split(" | "); return any(x in f for x in names)
def totop():
    for _ in range(12):
        f = focused().split(" | ")
        if "1" in f: return True
        for _ in range(12): key(U, gap=.05)
        if isf("Edit channels"): key(D); 
        if not re.match(r"\d+$", focused().split(" | ")[0]): key(R)
    return False
def check(name, ok, info=""):
    results.append((name, bool(ok))); log("PASS" if ok else "FAIL", name, info)
def top(): return "\n".join(re.findall(r"mResumedActivity.*|topResumedActivity.*", adb("shell dumpsys activity activities")))
def crashes(): return adb("logcat -d -b crash")
def finish():
    c = crashes(); open(f"{OUT}/crash.txt", "w").write(c); check("no crash", PKG not in c and "FATAL" not in c)
    open(f"{OUT}/logcat.txt", "w").write("\n".join(l for l in adb("logcat -d", 120).splitlines() if re.search(r"LiveTv|AndroidRuntime|ExoPlayer|CatalogRepository|StreamRepo|nuvio.*E |ANR", l))[-400000:])
    log(f"{sum(o for _, o in results)}/{len(results)} passed; failed:", [a for a, o in results if not o])
