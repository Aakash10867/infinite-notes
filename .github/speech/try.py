import os,json,time,re,base64,subprocess,urllib.request,urllib.error,urllib.parse
A,G=[os.environ.get(k,"").strip() for k in("ASSEMBLY","GEMINI")]
def call(url,head={},body=None,raw=None,t=300):
    h={"User-Agent":"infinite-notes-test"}; h.update(head); d=raw
    if body is not None: d=json.dumps(body).encode(); h["Content-Type"]="application/json"
    try:
        with urllib.request.urlopen(urllib.request.Request(url,headers=h,data=d),timeout=t) as r: return r.status,r.read()
    except urllib.error.HTTPError as e: return e.code,e.read()[:1500]
    except Exception as e: return 0,(type(e).__name__+" "+str(e)).encode()
# MIT OpenCourseWare 15.401 Finance Theory I, Andrew Lo, licence CC BY-NC-SA
s,d=call("https://archive.org/advancedsearch.php?"+urllib.parse.urlencode({"q":"15.401 finance theory mit","fl[]":"identifier","rows":20,"output":"json"})); print("search",s)
ids=[x["identifier"] for x in json.loads(d)["response"]["docs"]] if s==200 else []; print(ids)
pick=None
for i in ids+["MIT15.401F08"]:
    s,d=call("https://archive.org/metadata/"+i)
    f=[x for x in json.loads(d or b"{}").get("files",[]) if x["name"].lower().endswith((".mp3",".mp4"))] if s==200 else []
    print(i,len(f),[(x["name"],x.get("size"),x.get("length")) for x in f][:40])
    if f and not pick and "15.401" in i.replace("_","."): pick=(i,f)
if not pick: raise SystemExit("no lecture found")
i,f=pick; f=sorted(f,key=lambda x:x["name"]); x=f[min(4,len(f)-1)]; url="https://archive.org/download/"+i+"/"+urllib.parse.quote(x["name"]); print("USING",x["name"])
subprocess.run(["ffmpeg","-v","error","-y","-ss","20","-t","1500","-i",url,"-ac","1","-ar","16000","-c:a","aac","-b:a","32k","a.aac"],check=True)
subprocess.run(["ffmpeg","-v","error","-y","-t","890","-i","a.aac","-c","copy","g.aac"],check=True)
print("size",os.path.getsize("a.aac"),os.path.getsize("g.aac"))
H={"authorization":A}; t0=time.time()
s,d=call("https://api.assemblyai.com/v2/upload",H,raw=open("a.aac","rb").read()); up=json.loads(d)["upload_url"]
s,d=call("https://api.assemblyai.com/v2/transcript",H,{"audio_url":up,"speech_models":["assemblyai-stt-3-7"],"language_detection":True,"speaker_labels":True,"disfluencies":False}); print("submit",s,d[:300] if s!=200 else ""); id=json.loads(d)["id"]
while True:
    s,d=call("https://api.assemblyai.com/v2/transcript/"+id,H); j=json.loads(d)
    if j["status"] in("completed","error"): break
    time.sleep(4)
print("ASSEMBLY",j["status"],j.get("error"),"%.0fs"%(time.time()-t0),"duration",j.get("audio_duration"),"lang",j.get("language_code"))
talk={}
for u in j.get("utterances") or []: talk[u["speaker"]]=talk.get(u["speaker"],0)+u["end"]-u["start"]
print("talk seconds",{k:v//1000 for k,v in talk.items()})
for u in (j.get("utterances") or [])[:45]: print("  %5.1f %s: %s"%(u["start"]/1000,u["speaker"],u["text"][:150]))
print("one utterance keys",list((j["utterances"] or [{}])[0].keys())); call("https://api.assemblyai.com/v2/transcript/"+id,H)
a=base64.b64encode(open("g.aac","rb").read()).decode()
for m in("gemini-transcribe-1","gemini-3.5-transcribe"):
    t0=time.time(); s,d=call("https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"%m,{"x-goog-api-key":G},{"contents":[{"parts":[{"inlineData":{"mimeType":"audio/aac","data":a}}]}],"generationConfig":{"audioTranscriptionConfig":{"diarization":True,"wordTimestamp":True}}})
    print("GEMINI",m,s,"%.0fs"%(time.time()-t0))
    if s!=200: print(d.decode()[:900]); continue
    j=json.loads(d); p=j["candidates"][0].get("content",{}).get("parts",[]); print("parts",len(p),"finish",j["candidates"][0].get("finishReason"),"usage",j.get("usageMetadata",{}).get("totalTokenCount")); print("raw",json.dumps(p[:1])[:700])
    for q in p[:45]:
        t=q.get("audioTranscription",{}); w=t.get("words",[]); print("  ",w[0]["startOffset"] if w else "-",t.get("speakerLabel"),(q.get("text") or t.get("text") or " ".join(z["word"] for z in w))[:150])
