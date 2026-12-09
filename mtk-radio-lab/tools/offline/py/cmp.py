import struct,collections,sys
def streams(p):
  d=open(p,'rb').read();o=0;out=collections.defaultdict(bytearray)
  while o+16<=len(d):
    if d[o:o+4]!=b'\xac\xca\xef\x10':
      n=d.find(b'\xac\xca\xef\x10',o+1)
      if n<0:break
      o=n;continue
    ln=struct.unpack_from('<I',d,o+4)[0];out[d[o+9]]+=d[o+16:o+16+ln];o+=16+ln
  return out
if __name__=='__main__':
 for p in sys.argv[1:]:
  s=streams(p);z=bytes(s[0]);o=0;c=collections.Counter();keys=collections.Counter();sz=collections.Counter()
  while o<len(z)-8:
    if z[o]!=0x15: o+=1;continue
    L=struct.unpack_from('<I',z,o+1)[0]
    if not(8<=L<=200000) or z[o+6]!=0xf8 or z[o+7]!=(0xf8|z[o+5]): o+=1;continue
    t=z[o+5];c[t]+=1;sz[t]+=L
    if t!=1: keys[(t,z[o+8:o+12].hex())]+=1
    o+=L
  print(p,{k:(c[k],sz[k]) for k in c});print(keys.most_common(25))
