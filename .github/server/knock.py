"""Speaks with the live server as the app does: who belongs to a note can, and nobody else."""
import asyncio, base64, hashlib, hmac, json, sys, urllib.request, websockets
KEY = b"only-for-the-tests-own-server-0000000"; b = lambda x: base64.urlsafe_b64encode(x).decode().rstrip("=")
who = lambda c: "00000000-0000-4000-8000-00000000000" + c
def key(c):
    t = b(b'{"alg":"HS256","typ":"JWT"}') + "." + b(json.dumps({"role": "authenticated", "sub": who(c), "exp": 4102444800, "app_metadata": {"provider": "google"}}).encode())
    return t + "." + b(hmac.new(KEY, t.encode(), hashlib.sha256).digest())
def call(c, name, **a): return json.loads(urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8787/rest/v1/rpc/" + name, json.dumps(a).encode(), {"Content-Type": "application/json", "Authorization": "Bearer " + key(c)})).read() or b"null")
async def join(c, topic):
    w = await websockets.connect("ws://127.0.0.1:8787/realtime/v1/websocket?apikey=x&vsn=1.0.0")
    await w.send(json.dumps({"topic": "realtime:" + topic, "event": "phx_join", "ref": "1", "join_ref": "1", "payload": {"config": {"private": True, "broadcast": {"ack": False, "self": False}, "presence": {"enabled": False}}, "access_token": key(c)}}))
    while True:
        m = json.loads(await asyncio.wait_for(w.recv(), 20)); print(c, str(m)[:300])
        if m["event"] == "phx_reply": return w, m["payload"]["status"]
async def main():
    if len(sys.argv) > 1: print(await join("a", "x")); return
    for c in "abc": call(c, "hello")
    book = call("a", "note_new", p_title="t", p_kind=1, p_free=True, p_paper=0, p_tint=-1); call("b", "join_note", p_token=call("a", "invite_new", p_book=book))
    a, s1 = await join("a", "note:" + book); bb, s2 = await join("b", "note:" + book); _, s3 = await join("c", "note:" + book); _, s4 = await join("a", "other:" + book); assert (s1, s2, s3, s4) == ("ok", "ok", "error", "error"), (s1, s2, s3, s4)
    await a.send(json.dumps({"topic": "realtime:note:" + book, "event": "broadcast", "ref": "2", "join_ref": "1", "payload": {"type": "broadcast", "event": "m", "payload": {"hi": 1}}}))
    while True:
        m = json.loads(await asyncio.wait_for(bb.recv(), 10)); print("b hears", m)
        if m["event"] == "broadcast": assert m["payload"]["payload"]["hi"] == 1; break
    call("a", "leave", p_book=book); print("live server works")
asyncio.run(main())
