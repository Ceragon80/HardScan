import sys,struct,collections
sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from cmp import streams
def recs(z):
  o=0
  while o<len(z)-8:
    if z[o]!=0x15: o+=1;continue
    L=struct.unpack_from('<I',z,o+1)[0]
    if not(8<=L<=200000) or z[o+6]!=0xf8 or z[o+7]!=(0xf8|z[o+5]): o+=1;continue
    yield z[o+5],z[o:o+L];o+=L
if __name__=='__main__':
  R={}
  for p in ['raw/raw.bin','raw/raw3.bin']:
    c=collections.Counter();sz=collections.Counter();ex={}
    for t,r in recs(bytes(streams(p)[0])):
      k=(t,r[8:12].hex()); c[k]+=1;sz[k]+=len(r);ex.setdefault(k,r)
    R[p]=(c,sz,ex)
  (a,asz,_),(b,bsz,bex)=R['raw/raw.bin'],R['raw/raw3.bin']
  new=[k for k in b if k not in a]
  print('new keys',len(new),'bytes',sum(bsz[k] for k in new))
  for k in sorted(new,key=lambda k:-bsz[k])[:30]:
    print(k,b[k],bsz[k],bex[k][:48].hex())
  print('--- biggest growth')
  for k in sorted(bsz,key=lambda k:-(bsz[k]-asz.get(k,0)))[:20]:
    print(k,a.get(k,0),b[k],asz.get(k,0),bsz[k],bex[k][:64].hex())
