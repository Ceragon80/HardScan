import sys,struct,collections,statistics as st
sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from t0 import recs
from cmp import streams
code_t=int(sys.argv[2],16)
seq=[]; dl={}; ul={}; last={}
for t,r in recs(bytes(streams(sys.argv[1])[0])):
  if t!=0: continue
  src,d,sap,mid=struct.unpack_from('<4H',r,8)
  if mid!=0xd673: continue
  ll,pl=struct.unpack_from('<II',r,16)
  code=struct.unpack_from('<I',r,44)[0]
  p=r[32+ll+8:32+ll+pl]; slot=d-0x3b0
  if code-slot==0x5c241: last[('dl',slot)]=struct.unpack_from('<Q',p,8)[0]
  if code-slot==0x5c245: last[('ul',slot)]=struct.unpack_from('<I',p,4)[0]
  if code-slot==code_t: seq.append((slot,p,last.get(('dl',slot),0),last.get(('ul',slot),0)))
print(len(seq))
for s,p,a,b in seq[:3]:
  for i in range(0,len(p),32): print('%4d'%i,p[i:i+32].hex(' ',4))
  print()
# correlation per u32 offset
for slot in (0,1):
  S=[x for x in seq if x[0]==slot]
  if len(S)<10: continue
  n=min(len(x[1]) for x in S)
  for o in range(0,n-3,4):
    v=[struct.unpack_from('<I',x[1],o)[0] for x in S]
    if len(set(v))<4: continue
    for nm,idx in (('dl',2),('ul',3)):
      w=[x[idx] for x in S]
      try: r=st.correlation(v,w)
      except Exception: continue
      if abs(r)>0.6: print('slot',slot,'off',o,nm,'r=%.2f'%r,'sample',v[len(v)//2:len(v)//2+6],'rate',w[len(w)//2:len(w)//2+6])
