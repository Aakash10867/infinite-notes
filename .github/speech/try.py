import os,json,time,re,base64,subprocess,urllib.request,urllib.error
G=os.environ["GEMINI"].strip(); B="https://generativelanguage.googleapis.com/v1beta/models/"
def ask(m,parts,t=170,cfg=None):
    b={"contents":[{"role":"user","parts":parts}]}
    if cfg: b["generationConfig"]=cfg
    r=urllib.request.Request(B+m+":generateContent",headers={"x-goog-api-key":G,"Content-Type":"application/json"},data=json.dumps(b).encode()); s=time.time()
    try:
        with urllib.request.urlopen(r,timeout=t) as x: j=json.load(x); return 200,j,time.time()-s
    except urllib.error.HTTPError as e: return e.code,e.read().decode()[:300],time.time()-s
    except Exception as e: return 0,str(e),time.time()-s
def text(j): return "".join(p.get("text","") for p in j["candidates"][0].get("content",{}).get("parts",[]) if not p.get("thought"))
ss=int(os.environ.get("START","1500")); N=int(os.environ.get("N","10")); L=120
subprocess.run(["ffmpeg","-v","error","-y","-ss",str(ss),"-t",str(N*L),"-i","https://archive.org/download/MIT15.401F08/MIT15_401F08_ses13_300k.mp4","-vn","-ac","1","-ar","16000","-c:a","aac","-b:a","32k","a.aac"],check=True)
live=open("app/src/main/assets/live.txt").read(); final=open("app/src/main/assets/final.txt").read(); notes=[]
clock=lambda s:"%d:%02d"%(s//60,s%60)
for m in os.environ.get("MODELS","gemini-3.5-flash-lite").split():
    notes=[]; print("=====",m)
    for k in range(N):
        subprocess.run(["ffmpeg","-v","error","-y","-ss",str(k*L),"-t",str(L),"-i","a.aac","-c","copy","p.aac"],check=True)
        so="\n".join("%d> %s"%(i+1,l) for i,l in enumerate(notes)) or "(nothing yet)"
        parts=[{"inlineData":{"mimeType":"audio/aac","data":base64.b64encode(open("p.aac","rb").read()).decode()}},{"text":live+"\n\nNOTES SO FAR\n"+so+"\n\nThe sound attached runs from %s to %s of the lecture. Go on."%(clock(k*L),clock(k*L+L))}]
        s,j,t=ask(m,parts)
        if s!=200: print("!!",k,s,j[:200]); time.sleep(8); continue
        o=text(j).strip().split("\n"); h=o[0].strip(); body=[l.strip() for l in o[1:] if "|" in l]; f=re.match(r"FROM (\d+)",h)
        if f: n=max(int(f[1])-1,len(notes)-10,0); print("   (rewrites from",n+1,"of",len(notes),")"); notes=notes[:n]
        notes+=body; print("  piece",k,"%.1fs"%t,j["usageMetadata"].get("totalTokenCount"),h[:20],len(body)); time.sleep(3)
    print("\n".join(notes))
a=base64.b64encode(open("a.aac","rb").read()).decode()
subprocess.run(["ffmpeg","-v","error","-y","-t","880","-i","a.aac","-c","copy","g.aac"],check=True)
tr=""
for off in range(0,N*L,840):
    subprocess.run(["ffmpeg","-v","error","-y","-ss",str(off),"-t","840","-i","a.aac","-c","copy","g.aac"],check=True)
    s,j,t=ask("gemini-transcribe-1",[{"inlineData":{"mimeType":"audio/aac","data":base64.b64encode(open("g.aac","rb").read()).decode()}}],cfg={"audioTranscriptionConfig":{"diarization":True,"wordTimestamp":True}}); print("transcribe",s,"%.0fs"%t)
    for p in j["candidates"][0]["content"]["parts"]:
        x=p.get("audioTranscription",{}); w=x.get("words") or []
        if w: tr+="%s %s: %s\n"%(clock(off+int(float(w[0]["startOffset"][:-1]))),"Professor" if x.get("speakerLabel")=="spk:0" else x.get("speakerLabel"),x.get("text",""))
for m in os.environ.get("FINAL","gemini-4-helium").split():
    s,j,t=ask(m,[{"text":final+"\n\nLIVE NOTES\n"+"\n".join(notes)+"\n\nTRANSCRIPT\n"+tr}]); print("===== FINAL",m,s,"%.0fs"%t); print(text(j) if s==200 else j)
