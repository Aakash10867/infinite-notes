import os, json, time, base64, subprocess, urllib.request, urllib.error
G,A,Q=[os.environ.get(k,"").strip() for k in("GEMINI","ASSEMBLY","GROQ")]
print("present:",bool(G),bool(A),bool(Q))
def call(url,head,body=None,t=90):
    r=urllib.request.Request(url,headers={**head,"Content-Type":"application/json","User-Agent":"curl/8"},data=json.dumps(body).encode() if body is not None else None)
    s=time.time()
    try:
        with urllib.request.urlopen(r,timeout=t) as x: return x.status,json.load(x),time.time()-s
    except urllib.error.HTTPError as e: return e.code,e.read().decode()[:900],time.time()-s
    except Exception as e: return 0,type(e).__name__,time.time()-s
B="https://generativelanguage.googleapis.com/v1beta/"; H={"x-goog-api-key":G}
s,d,_=call(B+"models?pageSize=200",H); print("gemini",s)
names=[]
if s==200:
    for m in d["models"]:
        n=m["name"][7:]; names.append(n); print("  ",n,m.get("inputTokenLimit"),m.get("outputTokenLimit"),",".join(m.get("supportedGenerationMethods",[])))
else: print(d)
s,d,_=call("https://api.assemblyai.com/v2/transcript?limit=1",{"Authorization":A}); print("assemblyai",s, "" if s==200 else d)
s,d,_=call("https://api.groq.com/openai/v1/models",{"Authorization":"Bearer "+Q}); print("groq",s,[m["id"] for m in d["data"]] if s==200 else d)
subprocess.run("sudo apt-get -qq install -y imagemagick fonts-dancing-script fonts-dejavu >/dev/null 2>&1; fc-list | grep -ic dancing",shell=True)
subprocess.run(["convert","-size","1000x520","xc:white","-font","DejaVu-Sans","-pointsize","30","-draw","text 60,80 'Lecture 4: Portfolio risk'","-pointsize","26","-draw","text 60,150 'Two assets: s2 = w1^2 a^2 + w2^2 b^2 + 2 w1 w2 cov'","-font",subprocess.getoutput("fc-list | grep -i dancing | head -1 | cut -d: -f1") or "DejaVu-Sans","-pointsize","40","-draw","text 60,260 'Ask the professor about covariance'","-draw","text 60,340 'Quiz on Friday, chapters 3 and 4'","/tmp/a.png"])
img=base64.b64encode(open("/tmp/a.png","rb").read()).decode()
import re
for n in [n for n in names if re.match(r"gemini-(helium|4-hydrogen|3\.8-flash|3\.6-flash|3-flash|3\.5-flash-lite|3\.1-flash-lite|2\.5-flash-lite)|gemma-4",n) and not re.search("tts|image|live|audio|transcribe|embed",n)]:
    s,d,t=call(B+f"models/{n}:generateContent",H,{"contents":[{"parts":[{"inline_data":{"mime_type":"image/png","data":img}},{"text":"Copy out all text in this picture, line by line. Only the text."}]}]})
    if s==200:
        c=d.get("candidates",[{}])[0]; txt="".join(p.get("text","") for p in c.get("content",{}).get("parts",[]) if not p.get("thought"))
        print("==",n,"%.1fs"%t,d.get("usageMetadata",{}).get("totalTokenCount"),repr(txt[:260]))
    else: print("==",n,s,"%.1fs"%t,d[:600] if isinstance(d,str) else d)
