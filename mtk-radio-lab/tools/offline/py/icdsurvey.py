import sys,struct,collections
sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from t0 import recs
from cmp import streams
c=collections.Counter();sz=collections.defaultdict(collections.Counter);dst=collections.defaultdict(collections.Counter);hdr=collections.defaultdict(collections.Counter);ver={}
for t,r in recs(bytes(streams(sys.argv[1])[0])):
  if t!=0: continue
  src,d,sap,mid=struct.unpack_from('<4H',r,8)
  if mid!=0xd673: continue
  ll,pl=struct.unpack_from('<II',r,16)
  code=struct.unpack_from('<I',r,44)[0]
  p=r[32+ll:32+ll+pl]
  c[code]+=1;sz[code][pl]+=1;dst[code][d]+=1
  hdr[code][p[:12].hex()]+=1
for k,v in c.most_common():
  print('%#7x %5d'%(k,v),'sizes',dict(sz[k].most_common(4)),'dst',{'%#x'%a:b for a,b in dst[k].items()},'hdr',hdr[k].most_common(2))
