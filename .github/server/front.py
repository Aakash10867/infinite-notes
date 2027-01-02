"""Stands where Supabase's front door is: passes calls on to PostgREST and the live server, and keeps pictures in memory. Only for tests."""
import http.server, urllib.request, urllib.error, urllib.parse, socket, threading, sys, json, re
pics = {}; ANON = open("/tmp/anon").read().strip(); off = [False]; lines = []
# A pretend Google Drive: only what the app uses, and it fails once in a while, as the real one does.
drive = {}; going = {}; trips = [0]
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def say(self, code, body=b"", kind="application/json"):
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def thing(self, k): d = drive[k]; return {"id": k, "name": d[0], "size": str(len(d[2]))}
    def keep(self, name, kind, body): k = f"f{len(drive) + len(going)}x{trips[0]}"; trips[0] += 1; drive[k] = (name, kind, body); self.say(200, json.dumps({"id": k}).encode())
    def do_DELETE(self): k = self.path.split("/")[-1]; self.say(204 if drive.pop(k, None) else 404)
    def do_PUT(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)); k = self.path.split("/")[-1]
        if k not in going: return self.say(404, b"{}")
        name, kind, had, hits = going[k]; going[k][3] += 1; r = self.headers.get("Content-Range", ""); total = int(r.split("/")[-1])
        # The second piece is refused once.
        if hits == 1: return self.say(503, b"{}")
        if "*/" not in r:
            a = int(re.search(r"(\d+)-", r).group(1))
            if a != len(had): return self.say(400, b"{}")
            had += body
        if len(had) == total: del going[k]; return self.keep(name, kind, bytes(had))
        self.send_response(308); self.send_header("Content-Length", "0")
        if had: self.send_header("Range", f"bytes=0-{len(had) - 1}")
        self.end_headers()
    def driving(self):
        u = urllib.parse.urlparse(self.path); q = urllib.parse.parse_qs(u.query)
        if u.path != "/drive/v3/files":
            k = u.path.split("/")[-1]; return self.say(200, drive[k][2], "application/octet-stream") if k in drive else self.say(404, b"{}")
        w = q.get("q", [""])[0]; m = re.match(r"(mimeType|name)='(.*)'", w); l = [k for k, d in drive.items() if not m or d[1 if m.group(1) == "mimeType" else 0] == m.group(2)]
        # Two at a time, so that the pages of a list are tried as well.
        a = int(q.get("pageToken", ["0"])[0]); j = {"files": [self.thing(k) for k in l[a:a + 2]]}
        if a + 2 < len(l): j["nextPageToken"] = str(a + 2)
        self.say(200, json.dumps(j).encode())
    def do_GET(self):
        if self.path.startswith("/drive/"): return self.driving()
        if self.path.startswith("/realtime/v1/websocket"): return self.live()
        # A test takes the live line away, and gives it back.
        if self.path.startswith("/live/"):
            off[0] = self.path.endswith("off")
            if off[0]:
                for s in lines[:]:
                    try: s.shutdown(socket.SHUT_RDWR)
                    except OSError: pass
            return self.say(200)
        p = self.path.replace("/object/authenticated/", "/object/"); self.say(200, pics[p], "application/octet-stream") if p in pics else self.say(404, b"{}")
    def live(self):
        if off[0]: return self.say(503)
        q = socket.create_connection(("127.0.0.1", 4000)); head = f"GET /socket/websocket?vsn=1.0.0&apikey={ANON} HTTP/1.1\r\nHost: realtime-dev.localhost\r\n"
        for k in ("Upgrade", "Connection", "Sec-WebSocket-Key", "Sec-WebSocket-Version"): head += f"{k}: {self.headers.get(k, '')}\r\n"
        q.sendall((head + "\r\n").encode()); me = self.connection; lines.extend([me, q])
        def pipe(a, b):
            try:
                while True:
                    d = a.recv(65536)
                    if not d: break
                    b.sendall(d)
            except OSError: pass
            for s in (a, b):
                try: s.shutdown(socket.SHUT_RDWR)
                except OSError: pass
        t = threading.Thread(target=pipe, args=(q, me), daemon=True); t.start(); pipe(me, q); t.join(5); lines.remove(me); lines.remove(q); q.close(); self.close_connection = True
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.path.startswith("/upload/"):
            if "uploadType=resumable" in self.path:
                j = json.loads(body); k = f"u{len(going)}x{trips[0]}"; trips[0] += 1; going[k] = [j["name"], j["mimeType"], bytearray(), 0]
                self.send_response(200); self.send_header("Location", f"http://{self.headers['Host']}/going/{k}"); self.send_header("Content-Length", "0"); self.end_headers(); return
            b = re.search(r'boundary="?([^";]+)', self.headers["Content-Type"]).group(1).encode(); p = [x.split(b"\r\n\r\n", 1)[1][:-2] for x in body.split(b"--" + b)[1:-1]]; j = json.loads(p[0]); return self.keep(j["name"], j["mimeType"], p[1])
        if self.path.startswith("/storage/"):
            if self.path in pics: return self.say(409, b"{}")
            pics[self.path] = body; return self.say(200, b"{}")
        if not self.path.startswith("/rest/v1/"): return self.say(404, b"{}")
        q = urllib.request.Request("http://127.0.0.1:3000/" + self.path[9:], body, {"Content-Type": "application/json", "Authorization": self.headers.get("Authorization", "")})
        try:
            with urllib.request.urlopen(q, timeout=20) as r: self.say(r.status, r.read())
        except urllib.error.HTTPError as e: self.say(e.code, e.read())
    def log_message(self, *a): pass
http.server.ThreadingHTTPServer(("0.0.0.0", 8787), H).serve_forever()
