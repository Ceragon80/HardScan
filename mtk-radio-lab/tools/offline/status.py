import re,sys
t=open(sys.argv[1]).read();old,new,note=sys.argv[2:5];H=sys.argv[5]
run=re.search(r'(\d+) completed success',t)[1];art,zipd=re.search(r'(\d+) sha256:(\w{64})',t).groups()
ver,vn,apk,cert=re.search(r'version (\d+) (\S+); APK SHA-256 (\w{64}); certificate (\w{64})',t).groups()
assert vn==new and cert=='4302c31322dc5b77173d7cc863df60b24dc408b58b0335dda081985f28efa458'
p='mtk-radio-lab/CURRENT_STATUS.md';L=open(p,encoding='utf8').read().split('\n')
top=next(i for i,l in enumerate(L) if l.startswith('- Предыдущая версия'));h='\n'.join(L[:top])
orun=re.search(r'actions/runs/(\d+)\)',h)[1];oart=re.search(r'артефакт (\d+)',h)[1];ozip=re.search(r'SHA-256 ZIP: `(\w+)`',h)[1];oapk=re.search(r'APK: `(\w+)`',h)[1];oc=re.search(r'commit/(\w{40})',h)[1]
for a,b in [('**%s**'%old,'**%s**'%new),('versionCode '+old.replace('.',''),'versionCode '+ver),(oc,H),(orun,run),(oart,art),(ozip,zipd),(oapk,apk)]:
    assert a in h,a;h=h.replace(a,b)
L.insert(top,f'- Предыдущая версия {old}: [сборка {orun}](https://github.com/Ceragon80/HardScan/actions/runs/{orun}), SHA-256 APK `{oapk}`.')
s=h+'\n'+'\n'.join(L[top:]);assert f'\n- {old}: ' in s
s=s.replace('с 1.97 до '+old,'с 1.97 до '+new).replace(f'\n- {old}: ',f'\n- {new}: {note}\n- {old}: ',1);open(p,'w',encoding='utf8').write(s)
for p,a,b in [('mtk-radio-lab/HANDOFF.md',f'Radio Lab {old}.**',f'Radio Lab {new}.**'),('START_NEW_CHAT.md',f'[{old}](https://github.com/Ceragon80/HardScan/actions/runs/{orun}/artifacts/{oart})',f'[{new}](https://github.com/Ceragon80/HardScan/actions/runs/{run}/artifacts/{art})')]:
    s=open(p,encoding='utf8').read();assert a in s,a;open(p,'w',encoding='utf8').write(s.replace(a,b))
print(f'https://github.com/Ceragon80/HardScan/actions/runs/{run}/artifacts/{art}')
