import os, json, time, base64, subprocess, urllib.request, urllib.error
G,A,Q=[os.environ.get(k,"").strip() for k in("GEMINI","ASSEMBLY","GROQ")]
print("present:",bool(G),bool(A),bool(Q))
def call(url,head,body=None,t=60):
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
        n=m["name"][7:]; names.append(n); pass
else: print(d)
s,d,_=call("https://api.assemblyai.com/v2/transcript?limit=1",{"Authorization":A}); print("assemblyai",s, "" if s==200 else d)
s,d,_=call("https://api.groq.com/openai/v1/models",{"Authorization":"Bearer "+Q}); print("groq",s,[m["id"] for m in d["data"]] if s==200 else d)
subprocess.run("python3 -m pip install -q --break-system-packages pillow; sudo apt-get -qq update; sudo apt-get -qq install -y fonts-dancing-script fonts-dejavu >/dev/null 2>&1",shell=True)
import sys,site,importlib; sys.path.append(site.getusersitepackages()); importlib.invalidate_caches()
from PIL import Image,ImageDraw,ImageFont
hand=subprocess.getoutput("fc-list | grep -i dancing | head -1 | cut -d: -f1"); print("hand font",hand)
im=Image.new("RGB",(1000,480),"white"); g=ImageDraw.Draw(im); f=lambda p,z: ImageFont.load_default(z)
D="/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
g.text((60,40),"Lecture 4: Portfolio risk",font=f(D,32),fill="black"); g.text((60,110),"\u03c3\u00b2 = w\u2081\u00b2a\u00b2 + w\u2082\u00b2b\u00b2 + 2w\u2081w\u2082cov",font=f(D,28),fill="black")
g.text((60,200),"Ask the professor about covariance",font=f(hand,48),fill="navy"); g.text((60,290),"Quiz on Friday, chapters 3 and 4",font=f(hand,48),fill="navy"); im.save("/tmp/a.png")
img=base64.b64encode(open("/tmp/a.png","rb").read()).decode()
import re
for n in [n for n in names if re.match(r"gemini-|gemma-4",n) and not re.search("tts|image|live|audio|transcribe|embed|robot|computer|omni|banana|decision|latest|customtools",n)]:
    s,d,t=call(B+f"models/{n}:generateContent",H,{"contents":[{"parts":[{"inline_data":{"mime_type":"image/png","data":img}},{"text":"Copy out all text in this picture, line by line. Only the text."}]}]})
    if s==200:
        c=d.get("candidates",[{}])[0]; txt="".join(p.get("text","") for p in c.get("content",{}).get("parts",[]) if not p.get("thought"))
        print("==",n,"%.1fs"%t,d.get("usageMetadata",{}).get("totalTokenCount"),repr(txt[:260]))
    else: print("==",n,s,"%.1fs"%t,(" ".join(re.findall(r'"(?:quotaId|quotaValue)": "([^"]+)"',d)) or d[:220]) if isinstance(d,str) else d)
