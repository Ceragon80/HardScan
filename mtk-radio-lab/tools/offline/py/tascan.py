import sys,collections,struct,pickle
sys.path.insert(0,__import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from icdcode import icd
path,target=sys.argv[1],int(sys.argv[2])
cnt=collections.Counter(); hit=collections.Counter(); vals=collections.defaultdict(collections.Counter)
for code,ts,b in icd(path):
  cnt[code]+=1
  n=min(len(b),400)
  for o in range(n):
    v=b[o]
    for w,val in (('u8',v),('u16',struct.unpack_from('<H',b,o)[0] if o+2<=len(b) else -1)):
      for mul in (1,16):
        if val==target*mul: hit[(code,o,w,mul)]+=1
res={k:(hit[k],cnt[k[0]]) for k in hit if cnt[k[0]]>=3 and hit[k]>=float(sys.argv[4])*cnt[k[0]]}
pickle.dump(res,open(sys.argv[3],'wb'))
print(len(res))
