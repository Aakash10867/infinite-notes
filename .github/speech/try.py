import os,json,time,re,base64,subprocess,urllib.request,urllib.error
G=os.environ["GEMINI"].strip(); B="https://generativelanguage.googleapis.com/v1beta/models/"
def ask(m,parts,t=200,cfg=None):
    b={"contents":[{"role":"user","parts":parts}]}
    if cfg: b["generationConfig"]=cfg
    r=urllib.request.Request(B+m+":generateContent",headers={"x-goog-api-key":G,"Content-Type":"application/json"},data=json.dumps(b).encode()); s=time.time()
    try:
        with urllib.request.urlopen(r,timeout=t) as x: j=json.load(x); return 200,j,time.time()-s
    except urllib.error.HTTPError as e: return e.code,e.read().decode()[:600],time.time()-s
    except Exception as e: return 0,str(e),time.time()-s
def text(j): return "".join(p.get("text","") for p in j["candidates"][0].get("content",{}).get("parts",[]) if not p.get("thought"))
N=4; L=180; clock=lambda s:"%d:%02d"%(s//60,s%60)
H="https://media.dev.nptel.ac.in/content/mp4/110/105/110105510/MP4/mod03lec10.mp4"; M="https://archive.org/download/MIT15.401F08/MIT15_401F08_ses13_300k.mp4"
def cut(u,ss,t,o): r=subprocess.run(["ffmpeg","-v","error","-y","-ss",str(ss),"-t",str(t),"-i",u,"-vn","-ac","1","-ar","16000","-c:a","pcm_s16le",o],capture_output=True,text=True,timeout=240); print("cut",o,r.returncode,r.stderr[-200:].replace("\n"," "))
cut(M,1690,180,"1.wav"); cut(H,300,390,"2.wav"); cut(M,1870,150,"3.wav")
open("l.txt","w").write("file 1.wav\nfile 2.wav\nfile 3.wav\n"); subprocess.run(["ffmpeg","-v","error","-y","-f","concat","-i","l.txt","-c:a","aac","-b:a","32k","a.aac"],check=True)
live=open("app/src/main/assets/live.txt").read(); final=open("app/src/main/assets/final.txt").read(); tr=[]
for k in range(N):
    subprocess.run(["ffmpeg","-v","error","-y","-i","a.aac","-ss",str(k*L),"-t",str(L),"-c","copy","p.aac"],check=True)
    s,j,t=ask("gemini-transcribe-1",[{"inlineData":{"mimeType":"audio/aac","data":base64.b64encode(open("p.aac","rb").read()).decode()}}],cfg={"audioTranscriptionConfig":{"diarization":True,"wordTimestamp":True}})
    o=""
    if s==200:
        for p in j["candidates"][0]["content"]["parts"]:
            x=p.get("audioTranscription",{}); w=x.get("words") or []
            if w: o+="%s %s: %s\n"%(clock(k*L+int(float(w[0]["startOffset"][:-1]))),x.get("speakerLabel"),x.get("text",""))
    print("transcribe",k,s,"%.1fs"%t,len(o.split()),"words", "" if s==200 else j[:300]); tr.append(o)
print("PART 1 TRANSCRIPT\n"+tr[1][:2200]); print("PART 2 TRANSCRIPT\n"+tr[2][:1500])
for m in ["gemini-3.5-flash-lite"]:
    notes=[]; print("=====",m)
    for k in range(N):
        so="\n".join("%d> %s"%(i+1,l) for i,l in enumerate(notes)) or "(nothing yet)"
        s,j,t=ask(m,[{"text":live+"\n\nNOTES SO FAR\n"+so+"\n\nTRANSCRIPT from %s to %s\n"%(clock(k*L),clock(k*L+L))+tr[k]}])
        if s!=200: print("!!",k,s,j[:300]); time.sleep(8); continue
        o=text(j).strip().split("\n"); h=o[0].strip(); body=[l.strip() for l in o[1:] if "|" in l]; f=re.match(r"FROM (\d+)",h)
        if f: n=max(int(f[1])-1,len(notes)-10,0); print("   (rewrites from",n+1,"of",len(notes),")"); notes=notes[:n]
        notes+=body; print("  piece",k,"%.1fs"%t,j["usageMetadata"].get("totalTokenCount"),h[:20],len(body)); time.sleep(4)
    print("\n".join(notes))
for lvl in ["low"]:
    s,j,t=ask("gemini-4-helium",[{"text":final+"\n\nTRANSCRIPT\n"+"\n".join(tr)}],cfg={"thinkingConfig":{"thinkingLevel":lvl}}); print("===== FINAL thinking",lvl,s,"%.0fs"%t,j["usageMetadata"] if s==200 else ""); print(text(j) if s==200 else j)
