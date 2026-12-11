import sys,struct,collections,gzip
sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from t0 import recs
from cmp import streams
p=sys.argv[1]
data=gzip.open(p).read() if p.endswith('.gz') else open(p,'rb').read()
open(__import__('tempfile').gettempdir()+'/_radiolab_tmp.bin','wb').write(data)
c=collections.Counter()
for t,r in recs(bytes(streams(__import__('tempfile').gettempdir()+'/_radiolab_tmp.bin')[0])):
  if t!=0 or len(r)<16: continue
  src,d,sap,mid=struct.unpack_from('<4H',r,8)
  c[(src,d,mid)]+=1
import pickle; pickle.dump(c,open(sys.argv[2],'wb'))
print(len(c),sum(c.values()))
