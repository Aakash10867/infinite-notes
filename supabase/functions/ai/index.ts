// Passes the app's requests on to the AI services. The keys live here as Supabase secrets; the app never sees them.
// Who may use it: the first tablet that knocks (see the admit function in the database), or a test that proves it has the Gemini key.
const env = (n: string) => (Deno.env.get(n) ?? "").trim();
const services: Record<string, { key: string; base: string; probe: string; sign: (k: string) => Record<string, string>; allow: RegExp }> = {
  gemini: { key: env("GEMINI_API_KEY"), base: "https://generativelanguage.googleapis.com/v1beta/", probe: "models?pageSize=1", sign: (k) => ({ "x-goog-api-key": k }), allow: /^models(\/[\w.-]+:generateContent)?$/ },
  assembly: { key: env("ASSEMBLYAI_API_KEY"), base: "https://api.assemblyai.com/v2/", probe: "transcript?limit=1", sign: (k) => ({ authorization: k }), allow: /^(upload|transcript(\/[\w-]+)?)$/ },
  groq: { key: env("GROQ_API_KEY"), base: "https://api.groq.com/openai/v1/", probe: "models", sign: (k) => ({ authorization: `Bearer ${k}` }), allow: /^(models|audio\/transcriptions|chat\/completions)$/ },
};

const own = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", "x-door": "1" } });
const hash = async (t: string) => [...new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(t)))].map((b) => b.toString(16).padStart(2, "0")).join("");
const known = new Set<string>();

async function admitted(token: string): Promise<boolean> {
  if (token.length < 30) return false;
  const h = await hash(token);
  if (known.has(h)) return true;
  if (services.gemini.key && h === await hash(services.gemini.key)) return true;
  const sr = env("SUPABASE_SERVICE_ROLE_KEY");
  const r = await fetch(`${env("SUPABASE_URL")}/rest/v1/rpc/admit`, { method: "POST", headers: { "content-type": "application/json", apikey: sr, authorization: `Bearer ${sr}` }, body: JSON.stringify({ h }) });
  if (!r.ok) throw new Error(`admit ${r.status}`);
  const yes = (await r.json()) === true;
  if (yes) known.add(h);
  return yes;
}

Deno.serve(async (req) => {
  try {
    if (!(await admitted(req.headers.get("x-device") ?? ""))) return own(401, { error: "another tablet" });
    const url = new URL(req.url);
    const [, name, path] = url.pathname.match(/\/ai\/([a-z]+)\/?(.*)$/) ?? [];
    if (name === "status") {
      const all = await Promise.all(Object.entries(services).map(async ([n, s]) => {
        if (!s.key) return [n, "missing"];
        const r = await fetch(s.base + s.probe, { headers: s.sign(s.key), signal: AbortSignal.timeout(10_000) }).catch(() => null);
        await r?.body?.cancel();
        return [n, !r ? "unknown" : r.ok ? "good" : [400, 401, 403].includes(r.status) ? "wrong" : "unknown"];
      }));
      return own(200, Object.fromEntries(all));
    }
    const s = Object.hasOwn(services, name ?? "") ? services[name] : null;
    if (!s || !s.allow.test(path) || !["GET", "POST"].includes(req.method)) return own(404, { error: "unknown path" });
    if (!s.key) return own(412, { error: "no key", service: name });
    const headers: Record<string, string> = s.sign(s.key);
    const type = req.headers.get("content-type"); if (type) headers["content-type"] = type;
    const r = await fetch(s.base + path + url.search, { method: req.method, headers, body: req.method === "POST" ? req.body : undefined, signal: AbortSignal.timeout(140_000) });
    return new Response(r.body, { status: r.status, headers: { "content-type": r.headers.get("content-type") ?? "application/json" } });
  } catch (e) {
    console.error("ai", (e as Error)?.name, (e as Error)?.message?.slice(0, 200));
    return own(502, { error: "no answer" });
  }
});
