"""Stands where Supabase's front door is: passes calls on to PostgREST and the live server, and keeps pictures in memory. Only for tests."""
import http.server, urllib.request, urllib.error, socket, threading, sys
pics = {}; ANON = open("/tmp/anon").read().strip(); off = [False]; lines = []
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def say(self, code, body=b"", kind="application/json"):
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_GET(self):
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
