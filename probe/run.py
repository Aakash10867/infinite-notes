import os,json,base64,io,time,urllib.request,textwrap,re
from PIL import Image,ImageDraw,ImageFont
K=os.environ['K'].strip()
t=urllib.request.urlopen('https://www.gutenberg.org/cache/epub/11/pg11.txt').read().decode('utf8','ignore')
t=t[t.index('Alice was beginning'):]; w=t.split(); pages=[' '.join(w[i*320:(i+1)*320]) for i in range(40)]
F=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf',24)
def pic(s):
    im=Image.new('RGB',(1000,1400),'white'); d=ImageDraw.Draw(im); y=60
    for l in textwrap.wrap(s,66): d.text((70,y),l,font=F,fill='black'); y+=36
    b=io.BytesIO(); im.save(b,'JPEG',quality=85); return base64.b64encode(b.getvalue()).decode()
def ask(m,parts,cfg=None):
    b={'contents':[{'role':'user','parts':parts}]}
    if cfg: b['generationConfig']=cfg
    s=time.time()
    try:
        r=urllib.request.urlopen(urllib.request.Request(f'https://generativelanguage.googleapis.com/v1beta/models/{m}:generateContent',json.dumps(b).encode(),{'x-goog-api-key':K,'content-type':'application/json'}),timeout=150); j=json.load(r)
        c=(j.get('candidates') or [{}])[0]; x=''.join(p.get('text','') for p in c.get('content',{}).get('parts',[])); return c.get('finishReason',str(j.get('promptFeedback'))),x,j.get('usageMetadata',{}),time.time()-s
    except urllib.error.HTTPError as e: return f'HTTP {e.code}',e.read().decode()[:150].replace('\n',' '),{},time.time()-s
    except Exception as e: return type(e).__name__,'',{},time.time()-s
def show(n,r):
    f,x,u,s=r; print(f"{n:42} {f:14} {s:5.1f}s out={len(x):6} blocks={len(re.findall(r'(?m)^===',x))} in={u.get('promptTokenCount')} tok={u.get('candidatesTokenCount')}",flush=True); time.sleep(5); return x
imgs=lambda a,b:[{'inline_data':{'mime_type':'image/jpeg','data':pic(p)}} for p in pages[a:b]]
R=open('probe/read.txt').read(); O=open('probe/own.txt').read(); num=lambda a,b:'\n\nTHE PAGES, in the order of the pictures: '+', '.join(str(i+1) for i in range(a,b))
L='gemini-3.5-flash-lite'; M='gemini-3.1-flash-lite'
for m in (L,M):
    for a in (0,6): show(f'{m[7:]} now: 6 pictures p{a}',ask(m,imgs(a,a+6)+[{'text':R+num(a,a+6)}]))
    for a in (0,3,8): show(f'{m[7:]} now: 1 picture p{a}',ask(m,imgs(a,a+1)+[{'text':R+num(a,a+1)}]))
    for a in (0,6): x=show(f'{m[7:]} own words: 6 pictures p{a}',ask(m,imgs(a,a+6)+[{'text':O+num(a,a+6)}]))
    print(x[:500])
    for a,n in ((0,12),(12,20)): x=show(f'{m[7:]} own words: text of {n} pages',ask(m,[{'text':O.replace('The pictures are pages','The text of the pages follows')+'\n\n'+'\n\n'.join(f'PAGE {i+1}\n{pages[i]}' for i in range(a,a+n))}]))
for m in ('gemma-4-31b-it','gemma-4-26b-a4b-it'): show(f'{m} text of 6 pages',ask(m,[{'text':O+'\n\n'+'\n\n'.join(f'PAGE {i+1}\n{pages[i]}' for i in range(6))}]))
