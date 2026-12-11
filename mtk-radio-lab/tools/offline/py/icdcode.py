import sys,struct,collections
sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from t0 import recs
from cmp import streams
def icd(path,codes=None):
  for t,r in recs(bytes(streams(path)[0])):
    if t!=0: continue
    src,d,sap,mid=struct.unpack_from('<4H',r,8)
    if mid!=0xd673: continue
    ll,pl=struct.unpack_from('<II',r,16)
    code=struct.unpack_from('<I',r,44)[0]
    if codes and code not in codes: continue
    ts=struct.unpack_from('<I',r,40)[0]
    yield code,ts,r[32+ll+8:32+ll+pl]
if __name__=='__main__':
  codes=set(int(x,16) for x in sys.argv[3:]);N=int(sys.argv[2]);n=collections.Counter()
  for code,ts,b in icd(sys.argv[1],codes):
    n[code]+=1
    if n[code]>N: continue
    print('%#x'%code,ts,len(b),b.hex(' ',2)[:400])
