"""Stands where Supabase's front door is: passes calls on to PostgREST and keeps pictures in memory. Only for tests."""
import http.server, urllib.request, urllib.error
pics = {}
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def say(self, code, body=b"", kind="application/json"):
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        p = self.path.replace("/object/authenticated/", "/object/"); self.say(200, pics[p], "application/octet-stream") if p in pics else self.say(404, b"{}")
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
