"""A stand-in IPTV add-on: two TV catalogs with paging, and channels that work, half-work and do not work."""
import http.server, json, os, re, sys, time, urllib.parse
ROOT = sys.argv[1]
BASE = "http://10.0.2.2:7000"
GEN = ["News", "Sports", "Kids", "Music", "Movies", "Shopping", "Religious", "Documentary"]
SPECIAL = {
    "in1": ("City News 24", ["News"], "Headlines around the clock"),
    "in2": ("Sport Central", ["Sports"], "Live sport and highlights"),
    "in3": ("Wild Planet", ["Documentary"], "Wildlife films, day and night"),
    "in4": ("Dead Channel", ["Movies"], "Every stream of this one is broken"),
    "in5": ("Second Time Lucky", ["Music"], "First stream broken, second one works"),
    "in6": ("No Streams TV", ["Kids"], None),
    "in7": ("No Extension TV", ["News", "Shopping"], "Playlist address without .m3u8"),
    "in8": ("Pure Shopping", ["Shopping"], "Buy now"),
}
def channels(cat):
    if cat == "india":
        out = [(k, *v) for k, v in SPECIAL.items()]
        out += [(f"in{i}", f"India Channel {i}", [GEN[i % 8]], f"Test channel {i}") for i in range(9, 131)]
    else:
        out = [(f"us{i}", f"USA Channel {i}" if i != 5 else "USA Channel with a really very long name that cannot fit", [GEN[i % 8]], None) for i in range(1, 75)]
    return out
def meta(c):
    m = {"id": "iptv:" + c[0], "type": "tv", "name": c[1], "genres": c[2], "posterShape": "landscape"}
    if c[3]: m["description"] = c[3]
    if not c[0].endswith("9"): m["logo"] = f"{BASE}/logo/{c[0]}.png"
    m["poster"] = m.get("logo") or f"{BASE}/logo/missing.png"
    return m
MANIFEST = {"id": "org.test.iptv", "version": "1.0.0", "name": "Test IPTV", "description": "Test", "types": ["tv", "movie"],
  "resources": ["catalog", "meta", "stream"], "idPrefixes": ["iptv:"],
  "catalogs": [{"type": "tv", "id": "india", "name": "India", "extra": [{"name": "skip"}, {"name": "genre", "options": GEN}]},
               {"type": "tv", "id": "usa", "name": "USA", "extra": [{"name": "skip"}]},
               {"type": "movie", "id": "films", "name": "Films", "extra": [{"name": "skip"}]}]}
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, f, *a): print(time.strftime("%H:%M:%S"), f % a, flush=True)
    def send(self, body, ct="application/json", code=200):
        if not isinstance(body, bytes): body = json.dumps(body).encode()
        self.send_response(code); self.send_header("Content-Type", ct); self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*"); self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        p = urllib.parse.unquote(self.path.split("?")[0])
        if p == "/manifest.json": return self.send(MANIFEST)
        m = re.match(r"/catalog/(\w+)/(\w+)(?:/(.*))?\.json$", p)
        if m:
            t, cat, extra = m.groups(); q = dict(urllib.parse.parse_qsl(extra or "")); skip = int(q.get("skip", 0))
            if t == "movie":
                items = [{"id": f"iptv:mv{i}", "type": "movie", "name": f"Film {i}", "poster": f"{BASE}/logo/in{i}.png"} for i in range(1, 21)] if skip == 0 else []
                return self.send({"metas": items})
            return self.send({"metas": [meta(c) for c in channels(cat)[skip:skip + 50]]})
        m = re.match(r"/meta/(\w+)/iptv:(\w+)\.json$", p)
        if m:
            if m.group(1) == "movie": return self.send({"meta": {"id": "iptv:" + m.group(2), "type": "movie", "name": "Film " + m.group(2)[2:]}})
            c = next((c for c in channels("india") + channels("usa") if c[0] == m.group(2)), None)
            return self.send({"meta": meta(c)} if c else {}, code=200 if c else 404)
        m = re.match(r"/stream/(\w+)/iptv:(\w+)\.json$", p)
        if m:
            i = m.group(2); ok = lambda n: {"name": "Test", "title": f"Stream {n}", "url": f"{BASE}/hls/{n}/index.m3u8"}
            bad = lambda n: {"name": "Bad", "title": f"Bad {n}", "url": f"{BASE}/broken/{n}.m3u8"}
            s = {"in4": [bad(1), bad(2), bad(3)], "in5": [bad(1), ok(2)], "in6": [], "in7": [{"name": "x", "url": f"{BASE}/live/3"}]}.get(i)
            if s is None: s = [ok(int(re.sub(r"\D", "", i)) % 3 + 1), {"name": "evil", "url": "file:///data/local/tmp/x.ts"}]
            return self.send({"streams": s})
        m = re.match(r"/live/(\d)$", p)
        if m:
            t = open(f"{ROOT}/hls/{m.group(1)}/index.m3u8").read()
            t = re.sub(r"^(seg.*)$", rf"{BASE}/hls/{m.group(1)}/\1", t, flags=re.M)
            return self.send(t.encode(), "application/octet-stream")
        f = os.path.realpath(ROOT + p)
        if f.startswith(os.path.realpath(ROOT)) and os.path.isfile(f):
            ct = {"m3u8": "application/vnd.apple.mpegurl", "ts": "video/mp2t", "png": "image/png"}.get(f.rsplit(".", 1)[-1], "application/octet-stream")
            return self.send(open(f, "rb").read(), ct)
        self.send(b"no", "text/plain", 404)
http.server.ThreadingHTTPServer(("0.0.0.0", 7000), H).serve_forever()
