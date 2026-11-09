"""Synthetic regression only. These are not real-user or microphone acceptance recordings."""
from pathlib import Path
import asyncio,hashlib,importlib.metadata,io,json,math,re,time,unicodedata
import edge_tts,numpy as np,soundfile as sf,sherpa_onnx,cn2an
from scipy.signal import resample_poly
from opencc import OpenCC

ROOT=Path(__file__).parent
OUT=ROOT/'synthetic';OUT.mkdir(exist_ok=True)
VOICES=['zh-CN-XiaoxiaoNeural','zh-CN-YunxiNeural','zh-CN-XiaoyiNeural']
CASES=[
 ('帮我记一下今天吃了炸鸡五十块钱。',['炸鸡','今天']),
 ('今天吃了炸鸡十五块钱。',['炸鸡','今天']),
 ('午饭二十五元，买水两块五，打车二十八元。',['午饭','水','打车']),
 ('跑外卖赚了一百块钱。',['外卖','赚']),
 ('今天收入一百五十元。',['收入','今天']),
 ('退了二十块钱。',['退']),
 ('从微信转到现金五十元。',['微信','现金','转']),
 ('那笔不是五十，是十五。',['不是','是']),
 ('刚才那杯咖啡不要记。',['咖啡','不要']),
 ('那顿午饭从四十五改成五十四。',['午饭','改']),
 ('刚才那笔是请客，不是餐饮。',['请客','不是','餐饮']),
 ('昨天晚上九点半吃了烧烤六十八元。',['昨天','烧烤']),
 ('明天早上七点半提醒我喝水。',['明天','提醒','喝水']),
 ('周一周三周五晚上七点健身。',['周一','周三','周五','健身']),
 ('这周先不要安排健身计划。',['不要','健身','计划']),
 ('今天体重六十五点三公斤。',['体重','公斤']),
 ('睡了七小时二十分钟。',['睡','小时','分钟']),
 ('帮我记住我喜欢简洁自然的回答。',['记住','简洁','自然']),
 ('不要记住刚才的话。',['不要','记住']),
 ('咖啡三十二元，午饭四十五元，打车二十八元。',['咖啡','午饭','打车']),
 ('买菜三十六块八。',['买菜']),
 ('早餐七块五。',['早餐']),
 ('买了两个包子，一共四块钱。',['包子']),
 ('打车二十八，咖啡三十二，午饭四十五，这三笔都别记。',['打车','咖啡','午饭','别记']),
 ('最后只记午饭四十五元。',['只记','午饭']),
 ('中午吃饭三十八元，晚上请客五十四元。',['中午','晚上','请客']),
 ('明天不用提醒我了。',['明天','不用','提醒']),
 ('刚才那笔金额改为五十点五元。',['金额','改']),
 ('不要改金额，只把分类改成请客。',['不要','金额','分类','请客']),
 ('今天炸鸡五十元，奶茶十二元，都用微信付的。',['炸鸡','奶茶','微信']),
]
cc=OpenCC('t2s')
def canonical(t):
 t=cn2an.transform(cc.convert(unicodedata.normalize('NFKC',t)),'cn2an')
 t=re.sub(r'(\d+)块(\d)(?!\d)',r'\1.\2元',t)
 return ''.join(c for c in re.sub(r'<\|[^|]*\|>','',t).lower() if c.isalnum() or c=='.')
def nums(t):return re.findall(r'\d+(?:\.\d+)?',canonical(t))
async def generate():
 lock=asyncio.Semaphore(3)
 async def one(vi,ci,voice,text,words):
  p=OUT/f'voice-{vi}-case-{ci:02d}.mp3'
  async with lock:
   if not p.is_file() or p.stat().st_size<2000:
    await asyncio.wait_for(edge_tts.Communicate(text,voice=voice).save(str(p)),timeout=45)
   return {'voice':voice,'voice_index':vi,'case':ci,'text':text,'words':words,'file':p.name,'sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'kind':'synthetic'}
 tasks=[one(vi,ci,v,t,w) for vi,v in enumerate(VOICES) for ci,(t,w) in enumerate(CASES)]
 rows=await asyncio.gather(*tasks)
 (OUT/'manifest.json').write_text(json.dumps({'kind':'synthetic','service':'Edge TTS','edge_tts':importlib.metadata.version('edge-tts'),'voices':VOICES,'clips':rows},ensure_ascii=False,indent=2)+'\n')
 print('Generated synthetic clips:',len(rows),flush=True)
 return rows

def model_for(name):
 p=ROOT/'models'/name
 if name=='zipformer':return sherpa_onnx.OnlineRecognizer.from_transducer(tokens=str(p/'tokens.txt'),encoder=str(p/'encoder-epoch-99-avg-1.int8.onnx'),decoder=str(p/'decoder-epoch-99-avg-1.int8.onnx'),joiner=str(p/'joiner-epoch-99-avg-1.int8.onnx'),num_threads=2)
 if name=='paraformer':return sherpa_onnx.OfflineRecognizer.from_paraformer(paraformer=str(p/'model.int8.onnx'),tokens=str(p/'tokens.txt'),num_threads=2)
 return sherpa_onnx.OfflineRecognizer.from_sense_voice(model=str(p/'model.int8.onnx'),tokens=str(p/'tokens.txt'),num_threads=2,language='zh',use_itn=True)

rows=asyncio.run(generate());audio=[]
for row in rows:
 samples,rate=sf.read(OUT/row['file'],dtype='float32')
 g=math.gcd(rate,16000);samples=resample_poly(samples,16000//g,rate//g).astype('float32')
 audio.append(samples)
 if row['case']==0:sf.write(OUT/f"core-{row['voice_index']}.wav",samples,16000,subtype='PCM_16')
reports={}
for name in ['zipformer','sensevoice','paraformer','sensevoice2025']:
 model=model_for(name);cases=[]
 for index,(row,samples) in enumerate(zip(rows,audio),1):
  stream=model.create_stream()
  if name=='zipformer':
   for start in range(0,len(samples),1600):
    stream.accept_waveform(16000,samples[start:start+1600])
    while model.is_ready(stream):model.decode_stream(stream)
   stream.accept_waveform(16000,np.zeros(12800,dtype='float32'));stream.input_finished()
   while model.is_ready(stream):model.decode_stream(stream)
   text=model.get_result(stream)
  else:stream.accept_waveform(16000,samples);model.decode_stream(stream);text=stream.result.text
  words_ok=all(canonical(w) in canonical(text) for w in row['words'])
  numbers_ok=nums(row['text'])==nums(text)
  cases.append({**row,'hypothesis':text,'keywords_correct':words_ok,'number_sequence_correct':numbers_ok,'reference_numbers':nums(row['text']),'recognized_numbers':nums(text)})
  if index%30==0:print(name,index,'/',len(rows),flush=True)
 passed=sum(c['keywords_correct'] and c['number_sequence_correct'] for c in cases)
 reports[name]={'kind':'synthetic','cases':cases,'samples':len(cases),'key_information_correct':passed,'key_information_accuracy':passed/len(cases),'original_problem':[c for c in cases if c['case']==0]}
 (OUT/(name+'-results.json')).write_text(json.dumps(reports[name],ensure_ascii=False,indent=2)+'\n')
 print(json.dumps({'model':name,'correct':passed,'total':len(cases),'original_problem':[{k:c[k] for k in ['voice','hypothesis','keywords_correct','number_sequence_correct']} for c in cases if c['case']==0]},ensure_ascii=False),flush=True)
 del model,stream
(OUT/'summary.json').write_text(json.dumps({'kind':'synthetic','not_real_microphone_acceptance':True,'models':{k:{f:v[f] for f in ['samples','key_information_correct','key_information_accuracy']} for k,v in reports.items()}},ensure_ascii=False,indent=2)+'\n')
